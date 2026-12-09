package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class DashboardFavoriteChannelsFilterTest {
    private val plain = Channel(id = 1L, name = "News")
    private val adult = Channel(id = 2L, name = "After Dark", isAdult = true)
    private val protectedChannel = Channel(id = 3L, name = "Locked", isUserProtected = true)
    private val all = listOf(plain, adult, protectedChannel)

    @Test
    fun `levels off and locked keep every favourite`() {
        assertThat(filterFavoriteChannelsForHome(all, 0)).containsExactlyElementsIn(all).inOrder()
        assertThat(filterFavoriteChannelsForHome(all, 1)).containsExactlyElementsIn(all).inOrder()
    }

    @Test
    fun `private and hidden levels drop adult and protected favourites`() {
        assertThat(filterFavoriteChannelsForHome(all, 2)).containsExactly(plain)
        assertThat(filterFavoriteChannelsForHome(all, 3)).containsExactly(plain)
    }

    @Test
    fun `limit applies after the filter so leading protected favourites do not empty the shelf`() {
        val locked = (100L..111L).map { Channel(id = it, name = "Locked $it", isUserProtected = true) }
        val visible = (200L..219L).map { Channel(id = it, name = "Open $it") }

        val result = filterFavoriteChannelsForHome(locked + visible, 2)

        assertThat(result).hasSize(12)
        assertThat(result.map { it.id }).containsExactlyElementsIn((200L..211L).toList()).inOrder()
    }
}
