package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeExplicitTitleTest {
    @Test
    fun `innocent titles are not hidden from Home by their title`() {
        listOf("Sex Education", "Young Adult", "Adult Swim", "Sussex Days", "Neurotic").forEach {
            assertThat(titleLooksExplicit(it)).isFalse()
        }
    }

    @Test
    fun `explicit titles stay hidden`() {
        listOf("Porno Nights", "XXX Vol 2", "Erotica", "Hentai Club", "Adults Only", "Late Show 18+").forEach {
            assertThat(titleLooksExplicit(it)).isTrue()
        }
    }
}
