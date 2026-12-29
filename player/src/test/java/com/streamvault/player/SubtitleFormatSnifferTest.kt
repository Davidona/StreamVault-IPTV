package com.streamvault.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubtitleFormatSnifferTest {
    private val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n"
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"

    @Test
    fun `the content decides the format`() {
        assertThat(sniffSubtitleMimeType(vtt.toByteArray())).isEqualTo(MimeTypes.TEXT_VTT)
        assertThat(sniffSubtitleMimeType(srt.toByteArray())).isEqualTo(MimeTypes.APPLICATION_SUBRIP)
        assertThat(sniffSubtitleMimeType("\uFEFF[Script Info]\n".toByteArray())).isEqualTo(MimeTypes.TEXT_SSA)
        assertThat(sniffSubtitleMimeType("<?xml version=\"1.0\"?><tt></tt>".toByteArray()))
            .isEqualTo(MimeTypes.APPLICATION_TTML)
        assertThat(sniffSubtitleMimeType("<html></html>".toByteArray())).isNull()
    }

    @Test
    fun `a WebVTT file from an address without extension is read`() {
        var failures = 0

        val cues = parse(vtt, hint = MimeTypes.APPLICATION_SUBRIP) { failures++ }

        assertThat(cues).isNotEmpty()
        assertThat(failures).isEqualTo(0)
    }

    @Test
    fun `a file without cues is reported`() {
        var failures = 0

        assertThat(parse("", hint = MimeTypes.APPLICATION_SUBRIP) { failures++ }).isEmpty()
        assertThat(failures).isEqualTo(1)
    }

    private fun parse(text: String, hint: String, onUnusable: () -> Unit): List<CuesWithTiming> {
        val cues = mutableListOf<CuesWithTiming>()
        val data = text.toByteArray()
        SniffingSubtitleParser(Format.Builder().setSampleMimeType(hint).build(), onUnusable)
            .parse(data, 0, data.size, SubtitleParser.OutputOptions.allCues()) { cues += it }
        return cues
    }
}
