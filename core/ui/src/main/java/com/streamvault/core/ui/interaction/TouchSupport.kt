package com.streamvault.core.ui.interaction

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.design.AppMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Timing and size of the pressed state a finger gets in place of the TV focus state. */
internal object TouchPressSpec {
    /** A pressed item shrinks to this. Focus on TV grows an item; a press pushes it in. */
    const val PressedScale = 0.97f

    /**
     * A press is shown only after the finger has rested this long, so a list that is being flicked does not light
     * up every item the finger lands on. Same idea and value as Compose's own tap indication delay.
     */
    const val ShowDelayMs = 40L

    /** A tap shorter than [ShowDelayMs] still shows the pressed state for this long, so every tap is acknowledged. */
    const val MinVisibleMs = 90L
}

/**
 * What a press should do when the finger lifts or the gesture is taken away, given whether the pressed state was
 * already on screen. Pure so the three outcomes are unit tested.
 */
internal enum class PressOutcome { ReleaseShown, CancelShown, FlashThenRelease, Nothing }

internal fun pressOutcome(shown: Boolean, released: Boolean): PressOutcome = when {
    shown && released -> PressOutcome.ReleaseShown
    shown -> PressOutcome.CancelShown
    released -> PressOutcome.FlashThenRelease
    else -> PressOutcome.Nothing
}

/**
 * The phone and tablet half of [mouseClickable]. One tap path for clicks and long-presses:
 *
 * - A tap fires [onClick]; a drag that a scrolling parent takes over does not.
 * - While the finger is down the item shrinks to [TouchPressSpec.PressedScale] and a press is sent to
 *   [interactionSource], so a TV Material surface shows its pressed colours.
 * - A long-press ticks the haptic motor before [onLongClick].
 * - The item cannot take focus in touch mode, so no TV focus ring or focus scale appears under a finger. With a
 *   keyboard, D-pad or game controller attached the item is focusable again as soon as a key is pressed.
 *
 * Taps go to the innermost item first, as everywhere in Compose, so a button inside a tappable row wins over the row.
 * [claimTapsFromChildren] reverses that for a container whose child would swallow the tap, such as a shell around a
 * text field that must be tapped to start editing. It has no press feedback and no long-press.
 */
@Composable
internal fun Modifier.touchClickable(
    enabled: Boolean,
    onLongClick: (() -> Unit)?,
    interactionSource: MutableInteractionSource?,
    claimTapsFromChildren: Boolean,
    onClick: () -> Unit,
): Modifier {
    val inputModeManager = LocalInputModeManager.current
    val focusGate = Modifier.focusProperties { canFocus = inputModeManager.inputMode != InputMode.Touch }
    if (!enabled) return this.then(focusGate)

    val haptics = LocalHapticFeedback.current
    val reducedEffects = LocalReducedEffects.current
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) TouchPressSpec.PressedScale else 1f,
        animationSpec = if (reducedEffects) snap() else tween(AppMotion.Fast),
        label = "touchPressScale",
    )
    val hasLongClick = onLongClick != null
    // The gestures below are raw pointer input, which a screen reader cannot see. These actions tell it the item
    // can be activated (and long-pressed), and let it do so. A TV Material surface that also carries this modifier
    // already declares the same actions; then these are simply the duplicates.
    val screenReaderActions = Modifier.semantics {
        // `this.` on purpose: the parameters of this function are also called onClick and onLongClick.
        this.onClick(label = null) { currentOnClick(); true }
        if (hasLongClick) this.onLongClick(label = null) { currentOnLongClick?.invoke(); true }
    }

    if (claimTapsFromChildren) {
        return this
            .then(focusGate)
            .then(screenReaderActions)
            .pointerInput(Unit) {
                awaitEachGesture {
                    // The initial pass runs before the children's, so a child that consumes taps cannot keep this one.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    down.consume()
                    val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    if (up != null) {
                        up.consume()
                        currentOnClick()
                    }
                }
            }
    }

    return this
        .then(focusGate)
        .then(screenReaderActions)
        // Read in the draw phase only: a press redraws the item, it does not recompose it, and no layer is added.
        .drawWithContent {
            val current = pressScale
            if (current == 1f) {
                drawContent()
            } else {
                scale(current, current) { this@drawWithContent.drawContent() }
            }
        }
        .pointerInput(hasLongClick, interactionSource) {
            detectTapGestures(
                onPress = { offset ->
                    val press = PressInteraction.Press(offset)
                    var shown = false
                    try {
                        coroutineScope {
                            val show = launch {
                                delay(TouchPressSpec.ShowDelayMs)
                                shown = true
                                pressed = true
                                interactionSource?.emit(press)
                            }
                            val released = tryAwaitRelease()
                            show.cancel()
                            when (pressOutcome(shown, released)) {
                                PressOutcome.ReleaseShown -> interactionSource?.emit(PressInteraction.Release(press))
                                PressOutcome.CancelShown -> interactionSource?.emit(PressInteraction.Cancel(press))
                                PressOutcome.FlashThenRelease -> {
                                    shown = true
                                    pressed = true
                                    interactionSource?.emit(press)
                                    delay(TouchPressSpec.MinVisibleMs)
                                    interactionSource?.emit(PressInteraction.Release(press))
                                }
                                PressOutcome.Nothing -> Unit
                            }
                            shown = false
                        }
                    } finally {
                        pressed = false
                        // Reached with the press still shown only when this gesture was torn down mid-press.
                        if (shown) interactionSource?.tryEmit(PressInteraction.Cancel(press))
                    }
                },
                onLongPress = if (hasLongClick) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnLongClick?.invoke()
                    }
                } else {
                    null
                },
                onTap = { currentOnClick() },
            )
        }
}

/**
 * Drops focus when the user goes from keys back to the touchscreen. Items refuse new focus in touch mode (see
 * [touchClickable]), but the one focused at that moment would keep its ring until focus moved, and in touch mode
 * nothing moves it. Call once at the root of a non-TV window; never on a television.
 */
@Composable
fun ClearFocusWhenTouchModeStarts() {
    val inputModeManager = LocalInputModeManager.current
    val focusManager = LocalFocusManager.current
    val inputMode = inputModeManager.inputMode
    LaunchedEffect(inputMode) {
        if (inputMode == InputMode.Touch) focusManager.clearFocus(force = true)
    }
}
