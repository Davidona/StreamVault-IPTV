package com.streamvault.core.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.streamvault.core.ui.interaction.textCursorStep

/** Handles remote navigation while a TV search field is being edited. */
fun handleTvSearchKey(
    event: KeyEvent,
    value: TextFieldValue,
    isRtl: Boolean,
    onValueChange: (TextFieldValue) -> Unit,
    moveFocus: (FocusDirection) -> Boolean,
    onFocusMoved: () -> Unit
): Boolean {
    if (event.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) return false

    val keyCode = event.nativeKeyEvent.keyCode
    textCursorStep(keyCode, value.text, isRtl)?.let { step ->
        val selection = value.selection
        val cursor = when {
            !selection.collapsed -> if (step < 0) selection.min else selection.max
            else -> selection.end + step
        }
        if (cursor in 0..value.text.length) {
            onValueChange(value.copy(selection = TextRange(cursor)))
            return true
        }
    }
    val direction = when (keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> FocusDirection.Left
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> FocusDirection.Right
        else -> return false
    }
    if (moveFocus(direction)) onFocusMoved()
    return true
}
