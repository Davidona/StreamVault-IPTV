package com.streamvault.player

import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

private const val SNIFFED_BYTES = 4 * 1024
private val SRT_TIMING = Regex("""(?m)^\s*\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}\s*-->""")

/** The MIME type the content itself shows, or null when it shows none. */
internal fun sniffSubtitleMimeType(data: ByteArray, offset: Int = 0, length: Int = data.size): String? {
    fun byteAt(index: Int) = if (index < length) data[offset + index].toInt() and 0xFF else -1
    val charset = when {
        byteAt(0) == 0xFF && byteAt(1) == 0xFE -> Charsets.UTF_16LE
        byteAt(0) == 0xFE && byteAt(1) == 0xFF -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    val head = String(data, offset, minOf(length, SNIFFED_BYTES), charset)
        .removePrefix("\uFEFF")
        .trimStart()
    return when {
        head.startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
        head.contains("[Script Info]", ignoreCase = true) ||
            head.contains("[V4+ Styles]", ignoreCase = true) ||
            head.startsWith("[Events]", ignoreCase = true) -> MimeTypes.TEXT_SSA
        head.startsWith("<") && head.contains("<tt") -> MimeTypes.APPLICATION_TTML
        SRT_TIMING.containsMatchIn(head) -> MimeTypes.APPLICATION_SUBRIP
        else -> null
    }
}

/**
 * Parses by what the file contains, since an address often says nothing about the format; the type
 * of [hint] is used when the content shows none. [onUnusable] is called when no cue comes out.
 */
@UnstableApi
internal class SniffingSubtitleParser(
    private val hint: Format,
    private val onUnusable: (() -> Unit)?
) : SubtitleParser {
    override fun parse(
        data: ByteArray,
        offset: Int,
        length: Int,
        outputOptions: SubtitleParser.OutputOptions,
        output: Consumer<CuesWithTiming>
    ) {
        var cueCount = 0
        val mimeType = sniffSubtitleMimeType(data, offset, length) ?: hint.sampleMimeType
        try {
            DefaultSubtitleParserFactory()
                .create(hint.buildUpon().setSampleMimeType(mimeType).build())
                .parse(data, offset, length, outputOptions) { cues ->
                    if (cues.cues.isNotEmpty()) cueCount++
                    output.accept(cues)
                }
        } catch (error: RuntimeException) {
            // A broken subtitle must not stop the video.
            Log.w("ExternalSubtitle", "external subtitle unreadable: ${error.javaClass.simpleName}")
        }
        if (cueCount == 0) onUnusable?.invoke()
    }

    // SubRip, WebVTT, SSA and TTML all merge overlapping cues.
    override fun getCueReplacementBehavior(): Int = Format.CUE_REPLACEMENT_BEHAVIOR_MERGE
}
