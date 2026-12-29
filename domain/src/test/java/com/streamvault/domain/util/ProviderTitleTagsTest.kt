package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.trakt.TraktShowSearchTerm
import com.streamvault.domain.trakt.traktShowSearchTerm
import org.junit.Test

class ProviderTitleTagsTest {
    @Test
    fun `language and quality tags are taken off both ends`() {
        listOf(
            "EN - Breaking Bad", "EN: Breaking Bad", "EN| Breaking Bad", "|EN| Breaking Bad", "[EN] Breaking Bad",
            "4K-EN - Breaking Bad", "US | Breaking Bad", "Breaking Bad 4K", "Breaking Bad - 1080p",
            "Breaking Bad [FHD]", "Breaking Bad (4K HDR)", "Breaking Bad [HEVC / x265]", "Breaking Bad [EN]",
            "Breaking Bad [Multi-Sub]", "Breaking Bad (Dual Audio) UHD", "|FR| Breaking Bad (VOSTFR) [HD]",
        ).forEach { assertThat(withoutProviderTags(it, dropCountry = false)).isEqualTo("Breaking Bad") }
    }

    @Test
    fun `ordinary titles stay as they are`() {
        listOf(
            "Dark", "24", "NCIS: Los Angeles", "S.W.A.T.", "Mr. Robot", "The 4400", "Law & Order: UK", "4K",
            "Dub", "Marvel's Agents of S.H.I.E.L.D.", "Love, Death & Robots", "Dark (2017)",
        ).forEach { assertThat(withoutProviderTags(it, dropCountry = true)).isEqualTo(it) }
    }

    @Test
    fun `a country goes only when something else tells the shows apart`() {
        assertThat(withoutProviderTags("The Office (US)", dropCountry = false)).isEqualTo("The Office (US)")
        assertThat(withoutProviderTags("The Office (US)", dropCountry = true)).isEqualTo("The Office")
        assertThat(withoutProviderTags("The Office (ABC)", dropCountry = true)).isEqualTo("The Office (ABC)")
    }

    @Test
    fun `the year is read in front of tags too`() {
        assertThat(traktShowSearchTerm("Dark (2017) [4K]", null)).isEqualTo(TraktShowSearchTerm("Dark", 2017))
        assertThat(traktShowSearchTerm("EN - Dark (2017)", null)).isEqualTo(TraktShowSearchTerm("EN - Dark", 2017))
        assertThat(traktShowSearchTerm("IT: Welcome to Derry (2025) 4K", null))
            .isEqualTo(TraktShowSearchTerm("IT: Welcome to Derry", 2025))
        assertThat(traktShowSearchTerm("Dark 4K", 2017)).isEqualTo(TraktShowSearchTerm("Dark 4K", 2017))
    }
}
