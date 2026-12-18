package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BackgroundIndexProvidersTest {
    private val activeXtream = ProviderEntity(id = 1L, name = "Active", type = ProviderType.XTREAM_CODES, isActive = true)
    private val memberXtream = ProviderEntity(id = 2L, name = "Member", type = ProviderType.XTREAM_CODES, isActive = false)
    private val disabledMemberXtream = ProviderEntity(id = 3L, name = "Disabled member", type = ProviderType.XTREAM_CODES, isActive = false)
    private val otherXtream = ProviderEntity(id = 4L, name = "Other", type = ProviderType.XTREAM_CODES, isActive = false)
    private val memberStalker = ProviderEntity(id = 5L, name = "Portal", type = ProviderType.STALKER_PORTAL, isActive = false)
    private val all = listOf(activeXtream, memberXtream, disabledMemberXtream, otherXtream, memberStalker)

    @Test
    fun singleProviderSource_indexesOnlyTheActiveProvider() = runTest {
        val result = backgroundIndexProviders(
            providers = all,
            type = ProviderType.XTREAM_CODES,
            activeLiveSource = ActiveLiveSource.ProviderSource(1L),
            enabledCombinedMemberIds = { error("not a combined source") }
        )

        assertThat(result.map { it.id }).containsExactly(1L)
    }

    @Test
    fun combinedSource_addsEnabledMembersOfTheRequestedType() = runTest {
        var requestedProfile: Long? = null
        val result = backgroundIndexProviders(
            providers = all,
            type = ProviderType.XTREAM_CODES,
            activeLiveSource = ActiveLiveSource.CombinedM3uSource(9L),
            enabledCombinedMemberIds = { profileId ->
                requestedProfile = profileId
                setOf(2L, 5L)
            }
        )

        assertThat(requestedProfile).isEqualTo(9L)
        assertThat(result.map { it.id }).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun combinedSource_stalkerRunPicksStalkerMembersOnly() = runTest {
        val result = backgroundIndexProviders(
            providers = all,
            type = ProviderType.STALKER_PORTAL,
            activeLiveSource = ActiveLiveSource.CombinedM3uSource(9L),
            enabledCombinedMemberIds = { setOf(2L, 5L) }
        )

        assertThat(result.map { it.id }).containsExactly(5L)
    }

    @Test
    fun noActiveSource_fallsBackToActiveFlag() = runTest {
        val result = backgroundIndexProviders(
            providers = all,
            type = ProviderType.XTREAM_CODES,
            activeLiveSource = null,
            enabledCombinedMemberIds = { error("not a combined source") }
        )

        assertThat(result.map { it.id }).containsExactly(1L)
    }
}
