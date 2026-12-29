package com.streamvault.feature.playback.player.phone

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * State the phone player shares between its frame, its gesture layer and its control overlays. It exists only in
 * the phone layouts: [LocalPlayerPhoneState] is null on a television and on a tablet held on its side, which keep
 * the television player unchanged.
 */
@Stable
internal class PlayerPhoneState {
    /** The video sits at the top of an upright page, with the channel or episode list under it. */
    var portraitPage by mutableStateOf(false)

    /** The player is in a picture-in-picture window: no controls, no gestures, no page. */
    var inPictureInPicture by mutableStateOf(false)

    /** Touch is locked: only the unlock button answers. */
    var locked by mutableStateOf(false)

    /** Counts the taps and Back presses that asked for the unlock button while locked. */
    var unlockRequests by mutableIntStateOf(0)
        private set

    fun showUnlockButton() {
        unlockRequests += 1
    }

    /** A finger is dragging on the video (scrub, brightness, volume), so the controls must not hide. */
    var gestureActive by mutableStateOf(false)

    /** A sheet opened from the phone controls is showing, so the controls must not hide. */
    var sheetOpen by mutableStateOf(false)

    /** Whether the rotate button is offered. Tablets rotate by hand, so it is phones only. */
    var canRotate by mutableStateOf(false)

    /** Turns the player to the other orientation and holds it there until the player closes. */
    var toggleOrientation: () -> Unit = {}

    /** True when controls and gestures may show: a phone layout that is not in picture-in-picture. */
    val interactive: Boolean get() = !inPictureInPicture
}

/** Non-null only inside the phone player (see [PlayerPhoneFrame]). */
internal val LocalPlayerPhoneState = staticCompositionLocalOf<PlayerPhoneState?> { null }
