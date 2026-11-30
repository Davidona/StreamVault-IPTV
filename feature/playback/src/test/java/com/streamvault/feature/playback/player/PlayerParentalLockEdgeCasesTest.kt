package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import org.junit.Test

/** Edge cases of the parental lock helpers that complement [PlayerParentalLockSupportTest]. */
class PlayerParentalLockEdgeCasesTest {
    private val news = Category(id = 1L, name = "News")
    private val adult = Category(id = 2L, name = "Adults", isAdult = true)
    private val protectedSports = Category(id = 3L, name = "Sports", isUserProtected = true)
    private val categories = listOf(news, adult, protectedSports)

    @Test
    fun `zapping with no direction or an out of range index finds nothing`() {
        assertThat(nextUnlockedChannelIndex(0, 5, 0) { false }).isEqualTo(-1)
        assertThat(nextUnlockedChannelIndex(5, 5, 1) { false }).isEqualTo(-1)
        assertThat(nextUnlockedChannelIndex(0, 0, 1) { false }).isEqualTo(-1)
    }

    @Test
    fun `zapping backwards wraps from the first channel to the last unlocked one`() {
        val locked = setOf(4)

        assertThat(nextUnlockedChannelIndex(0, 5, -1) { it in locked }).isEqualTo(3)
    }

    @Test
    fun `zapping never lands on the current channel while another is open`() {
        val result = nextUnlockedChannelIndex(2, 4, 1) { it == 3 || it == 0 }

        assertThat(result).isEqualTo(1)
    }

    @Test
    fun `zapping never asks about the locked state of the current channel`() {
        val asked = mutableListOf<Int>()

        nextUnlockedChannelIndex(2, 4, 1) { index ->
            asked += index
            true
        }

        assertThat(asked).doesNotContain(2)
        assertThat(asked).containsExactly(3, 0, 1).inOrder()
    }

    @Test
    fun `zapping stops at the first unlocked channel`() {
        val asked = mutableListOf<Int>()

        val result = nextUnlockedChannelIndex(0, 6, 1) { index ->
            asked += index
            index < 3
        }

        assertThat(result).isEqualTo(3)
        assertThat(asked).containsExactly(1, 2, 3).inOrder()
    }

    @Test
    fun `two channel list zaps to the other channel in both directions`() {
        assertThat(nextUnlockedChannelIndex(0, 2, 1) { false }).isEqualTo(1)
        assertThat(nextUnlockedChannelIndex(0, 2, -1) { false }).isEqualTo(1)
        assertThat(nextUnlockedChannelIndex(1, 2, 1) { false }).isEqualTo(0)
    }


    @Test
    fun `a negative channel category id is unlocked by the positive id`() {
        val channel = Channel(id = 31L, name = "X", categoryId = -adult.id, isAdult = true)

        assertThat(
            isPlayerChannelLocked(channel, categories, null, 1, setOf(adult.id), emptySet())
        ).isFalse()
    }

    @Test
    fun `unlocking the browsed category opens a channel that is protected itself`() {
        val channel = Channel(id = 32L, name = "X", categoryId = news.id, isUserProtected = true)

        assertThat(
            isPlayerChannelLocked(channel, categories, protectedSports, 2, setOf(protectedSports.id), emptySet())
        ).isFalse()
    }

    @Test
    fun `unlocking one channel does not unlock its siblings`() {
        val first = Channel(id = 40L, name = "A", categoryId = adult.id)
        val sibling = Channel(id = 41L, name = "B", categoryId = adult.id)

        assertThat(isPlayerChannelLocked(first, categories, null, 1, emptySet(), setOf(first.id))).isFalse()
        assertThat(isPlayerChannelLocked(sibling, categories, null, 1, emptySet(), setOf(first.id))).isTrue()
    }

    @Test
    fun `channel with an unknown category and no flags is open`() {
        val channel = Channel(id = 50L, name = "Orphan", categoryId = 999L)

        assertThat(isPlayerChannelLocked(channel, categories, null, 1, emptySet(), emptySet())).isFalse()
        assertThat(
            isPlayerChannelLocked(Channel(id = 51L, name = "None"), categories, null, 2, emptySet(), emptySet())
        ).isFalse()
    }

    @Test
    fun `recent channel from a protected source category is locked without an active category`() {
        val channel = Channel(id = 52L, name = "Recent", categoryId = protectedSports.id)

        assertThat(isPlayerChannelLocked(channel, categories, null, 1, emptySet(), emptySet())).isTrue()
    }

    @Test
    fun `category lock treats a negative id as the same category`() {
        assertThat(isPlayerCategoryLocked(adult, 2, setOf(-1L))).isTrue()
        val negative = adult.copy(id = -2L)
        assertThat(isPlayerCategoryLocked(negative, 2, setOf(2L))).isFalse()
    }

    @Test
    fun `user protected categories lock like adult ones and level 3 never locks`() {
        assertThat(isPlayerCategoryLocked(protectedSports, 1, emptySet())).isTrue()
        assertThat(isPlayerCategoryLocked(protectedSports, 3, emptySet())).isFalse()
        assertThat(isPlayerCategoryLocked(adult, -1, emptySet())).isFalse()
    }

    @Test
    fun `lockout minutes handle negative and exact minute boundaries`() {
        assertThat(parentalPinLockoutMinutes(-5L)).isEqualTo(0)
        assertThat(parentalPinLockoutMinutes(59_999L)).isEqualTo(1)
        assertThat(parentalPinLockoutMinutes(60_000L)).isEqualTo(1)
        assertThat(parentalPinLockoutMinutes(120_000L)).isEqualTo(2)
        assertThat(parentalPinLockoutMinutes(120_001L)).isEqualTo(3)
    }
}
