package com.streamvault.core.ui.interaction

import android.view.KeyEvent

/** Where the remote's Left or Right leads on a screen that mirrors for right-to-left languages. */
enum class HorizontalKeySide { START, END }

/** Left leads to the start of the screen in left-to-right languages and to its end in right-to-left ones. */
fun horizontalKeySide(keyCode: Int, isRtl: Boolean): HorizontalKeySide? = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_LEFT -> if (isRtl) HorizontalKeySide.END else HorizontalKeySide.START
    KeyEvent.KEYCODE_DPAD_RIGHT -> if (isRtl) HorizontalKeySide.START else HorizontalKeySide.END
    else -> null
}

/**
 * How far Left or Right moves the cursor in a text field: -1, +1, or null for any other key. The cursor has to
 * follow the arrow on screen, so this depends on how [text] is drawn, not on the app's language: an address is drawn
 * left to right in Arabic too. Pass an empty [text] for a masked password, whose dots follow the layout.
 */
fun textCursorStep(keyCode: Int, text: CharSequence, isRtl: Boolean): Int? {
    val drawnRightToLeft = isDrawnRightToLeft(text, isRtl)
    return when (horizontalKeySide(keyCode, drawnRightToLeft)) {
        HorizontalKeySide.START -> -1
        HorizontalKeySide.END -> 1
        null -> null
    }
}

private fun isDrawnRightToLeft(text: CharSequence, isRtl: Boolean): Boolean {
    text.forEach { char ->
        when (Character.getDirectionality(char)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        }
    }
    // Numbers alone read left to right in every language.
    return isRtl && text.none(Char::isDigit)
}
