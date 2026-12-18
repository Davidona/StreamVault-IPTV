package com.streamvault.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.streamvault.domain.model.SidecarSubtitle
import java.io.IOException
import androidx.core.net.toUri

private const val TAG = "ExternalSubtitle"

internal data class ExternalSubtitlePlaybackTransition(
    val resumePositionMs: Long,
    val playWhenReady: Boolean
)

internal fun buildExternalSubtitlePlaybackTransition(
    currentPositionMs: Long,
    playWhenReady: Boolean
): ExternalSubtitlePlaybackTransition = ExternalSubtitlePlaybackTransition(
    resumePositionMs = currentPositionMs.coerceAtLeast(0L),
    playWhenReady = playWhenReady
)

internal fun TrackSelectionParameters.withExternalSubtitleEnabled(): TrackSelectionParameters =
    buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .build()

internal fun buildExternalSubtitleConfiguration(
    subtitleUri: Uri,
    language: String,
    label: String? = null,
    subtitleSource: SubtitleTrackSource? = null
): MediaItem.SubtitleConfiguration {
    val source = subtitleSource ?: if (label != null) SubtitleTrackSource.DEVICE else SubtitleTrackSource.ONLINE
    val trackId = when (source) {
        SubtitleTrackSource.DEVICE -> DEVICE_SUBTITLE_TRACK_ID
        SubtitleTrackSource.STREMIO -> STREMIO_SUBTITLE_TRACK_ID
        SubtitleTrackSource.ONLINE, SubtitleTrackSource.PROVIDER -> ONLINE_SUBTITLE_TRACK_ID
    }
    return MediaItem.SubtitleConfiguration.Builder(subtitleUri)
        .setId(trackId)
        .setMimeType(externalSubtitleMimeType(subtitleUri))
        .setLanguage(language)
        .setLabel(label?.takeIf(String::isNotBlank))
        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        .build()
}

/**
 * Sidecar tracks get their own ids because several can exist at once, and no selection flag
 * because the user's subtitle preference, not the file's presence, decides what is shown.
 */
internal fun buildSidecarSubtitleConfiguration(
    subtitle: SidecarSubtitle,
    position: Int
): MediaItem.SubtitleConfiguration =
    MediaItem.SubtitleConfiguration.Builder(subtitle.url.toUri())
        .setId("$SIDECAR_SUBTITLE_TRACK_ID_PREFIX$position")
        .setMimeType(subtitle.mimeType)
        .setLanguage(subtitle.language)
        .setLabel(subtitle.label?.takeIf(String::isNotBlank))
        .setSelectionFlags(0)
        .build()

private fun externalSubtitleMimeType(uri: Uri): String = when (
    uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
) {
    "vtt", "webvtt" -> MimeTypes.TEXT_VTT
    "ass", "ssa" -> MimeTypes.TEXT_SSA
    "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
    else -> MimeTypes.APPLICATION_SUBRIP
}

@UnstableApi
internal fun buildExternalSubtitleMediaSource(
    dataSourceFactory: DataSource.Factory,
    configuration: MediaItem.SubtitleConfiguration
): MediaSource {
    val format = Format.Builder()
        .setSampleMimeType(configuration.mimeType)
        .setLanguage(configuration.language)
        .setSelectionFlags(configuration.selectionFlags)
        .setRoleFlags(configuration.roleFlags)
        .setLabel(configuration.label)
        .setId(configuration.id)
        .build()
    val subtitleParserFactory = DefaultSubtitleParserFactory()
    require(subtitleParserFactory.supportsFormat(format)) {
        "Unsupported external subtitle format: ${configuration.mimeType}"
    }
    val extractorsFactory = ExtractorsFactory {
        arrayOf(SubtitleExtractor(subtitleParserFactory.create(format), format))
    }
    return ProgressiveMediaSource.Factory(
        optionalExternalSubtitleDataSourceFactory(dataSourceFactory),
        extractorsFactory
    )
        .createMediaSource(MediaItem.fromUri(configuration.uri))
}

@UnstableApi
internal fun optionalExternalSubtitleDataSourceFactory(
    delegateFactory: DataSource.Factory
): DataSource.Factory = DataSource.Factory {
    OptionalExternalSubtitleDataSource(delegateFactory.createDataSource())
}

@UnstableApi
private class OptionalExternalSubtitleDataSource(
    private val delegate: DataSource
) : DataSource by delegate {
    private var reachedOptionalEnd = false

    override fun open(dataSpec: DataSpec): Long {
        reachedOptionalEnd = false
        return try {
            delegate.open(dataSpec)
        } catch (error: IOException) {
            reachedOptionalEnd = true
            Log.w(TAG, "external subtitle unavailable: ${error.message}")
            0L
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (reachedOptionalEnd) return C.RESULT_END_OF_INPUT
        return try {
            delegate.read(buffer, offset, length)
        } catch (_: IOException) {
            reachedOptionalEnd = true
            C.RESULT_END_OF_INPUT
        }
    }
}
