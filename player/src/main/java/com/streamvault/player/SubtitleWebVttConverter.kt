package com.streamvault.player

import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/**
 * Turns a subtitle file (SRT, SSA/ASS, WebVTT, TTML) into WebVTT, the format a Cast receiver
 * renders. Uses the same parsers as local playback, so whatever plays on the phone converts.
 * Styling beyond bold, italic and underline is dropped; image subtitles are skipped.
 */
object SubtitleWebVttConverter {

    /** Returns WebVTT text, or null when the file has no text cues or its format is unknown. */
    @OptIn(UnstableApi::class)
    fun toWebVtt(data: ByteArray, mimeType: String?, fileName: String?): String? {
        // As on the phone: an add-on's address often says nothing about the format.
        val sampleMimeType = sniffSubtitleMimeType(data) ?: subtitleSampleMimeType(mimeType, fileName) ?: return null
        val format = Format.Builder().setSampleMimeType(sampleMimeType).build()
        val factory = DefaultSubtitleParserFactory()
        if (!factory.supportsFormat(format)) return null
        val parser = factory.create(format)
        val timed = mutableListOf<CuesWithTiming>()
        return try {
            parser.parse(data, SubtitleParser.OutputOptions.allCues()) { timed += it }
            writeWebVtt(timed.mapNotNull { it.toTimedText() })
        } catch (e: RuntimeException) {
            null
        } finally {
            parser.reset()
        }
    }

    @OptIn(UnstableApi::class)
    private fun CuesWithTiming.toTimedText(): TimedSubtitleText? {
        val text = cues.mapNotNull { cue -> cue.toWebVttText() }.filter { it.isNotBlank() }
        if (text.isEmpty()) return null
        return TimedSubtitleText(
            startUs = startTimeUs,
            endUs = if (durationUs == C.TIME_UNSET) null else endTimeUs,
            text = text.joinToString("\n")
        )
    }

    @OptIn(UnstableApi::class)
    private fun Cue.toWebVttText(): String? {
        val source = text ?: return null
        return if (source is Spanned) spannedToWebVtt(source) else escapeWebVtt(source.toString())
    }

    private fun spannedToWebVtt(text: Spanned): String {
        val opens = HashMap<Int, MutableList<String>>()
        val closes = HashMap<Int, MutableList<String>>()
        for (span in text.getSpans(0, text.length, Any::class.java)) {
            val tags = when (span) {
                is StyleSpan -> when (span.style) {
                    Typeface.BOLD -> listOf("b")
                    Typeface.ITALIC -> listOf("i")
                    Typeface.BOLD_ITALIC -> listOf("b", "i")
                    else -> emptyList()
                }
                is UnderlineSpan -> listOf("u")
                else -> emptyList()
            }
            if (tags.isEmpty()) continue
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            if (start < 0 || end <= start) continue
            opens.getOrPut(start) { mutableListOf() } += tags
            closes.getOrPut(end) { mutableListOf() }.addAll(0, tags.reversed())
        }
        return buildString {
            for (index in 0..text.length) {
                closes[index]?.forEach { append("</").append(it).append('>') }
                opens[index]?.forEach { append('<').append(it).append('>') }
                if (index < text.length) append(escapeWebVtt(text[index].toString()))
            }
        }
    }
}

internal data class TimedSubtitleText(val startUs: Long, val endUs: Long?, val text: String)

/** A cue with no end lasts until the next one starts, or [LAST_CUE_DURATION_US] at the end. */
internal fun writeWebVtt(cues: List<TimedSubtitleText>): String? {
    val sorted = cues.filter { it.startUs >= 0 && it.text.isNotBlank() }.sortedBy { it.startUs }
    if (sorted.isEmpty()) return null
    return buildString {
        append("WEBVTT\n\n")
        sorted.forEachIndexed { index, cue ->
            val end = cue.endUs
                ?: sorted.getOrNull(index + 1)?.startUs?.takeIf { it > cue.startUs }
                ?: (cue.startUs + LAST_CUE_DURATION_US)
            if (end <= cue.startUs) return@forEachIndexed
            append(formatWebVttTime(cue.startUs)).append(" --> ").append(formatWebVttTime(end)).append('\n')
            // A blank line ends a cue in WebVTT, so blank lines inside the text are dropped.
            append(cue.text.lines().filter { it.isNotBlank() }.joinToString("\n")).append("\n\n")
        }
    }
}

internal fun formatWebVttTime(timeUs: Long): String {
    val totalMs = timeUs / 1_000
    val hours = totalMs / 3_600_000
    val minutes = (totalMs / 60_000) % 60
    val seconds = (totalMs / 1_000) % 60
    val millis = totalMs % 1_000
    return "%02d:%02d:%02d.%03d".format(java.util.Locale.ROOT, hours, minutes, seconds, millis)
}

internal fun escapeWebVtt(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/** Media3 sample MIME type for a subtitle file, from its declared type or else its file name. */
internal fun subtitleSampleMimeType(mimeType: String?, fileName: String?): String? {
    when (mimeType?.trim()?.lowercase()?.substringBefore(';')) {
        MimeTypes.APPLICATION_SUBRIP, "text/srt", "application/srt" -> return MimeTypes.APPLICATION_SUBRIP
        MimeTypes.TEXT_SSA, "text/x-ass", "text/ass", "text/ssa" -> return MimeTypes.TEXT_SSA
        MimeTypes.TEXT_VTT, "text/webvtt" -> return MimeTypes.TEXT_VTT
        MimeTypes.APPLICATION_TTML, "application/ttml", "application/dfxp+xml" -> return MimeTypes.APPLICATION_TTML
    }
    val extension = fileName.orEmpty().substringBefore('?').substringBefore('#')
        .substringAfterLast('/')
        .substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
    return when (extension) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "vtt", "webvtt" -> MimeTypes.TEXT_VTT
        "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
        // Subtitle add-ons often serve SRT from extension-less URLs.
        else -> if (mimeType.isNullOrBlank() || mimeType.startsWith("text/plain")) MimeTypes.APPLICATION_SUBRIP else null
    }
}

private const val LAST_CUE_DURATION_US = 5_000_000L
