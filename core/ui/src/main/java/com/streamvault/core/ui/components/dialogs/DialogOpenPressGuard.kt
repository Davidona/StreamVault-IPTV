package com.streamvault.core.ui.components.dialogs

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.KeyEvent

/**
 * Keeps the OK press that opened a dialog from also activating something inside it.
 *
 * A long press opens its menu while the key is still held, so the dialog window
 * receives the rest of that press: key repeats and the release. Activation keys
 * are therefore swallowed until the dialog has seen a first DOWN (repeat count 0),
 * which can only come from a new press. This does not depend on how long the key
 * stays held.
 */
internal class DialogOpenPressGuard {
    private var freshPressSeen = false

    fun shouldSwallow(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        val isActivationKey = when (keyCode) {
            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
            AndroidKeyEvent.KEYCODE_ENTER,
            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
            AndroidKeyEvent.KEYCODE_SPACE,
            AndroidKeyEvent.KEYCODE_BUTTON_A -> true
            else -> false
        }
        if (!isActivationKey) return false
        if (action == AndroidKeyEvent.ACTION_DOWN && repeatCount == 0) freshPressSeen = true
        return !freshPressSeen
    }
}

/**
 * Returns a handler for `Modifier.onPreviewKeyEvent` on a dialog's content. Apply it
 * to every dialog that a long press can open.
 */
@Composable
fun rememberDialogOpenGestureBlocker(): (KeyEvent) -> Boolean {
    val guard = remember { DialogOpenPressGuard() }
    return remember(guard) {
        { event ->
            val nativeEvent = event.nativeKeyEvent
            guard.shouldSwallow(nativeEvent.keyCode, nativeEvent.action, nativeEvent.repeatCount)
        }
    }
}
