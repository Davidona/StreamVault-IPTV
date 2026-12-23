package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.FavoriteRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class VodReorderHelpersTest {

    private val favorites = Category(
        id = VodBrowseDefaults.FAVORITES_SENTINEL_ID, name = "Favorites", type = ContentType.MOVIE, isVirtual = true
    )

    private fun favorite(id: Long, provider: Long, position: Int) =
        Favorite(id = id, providerId = provider, contentId = id, contentType = ContentType.MOVIE, position = position)

    @Test
    fun `favorites of a combined source are loaded and saved for all members`() = runTest {
        val first = favorite(1L, provider = 1L, position = 0)
        val second = favorite(2L, provider = 2L, position = 512)
        val repository: FavoriteRepository = mock()
        whenever(repository.getFavorites(listOf(1L, 2L), ContentType.MOVIE)).thenReturn(flowOf(listOf(second, first)))
        whenever(repository.reorderFavoritesAcrossProviders(listOf(second, first))).thenReturn(Result.success(Unit))

        val items = loadVodReorderItems(
            providerIds = listOf(1L, 2L),
            category = favorites,
            contentType = ContentType.MOVIE,
            favoriteRepository = repository,
            loadByIds = { ids -> ids.map { Movie(id = it, name = "M$it") } },
            itemId = Movie::id
        )
        assertThat(items.map { it.id }).containsExactly(1L, 2L).inOrder()

        saveVodReorder(
            providerIds = listOf(1L, 2L),
            category = favorites,
            currentItems = moveVodItemUp(items, items[1]),
            contentType = ContentType.MOVIE,
            favoriteRepository = repository,
            itemId = Movie::id
        )
        verify(repository).reorderFavoritesAcrossProviders(listOf(second, first))
    }
}
