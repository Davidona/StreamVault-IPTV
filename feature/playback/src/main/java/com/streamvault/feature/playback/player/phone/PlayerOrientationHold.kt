package com.streamvault.feature.playback.player.phone

import android.content.pm.ActivityInfo

/**
 * Remembers the window orientation from before the player opened, and whether the player itself changed it, so
 * leaving the player puts it back.
 *
 * On a large screen (Android 16 and later) the system ignores orientation requests and treats the window as
 * "unspecified", but keeps the player's request, which takes effect again once the window is phone-sized (a
 * foldable folded again). A request for "unspecified" made there is dropped as no change, so on a large screen
 * "unspecified" is put back as "user", which turns the same way.
 */
internal class PlayerOrientationHold {
    private var original: Int? = null
    private var changedByPlayer = false

    /** Records the orientation the activity had when the player opened. */
    fun start(current: Int) {
        original = current
        changedByPlayer = false
    }

    /** Marks [orientation] as the player's own request and returns it for the activity. */
    fun request(orientation: Int): Int {
        changedByPlayer = true
        return orientation
    }

    /**
     * The orientation to put back when the player closes, or null when nothing needs restoring. [current] is what
     * the activity reports now; [largeScreen] is true when the window is at least tablet-sized.
     */
    fun restoreTo(current: Int, largeScreen: Boolean): Int? {
        val before = original ?: return null
        if (!changedByPlayer && current == before) return null
        return requestThatRestores(before, largeScreen)
    }

    /** What to request to get back to [before]; see the note on large screens above. */
    fun requestThatRestores(before: Int, largeScreen: Boolean): Int =
        if (largeScreen && before == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            ActivityInfo.SCREEN_ORIENTATION_USER
        } else {
            before
        }
}
