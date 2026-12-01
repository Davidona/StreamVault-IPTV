package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.text.Normalizer
import java.util.Locale

class EpgNameNormalizerEdgeCasesTest {

    @Test
    fun `turkish dotted capital i is folded independently of the device locale`() {
        val original = Locale.getDefault()
        try {
            listOf(Locale.ROOT, Locale("tr", "TR"), Locale.US).forEach { locale ->
                Locale.setDefault(locale)
                assertThat(EpgNameNormalizer.normalize("İSTANBUL TV")).isEqualTo("istanbultv")
                assertThat(EpgNameNormalizer.normalize("TITLE")).isEqualTo("title")
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `decomposed and precomposed accents give the same key`() {
        assertThat(EpgNameNormalizer.normalize("Café TV")).isEqualTo(EpgNameNormalizer.normalize("Café TV"))
        assertThat(EpgNameNormalizer.normalize("Café TV")).isEqualTo("cafetv")
    }

    @Test
    fun `leading combining mark is dropped`() {
        assertThat(EpgNameNormalizer.normalize("́abc")).isEqualTo("abc")
    }

    @Test
    fun `devanagari vowel signs and virama stay in the key`() {
        val short = "कि"
        val long = "की"
        assertThat(EpgNameNormalizer.normalize(short)).isEqualTo(short)
        assertThat(EpgNameNormalizer.normalize(long)).isEqualTo(long)
        assertThat(EpgNameNormalizer.normalize(short)).isNotEqualTo(EpgNameNormalizer.normalize(long))
    }

    @Test
    fun `hangul syllables are recomposed after decomposition`() {
        val key = EpgNameNormalizer.normalize("KBS 한국")
        assertThat(key).isEqualTo("kbs한국")
        assertThat(Normalizer.isNormalized(key, Normalizer.Form.NFC)).isTrue()
    }

    @Test
    fun `emoji punctuation and whitespace are dropped`() {
        assertThat(EpgNameNormalizer.normalize("BBC 📺  News!!!")).isEqualTo("bbcnews")
        assertThat(EpgNameNormalizer.normalize("📺 📺")).isEmpty()
        assertThat(EpgNameNormalizer.normalize("\t\n ")).isEmpty()
    }

    @Test
    fun `digits of every script are kept as digits`() {
        assertThat(EpgNameNormalizer.normalize("Channel ٣")).isEqualTo("channel٣")
    }

    @Test
    fun `output is always nfc and idempotent`() {
        listOf("Café Été", "Россия 1", "कि", "KBS 한국")
            .forEach { name ->
                val key = EpgNameNormalizer.normalize(name)
                assertThat(Normalizer.isNormalized(key, Normalizer.Form.NFC)).isTrue()
                assertThat(EpgNameNormalizer.normalize(key)).isEqualTo(key)
            }
    }

    @Test
    fun `matchable key needs a letter outside the quality tags`() {
        listOf("hd4k", "sd", "hevc", "hdhd", "1080", "hd1080", "uhdsd", "8k", "hq").forEach { key ->
            assertThat(EpgNameNormalizer.isMatchableKey(key)).isFalse()
        }
        listOf("tvhd", "hdx", "m6", "w9", "a1", "я").forEach { key ->
            assertThat(EpgNameNormalizer.isMatchableKey(key)).isTrue()
        }
    }

    @Test
    fun `digits of other scripts alone are not matchable`() {
        assertThat(EpgNameNormalizer.isMatchableKey("٣")).isFalse()
        assertThat(EpgNameNormalizer.isMatchableKey("٣٤")).isFalse()
    }
}
