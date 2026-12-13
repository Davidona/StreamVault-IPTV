package com.streamvault.core.ui.design

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.layout.AppLayout
import org.junit.Test

class AppSpacingForTest {

    @Test
    fun `television keeps the spacing it had before phone layouts`() {
        // The values are spelled out, not read from the constants, so an edit to either fails here.
        assertThat(appSpacingFor(AppLayout.Tv, legacyPortrait = false)).isEqualTo(
            AppSpacing(
                xxs = 4.dp, xs = 8.dp, sm = 12.dp, md = 16.dp, lg = 24.dp, xl = 32.dp, xxl = 40.dp,
                screenGutter = 56.dp, railWidth = 124.dp, sectionGap = 32.dp, cardGap = 16.dp, chipGap = 10.dp,
                channelListOverlayWidth = 420.dp, channelListPanelWidth = 760.dp, channelListMinTouchTarget = 48.dp,
                safeTop = 32.dp, safeBottom = 32.dp, safeHoriz = 56.dp
            )
        )
        assertThat(appSpacingFor(AppLayout.Tv, legacyPortrait = true)).isEqualTo(
            AppSpacing(
                lg = 16.dp, xl = 24.dp, screenGutter = 12.dp, sectionGap = 20.dp,
                safeTop = 12.dp, safeBottom = 12.dp, safeHoriz = 12.dp
            )
        )
    }

    @Test
    fun `wide windows keep the spacing they had before phone layouts`() {
        assertThat(appSpacingFor(AppLayout.Wide, legacyPortrait = false))
            .isEqualTo(appSpacingFor(AppLayout.Tv, legacyPortrait = false))
        assertThat(appSpacingFor(AppLayout.Wide, legacyPortrait = true))
            .isEqualTo(appSpacingFor(AppLayout.Tv, legacyPortrait = true))
    }

    @Test
    fun `phone spacing does not depend on the legacy portrait rule`() {
        for (layout in listOf(AppLayout.PhonePortrait, AppLayout.PhoneLandscape)) {
            assertThat(appSpacingFor(layout, legacyPortrait = true))
                .isEqualTo(appSpacingFor(layout, legacyPortrait = false))
        }
    }

    @Test
    fun `phone gutters and gaps match the phone metrics`() {
        val portrait = appSpacingFor(AppLayout.PhonePortrait, legacyPortrait = true)
        assertThat(portrait.screenGutter).isEqualTo(16.dp)
        assertThat(portrait.sectionGap).isEqualTo(24.dp)
        assertThat(portrait.cardGap).isEqualTo(12.dp)

        val landscape = appSpacingFor(AppLayout.PhoneLandscape, legacyPortrait = false)
        assertThat(landscape.screenGutter).isEqualTo(24.dp)
        assertThat(landscape.sectionGap).isEqualTo(20.dp)
        assertThat(landscape.cardGap).isEqualTo(12.dp)
    }

    @Test
    fun `touch targets stay at 48dp on every layout`() {
        for (layout in AppLayout.entries) {
            assertThat(appSpacingFor(layout, legacyPortrait = false).channelListMinTouchTarget).isAtLeast(48.dp)
        }
    }

    @Test
    fun `an upright tablet gets wider gutters and gaps than a phone`() {
        val tablet = appSpacingFor(AppLayout.PhonePortrait, legacyPortrait = true, roomy = true)
        assertThat(tablet.screenGutter).isEqualTo(24.dp)
        assertThat(tablet.sectionGap).isEqualTo(28.dp)
        assertThat(tablet.cardGap).isEqualTo(16.dp)
        assertThat(tablet.safeHoriz).isEqualTo(24.dp)
    }

    @Test
    fun `the roomy flag changes nothing outside the upright phone layout`() {
        for (layout in listOf(AppLayout.Tv, AppLayout.Wide, AppLayout.PhoneLandscape)) {
            for (legacy in listOf(true, false)) {
                assertThat(appSpacingFor(layout, legacyPortrait = legacy, roomy = true))
                    .isEqualTo(appSpacingFor(layout, legacyPortrait = legacy))
            }
        }
    }
}
