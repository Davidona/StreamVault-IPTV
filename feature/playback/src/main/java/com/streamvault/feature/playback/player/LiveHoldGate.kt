package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveKeyAction

/** A panel key whose tap would run [tap] and whose hold runs [hold] (never [LiveKeyAction.NONE]). */
internal data class LiveHoldRequest(val tap: PlayerInputAction, val hold: LiveKeyAction)

internal sealed interface LiveHoldVerdict {
    /** Not a gated key: handle the event as usual. */
    data object NotGated : LiveHoldVerdict
    /** Consume the event and do nothing (the decision waits for a repeat or the key-up). */
    data object Swallow : LiveHoldVerdict
    /** The key was released before it counted as held: run the tap action. */
    data class RunTap(val action: PlayerInputAction) : LiveHoldVerdict
    /** The key is held: run the hold action, once. */
    data class RunHold(val action: LiveKeyAction) : LiveHoldVerdict
}

/**
 * Tells a tap from a hold on a panel key that has a hold action. Such a key cannot act on key-down:
 * the tap runs on key-up, the hold on the first auto-repeat (or long-press flag). Keys without a
 * hold action never reach the gate and keep acting on key-down.
 *
 * Remotes that send no auto-repeat never trigger the hold; their tap still runs on release.
 * Pure and single-threaded: the screen feeds it every key event from the player root.
 */
internal class LiveHoldGate {
    private data class Pending(
        val arrow: LiveArrow,
        val request: LiveHoldRequest,
        val holdFired: Boolean
    )

    private var pending: Pending? = null

    val hasPending: Boolean get() = pending != null

    /**
     * [arrow] is null for keys that are not arrows. [request] is non-null when this key, in the
     * current state, is a panel key with a hold action that would run its press action on a tap.
     */
    fun onKeyDown(
        arrow: LiveArrow?,
        repeatCount: Int,
        isLongPress: Boolean,
        request: LiveHoldRequest?
    ): LiveHoldVerdict {
        // Any other key going down abandons the pending press without acting.
        if (pending?.arrow != arrow) pending = null
        val isRepeat = repeatCount > 0 || isLongPress
        val current = pending
        if (current != null && isRepeat) {
            if (current.holdFired) return LiveHoldVerdict.Swallow
            pending = current.copy(holdFired = true)
            return LiveHoldVerdict.RunHold(current.request.hold)
        }
        // A fresh press. A pending press of the same key means its key-up was lost: start over.
        pending = null
        if (arrow == null || request == null) return LiveHoldVerdict.NotGated
        // Held into a gated state (for example, an overlay closed mid-hold): neither tap nor hold.
        if (isRepeat) return LiveHoldVerdict.Swallow
        pending = Pending(arrow, request, holdFired = false)
        return LiveHoldVerdict.Swallow
    }

    fun onKeyUp(arrow: LiveArrow?): LiveHoldVerdict {
        val current = pending
        if (current == null || current.arrow != arrow) return LiveHoldVerdict.NotGated
        pending = null
        return if (current.holdFired) LiveHoldVerdict.Swallow else LiveHoldVerdict.RunTap(current.request.tap)
    }

    /**
     * Drops a press whose tap has not run yet, for when an overlay, a modal or the controls appear
     * mid-press. A hold that already fired stays, so the rest of that hold is still swallowed.
     */
    fun cancelPendingTap() {
        if (pending?.holdFired == false) pending = null
    }
}
