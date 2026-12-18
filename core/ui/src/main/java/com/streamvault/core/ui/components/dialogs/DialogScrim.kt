package com.streamvault.core.ui.components.dialogs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** How far an open dialog darkens the screen behind it. */
const val DialogDimAmount = 0.6f

/** Shared by the enter fade here and the window exit animation (res/anim), so both take the same time. */
private const val DialogFadeMs = 150

/**
 * Fades a dialog's whole window content, scrim and panel together, in over [DialogFadeMs]. The scrim lives inside the
 * dialog window, so the window's exit animation fades the same surface out; there is no second animation to drift
 * out of step on a busy frame.
 *
 * Per-draw alpha instead of an offscreen layer: the scrim is full screen, and an offscreen buffer that size is the
 * cost P3 warns about.
 */
@Composable
internal fun Modifier.dialogEnterFade(): Modifier {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(DialogFadeMs, easing = LinearEasing)) }
    return graphicsLayer {
        this.alpha = alpha.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}
