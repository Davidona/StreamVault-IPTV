package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchTextNormalizerTest {
    @Test
    fun arabicHamzaAndAlefVariantsFold() {
        assertThat(SearchTextNormalizer.normalize("أحمد")).isEqualTo(SearchTextNormalizer.normalize("احمد"))
        assertThat(SearchTextNormalizer.normalize("إسلام")).isEqualTo(SearchTextNormalizer.normalize("اسلام"))
        assertThat(SearchTextNormalizer.normalize("آمال")).isEqualTo(SearchTextNormalizer.normalize("امال"))
        assertThat(SearchTextNormalizer.normalize("ٱلله")).isEqualTo(SearchTextNormalizer.normalize("الله"))
    }

    @Test
    fun arabicTaMarbutaYaAndTashkeelFold() {
        assertThat(SearchTextNormalizer.normalize("الجزيرة")).isEqualTo(SearchTextNormalizer.normalize("الجزيره"))
        assertThat(SearchTextNormalizer.normalize("مصطفى")).isEqualTo(SearchTextNormalizer.normalize("مصطفي"))
        assertThat(SearchTextNormalizer.normalize("مُحَمَّد")).isEqualTo(SearchTextNormalizer.normalize("محمد"))
        assertThat(SearchTextNormalizer.normalize("العـــربية")).isEqualTo(SearchTextNormalizer.normalize("العربية"))
    }

    @Test
    fun cyrillicYoFoldsToYeButShortIKeepsItsLetter() {
        assertThat(SearchTextNormalizer.normalize("Ёлки")).isEqualTo(SearchTextNormalizer.normalize("елки"))
        assertThat(SearchTextNormalizer.normalize("й")).isNotEqualTo(SearchTextNormalizer.normalize("и"))
    }

    @Test
    fun greekFinalSigmaAndTonosFold() {
        assertThat(SearchTextNormalizer.normalize("οδός")).isEqualTo(SearchTextNormalizer.normalize("ΟΔΟΣ"))
        assertThat(SearchTextNormalizer.normalize("ς")).isEqualTo("σ")
    }

    @Test
    fun latinAccentsStillFoldAndCaseIsLowered() {
        assertThat(SearchTextNormalizer.normalize("Café Équipe Ñandú")).isEqualTo("cafe equipe nandu")
    }

    @Test
    fun marksMeaningfulInOtherScriptsAreKept() {
        assertThat(SearchTextNormalizer.normalize("कि")).isNotEqualTo(SearchTextNormalizer.normalize("क"))
        assertThat(SearchTextNormalizer.normalize("한국")).isEqualTo("한국")
    }
}
