package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class LiveGuideSearchPolicyTest {
    @Test
    fun `guide metadata search matches channel name or category case insensitively`() {
        val channel = Channel(id = 9L, name = "News One", categoryName = "World")

        assertThat(matchesLiveGuideMetadataSearch(channel, "news")).isTrue()
        assertThat(matchesLiveGuideMetadataSearch(channel, "WORLD")).isTrue()
        assertThat(matchesLiveGuideMetadataSearch(channel, "sports")).isFalse()
    }

    @Test
    fun `blank guide metadata search matches every channel`() {
        val channel = Channel(id = 9L, name = "News One")

        assertThat(matchesLiveGuideMetadataSearch(channel, "")).isTrue()
    }

    @Test
    fun `stale echo of an earlier query does not overwrite newer typing`() {
        // Typed "Sk", it was sent, then "y" was typed locally; the VM echoes the trimmed "Sk".
        assertThat(shouldAdoptExternalGuideSearchQuery("Sk", "Sky", listOf("Sk"))).isFalse()
        assertThat(shouldAdoptExternalGuideSearchQuery("Sk", "Sky", listOf("Sk", "Sky"))).isFalse()
    }

    @Test
    fun `trimmed echo of a sent query with trailing space is ignored`() {
        assertThat(shouldAdoptExternalGuideSearchQuery("Sky", "Sky ", listOf("Sky"))).isFalse()
    }

    @Test
    fun `external clear or reset is adopted`() {
        assertThat(shouldAdoptExternalGuideSearchQuery("", "Sky", listOf("Sk", "Sky"))).isTrue()
        assertThat(shouldAdoptExternalGuideSearchQuery("News", "Sky", listOf("Sky"))).isTrue()
    }

    @Test
    fun `incoming equal to local text needs no sync`() {
        assertThat(shouldAdoptExternalGuideSearchQuery("Sky", "Sky", emptyList())).isFalse()
    }
}
