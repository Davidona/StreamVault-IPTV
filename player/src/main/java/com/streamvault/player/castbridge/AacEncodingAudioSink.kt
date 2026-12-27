@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * An [AudioSink] that encodes the decoded audio to AAC for the Cast bridge instead of playing it.
 *
 * It behaves like an AudioTrack towards the player: it accepts up to [MAX_AHEAD_US] of audio
 * beyond its position, and its position advances with the wall clock at [clockRate] (1.0 for live;
 * faster, or 0 to hold, for VOD). The player therefore paces itself as in normal playback.
 */
internal class AacEncodingAudioSink(
    private val encoderFactory: () -> AacFrameEncoder,
    private val output: AacFrameOutput,
    private val clockRate: () -> Float = { 1f },
    private val nowUs: () -> Long = { SystemClock.elapsedRealtime() * 1_000L }
) : AudioSink {
    private var listener: AudioSink.Listener? = null
    private var inputFormat: Format? = null
    private var downmixer: StereoDownmixer? = null
    /** Only for input above [MAX_AAC_SAMPLE_RATE]. */
    private var decimator: PcmDecimator? = null
    private var encoder: AacFrameEncoder? = null
    private var encoderFailed = false
    private val timeline = PcmTimeline()
    private var outputStreamOffsetUs = 0L
    private var playing = false
    private var hasData = false
    private var endRequested = false
    private var writtenEndUs = 0L
    private var positionUs = 0L
    private var positionRealtimeUs = 0L
    private var playbackParameters = PlaybackParameters.DEFAULT
    private var audioAttributes = AudioAttributes.DEFAULT
    private var skipSilence = false

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY

    /** Only 16-bit PCM: encoded formats must be decoded first (no passthrough to a TV that is not there). */
    override fun getFormatSupport(format: Format): Int =
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_16BIT) {
            AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        } else {
            AudioSink.SINK_FORMAT_UNSUPPORTED
        }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        if (format.pcmEncoding != C.ENCODING_PCM_16BIT || format.channelCount <= 0 || format.sampleRate <= 0) {
            throw AudioSink.ConfigurationException("Cast bridge needs 16-bit PCM", format)
        }
        // Faster input (88.2 to 192 kHz) is brought down by a whole factor, to 44.1 or 48 kHz.
        val rateFactor = (format.sampleRate + MAX_AAC_SAMPLE_RATE - 1) / MAX_AAC_SAMPLE_RATE
        if (format.sampleRate % rateFactor != 0) {
            throw AudioSink.ConfigurationException("Sample rate ${format.sampleRate} cannot be converted", format)
        }
        val previous = inputFormat
        inputFormat = format
        if (previous != null && previous.sampleRate == format.sampleRate &&
            previous.channelCount == format.channelCount && encoder != null
        ) {
            return
        }
        val mixer = StereoDownmixer(format.channelCount)
        downmixer = mixer
        decimator = if (rateFactor > 1) PcmDecimator(mixer.outputChannels, rateFactor) else null
        encoder?.release()
        encoder = try {
            encoderFactory().also { it.configure(format.sampleRate / rateFactor, mixer.outputChannels) }
        } catch (error: Exception) {
            failEncoder()
            null
        }
    }

    override fun play() {
        positionRealtimeUs = nowUs()
        playing = true
    }

    override fun pause() {
        advancePosition()
        playing = false
    }

    override fun handleDiscontinuity() {
        timeline.reset()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val format = inputFormat ?: return false
        // MediaCodec encodes asynchronously: collect what it finished even when no input is taken.
        drainEncoder()
        if (hasData && writtenEndUs - getCurrentPositionUs(false) > MAX_AHEAD_US) return false
        val shortBuffer = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val channels = format.channelCount
        val sampleCount = shortBuffer.remaining() - shortBuffer.remaining() % channels
        val pcm = ShortArray(sampleCount)
        shortBuffer.get(pcm)
        buffer.position(buffer.limit())
        val frames = sampleCount / channels
        if (frames == 0) return true
        val placedUs = timeline.place(presentationTimeUs, frames, format.sampleRate)
        if (!hasData) {
            hasData = true
            positionUs = placedUs
            positionRealtimeUs = nowUs()
        }
        writtenEndUs = placedUs + frames * 1_000_000L / format.sampleRate
        val activeEncoder = encoder
        if (activeEncoder != null && !encoderFailed) {
            try {
                val mixed = downmixer?.process(pcm) ?: pcm
                val resampler = decimator
                if (resampler == null) {
                    activeEncoder.queue(mixed, placedUs - outputStreamOffsetUs)
                } else {
                    // The first sample kept is not always the first of this buffer.
                    val skippedUs = resampler.framesUntilNext * 1_000_000L / format.sampleRate
                    val slower = resampler.process(mixed)
                    if (slower.isNotEmpty()) {
                        activeEncoder.queue(slower, placedUs + skippedUs - outputStreamOffsetUs)
                    }
                }
                activeEncoder.drain(output)
            } catch (error: Exception) {
                failEncoder()
            }
        }
        return true
    }

    private fun drainEncoder() {
        val activeEncoder = encoder ?: return
        if (encoderFailed) return
        try {
            activeEncoder.drain(output)
        } catch (error: Exception) {
            failEncoder()
        }
    }

    override fun playToEndOfStream() {
        if (endRequested) return
        endRequested = true
        try {
            encoder?.takeIf { !encoderFailed }?.finish(output)
        } catch (error: Exception) {
            failEncoder()
        }
    }

    override fun isEnded(): Boolean = endRequested && !hasPendingData()

    override fun hasPendingData(): Boolean = hasData && getCurrentPositionUs(false) < writtenEndUs

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (!hasData) return AudioSink.CURRENT_POSITION_NOT_SET
        // Polled often on the playback thread, so encoded frames leave the codec without waiting for input.
        drainEncoder()
        advancePosition()
        return positionUs
    }

    private fun advancePosition() {
        val now = nowUs()
        if (playing && hasData) {
            val elapsed = (now - positionRealtimeUs).coerceAtLeast(0L)
            positionUs = minOf(positionUs + (elapsed * clockRate().coerceAtLeast(0f)).toLong(), writtenEndUs)
        }
        positionRealtimeUs = now
    }

    override fun flush() {
        try {
            encoder?.flush()
        } catch (error: Exception) {
            failEncoder()
        }
        timeline.reset()
        decimator?.reset()
        hasData = false
        endRequested = false
        writtenEndUs = 0L
        positionUs = 0L
    }

    override fun reset() {
        flush()
        encoder?.release()
        encoder = null
        inputFormat = null
        playing = false
    }

    override fun release() {
        encoder?.release()
        encoder = null
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        this.outputStreamOffsetUs = outputStreamOffsetUs
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        this.playbackParameters = playbackParameters
    }

    override fun getPlaybackParameters(): PlaybackParameters = playbackParameters

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        skipSilence = skipSilenceEnabled
    }

    override fun getSkipSilenceEnabled(): Boolean = skipSilence

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
    }

    override fun getAudioAttributes(): AudioAttributes = audioAttributes

    override fun setAudioSessionId(audioSessionId: Int) = Unit

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) = Unit

    override fun getAudioTrackBufferSizeUs(): Long = MAX_AHEAD_US

    override fun enableTunnelingV21() = Unit

    override fun disableTunneling() = Unit

    override fun setVolume(volume: Float) = Unit

    private fun failEncoder() {
        if (encoderFailed) return
        encoderFailed = true
        output.onEncoderFailure()
    }

    companion object {
        const val MAX_AHEAD_US = 750_000L
        private const val MAX_AAC_SAMPLE_RATE = 48_000
    }
}
