package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class LiveEpgKeysEdgeCasesTest {
    @Test
    fun `no channels produce no keys`() {
        assertThat(liveEpgChannelKeys(emptyList())).isEmpty()
    }

    @Test
    fun `same channel id in two providers gets distinct keys without a suffix`() {
        val keys = liveEpgChannelKeys(
            listOf(Channel(id = 5L, name = "A", providerId = 1L), Channel(id = 5L, name = "A", providerId = 2L))
        )

        assertThat(keys).containsExactly("channel:1:5", "channel:2:5").inOrder()
    }

    @Test
    fun `keys are always unique even with interleaved duplicates`() {
        val a = Channel(id = 1L, name = "A", providerId = 1L)
        val b = Channel(id = 2L, name = "B", providerId = 1L)

        val keys = liveEpgChannelKeys(listOf(a, b, a, b, a))

        assertThat(keys.toSet()).hasSize(5)
        assertThat(keys).containsExactly(
            "channel:1:1", "channel:1:2", "channel:1:1:dup1", "channel:1:2:dup1", "channel:1:1:dup2"
        ).inOrder()
    }

    @Test
    fun `first occurrence keeps the plain key when rows are inserted after it`() {
        val a = Channel(id = 1L, name = "A", providerId = 1L)
        val before = liveEpgChannelKeys(listOf(a))
        val after = liveEpgChannelKeys(listOf(a, Channel(id = 2L, name = "B", providerId = 1L)))

        assertThat(after.first()).isEqualTo(before.first())
    }

    @Test
    fun `renaming or changing the epg id does not change the key`() {
        val original = Channel(id = 3L, name = "News", providerId = 1L, epgChannelId = "a", streamId = 1L)
        val changed = original.copy(name = "News HD", epgChannelId = "b", streamId = 99L)

        assertThat(liveEpgChannelKeys(listOf(changed))).isEqualTo(liveEpgChannelKeys(listOf(original)))
    }

    @Test
    fun `the number of keys always matches the number of rows`() {
        val channels = (1..50).map { Channel(id = (it % 7).toLong(), name = "C$it", providerId = 1L) }

        assertThat(liveEpgChannelKeys(channels)).hasSize(50)
        assertThat(liveEpgChannelKeys(channels).toSet()).hasSize(50)
    }
}
