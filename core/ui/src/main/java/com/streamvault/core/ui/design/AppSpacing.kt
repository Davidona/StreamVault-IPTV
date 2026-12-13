package com.streamvault.core.ui.design

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.layout.AppLayout

data class AppSpacing(
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
    val xxl: Dp = 40.dp,
    val screenGutter: Dp = 56.dp,
    val railWidth: Dp = 124.dp,
    val sectionGap: Dp = 32.dp,
    val cardGap: Dp = 16.dp,
    val chipGap: Dp = 10.dp,
    val channelListOverlayWidth: Dp = 420.dp,
    val channelListPanelWidth: Dp = 760.dp,
    val channelListMinTouchTarget: Dp = 48.dp,
    val safeTop: Dp = 32.dp,
    val safeBottom: Dp = 32.dp,
    val safeHoriz: Dp = 56.dp
)

/**
 * Horizontal padding the screen shell puts around every screen's content. Rows of focusable items pass it as their
 * edge gutter so cards slide off the screen edge instead of being cut at this padding.
 */
val AppSpacing.shellHorizontalInset: Dp get() = md

val LocalAppSpacing = staticCompositionLocalOf { AppSpacing() }

/**
 * Spacing before the phone layouts existed: anything upright or narrower than 600dp. Televisions and wide windows
 * still resolve to exactly this or to [AppSpacing]'s defaults, so their screens do not move.
 */
internal val LegacyPortraitSpacing = AppSpacing(
    lg = 16.dp, xl = 24.dp, screenGutter = 12.dp, sectionGap = 20.dp,
    safeTop = 12.dp, safeBottom = 12.dp, safeHoriz = 12.dp
)

/** Phone held upright: 16dp gutters, 24dp between sections, 12dp between cards. */
internal val PhonePortraitSpacing = AppSpacing(
    lg = 16.dp, xl = 24.dp, screenGutter = 16.dp, sectionGap = 24.dp, cardGap = 12.dp,
    safeTop = 12.dp, safeBottom = 12.dp, safeHoriz = 16.dp
)

/** Upright tablet in the phone layout: 24dp gutters, more air between sections and cards. */
internal val TabletPortraitSpacing = AppSpacing(
    lg = 16.dp, xl = 24.dp, screenGutter = 24.dp, sectionGap = 28.dp, cardGap = 16.dp,
    safeTop = 12.dp, safeBottom = 12.dp, safeHoriz = 24.dp
)

/** Phone on its side: the height is the scarce dimension, so vertical gaps are tighter than upright. */
internal val PhoneLandscapeSpacing = AppSpacing(
    lg = 16.dp, xl = 24.dp, screenGutter = 24.dp, sectionGap = 20.dp, cardGap = 12.dp,
    safeTop = 12.dp, safeBottom = 12.dp, safeHoriz = 24.dp
)

/**
 * Spacing for a device class. [legacyPortrait] is the pre-phone-layout rule (upright, or narrower than 600dp) and
 * only decides for [AppLayout.Tv] and [AppLayout.Wide], which keep the spacing they always had.
 */
fun appSpacingFor(layout: AppLayout, legacyPortrait: Boolean, roomy: Boolean = false): AppSpacing = when (layout) {
    AppLayout.PhonePortrait -> if (roomy) TabletPortraitSpacing else PhonePortraitSpacing
    AppLayout.PhoneLandscape -> PhoneLandscapeSpacing
    AppLayout.Tv, AppLayout.Wide -> if (legacyPortrait) LegacyPortraitSpacing else AppSpacing()
}
