package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveChannelVariant
import kotlinx.coroutines.test.runTest
import org.junit.Test

class LiveGuideSearchPolicyTest {
    @Test
    fun `guide metadata search matches channel name or category case insensitively`() = runTest {
        val channel = Channel(
            id = 9L, name = "News One", categoryName = "World",
            variants = listOf(
                LiveChannelVariant(
                    rawChannelId = 9L, logicalGroupId = "news", providerId = 1L,
                    originalName = "News+ One", canonicalName = "News One", streamUrl = ""
                )
            )
        )
        val search = liveGuideMetadataSearch(listOf(channel))

        assertThat(search.filter("news")).containsExactly(channel)
        assertThat(search.filter("news+")).containsExactly(channel)
        assertThat(search.filter("WORLD")).containsExactly(channel)
        assertThat(search.filter("sports")).isEmpty()
    }

    @Test
    fun `blank guide metadata search matches every channel`() = runTest {
        val channel = Channel(id = 9L, name = "News One")

        assertThat(liveGuideMetadataSearch(listOf(channel)).filter("")).containsExactly(channel)
    }

    @Test
    fun `guide metadata search finds spelling variants of a channel or category`() = runTest {
        val byName = Channel(id = 1L, name = "الأهلي TV", categoryName = "Sports")
        val byCategory = Channel(id = 2L, name = "MBC", categoryName = "قنوات أهلي")
        val other = Channel(id = 3L, name = "الزمالك", categoryName = "رياضة")

        assertThat(liveGuideMetadataSearch(listOf(byName, byCategory, other)).filter("الاهلي"))
            .containsExactly(byName, byCategory).inOrder()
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
