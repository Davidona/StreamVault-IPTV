package com.streamvault.feature.playback.player.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout

/** Where the player puts its small overlays (notice banner, next-episode countdown, skip button). */
@Immutable
internal data class PlayerOverlayPlacement(
    val noticeTop: Dp,
    val promptEnd: Dp,
    val promptBottom: Dp,
)

/** The television values, unchanged. A tablet on its side keeps them too. */
private val TvPlacement = PlayerOverlayPlacement(noticeTop = 116.dp, promptEnd = 32.dp, promptBottom = 32.dp)

/** Upright: under the 48dp top row of the phone controls and above their timeline row. */
private val PhoneUprightPlacement = PlayerOverlayPlacement(noticeTop = 56.dp, promptEnd = 12.dp, promptBottom = 56.dp)

/** On its side the bottom of the phone controls is two rows tall on small phones, so the prompts sit a little higher. */
private val PhoneSidewaysPlacement = PlayerOverlayPlacement(noticeTop = 56.dp, promptEnd = 12.dp, promptBottom = 64.dp)

@Composable
internal fun rememberPlayerOverlayPlacement(): PlayerOverlayPlacement = when (currentAppLayout()) {
    AppLayout.PhonePortrait -> PhoneUprightPlacement
    AppLayout.PhoneLandscape -> PhoneSidewaysPlacement
    else -> TvPlacement
}
