package com.streamvault.app.sync

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.streamvault.data.sync.progress.DriveWatchProgressSync
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveBackupSyncManager
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.sync.progress.WatchProgressSync
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import com.streamvault.feature.playback.api.PlaybackSurfaceRefreshPort
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps watch progress sync running without a button: history changes schedule a delayed upload, signing in
 * to Drive (or turning the switch on) pulls and then uploads once and keeps a background catch-up scheduled,
 * and progress that arrived from another device refreshes the Android TV surfaces.
 */
@Singleton
class WatchProgressSyncTrigger internal constructor(
    private val historyChanges: Flow<Unit>,
    private val active: Flow<Boolean>,
    private val remoteChangesApplied: Flow<Unit>,
    private val requestPush: (immediate: Boolean) -> Unit,
    private val requestPull: () -> Unit,
    private val setPeriodicPull: (enabled: Boolean) -> Unit,
    private val refreshSurfaces: suspend () -> Unit,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(
        history: PlaybackHistoryRepository,
        settings: WatchProgressSyncSettings,
        drive: DriveBackupSyncManager,
        sync: WatchProgressSync,
        driveSync: DriveWatchProgressSync,
        surfaces: PlaybackSurfaceRefreshPort,
    ) : this(
        historyChanges = history.syncableHistoryChanges,
        active = isActive(settings.enabled, drive.authState),
        remoteChangesApplied = driveSync.remoteChangesApplied,
        requestPush = sync::requestPush,
        // Signing in (or turning sync on) always pulls, even right after a foreground pull that ran signed out.
        requestPull = { sync.requestPull(force = true) },
        setPeriodicPull = driveSync::setPeriodicPull,
        refreshSurfaces = {
            surfaces.refreshWatchNext()
            surfaces.refreshRecommendations()
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val started = AtomicBoolean(false)

    @Volatile
    private var isActiveNow = false

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            active.distinctUntilChanged().collect { on ->
                isActiveNow = on
                // The background catch-up runs only while sync is in use; most installs never sign in to Drive.
                setPeriodicPull(on)
                if (on) {
                    requestPull()
                    requestPush(true)
                }
            }
        }
        scope.launch {
            historyChanges.collect { if (isActiveNow) requestPush(false) }
        }
        scope.launch {
            remoteChangesApplied.collect {
                try {
                    refreshSurfaces()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Surfaces refresh again on the next change; sync itself already succeeded.
                }
            }
        }
    }

    internal companion object {
        fun isActive(enabled: Flow<Boolean>, authState: Flow<DriveAuthState>): Flow<Boolean> =
            combine(enabled, authState.map { it is DriveAuthState.SignedIn }) { on, signedIn -> on && signedIn }
    }
}

/**
 * Pulls whenever the app comes to the front (the sync layer throttles it to once a minute), and uploads at once
 * when it leaves, so a change made just before picking up another device (a removal, a mark as watched) is there.
 */
internal class WatchProgressForegroundObserver(
    private val requestPull: () -> Unit,
    private val requestImmediatePush: () -> Unit,
) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) {
        requestPull()
    }

    override fun onStop(owner: LifecycleOwner) {
        requestImmediatePush()
    }
}
