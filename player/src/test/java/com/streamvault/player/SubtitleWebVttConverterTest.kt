package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubtitleWebVttConverterTest {

    @Test
    fun `SRT converts to WebVTT with styling and escaping`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:02,500
            Hello <i>there</i>

            2
            00:01:02,000 --> 00:01:04,000
            Fish & chips
            second line
        """.trimIndent()

        val vtt = SubtitleWebVttConverter.toWebVtt(srt.toByteArray(), null, "file:///cache/movie.en.srt")

        assertThat(vtt).startsWith("WEBVTT\n\n")
        assertThat(vtt).contains("00:00:01.000 --> 00:00:02.500\nHello <i>there</i>\n")
        assertThat(vtt).contains("00:01:02.000 --> 00:01:04.000\nFish &amp; chips\nsecond line\n")
    }

    @Test
    fun `ASS converts to WebVTT without its override tags`() {
        val ass = """
            [Script Info]
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, Alignment
            Style: Default,Arial,20,&H00FFFFFF,2

            [Events]
            Format: Layer, Start, End, Style, Text
            Dialogue: 0,0:00:03.00,0:00:05.00,Default,{\an8}Top line
        """.trimIndent()

        val vtt = SubtitleWebVttConverter.toWebVtt(ass.toByteArray(), "text/x-ssa", null)

        assertThat(vtt).contains("00:00:03.000 --> 00:00:05.000\nTop line\n")
    }

    @Test
    fun `extension-less add-on links are read as SRT and unknown types are refused`() {
        assertThat(subtitleSampleMimeType(null, "https://subs.test/download/123")).isEqualTo("application/x-subrip")
        assertThat(subtitleSampleMimeType("text/vtt", "https://subs.test/a")).isEqualTo("text/vtt")
        assertThat(subtitleSampleMimeType("application/pdf", "https://subs.test/a.pdf")).isNull()
        assertThat(SubtitleWebVttConverter.toWebVtt("not a subtitle".toByteArray(), null, "a.srt")).isNull()
    }

    @Test
    fun `cues without an end run until the next cue`() {
        val vtt = writeWebVtt(
            listOf(
                TimedSubtitleText(startUs = 2_000_000, endUs = null, text = "b"),
                TimedSubtitleText(startUs = 1_000_000, endUs = null, text = "a")
            )
        )
        assertThat(vtt).isEqualTo(
            "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\na\n\n00:00:02.000 --> 00:00:07.000\nb\n\n"
        )
        assertThat(formatWebVttTime(3_723_456_000)).isEqualTo("01:02:03.456")
    }

    @Test
    fun `the content decides the format when the address has no file ending`() {
        val webVtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n"

        val vtt = SubtitleWebVttConverter.toWebVtt(webVtt.toByteArray(), "", "https://addon.example/subtitle/42")

        assertThat(vtt).contains("Hello")
    }
}
