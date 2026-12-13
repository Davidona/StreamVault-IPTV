package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FocusRestoreTargetTest {
    private fun resolve(
        preferred: FocusRestoreTarget,
        canRestoreChannel: Boolean = true,
        canRestoreCategory: Boolean = true,
        canRestoreQuickFiltersPill: Boolean = true,
        isCategorySidebarHidden: Boolean = false,
        hasChannels: Boolean = true,
        hasCategories: Boolean = true
    ) = resolveFocusRestoreTarget(
        preferred, canRestoreChannel, canRestoreCategory, canRestoreQuickFiltersPill,
        isCategorySidebarHidden, hasChannels, hasCategories
    )

    @Test
    fun `quick filters pill is restored while it is shown, even with the sidebar hidden`() {
        assertThat(resolve(FocusRestoreTarget.QUICK_FILTERS_PILL)).isEqualTo(FocusRestoreTarget.QUICK_FILTERS_PILL)
        assertThat(resolve(FocusRestoreTarget.QUICK_FILTERS_PILL, isCategorySidebarHidden = true))
            .isEqualTo(FocusRestoreTarget.QUICK_FILTERS_PILL)
    }

    @Test
    fun `quick filters target falls back to the channel when the pill is gone`() {
        assertThat(resolve(FocusRestoreTarget.QUICK_FILTERS_PILL, canRestoreQuickFiltersPill = false))
            .isEqualTo(FocusRestoreTarget.CHANNEL)
    }

    @Test
    fun `other targets keep their previous order`() {
        assertThat(resolve(FocusRestoreTarget.CATEGORY)).isEqualTo(FocusRestoreTarget.CATEGORY)
        assertThat(resolve(FocusRestoreTarget.CHANNEL)).isEqualTo(FocusRestoreTarget.CHANNEL)
        assertThat(resolve(FocusRestoreTarget.CATEGORY, isCategorySidebarHidden = true))
            .isEqualTo(FocusRestoreTarget.CHANNEL)
        assertThat(resolve(FocusRestoreTarget.CATEGORY, isCategorySidebarHidden = true, canRestoreChannel = false)).isNull()
        assertThat(resolve(FocusRestoreTarget.CHANNEL, canRestoreChannel = false, canRestoreCategory = false, hasChannels = false))
            .isEqualTo(FocusRestoreTarget.CATEGORY)
        assertThat(
            resolve(FocusRestoreTarget.CHANNEL, canRestoreChannel = false, canRestoreCategory = false, hasChannels = false, hasCategories = false)
        ).isNull()
    }

    @Test
    fun `before anything was focused the category to restore is the selected one`() {
        assertThat(categoryRestoreId(lastFocusedCategoryId = null, lastFocusedChannelId = null, selectedCategoryId = 7L))
            .isEqualTo(7L)
        assertThat(categoryRestoreId(lastFocusedCategoryId = null, lastFocusedChannelId = null, selectedCategoryId = null))
            .isNull()
    }

    @Test
    fun `a focused category or channel replaces the entry rule`() {
        assertThat(categoryRestoreId(lastFocusedCategoryId = 3L, lastFocusedChannelId = null, selectedCategoryId = 7L))
            .isEqualTo(3L)
        assertThat(categoryRestoreId(lastFocusedCategoryId = 3L, lastFocusedChannelId = 40L, selectedCategoryId = 7L))
            .isEqualTo(3L)
        // Opened on the first channel (default category): no category row has been focused, so none is restorable.
        assertThat(categoryRestoreId(lastFocusedCategoryId = null, lastFocusedChannelId = 40L, selectedCategoryId = 7L))
            .isNull()
    }

    @Test
    fun `entry without a first channel request lands on the selected category whether or not channels have loaded`() {
        listOf(true, false).forEach { channelsLoaded ->
            val categoryId = categoryRestoreId(lastFocusedCategoryId = null, lastFocusedChannelId = null, selectedCategoryId = 7L)
            assertThat(
                resolve(
                    FocusRestoreTarget.CHANNEL,
                    canRestoreChannel = false,
                    canRestoreCategory = categoryId != null,
                    hasChannels = channelsLoaded
                )
            ).isEqualTo(FocusRestoreTarget.CATEGORY)
        }
    }

    @Test
    fun `first channel request waits until the channel list is published`() {
        assertThat(resolveEntryChannelFocus(isLoading = true, hasChannels = false, publishedChannelCount = 0))
            .isEqualTo(EntryChannelFocus.WAIT)
        // The load finished and reported channels, but the list has not reached the state yet.
        assertThat(resolveEntryChannelFocus(isLoading = false, hasChannels = true, publishedChannelCount = 0))
            .isEqualTo(EntryChannelFocus.WAIT)
        assertThat(resolveEntryChannelFocus(isLoading = false, hasChannels = true, publishedChannelCount = 12))
            .isEqualTo(EntryChannelFocus.FOCUS_FIRST_CHANNEL)
    }

    @Test
    fun `first channel request ends without a channel when the category is empty`() {
        assertThat(resolveEntryChannelFocus(isLoading = false, hasChannels = false, publishedChannelCount = 0))
            .isEqualTo(EntryChannelFocus.NO_CHANNEL)
    }
}
