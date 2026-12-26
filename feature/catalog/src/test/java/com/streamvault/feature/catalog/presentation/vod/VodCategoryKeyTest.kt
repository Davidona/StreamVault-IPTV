package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.Movie
import kotlinx.coroutines.runBlocking
import org.junit.Test

class VodCategoryKeyTest {
    private val englishAction = Category(id = 12L, name = "Action", type = ContentType.MOVIE)
    private val frenchAction = Category(id = 87L, name = "Action", type = ContentType.MOVIE)
    private val drama = Category(id = 40L, name = "Drama", type = ContentType.MOVIE)

    private val englishMovie = Movie(id = 1L, name = "Heat", categoryId = 12L, categoryName = "Action")
    private val frenchMovieOne = Movie(id = 2L, name = "Ronin", categoryId = 87L, categoryName = "Action")
    private val frenchMovieTwo = Movie(id = 3L, name = "Taxi", categoryId = 87L, categoryName = "Action")
    private val dramaMovie = Movie(id = 4L, name = "Amour", categoryId = 40L, categoryName = "Drama")

    @Test
    fun keys_roundTripIdsAndKeepReservedEntriesSeparate() {
        assertThat(VodCategoryKey.provider(87L).providerCategoryId).isEqualTo(87L)
        assertThat(VodCategoryKey.provider(87L).customGroupCategoryId).isNull()

        val group = Category(id = -5L, name = "Weekend", type = ContentType.MOVIE, isVirtual = true)
        assertThat(VodCategoryKey.custom(group).customGroupCategoryId).isEqualTo(-5L)
        assertThat(VodCategoryKey.of(group)).isEqualTo(VodCategoryKey.custom(group))
        assertThat(VodCategoryKey.of(frenchAction)).isEqualTo(VodCategoryKey.provider(87L))

        val favoritesEntry = Category(
            id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
            name = "Favorites",
            type = ContentType.MOVIE,
            isVirtual = true
        )
        assertThat(VodCategoryKey.custom(favoritesEntry)).isEqualTo(VodBrowseDefaults.FAVORITES_CATEGORY)

        listOf(
            VodBrowseDefaults.FAVORITES_CATEGORY,
            VodBrowseDefaults.FULL_LIBRARY_CATEGORY,
            VodBrowseDefaults.UNCATEGORIZED_CATEGORY,
            VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY,
            VodCategoryKey.unresolvedName("Action")
        ).forEach { key ->
            assertThat(key.providerCategoryId).isNull()
            assertThat(key.customGroupCategoryId).isNull()
        }
        // A provider category literally named like a reserved entry never collides with it.
        assertThat(VodCategoryKey.provider(1L)).isNotEqualTo(VodBrowseDefaults.FAVORITES_CATEGORY)
    }

    @Test
    fun previewCatalog_duplicateNamesProduceTwoShelvesWithTheirOwnItemsAndCounts() = runBlocking {
        val snapshot = buildPreview(
            providerCategories = listOf(englishAction, frenchAction, drama),
            previews = mapOf(
                12L to listOf(englishMovie),
                87L to listOf(frenchMovieOne, frenchMovieTwo),
                40L to listOf(dramaMovie)
            ),
            counts = mapOf(12L to 1, 87L to 25, 40L to 1)
        )
        val english = VodCategoryKey.provider(12L)
        val french = VodCategoryKey.provider(87L)

        assertThat(snapshot.categoryKeys)
            .containsExactly(english, french, VodCategoryKey.provider(40L))
            .inOrder()
        assertThat(snapshot.grouped.getValue(english).map(Movie::id)).containsExactly(1L)
        assertThat(snapshot.grouped.getValue(french).map(Movie::id)).containsExactly(2L, 3L).inOrder()
        assertThat(snapshot.categoryCounts[english]).isEqualTo(1)
        assertThat(snapshot.categoryCounts[french]).isEqualTo(25)
        assertThat(snapshot.categoryLabels[english]).isEqualTo("Action")
        assertThat(snapshot.categoryLabels[french]).isEqualTo("Action")
    }

    @Test
    fun previewCatalog_uniqueNamesKeepTheirPreviousOrderItemsAndCounts() = runBlocking {
        val snapshot = buildPreview(
            providerCategories = listOf(drama, englishAction),
            previews = mapOf(40L to listOf(dramaMovie), 12L to listOf(englishMovie)),
            counts = mapOf(40L to 3, 12L to 1)
        )

        assertThat(snapshot.categoryKeys.map { snapshot.categoryLabels[it] })
            .containsExactly("Drama", "Action")
            .inOrder()
        assertThat(snapshot.categoryKeys.map { snapshot.categoryCounts[it] }).containsExactly(3, 1).inOrder()
    }

    @Test
    fun searchCatalog_duplicateNamesStaySeparate() {
        val snapshot = buildVodSearchCatalog(
            items = listOf(englishMovie, frenchMovieOne, frenchMovieTwo, Movie(id = 9L, name = "Loose")),
            allFavorites = emptyList(),
            customCategories = emptyList(),
            providerCategories = listOf(englishAction, frenchAction),
            hiddenProviderCategoryIds = emptySet(),
            itemIds = { listOf(it.id) },
            itemCategoryId = Movie::categoryId,
            itemCategoryName = Movie::categoryName,
            copyWithFavorite = { movie, isFavorite -> movie.copy(isFavorite = isFavorite) }
        )

        assertThat(snapshot.categoryKeys).containsExactly(
            VodCategoryKey.provider(12L),
            VodCategoryKey.provider(87L),
            VodBrowseDefaults.UNCATEGORIZED_CATEGORY
        ).inOrder()
        assertThat(snapshot.categoryCounts[VodCategoryKey.provider(12L)]).isEqualTo(1)
        assertThat(snapshot.categoryCounts[VodCategoryKey.provider(87L)]).isEqualTo(2)
        assertThat(snapshot.grouped.getValue(VodBrowseDefaults.UNCATEGORIZED_CATEGORY).map(Movie::id))
            .containsExactly(9L)
    }

