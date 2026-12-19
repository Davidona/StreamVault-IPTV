@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.RendererCapabilities

/** Receives encoded video from [PassthroughVideoRenderer] on the playback thread. */
internal interface VideoSampleOutput {
    fun onVideoFormat(format: Format)
    /** [mediaTimeUs] is the sample's presentation time on the media timeline. */
    fun onVideoSample(mediaTimeUs: Long, isKeyFrame: Boolean, data: ByteArray)
    fun onVideoEnded()
    /** The player jumped (seek or reset): samples that follow are not continuous. */
    fun onVideoPositionReset()
}

/**
 * A video "renderer" that decodes nothing: it reads H.264/H.265 samples from the source and hands
 * them on as they are, keeping up to [LOOKAHEAD_US] ahead of the playback position so video and
 * audio reach the muxer at about the same pace.
 */
internal class PassthroughVideoRenderer(
    private val output: VideoSampleOutput
) : BaseRenderer(C.TRACK_TYPE_VIDEO) {
    private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private var held: HeldSample? = null
    private var inputEnded = false

    private class HeldSample(val rendererTimeUs: Long, val mediaTimeUs: Long, val isKeyFrame: Boolean, val data: ByteArray)

    override fun getName(): String = "CastBridgePassthroughVideo"

    override fun supportsFormat(format: Format): Int {
        val mimeType = format.sampleMimeType
        return when {
            !MimeTypes.isVideo(mimeType) -> RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
            CastBridgeMuxPipeline.isPassthroughVideoMimeType(mimeType) -> RendererCapabilities.create(
                C.FORMAT_HANDLED,
                RendererCapabilities.ADAPTIVE_NOT_SEAMLESS,
                RendererCapabilities.TUNNELING_NOT_SUPPORTED
            )
            else -> RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
        }
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        repeat(MAX_SAMPLES_PER_RENDER) {
            held?.let { sample ->
                if (sample.rendererTimeUs > positionUs + LOOKAHEAD_US) return
                output.onVideoSample(sample.mediaTimeUs, sample.isKeyFrame, sample.data)
                held = null
            }
            if (inputEnded) return
            buffer.clear()
            // getFormatHolder() clears the holder on every call, so read it through one reference.
            val holder = formatHolder
            when (readSource(holder, buffer, 0)) {
                C.RESULT_FORMAT_READ -> holder.format?.let(output::onVideoFormat)
                C.RESULT_BUFFER_READ -> {
                    if (buffer.isEndOfStream) {
                        inputEnded = true
                        output.onVideoEnded()
                        return
                    }
                    buffer.flip()
                    val data = buffer.data ?: return@repeat
                    val bytes = ByteArray(data.remaining())
                    data.get(bytes)
                    held = HeldSample(
                        rendererTimeUs = buffer.timeUs,
                        mediaTimeUs = buffer.timeUs - streamOffsetUs,
                        isKeyFrame = buffer.isKeyFrame,
                        data = bytes
                    )
                }
                else -> return
            }
        }
    }

    override fun isReady(): Boolean = held != null || inputEnded || isSourceReady

    override fun isEnded(): Boolean = inputEnded && held == null

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamWasReset: Boolean) {
        held = null
        inputEnded = false
        output.onVideoPositionReset()
    }

    override fun onDisabled() {
        held = null
        inputEnded = false
    }

    private companion object {
        const val LOOKAHEAD_US = 1_000_000L
        const val MAX_SAMPLES_PER_RENDER = 120
    }
}
