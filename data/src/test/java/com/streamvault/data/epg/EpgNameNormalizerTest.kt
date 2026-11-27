package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EpgNameNormalizerTest {

    @Test
    fun `normalize_basicName_lowercaseAndStripped`() {
        assertThat(EpgNameNormalizer.normalize("BBC One HD")).isEqualTo("bbconehd")
    }

    @Test
    fun `normalize_accents_removed`() {
        assertThat(EpgNameNormalizer.normalize("Télé Loisirs")).isEqualTo("teleloisirs")
    }

    @Test
    fun `normalize_specialChars_removed`() {
        assertThat(EpgNameNormalizer.normalize("CNN - US (Int'l)")).isEqualTo("cnnusintl")
    }

    @Test
    fun `normalize_empty_returnsEmpty`() {
        assertThat(EpgNameNormalizer.normalize("")).isEmpty()
        assertThat(EpgNameNormalizer.normalize("   ")).isEmpty()
    }

    @Test
    fun `normalize_numbersPreserved`() {
        assertThat(EpgNameNormalizer.normalize("Sport 1")).isEqualTo("sport1")
    }

    @Test
    fun `normalize_mixedCase_lowered`() {
        assertThat(EpgNameNormalizer.normalize("DiScOvErY")).isEqualTo("discovery")
    }

    @Test
    fun `normalize_allSpecialChars_returnsEmpty`() {
        assertThat(EpgNameNormalizer.normalize("---")).isEmpty()
    }

    @Test
    fun `normalize_germanUmlauts_stripped`() {
        assertThat(EpgNameNormalizer.normalize("ZDF Küche")).isEqualTo("zdfkuche")
    }

    @Test
    fun `normalize_frenchCedilla_stripped`() {
        assertThat(EpgNameNormalizer.normalize("Garçon")).isEqualTo("garcon")
    }

    @Test
    fun `normalize_cyrillicNames_keepLettersAndStayDistinct`() {
        assertThat(EpgNameNormalizer.normalize("НТВ HD")).isEqualTo("нтвhd")
        assertThat(EpgNameNormalizer.normalize("ТНТ HD")).isEqualTo("тнтhd")
        assertThat(EpgNameNormalizer.normalize("Россия 1")).isEqualTo("россия1")
        assertThat(EpgNameNormalizer.normalize("Матч ТВ")).isEqualTo("матчтв")
        assertThat(EpgNameNormalizer.normalize("НТВ HD")).isNotEqualTo(EpgNameNormalizer.normalize("СТС HD"))
    }

    @Test
    fun `normalize_cyrillicShortI_isNotFoldedIntoI`() {
        assertThat(EpgNameNormalizer.normalize("Мой")).isEqualTo("мой")
    }

    @Test
    fun `normalize_arabicGreekAndCjk_keepLetters`() {
        assertThat(EpgNameNormalizer.normalize("قناة 1")).isEqualTo("قناة1")
        assertThat(EpgNameNormalizer.normalize("قناة 1")).isNotEqualTo(EpgNameNormalizer.normalize("Россия 1"))
        assertThat(EpgNameNormalizer.normalize("ΕΡΤ 1")).isEqualTo("ερτ1")
        assertThat(EpgNameNormalizer.normalize("凤凰卫视")).isEqualTo("凤凰卫视")
        assertThat(EpgNameNormalizer.normalize("ガキの使い")).isEqualTo("ガキの使い")
    }

    @Test
    fun `isMatchableKey_rejectsEmptyAndGenericOnlyKeys`() {
        listOf("", "hd", "fhd", "uhd", "4k", "1", "123", "hd1", "4khd").forEach { key ->
            assertThat(EpgNameNormalizer.isMatchableKey(key)).isFalse()
        }
    }

    @Test
    fun `isMatchableKey_acceptsDistinctiveKeys`() {
        listOf("bbcone", "m6", "нтвhd", "россия1", "凤凰卫视", "قناة1").forEach { key ->
            assertThat(EpgNameNormalizer.isMatchableKey(key)).isTrue()
        }
    }
}
