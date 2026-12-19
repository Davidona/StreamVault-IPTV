@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.nio.ByteOrder

/** Receives the bridge's AAC output. */
internal interface AacFrameOutput {
    fun onAudioFormat(format: Format)
    fun onAudioFrame(ptsUs: Long, data: ByteArray)
    fun onEncoderFailure()
}

/** Encodes interleaved 16-bit PCM to AAC-LC frames. Not thread-safe. */
internal interface AacFrameEncoder {
    fun configure(sampleRate: Int, channelCount: Int)
    fun queue(pcm: ShortArray, ptsUs: Long)
    /** Hands out every frame (and the output format, once) that is ready now. */
    fun drain(output: AacFrameOutput)
    /** Encodes what is left and hands out every remaining frame. */
    fun finish(output: AacFrameOutput)
    fun flush()
    fun release()
}

/**
 * [AacFrameEncoder] over the platform AAC encoder, which every Android device has. PCM is fed in
 * blocks of 1024 frames (one AAC frame), each stamped from the running sample count.
 */
internal class MediaCodecAacFrameEncoder : AacFrameEncoder {
    private var codec: MediaCodec? = null
    private var sampleRate = 0
    private var channelCount = 0
    private var pending = ShortArray(0)
    private var pendingSize = 0
    private var pendingStartUs = Long.MIN_VALUE
    private var formatSent = false
    private val info = MediaCodec.BufferInfo()

