package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerParentalLockSupportTest {
    private val news = Category(id = 1L, name = "News")
    private val adult = Category(id = 2L, name = "Adults", isAdult = true)
    private val protectedSports = Category(id = 3L, name = "Sports", isUserProtected = true)
    private val categories = listOf(news, adult, protectedSports)

    @Test
    fun `a relock drops the player's unlocks so the next channel asks again`() = runTest {
        val store: ParentalControlSessionStore = mock()
        whenever(store.readSessionState()).thenReturn(ParentalControlSessionState())
        val parental = ParentalControlManager(store)
        val channelIds = mutableSetOf(10L)
        val categoryIds = mutableSetOf(adult.id)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            dropUnlocksOnRelock(parental.clearGeneration, channelIds, categoryIds)
        }
        assertThat(channelIds).containsExactly(10L)

        parental.clearUnlockedCategories()

        assertThat(channelIds).isEmpty()
        assertThat(categoryIds).isEmpty()
        val channel = Channel(id = 10L, name = "Late night", categoryId = adult.id)
        assertThat(isLocked(channel)).isTrue()
    }

    @Test
    fun `channel in a protected category is locked at levels 1 and 2 only`() {
        val channel = Channel(id = 10L, name = "Late night", categoryId = adult.id)

        assertThat(isLocked(channel, level = 1)).isTrue()
        assertThat(isLocked(channel, level = 2)).isTrue()
        assertThat(isLocked(channel, level = 0)).isFalse()
        assertThat(isLocked(channel, level = 3)).isFalse()
    }

    @Test
    fun `adult or user protected channel is locked even in an open category`() {
        assertThat(isLocked(Channel(id = 11L, name = "A", categoryId = news.id, isAdult = true))).isTrue()
        assertThat(isLocked(Channel(id = 12L, name = "B", categoryId = news.id, isUserProtected = true))).isTrue()
        assertThat(isLocked(Channel(id = 13L, name = "C", categoryId = news.id))).isFalse()
    }

    @Test
    fun `browsing a protected category locks its channels`() {
        val channel = Channel(id = 14L, name = "Match", categoryId = news.id)

        assertThat(isLocked(channel, activeCategory = protectedSports)).isTrue()
    }

    @Test
    fun `unlocked category or channel opens the channel`() {
        val channel = Channel(id = 15L, name = "Late night", categoryId = -adult.id, isAdult = true)

        assertThat(isLocked(channel, unlockedCategoryIds = setOf(adult.id))).isFalse()
        assertThat(isLocked(channel, activeCategory = adult, unlockedCategoryIds = setOf(adult.id))).isFalse()
        assertThat(isLocked(channel, unlockedChannelIds = setOf(channel.id))).isFalse()
    }

    @Test
    fun `protected category is locked until unlocked`() {
        assertThat(isPlayerCategoryLocked(adult, parentalControlLevel = 1, unlockedCategoryIds = emptySet())).isTrue()
        assertThat(isPlayerCategoryLocked(adult, parentalControlLevel = 1, unlockedCategoryIds = setOf(2L))).isFalse()
        assertThat(isPlayerCategoryLocked(adult, parentalControlLevel = 0, unlockedCategoryIds = emptySet())).isFalse()
        assertThat(isPlayerCategoryLocked(news, parentalControlLevel = 1, unlockedCategoryIds = emptySet())).isFalse()
    }

    @Test
    fun `zapping skips locked channels in both directions and wraps`() {
        val locked = setOf(1, 2)

        assertThat(nextUnlockedChannelIndex(0, 5, 1) { it in locked }).isEqualTo(3)
        assertThat(nextUnlockedChannelIndex(3, 5, -1) { it in locked }).isEqualTo(0)
        assertThat(nextUnlockedChannelIndex(4, 5, 1) { it in locked }).isEqualTo(0)
    }

    @Test
    fun `zapping stays put when every other channel is locked`() {
        assertThat(nextUnlockedChannelIndex(0, 3, 1) { it != 0 }).isEqualTo(-1)
        assertThat(nextUnlockedChannelIndex(0, 1, 1) { false }).isEqualTo(0)
        assertThat(nextUnlockedChannelIndex(-1, 3, 1) { false }).isEqualTo(-1)
    }

    @Test
    fun `lockout minutes round up`() {
        assertThat(parentalPinLockoutMinutes(0L)).isEqualTo(0)
        assertThat(parentalPinLockoutMinutes(1L)).isEqualTo(1)
        assertThat(parentalPinLockoutMinutes(60_001L)).isEqualTo(2)
        assertThat(parentalPinLockoutMinutes(15 * 60_000L)).isEqualTo(15)
    }

    @Test
    fun `zap watchdog treats an idle engine without a stream as stalled`() {
        assertThat(isZapWatchdogStalled(PlaybackState.IDLE, hasResolvedStream = false)).isTrue()
        assertThat(isZapWatchdogStalled(PlaybackState.IDLE, hasResolvedStream = true)).isFalse()
        assertThat(isZapWatchdogStalled(PlaybackState.BUFFERING, hasResolvedStream = true)).isTrue()
        assertThat(isZapWatchdogStalled(PlaybackState.ERROR, hasResolvedStream = true)).isTrue()
        assertThat(isZapWatchdogStalled(PlaybackState.READY, hasResolvedStream = true)).isFalse()
    }

    private fun isLocked(
        channel: Channel,
        level: Int = 1,
        activeCategory: Category? = news,
        unlockedCategoryIds: Set<Long> = emptySet(),
        unlockedChannelIds: Set<Long> = emptySet()
    ): Boolean = isPlayerChannelLocked(
        channel = channel,
        categories = categories,
        activeCategory = activeCategory,
        parentalControlLevel = level,
        unlockedCategoryIds = unlockedCategoryIds,
        unlockedChannelIds = unlockedChannelIds
    )
}
