package com.streamvault.domain.sync.progress

import com.streamvault.domain.model.Result
import kotlinx.coroutines.flow.Flow

/**
 * Device-local settings and state of watch progress sync. None of it is ever part of a configuration backup:
 * a second device restored from this device's backup must keep its own device id and its own choice.
 */
interface WatchProgressSyncSettings {
    /** The "Sync watch progress" switch. On by default; it only has an effect while signed in to Google Drive. */
    val enabled: Flow<Boolean>
    suspend fun setEnabled(enabled: Boolean)

    /** Time of the last successful upload or download, epoch milliseconds; null if it never ran. */
    val lastSyncedAtMs: Flow<Long?>
}

/** Shares this device's watch progress with the user's other devices through their Google Drive app folder. */
interface WatchProgressSync {
    /** Uploads this device's progress file. Succeeds without doing anything when sync is off or signed out. */
    suspend fun push(): Result<Unit>

    /** Reads the other devices' files and applies newer progress here. Returns the number of local rows changed. */
    suspend fun pull(): Result<Int>

    /**
     * Asks for an upload in the background: [immediate] after leaving the player or the app, otherwise
     * a delayed one that coalesces the regular progress saves during playback. Never blocks, and does nothing
     * while sync is off or signed out.
     */
    fun requestPush(immediate: Boolean)

    /**
     * Asks for a download in the background, for example when the app comes to the front. Never blocks, and
     * does nothing while sync is off or signed out.
     * Repeated requests within a minute are dropped unless [force] is set, which signing in and turning sync on
     * use: a pull that ran just before, while still signed out, must not hide the first real one.
     */
    fun requestPull(force: Boolean = false)
}
