package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedCategoryIdentity
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.policy.combinedLiveChannelOrderScope
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Combined Live categories are merged by name or listed per provider, depending on the profile option. */
class CombinedCategoryModesTest {
    private val profileDao: CombinedM3uProfileDao = mock()
    private val memberDao: CombinedM3uProfileMemberDao = mock()
    private val channelRepository: ChannelRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val categoryDao: CategoryDao = mock()
    private val providerRepository: ProviderRepository = mock()

    private val repository = CombinedM3uRepositoryImpl(
        profileDao = profileDao,
        memberDao = memberDao,
        channelRepository = channelRepository,
        preferencesRepository = preferencesRepository,
        providerRepository = providerRepository,
        liveChannelOrders = mock(),
        settings = mock(),
        liveUsage = mock(),
        transactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        },
        categoryDao = categoryDao
    )

    private fun arrange(mergeLiveCategories: Boolean) {
        runBlocking { whenever(categoryDao.getByProviderAndTypeSync(any(), any())).thenReturn(emptyList()) }
        whenever(profileDao.getAll()).thenReturn(
            flowOf(listOf(CombinedM3uProfileEntity(id = 7L, name = "Mix", mergeLiveCategories = mergeLiveCategories)))
        )
        // Provider 2 "B" has the higher priority (0); provider 1 "A" has priority 1.
        whenever(memberDao.getForProfile(7L)).thenReturn(
            flowOf(
                listOf(
                    CombinedM3uProfileMemberWithProvider(1L, 7L, providerId = 1L, priority = 1, enabled = true, providerName = "A"),
                    CombinedM3uProfileMemberWithProvider(2L, 7L, providerId = 2L, priority = 0, enabled = true, providerName = "B")
                )
            )
        )
        whenever(channelRepository.getCategories(1L)).thenReturn(
            flowOf(
                listOf(
                    Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All Channels"),
                    Category(id = 10L, name = "Sports"),
                    Category(id = 11L, name = "News"),
                    Category(id = 12L, name = "Hidden")
                )
            )
        )
        whenever(channelRepository.getCategories(2L)).thenReturn(
            flowOf(listOf(Category(id = 20L, name = "Zoo"), Category(id = 21L, name = "Sports")))
        )
        whenever(preferencesRepository.getHiddenCategoryIds(1L, ContentType.LIVE)).thenReturn(flowOf(setOf(12L)))
        whenever(preferencesRepository.getHiddenCategoryIds(2L, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
    }

    @Test
    fun notMerged_listsEachMemberCategoryOnceWithProviderPrefix() = runTest {
        arrange(mergeLiveCategories = false)

        val categories = repository.getCombinedCategories(7L).first()

        // Member priority first (B before A), then each member's own category order.
        assertThat(categories.map { it.category.name })
            .containsExactly("B \u203A Zoo", "B \u203A Sports", "A \u203A Sports", "A \u203A News").inOrder()
        assertThat(categories.all { it.bindings.size == 1 }).isTrue()
        assertThat(categories.map { it.bindings.single().providerId to it.bindings.single().categoryId })
            .containsExactly(2L to 20L, 2L to 21L, 1L to 10L, 1L to 11L).inOrder()
        categories.forEach {
            assertThat(it.category.id).isEqualTo(CombinedCategoryIdentity.idForName(it.category.name))
        }
        assertThat(categories.map { it.category.id }.toSet()).hasSize(4)
        // Lists show the category's own name with the provider on a line under it; the composed name stays the identity.
        assertThat(categories.map { it.category.displayName to it.category.providerLabel })
            .containsExactly("Zoo" to "B", "Sports" to "B", "Sports" to "A", "News" to "A").inOrder()
    }

    @Test
    fun notMerged_categoriesSharingANameKeepDistinctStableIds() = runTest {
        arrange(mergeLiveCategories = false)
        // One member with "SPORTS" and "Sports", listed in either order between refreshes.
        val upper = Category(id = 13L, name = "SPORTS")
        val lower = Category(id = 10L, name = "Sports")
        whenever(channelRepository.getCategories(1L)).thenReturn(flowOf(listOf(upper, lower)))
        whenever(channelRepository.getCategories(2L)).thenReturn(flowOf(emptyList()))

        suspend fun idsByCategory() = repository.getCombinedCategories(7L).first()
            .associate { it.bindings.single().categoryId to it.category.id }
        val first = idsByCategory()
        whenever(channelRepository.getCategories(1L)).thenReturn(flowOf(listOf(lower, upper)))
        val refreshed = idsByCategory()

        assertThat(first.values.toSet()).hasSize(2)
        assertThat(refreshed).isEqualTo(first)
        // The first one keeps the id that saved orders and choices already hold.
        assertThat(first[10L]).isEqualTo(CombinedCategoryIdentity.idForName("A \u203A Sports"))

        // Hiding it must not hand its id to the other one.
        whenever(preferencesRepository.getHiddenCategoryIds(1L, ContentType.LIVE)).thenReturn(flowOf(setOf(10L)))
        assertThat(idsByCategory()).containsExactly(13L, first.getValue(13L))
    }

    @Test
    fun notMerged_categoriesSharingANameKeepTheirOwnChannelOrder() = runTest {
        arrange(mergeLiveCategories = false)
        whenever(providerRepository.getProvider(1L)).thenReturn(
            LegacyProvider(id = 1L, name = "A", type = ProviderType.M3U, serverUrl = "https://a")
        )
        whenever(providerRepository.getProvider(2L)).thenReturn(
            LegacyProvider(id = 2L, name = "B", type = ProviderType.M3U, serverUrl = "https://b")
        )
        whenever(channelRepository.getCategories(1L)).thenReturn(
            flowOf(listOf(Category(id = 10L, name = "Sports"), Category(id = 13L, name = "SPORTS"), Category(id = 11L, name = "News")))
        )
        val profile = CombinedM3uProfile(id = 7L, name = "Mix", identityKey = "mix")

        val categories = repository.getCombinedCategories(7L).first().map { it.category }
        val scopes = categories.map { combinedLiveChannelOrderScope(profile, it).categoryKey }

        assertThat(scopes.toSet()).hasSize(categories.size)
        // A name of its own keeps the key that saved orders already use.
        assertThat(categories.single { it.name == "A \u203A News" }.orderKey).isNull()
    }

    @Test
    fun notMerged_aCategoryHiddenByTheParentalLevelKeepsItsId() = runTest {
        arrange(mergeLiveCategories = false)
        // The strictest level leaves the first of the two "Sports" categories out of the repository's list.
        whenever(categoryDao.getByProviderAndTypeSync(1L, ContentType.LIVE.name)).thenReturn(
            listOf(
                CategoryEntity(categoryId = 10L, name = "Sports", providerId = 1L),
                CategoryEntity(categoryId = 13L, name = "SPORTS", providerId = 1L)
            )
        )
        whenever(channelRepository.getCategories(1L)).thenReturn(flowOf(listOf(Category(id = 13L, name = "SPORTS"))))
        whenever(channelRepository.getCategories(2L)).thenReturn(flowOf(emptyList()))

        val id = repository.getCombinedCategories(7L).first().single().category.id

        assertThat(id).isNotEqualTo(CombinedCategoryIdentity.idForName("A \u203A Sports"))
    }

    @Test
    fun splitIds_sameProviderNameAndCategoryAcrossMembersDiffer() {
        val ids = CombinedCategoryIdentity.splitIds(
            mapOf((2L to 5L) to "Same \u203A News", (1L to 9L) to "Same \u203A News")
        )

        assertThat(ids[1L to 9L]).isEqualTo(CombinedCategoryIdentity.idForName("Same \u203A News"))
        assertThat(ids[2L to 5L]).isNotEqualTo(ids[1L to 9L])
    }

    @Test
    fun merged_groupsSameNamedCategoriesAcrossMembers() = runTest {
        arrange(mergeLiveCategories = true)

        val categories = repository.getCombinedCategories(7L).first()

        val sports = categories.single { it.category.name == "Sports" }
        assertThat(sports.bindings.map { it.providerId }).containsExactly(2L, 1L)
        assertThat(categories.map { it.category.name }).doesNotContain("A \u203A Sports")
        assertThat(categories).hasSize(3)
        // The line under a merged category names every provider in it, in the order the DAO lists them; its name needs no separate display name.
        assertThat(categories.associate { it.category.name to it.category.providerLabel })
            .containsExactly("Zoo", "B", "Sports", "A + B", "News", "A")
        assertThat(categories.map { it.category.displayName }.toSet()).containsExactly(null as String?)
    }
}
