package com.streamvault.data.repository.combined

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.util.releaseOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CombinedVodFanOutTest {
    private val scope = CombinedVodScope.scopeId(7)
    private val providers = listOf(
        LegacyProvider(id = 1, name = "Alpha", type = ProviderType.XTREAM_CODES, serverUrl = "http://a"),
        LegacyProvider(id = 2, name = "Beta", type = ProviderType.STALKER_PORTAL, serverUrl = "http://b"),
        LegacyProvider(id = 3, name = "Off", type = ProviderType.M3U, serverUrl = "http://c"),
    )
    private val profile = CombinedM3uProfile(
        id = 7, name = "Mix", options = CombinedSourceOptions(includeMovies = true),
        members = listOf(
            CombinedM3uProfileMember(profileId = 7, providerId = 1, priority = 1),
            CombinedM3uProfileMember(profileId = 7, providerId = 2, priority = 0),
            CombinedM3uProfileMember(profileId = 7, providerId = 3, priority = 2, enabled = false),
        )
    )

    // Both members have a category 10 named "Action"; Beta also has 11 "Drama".
    private val categoriesByProvider = mapOf(
        1L to listOf(Category(id = 10, name = "Action", type = ContentType.MOVIE, count = 2)),
        2L to listOf(
            Category(id = 10, name = "Action", type = ContentType.MOVIE, count = 1),
            Category(id = 11, name = "Drama", type = ContentType.MOVIE, count = 1),
        ),
        3L to listOf(Category(id = 99, name = "Hidden member", type = ContentType.MOVIE)),
    )
    private val moviesByProvider = mapOf(
        1L to listOf(movie(101, 1, "Zebra", added = 50, category = 10), movie(102, 1, "Apple", added = 10, category = 10)),
        2L to listOf(movie(201, 2, "Mango", added = 40, category = 10), movie(202, 2, "Banana", added = 30, category = 11)),
        3L to listOf(movie(301, 3, "Never", added = 99, category = 99)),
    )

    private val fanOut = CombinedVodFanOut(
        profiles = { flowOf(listOf(profile)) },
        providers = { flowOf(providers) },
        fields = VodItemFields(
            id = Movie::id, name = Movie::name, rating = Movie::rating, freshness = Movie::addedAt,
            releaseOrder = releaseOrder(Movie::releaseDate, Movie::year, Movie::addedAt), lastWatchedAt = Movie::lastWatchedAt, categoryId = Movie::categoryId,
        ),
    )
    private val categories: (Long) -> Flow<List<Category>> = { flowOf(categoriesByProvider[it].orEmpty()) }
    private val browsed = mutableListOf<LibraryBrowseQuery>()

    /** A member browse: its movies in [LibrarySortBy] order, filtered by category, paged by offset and limit. */
    private val browse: (LibraryBrowseQuery) -> Flow<PagedResult<Movie>> = { query ->
        browsed += query
        val all = moviesByProvider[query.providerId].orEmpty()
            .filter { query.categoryId == null || it.categoryId == query.categoryId }
            .sortedWith(fanOut.comparatorFor(query.sortBy))
        flowOf(PagedResult(all.drop(query.offset).take(query.limit), all.size, query.offset, query.limit))
    }

    @Test
    fun categories_arePerEnabledMemberInPriorityOrder_withProviderUnderTheName() = runTest {
        val result = fanOut.categories(scope, categories).first()

        assertThat(result.map { it.name }).containsExactly("Beta › Action", "Beta › Drama", "Alpha › Action").inOrder()
        assertThat(result.map { it.displayName to it.providerLabel })
            .containsExactly("Action" to "Beta", "Drama" to "Beta", "Action" to "Alpha").inOrder()
        assertThat(result.map { it.id }).containsExactly(
            CombinedVodScope.categoryId(2, 10), CombinedVodScope.categoryId(2, 11), CombinedVodScope.categoryId(1, 10)
        ).inOrder()
    }

    @Test
    fun countsAndLibrarySize_areKeyedByCombinedCategoryAndSummed() = runTest {
        val counts = fanOut.categoryCounts(scope) { id -> flowOf(categoriesByProvider[id].orEmpty().associate { it.id to it.count }) }.first()
        val total = fanOut.sum(scope) { id -> flowOf(moviesByProvider[id].orEmpty().size) }.first()

        assertThat(counts).containsExactly(
            CombinedVodScope.categoryId(1, 10), 2, CombinedVodScope.categoryId(2, 10), 1, CombinedVodScope.categoryId(2, 11), 1
        )
        assertThat(total).isEqualTo(4)
    }

    @Test
    fun browsingACategory_readsOnlyThatMembersCategory() = runTest {
        val page = fanOut.browse(
            LibraryBrowseQuery(providerId = scope, categoryId = CombinedVodScope.categoryId(1, 10), sortBy = LibrarySortBy.TITLE),
            categories, browse
        )

        assertThat(page.items.map { it.id }).containsExactly(102L, 101L).inOrder()
        assertThat(browsed.single().providerId).isEqualTo(1L)
        assertThat(browsed.single().categoryId).isEqualTo(10L)
    }

    @Test
    fun browsingAll_mergesMembersInTheSortOrderAndPagesAcrossMemberBoundaries() = runTest {
        val first = fanOut.browse(LibraryBrowseQuery(providerId = scope, sortBy = LibrarySortBy.TITLE, offset = 0, limit = 2), categories, browse)
        val second = fanOut.browse(LibraryBrowseQuery(providerId = scope, sortBy = LibrarySortBy.TITLE, offset = 2, limit = 2), categories, browse)
        val fresh = fanOut.browse(LibraryBrowseQuery(providerId = scope, sortBy = LibrarySortBy.LIBRARY, limit = 4), categories, browse)

        assertThat(first.items.map { it.name }).containsExactly("Apple", "Banana").inOrder()
        assertThat(second.items.map { it.name }).containsExactly("Mango", "Zebra").inOrder()
        assertThat(first.totalCount).isEqualTo(4)
        assertThat(second.hasNextPage).isFalse()
        assertThat(fresh.items.map { it.addedAt }).containsExactly(50L, 40L, 30L, 10L).inOrder()
        // The disabled member is never read.
        assertThat(browsed.map { it.providerId }.toSet()).containsExactly(1L, 2L)
    }

    @Test
    fun browsingAllByRecentActivity_usesTheSuppliedWatchTimes() = runTest {
        val watched = mapOf(101L to 20L, 202L to 10L)
        val page = fanOut.browse(
            LibraryBrowseQuery(providerId = scope, sortBy = LibrarySortBy.WATCH_COUNT, limit = 3),
            categories, browse, lastWatchedAt = { watched[it.id] ?: 0L }
        )

        assertThat(page.items.map { it.name }).containsExactly("Zebra", "Banana", "Apple").inOrder()
    }

    @Test
    fun browsingAll_tellsEachMemberWhichOfItsCategoriesAreHiddenInTheSource() = runTest {
        fanOut.browse(
            LibraryBrowseQuery(providerId = scope, sortBy = LibrarySortBy.TITLE),
            categories, browse, hiddenCombinedIds = setOf(CombinedVodScope.categoryId(2, 11))
        )

        assertThat(browsed.associate { it.providerId to it.excludedCategoryIds })
            .containsExactly(1L, emptySet<Long>(), 2L, setOf(11L))
    }

    @Test
    fun previewRows_comeBackUnderCombinedCategoryIds() = runTest {
        val alphaAction = CombinedVodScope.categoryId(1, 10)
        val betaDrama = CombinedVodScope.categoryId(2, 11)
        val rows = fanOut.previewRows(scope, listOf(alphaAction, betaDrama), categories) { providerId, ids ->
            flowOf(ids.associate<Long, Long?, List<Movie>> { id -> id to moviesByProvider[providerId].orEmpty().filter { it.categoryId == id } })
        }.first()

        assertThat(rows.keys).containsExactly(alphaAction, betaDrama)
        assertThat(rows[alphaAction]!!.map { it.id }).containsExactly(101L, 102L)
        assertThat(rows[betaDrama]!!.map { it.id }).containsExactly(202L)
    }

    @Test
    fun aCategoryOfAnotherScopeOrADisabledMember_isNotResolved() = runTest {
        fanOut.categories(scope, categories).first()
        assertThat(fanOut.resolveCategory(scope, CombinedVodScope.categoryId(3, 99), categories)).isNull()
        assertThat(fanOut.resolveCategory(scope, 10L, categories)).isNull()
    }

    @Test
    fun roundRobin_takesOneFromEachMemberInTurn() = runTest {
        val picks = fanOut.roundRobin(scope, 3) { id -> flowOf(moviesByProvider[id].orEmpty()) }.first()
        assertThat(picks.map { it.id }).containsExactly(201L, 101L, 202L).inOrder()
    }

    private fun movie(id: Long, providerId: Long, name: String, added: Long, category: Long) =
        Movie(id = id, name = name, providerId = providerId, addedAt = added, categoryId = category)
}
