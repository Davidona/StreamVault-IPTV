package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import java.nio.charset.Charset
import org.junit.Test

class SubtitleCharsetTest {

    private fun srt(text: String) = "1\r\n00:00:01,000 --> 00:00:02,000\r\n$text\r\n"

    private fun convert(text: String, charset: String, subtitle: String?, app: String = "en"): String =
        String(subtitleBytesAsUtf8(srt(text).toByteArray(Charset.forName(charset)), subtitle, app), Charsets.UTF_8)

    @Test
    fun `code page files are decoded by the subtitle language`() {
        assertThat(convert("مرحبا", "windows-1256", "ar")).isEqualTo(srt("مرحبا"))
        assertThat(convert("שלום", "windows-1255", "heb")).isEqualTo(srt("שלום"))
        assertThat(convert("Привет", "windows-1251", "ru")).isEqualTo(srt("Привет"))
        assertThat(convert("Привет друже", "windows-1251", "sr")).isEqualTo(srt("Привет друже"))
        assertThat(convert("Žuto voće", "windows-1250", "sr")).isEqualTo(srt("Žuto voće"))
        assertThat(convert("déjà vu", "windows-1252", "fr", app = "ru")).isEqualTo(srt("déjà vu"))
    }

    @Test
    fun `an unknown subtitle language falls back to the app language`() {
        assertThat(convert("Привет", "windows-1251", "und", app = "ru-RU")).isEqualTo(srt("Привет"))
        assertThat(convert("déjà vu", "windows-1252", null, app = "xx")).isEqualTo(srt("déjà vu"))
    }

    @Test
    fun `UTF-8, BOM and XML files are passed through untouched`() {
        val untouched = listOf(
            srt("déjà Привет").toByteArray(Charsets.UTF_8),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + srt("é").toByteArray(Charsets.UTF_8),
            srt("é").toByteArray(Charsets.UTF_16),
            """<?xml version="1.0" encoding="windows-1251"?><tt>Привет</tt>""".toByteArray(Charset.forName("windows-1251")),
            // One damaged byte in otherwise valid UTF-8.
            srt("àéèùâêîôûç").toByteArray(Charsets.UTF_8) + 0xE9.toByte()
        )

        untouched.forEach { data -> assertThat(subtitleBytesAsUtf8(data, "ru", "ru")).isSameInstanceAs(data) }
    }
}
