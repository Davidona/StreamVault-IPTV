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
}