    @Test
    fun searchCatalog_combinedSourceKeepsEachProvidersCategoryWithTheSameId() {
        val first = Category(id = CombinedVodScope.categoryId(1L, 5L), name = "Action", type = ContentType.MOVIE)
        val second = Category(id = CombinedVodScope.categoryId(2L, 5L), name = "Kids", type = ContentType.MOVIE)

        val snapshot = buildVodSearchCatalog(
            items = listOf(
                Movie(id = 2L, name = "Up", providerId = 2L, categoryId = 5L),
                Movie(id = 1L, name = "Heat", providerId = 1L, categoryId = 5L)
            ),
            allFavorites = emptyList(),
            customCategories = emptyList(),
            providerCategories = listOf(first, second),
            hiddenProviderCategoryIds = emptySet(),
            itemIds = { listOf(it.id) },
            itemCategoryId = Movie::categoryId,
            itemProviderId = Movie::providerId,
            itemCategoryName = Movie::categoryName,
            copyWithFavorite = { movie, isFavorite -> movie.copy(isFavorite = isFavorite) }
        )

        assertThat(snapshot.categoryKeys)
            .containsExactly(VodCategoryKey.provider(first.id), VodCategoryKey.provider(second.id))
            .inOrder()
        assertThat(snapshot.grouped.getValue(VodCategoryKey.provider(first.id)).map(Movie::id)).containsExactly(1L)
        assertThat(snapshot.grouped.getValue(VodCategoryKey.provider(second.id)).map(Movie::id)).containsExactly(2L)
    }

    @Test
    fun seeAllOnSecondDuplicate_resolvesTheSecondCategory() {
        val providerCategories = listOf(englishAction, frenchAction)

        assertThat(vodCategoryForKey(VodCategoryKey.provider(87L), providerCategories, emptyList()))
            .isSameInstanceAs(frenchAction)
        assertThat(vodCategoryForKey(VodCategoryKey.provider(12L), providerCategories, emptyList()))
            .isSameInstanceAs(englishAction)
    }

    @Test
    fun customGroupNamedLikeProviderCategory_doesNotShadowIt() {
        val group = Category(id = -3L, name = "Action", type = ContentType.MOVIE, isVirtual = true)

        assertThat(vodCategoryForKey(VodCategoryKey.provider(12L), listOf(englishAction), listOf(group)))
            .isSameInstanceAs(englishAction)
        assertThat(vodCategoryForKey(VodCategoryKey.custom(group), listOf(englishAction), listOf(group)))
            .isSameInstanceAs(group)
    }

    @Test
    fun selectionKey_survivesRefreshAndRename() = runBlocking {
        val selected = VodCategoryKey.provider(87L)
        val renamedFrench = frenchAction.copy(name = "Action (FR)")
        val refreshed = buildPreview(
            providerCategories = listOf(englishAction, renamedFrench),
            previews = mapOf(12L to listOf(englishMovie), 87L to listOf(frenchMovieOne)),
            counts = mapOf(12L to 1, 87L to 1)
        )

        assertThat(selected in refreshed.categoryKeys).isTrue()
        assertThat(refreshed.categoryLabels[selected]).isEqualTo("Action (FR)")
        assertThat(vodCategoryLabel(selected, emptyMap(), listOf(englishAction, renamedFrench), emptyList()))
            .isEqualTo("Action (FR)")
    }

    @Test
    fun combinedSourceCategory_putsItsOwnNameBeforeTheProvider() = runBlocking<Unit> {
        // Cut at the end, "a-very-long-server.example.com › Action" would show no category at all.
        val combined = Category(
            id = 12L, name = "a-very-long-server.example.com › Action",
            displayName = "Action", providerLabel = "a-very-long-server.example.com"
        )
        val key = VodCategoryKey.provider(12L)

        assertThat(vodCategoryLabel(key, emptyMap(), listOf(combined), emptyList()))
            .isEqualTo("Action · a-very-long-server.example.com")
        assertThat(buildPreview(listOf(combined), emptyMap(), mapOf(12L to 1)).categoryLabels[key])
            .isEqualTo("Action · a-very-long-server.example.com")
        assertThat(Category(id = 1L, name = "Action", providerLabel = "A + B").oneLineLabel).isEqualTo("Action")
    }

    private suspend fun buildPreview(
        providerCategories: List<Category>,
        previews: Map<Long, List<Movie>>,
        counts: Map<Long, Int>
    ): VodCatalogSnapshot<Movie> = buildVodPreviewCatalog(
        allFavorites = emptyList<Favorite>(),
        customCategories = emptyList(),
        providerCategories = providerCategories,
        providerCategoryCounts = counts,
        libraryCount = previews.values.sumOf { it.size },
        hiddenProviderCategoryIds = emptySet(),
        loadItemsByIds = { emptyList() },
        providerPreviews = previews.mapKeys { (id, _) -> id as Long? },
        itemIds = { listOf(it.id) },
        itemCategoryId = Movie::categoryId,
        copyWithFavorite = { movie, isFavorite -> movie.copy(isFavorite = isFavorite) }
    )
}
