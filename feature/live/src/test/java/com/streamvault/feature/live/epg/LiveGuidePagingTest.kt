package com.streamvault.feature.live.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class LiveGuidePagingTest {
    private val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it") }

    @Test fun `search active never offers more pages`() {
        assertThat(resolveGuideHasMoreChannels(true, searchActive = true, filterActive = false, consecutiveEmptyPages = 0)).isFalse()
        assertThat(resolveGuideHasMoreChannels(true, searchActive = false, filterActive = false, consecutiveEmptyPages = 0)).isTrue()
        assertThat(resolveGuideHasMoreChannels(false, searchActive = false, filterActive = false, consecutiveEmptyPages = 0)).isFalse()
    }

    @Test fun `filter auto advance stops after the cap`() {
        val cap = MAX_EMPTY_FILTER_PAGE_ADVANCES
        assertThat(resolveGuideHasMoreChannels(true, false, true, cap - 1)).isTrue()
        assertThat(resolveGuideHasMoreChannels(true, false, true, cap)).isFalse()
        // The cap only applies to filters.
        assertThat(resolveGuideHasMoreChannels(true, false, false, cap + 5)).isTrue()
    }

    @Test fun `empty page streak counts pages that add no row and resets otherwise`() {
        var streak = 0
        repeat(MAX_EMPTY_FILTER_PAGE_ADVANCES) {
            streak = nextEmptyFilterPageStreak(streak, true, false, loadedGrew = true, displayedGrew = false)
        }
        assertThat(streak).isEqualTo(MAX_EMPTY_FILTER_PAGE_ADVANCES)
        // Re-emission with no new page keeps the streak.
        assertThat(nextEmptyFilterPageStreak(streak, true, false, loadedGrew = false, displayedGrew = false)).isEqualTo(streak)
        // A visible row, a filter change, or no filter resets it.
        assertThat(nextEmptyFilterPageStreak(streak, true, false, loadedGrew = true, displayedGrew = true)).isEqualTo(0)
        assertThat(nextEmptyFilterPageStreak(streak, true, true, loadedGrew = true, displayedGrew = false)).isEqualTo(0)
        assertThat(nextEmptyFilterPageStreak(streak, false, false, loadedGrew = true, displayedGrew = false)).isEqualTo(0)
    }

    @Test fun `far channel needs a single window request`() {
        val plan = planGuideChannelJump(channels, visibleCount = 60, targetChannelId = 700L, pageSize = 60)
        assertThat(plan).isEqualTo(GuideChannelJumpPlan(newVisibleEnd = 720, programsFrom = 660))
    }

    @Test fun `target in the next page loads just that page`() {
        val plan = planGuideChannelJump(channels, visibleCount = 60, targetChannelId = 100L, pageSize = 60)
        assertThat(plan).isEqualTo(GuideChannelJumpPlan(newVisibleEnd = 120, programsFrom = 60))
    }

    @Test fun `last partial page is clamped to the list size`() {
        val plan = planGuideChannelJump(channels, visibleCount = 60, targetChannelId = 1000L, pageSize = 60)
        assertThat(plan?.newVisibleEnd).isEqualTo(1000)
    }

    @Test fun `channel not in category or already loaded needs no paging`() {
        assertThat(planGuideChannelJump(channels, 60, 5_000L, 60)).isNull()
        assertThat(planGuideChannelJump(channels, 60, 10L, 60)).isNull()
    }
}
