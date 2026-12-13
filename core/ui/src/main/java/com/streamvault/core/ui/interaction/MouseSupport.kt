package com.streamvault.core.ui.interaction

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import com.streamvault.core.ui.device.isTelevisionDevice

/**
 * Makes a TV-Surface-wrapped composable respond correctly to both remote-pointer
 * (mouse/trackpad) and finger-touch input.
 *
 * - **TV / no touchscreen**: existing `pointerInteropFilter` path (mouse pointer clicks).
 * - **Phone / tablet**: [touchClickable]. A TV Material surface has no touch handling of its
 *   own (it reacts to the D-pad only), so this is what makes it tappable at all. It also
 *   gives the pressed feedback and keeps the TV focus ring away from a finger.
 *
 * [focusRequester] moves focus to the item on a mouse press and is used on TV only: under
 * touch nothing takes focus. [interactionSource] should be the surface's own, so the surface
 * shows its pressed colours while a finger is down; it is not used on TV.
 * [claimTapsFromChildren] is for a shell around a child that swallows taps (a text field);
 * see [touchClickable]. It is not used on TV, where the pointer path always runs first.
 */
fun Modifier.mouseClickable(
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onLongClick: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    claimTapsFromChildren: Boolean = false,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTelevisionDevice() }
    var pressedFromPointer by remember { mutableStateOf(false) }

    if (!isTv) {
        touchClickable(
            enabled = enabled,
            onLongClick = onLongClick,
            interactionSource = interactionSource,
            claimTapsFromChildren = claimTapsFromChildren,
            onClick = onClick,
        )
    } else {
        // TV path: existing mouse / pointer-device interop filter.
        this.pointerInteropFilter { event ->
            if (!enabled || !event.isMouseLikePrimaryPress()) return@pointerInteropFilter false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_BUTTON_PRESS -> {
                    pressedFromPointer = true
                    focusRequester?.requestFocus()
                    true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_BUTTON_RELEASE -> {
                    val shouldClick = pressedFromPointer
                    pressedFromPointer = false
                    if (shouldClick) onClick()
                    shouldClick
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressedFromPointer = false
                    false
                }
                else -> false
            }
        }
    }
}

private fun MotionEvent.isMouseLikePrimaryPress(): Boolean {
    val isPointerSource = isFromSource(InputDevice.SOURCE_MOUSE) ||
        isFromSource(InputDevice.SOURCE_TOUCHPAD) ||
        isFromSource(InputDevice.SOURCE_STYLUS)

    if (!isPointerSource) {
        return false
    }

    return when (actionMasked) {
        MotionEvent.ACTION_DOWN,
        MotionEvent.ACTION_UP -> buttonState == 0 || buttonState and MotionEvent.BUTTON_PRIMARY != 0
        MotionEvent.ACTION_BUTTON_PRESS,
        MotionEvent.ACTION_BUTTON_RELEASE -> actionButton == MotionEvent.BUTTON_PRIMARY
        else -> false
    }
}
