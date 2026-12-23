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
import java.io.ByteArrayOutputStream
import java.io.IOException
import androidx.core.net.toUri

private const val TAG = "ExternalSubtitle"
/** The size limit of a subtitle picked from the device. */
private const val MAX_EXTERNAL_SUBTITLE_BYTES = 20 * 1024 * 1024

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
    configuration: MediaItem.SubtitleConfiguration,
    onUnusable: (() -> Unit)? = null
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
        arrayOf(SubtitleExtractor(SniffingSubtitleParser(format, onUnusable), format))
    }
    return ProgressiveMediaSource.Factory(
        optionalExternalSubtitleDataSourceFactory(dataSourceFactory, configuration.language),
        extractorsFactory
    )
        .createMediaSource(MediaItem.fromUri(configuration.uri))
}

@UnstableApi
internal fun optionalExternalSubtitleDataSourceFactory(
    delegateFactory: DataSource.Factory,
    language: String? = null
): DataSource.Factory = DataSource.Factory {
    OptionalExternalSubtitleDataSource(delegateFactory.createDataSource(), language)
}

/** Reads the whole file when opened, so that a code page file can be handed on as UTF-8. */
@UnstableApi
private class OptionalExternalSubtitleDataSource(
    private val delegate: DataSource,
    private val language: String?
) : DataSource by delegate {
    private var content = ByteArray(0)
    private var position = 0

    override fun open(dataSpec: DataSpec): Long {
        content = ByteArray(0)
        position = 0
        val raw = ByteArrayOutputStream()
        try {
            // Positions refer to the converted text, so the file is always read from its start.
            delegate.open(dataSpec.buildUpon().setPosition(0L).setLength(C.LENGTH_UNSET.toLong()).build())
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (raw.size() < MAX_EXTERNAL_SUBTITLE_BYTES) {
                val count = delegate.read(buffer, 0, buffer.size)
                if (count == C.RESULT_END_OF_INPUT) break
                raw.write(buffer, 0, count)
            }
        } catch (error: IOException) {
            // Optional content: keep what arrived.
            Log.w(TAG, "external subtitle unavailable: ${error.javaClass.simpleName}")
        }
        content = subtitleBytesAsUtf8(raw.toByteArray(), language)
        position = dataSpec.position.coerceIn(0L, content.size.toLong()).toInt()
        return (content.size - position).toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= content.size) return C.RESULT_END_OF_INPUT
        val count = minOf(length, content.size - position)
        content.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }
}
