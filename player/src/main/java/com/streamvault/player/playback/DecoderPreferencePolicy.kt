package com.streamvault.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import com.streamvault.domain.model.DecoderMode

interface DecoderPreferencePolicy {
    fun preferredMode(requestedMode: DecoderMode, mediaId: String): DecoderMode
    fun onDecoderInitFailure(requestedMode: DecoderMode, mediaId: String): DecoderMode?
    fun resetForMedia(mediaId: String)
}

internal fun shouldForceSoftwareForAmbiguousDecoderFallback(
    audioFallbackMode: DecoderMode?,
    videoFallbackMode: DecoderMode?
): Boolean = audioFallbackMode == DecoderMode.SOFTWARE || videoFallbackMode == DecoderMode.SOFTWARE

internal enum class DecoderFailureSide { AUDIO, VIDEO, UNKNOWN }

/**
 * Which renderer a decoder error came from, so a video failure does not also move audio to FFmpeg
 * (which decodes to PCM and drops passthrough), and the reverse.
 */
@OptIn(UnstableApi::class)
internal fun decoderFailureSide(error: Throwable): DecoderFailureSide {
    val chain = generateSequence(error) { it.cause }.toList()
    val mimeType = chain.filterIsInstance<ExoPlaybackException>()
        .firstOrNull { it.type == ExoPlaybackException.TYPE_RENDERER }
        ?.rendererFormat
        ?.sampleMimeType
        ?: chain.filterIsInstance<MediaCodecRenderer.DecoderInitializationException>()
            .firstOrNull()
            ?.mimeType
    return when {
        MimeTypes.isVideo(mimeType) -> DecoderFailureSide.VIDEO
        MimeTypes.isAudio(mimeType) -> DecoderFailureSide.AUDIO
        else -> DecoderFailureSide.UNKNOWN
    }
}

class DefaultDecoderPreferencePolicy : DecoderPreferencePolicy {
    private val softwareRetriedMediaIds = mutableSetOf<String>()

    override fun preferredMode(requestedMode: DecoderMode, mediaId: String): DecoderMode {
        return when (requestedMode) {
            DecoderMode.SOFTWARE, DecoderMode.COMPATIBILITY -> DecoderMode.SOFTWARE
            DecoderMode.AUTO -> {
                if (mediaId in softwareRetriedMediaIds) DecoderMode.SOFTWARE else DecoderMode.HARDWARE
            }
            DecoderMode.HARDWARE -> DecoderMode.HARDWARE
        }
    }

    override fun onDecoderInitFailure(requestedMode: DecoderMode, mediaId: String): DecoderMode? {
        if (requestedMode != DecoderMode.AUTO) return null
        if (!softwareRetriedMediaIds.add(mediaId)) return null
        return DecoderMode.SOFTWARE
    }

    override fun resetForMedia(mediaId: String) {
        softwareRetriedMediaIds.remove(mediaId)
    }
}


/**
 * Name of the video MediaCodec that raised [error] (init or runtime failure), if Media3 reported it.
 * Used in AUTO mode so the next player build skips that decoder and falls back to the next one.
 */
@OptIn(UnstableApi::class)
internal fun failedVideoDecoderName(error: Throwable): String? {
    val chain = generateSequence(error) { it.cause }.toList()
    val codecInfo = chain.firstNotNullOfOrNull { throwable ->
        when (throwable) {
            is MediaCodecDecoderException -> throwable.codecInfo
            is MediaCodecRenderer.DecoderInitializationException -> throwable.codecInfo
            else -> null
        }
    } ?: return null
    if (!MimeTypes.isVideo(codecInfo.mimeType)) return null
    return codecInfo.name.takeIf { it.isNotBlank() }
}
