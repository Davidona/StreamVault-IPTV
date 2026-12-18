package com.streamvault.feature.playback.player.overlay

import android.view.KeyEvent
import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveKeyMap

/** What a browse row does with the D-pad key that switches between the channel and category lists. */
internal enum class OverlaySwitchKeyResult {
    /** Switch to the other list. */
    Switch,

    /** Swallow the event without acting on it. */
    Consume,

    /** Not the switch key: let focus search and the player handle it. */
    Pass
}

/**
 * Switches only on the first key-down of a press. The key-up and the auto-repeats of a held key
 * are swallowed: the press that opened this list keeps delivering them to the row that just
 * took focus, and acting on them would open the next list from the same press (#385).
 */
internal fun overlaySwitchKeyResult(
    keyCode: Int,
    action: Int,
    repeatCount: Int,
    switchKeyCode: Int
): OverlaySwitchKeyResult = when {
    keyCode != switchKeyCode -> OverlaySwitchKeyResult.Pass
    action == KeyEvent.ACTION_DOWN && repeatCount == 0 -> OverlaySwitchKeyResult.Switch
    else -> OverlaySwitchKeyResult.Consume
}

/** From a channel row, the arrow toward the list's docking side opens the categories. */
internal fun channelListCategoriesKeyCode(keyMap: LiveKeyMap): Int = keyMap.categoriesArrow.keyCode()

/** From a category row, the arrow away from the docking side opens that category's channels, like OK. */
internal fun categoryListChannelsKeyCode(keyMap: LiveKeyMap): Int = when (keyMap.categoriesArrow) {
    LiveArrow.LEFT -> KeyEvent.KEYCODE_DPAD_RIGHT
    else -> KeyEvent.KEYCODE_DPAD_LEFT
}

private fun LiveArrow.keyCode(): Int = when (this) {
    LiveArrow.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
    LiveArrow.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
    LiveArrow.UP -> KeyEvent.KEYCODE_DPAD_UP
    LiveArrow.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
}
