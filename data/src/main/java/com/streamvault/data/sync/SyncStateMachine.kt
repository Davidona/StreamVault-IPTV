package com.streamvault.data.sync

import android.util.Log
import com.streamvault.domain.model.SyncState

/**
 * The single transition policy for provider sync status.
 *
 * A terminal status can only be replaced by a new run (Syncing), reset (Idle),
 * or another terminal value from the same run. A terminal-to-different-terminal
 * change is logged and the latest state wins; it must never throw into a sync run.
 */
internal class SyncStateMachine {
    fun transition(current: SyncState, requested: SyncState): SyncState {
        if (current is SyncState.Idle || current is SyncState.Syncing) {
            return requested
        }
        if (requested is SyncState.Idle || requested is SyncState.Syncing) {
            return requested
        }
        if (current::class != requested::class) {
            Log.w(
                "SyncStateMachine",
                "Terminal sync state changed: ${current::class.simpleName} -> ${requested::class.simpleName}"
            )
        }
        return requested
    }
}