    override fun configure(sampleRate: Int, channelCount: Int) {
        release()
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, if (channelCount >= 2) STEREO_BITRATE else MONO_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES_PER_BLOCK * channelCount * 2 * 4)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        pending = ShortArray(FRAMES_PER_BLOCK * channelCount * 8)
        pendingSize = 0
        pendingStartUs = Long.MIN_VALUE
        formatSent = false
    }

    override fun queue(pcm: ShortArray, ptsUs: Long) {
        if (pendingSize == 0) {
            pendingStartUs = ptsUs
        } else {
            val expected = pendingStartUs + framesToUs(pendingSize / channelCount)
            if (kotlin.math.abs(expected - ptsUs) > RESYNC_TOLERANCE_US) {
                // The timeline jumped: drop the partial block rather than smear it across the gap.
                pendingSize = 0
                pendingStartUs = ptsUs
            }
        }
        if (pendingSize + pcm.size > pending.size) {
            pending = pending.copyOf(maxOf(pending.size * 2, pendingSize + pcm.size))
        }
        System.arraycopy(pcm, 0, pending, pendingSize, pcm.size)
        pendingSize += pcm.size
        feed()
        // If the codec stops taking input, keep at most a few seconds.
        val maxPending = sampleRate * channelCount * MAX_PENDING_SECONDS
        if (pendingSize > maxPending) dropFrontSamples(pendingSize - maxPending)
    }

    override fun drain(output: AacFrameOutput) {
        feed()
        drainOutput(output, untilEndOfStream = false)
    }

    override fun finish(output: AacFrameOutput) {
        val codec = codec ?: return
        feed()
        val index = codec.dequeueInputBuffer(FINISH_TIMEOUT_US)
        if (index >= 0) {
            val input = codec.getInputBuffer(index) ?: return
            input.clear()
            input.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pending, 0, pendingSize)
            val ptsUs = pendingStartUs.coerceAtLeast(0L)
            codec.queueInputBuffer(index, 0, pendingSize * 2, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            pendingSize = 0
        }
        drainOutput(output, untilEndOfStream = true)
    }

    override fun flush() {
        pendingSize = 0
        pendingStartUs = Long.MIN_VALUE
        runCatching { codec?.flush() }
    }

    override fun release() {
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
    }

    private fun feed() {
        val codec = codec ?: return
        val blockSamples = FRAMES_PER_BLOCK * channelCount
        while (pendingSize >= blockSamples) {
            val index = codec.dequeueInputBuffer(0)
            if (index < 0) return
            val input = codec.getInputBuffer(index) ?: return
            input.clear()
            input.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pending, 0, blockSamples)
            codec.queueInputBuffer(index, 0, blockSamples * 2, pendingStartUs, 0)
            dropFrontSamples(blockSamples)
        }
    }

    private fun dropFrontSamples(count: Int) {
        System.arraycopy(pending, count, pending, 0, pendingSize - count)
        pendingSize -= count
        pendingStartUs += framesToUs(count / channelCount)
    }

    private fun drainOutput(output: AacFrameOutput, untilEndOfStream: Boolean) {
        val codec = codec ?: return
        var idleTries = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEndOfStream) FINISH_TIMEOUT_US else 0L)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sendFormat(codec.outputFormat, output)
                index >= 0 -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (isConfig && info.size > 0 && !formatSent) {
                        // Codec2 encoders hand the AudioSpecificConfig over as a buffer, not as csd-0.
                        codec.getOutputBuffer(index)?.let { buffer ->
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            sendFormat(ByteArray(info.size).also(buffer::get), output)
                        }
                    }
                    if (!isConfig && info.size > 0) {
                        if (!formatSent) sendFormat(codec.outputFormat, output)
                        if (!formatSent) sendFormat(aacLcAudioSpecificConfig(sampleRate, channelCount), output)
                        val buffer = codec.getOutputBuffer(index)
                        if (buffer != null) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val frame = ByteArray(info.size)
                            buffer.get(frame)
                            output.onAudioFrame(info.presentationTimeUs, frame)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> {
                    if (!untilEndOfStream || ++idleTries > FINISH_MAX_IDLE_TRIES) return
                }
            }
        }
    }

    private fun sendFormat(mediaFormat: MediaFormat, output: AacFrameOutput) {
        if (formatSent) return
        val csd = mediaFormat.getByteBuffer("csd-0") ?: return
        sendFormat(ByteArray(csd.remaining()).also { csd.duplicate().get(it) }, output)
    }

    private fun sendFormat(audioSpecificConfig: ByteArray, output: AacFrameOutput) {
        if (formatSent || audioSpecificConfig.isEmpty()) return
        formatSent = true
        output.onAudioFormat(aacFormat(sampleRate, channelCount, audioSpecificConfig))
    }

    private fun framesToUs(frames: Int): Long = frames * 1_000_000L / sampleRate

    private companion object {
        const val FRAMES_PER_BLOCK = 1024
        const val STEREO_BITRATE = 192_000
        const val MONO_BITRATE = 96_000
        const val MAX_PENDING_SECONDS = 3
        const val RESYNC_TOLERANCE_US = 100_000L
        const val FINISH_TIMEOUT_US = 10_000L
        const val FINISH_MAX_IDLE_TRIES = 50
    }
}

/** Media3 format for the bridge's AAC-LC track. */
private val AAC_SAMPLE_RATES = intArrayOf(
    96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350
)

/** The two-byte AudioSpecificConfig of AAC-LC, for encoders that never report one. */
internal fun aacLcAudioSpecificConfig(sampleRate: Int, channelCount: Int): ByteArray {
    val rateIndex = AAC_SAMPLE_RATES.indexOf(sampleRate).takeIf { it >= 0 } ?: 3
    val objectType = 2 // AAC-LC
    return byteArrayOf(
        ((objectType shl 3) or (rateIndex shr 1)).toByte(),
        (((rateIndex and 1) shl 7) or (channelCount.coerceIn(1, 7) shl 3)).toByte()
    )
}

internal fun aacFormat(sampleRate: Int, channelCount: Int, audioSpecificConfig: ByteArray): Format =
    Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_AAC)
        .setCodecs("mp4a.40.2")
        .setSampleRate(sampleRate)
        .setChannelCount(channelCount)
        .setInitializationData(listOf(audioSpecificConfig))
        .build()
