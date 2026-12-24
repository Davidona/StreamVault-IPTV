package com.streamvault.player.timeshift

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import com.streamvault.player.R
import com.streamvault.player.getLocalizedPlayerString
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import com.streamvault.player.playback.applyUnsafeTlsBypass
import com.streamvault.player.playback.applyPlaybackTransportPolicy
import com.streamvault.player.playback.effectivePlaybackRequestProperties
import com.streamvault.player.playback.MediaMemoryBudget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal interface LiveTimeshiftManager {
    val state: StateFlow<LiveTimeshiftState>
    suspend fun startSession(streamInfo: StreamInfo, channelKey: String, config: TimeshiftConfig)
    suspend fun stopSession()
    suspend fun createSnapshot(): LiveTimeshiftSnapshot?

    /**
     * Releases replaced snapshots. [playing] is the snapshot the player was just prepared with: it and
     * any newer one are kept, even if a later [createSnapshot] has replaced it meanwhile. Null when
     * the player reads no snapshot.
     */
    suspend fun releaseRetiredSnapshots(playing: LiveTimeshiftSnapshot? = null)

    /** The player left [snapshot] (back to live): release its pins at the next [releaseRetiredSnapshots]. */
    suspend fun retireSnapshot(snapshot: LiveTimeshiftSnapshot)

    /** Total media duration appended to the active session since it started, including pruned media. */
    fun capturedTotalMs(): Long

    /** The live source the player is currently reading; MPEG-TS capture follows its byte tap. */
    fun updatePlaybackSource(streamInfo: StreamInfo)

    /**
     * False while the player shows a local rewind snapshot (no provider connection open), true when it
     * reads the live source. HLS capture reuses the player's loads while true and polls the provider
     * itself only while false.
     */
    fun setPlayerReadingLive(reading: Boolean) = Unit
    fun detachComponentCallbacks()
    suspend fun close()
}

internal data class DashSnapshotPlaylistSegment(
    val fileName: String,
    val durationMs: Long,
    val isInit: Boolean
)

internal suspend fun stopOwnedTimeshiftCapture(
    activeCall: AtomicReference<okhttp3.Call?>,
    captureJob: Job?,
    deleteSessionFiles: suspend () -> Unit
) {
    activeCall.get()?.cancel()
    captureJob?.cancel()
    activeCall.getAndSet(null)?.cancel()
    captureJob?.join()
    deleteSessionFiles()
}

/**
 * Copies the foreground player's MPEG-TS bytes into the timeshift buffer instead of opening a
 * second provider connection (single-connection Xtream lines drop one of two parallel streams).
 *
 * The loop re-attaches whenever the player's source closes or is replaced (reconnect, URL
 * renewal). While [attach] returns null nothing is captured; [onDetached] lets the caller close
 * the partial chunk so the gap is not counted as buffered media.
 */
internal suspend fun captureFromLivePlaybackTap(
    attach: () -> LivePlaybackByteTap.Capture?,
    onBytes: suspend (ByteArray) -> Unit,
    onDetached: suspend () -> Unit,
    attachPollMs: Long
) {
    while (true) {
        currentCoroutineContext().ensureActive()
        val capture = attach()
        if (capture == null) {
            delay(attachPollMs)
            continue
        }
        capture.use { source ->
            while (true) {
                val chunk = try {
                    source.readChunk()
                } catch (backpressure: IOException) {
                    // The writer fell behind the player; re-attach at the next packet boundary.
                    null
                } ?: break
                if (chunk.isNotEmpty()) onBytes(chunk)
            }
        }
        // The player's source closed or was replaced (reconnect, snapshot playback, zap).
        onDetached()
        delay(attachPollMs)
    }
}

/**
 * Substitutes a DASH SegmentTemplate identifier (`$Number$`, `$Time$`, ...) including the
 * printf-style width tag form such as `$Number%05d$`.
 */
internal fun substituteDashTemplateIdentifier(template: String, identifier: String, value: Long): String {
    val pattern = Regex("""\$""" + Regex.escape(identifier) + """(?:%0(\d+)d)?\$""")
    return pattern.replace(template) { match ->
        val width = match.groupValues[1].toIntOrNull()
        if (width != null) value.toString().padStart(width, '0') else value.toString()
    }
}

internal fun buildDashSnapshotPlaylist(
    targetDurationSeconds: Int,
    segments: List<DashSnapshotPlaylistSegment>
): String = buildString {
    appendLine("#EXTM3U")
    appendLine("#EXT-X-VERSION:7")
    appendLine("#EXT-X-TARGETDURATION:$targetDurationSeconds")
    appendLine("#EXT-X-MEDIA-SEQUENCE:0")
    // In order: an init entry (re)declares the EXT-X-MAP for the media segments after it.
    segments.forEach { segment ->
        if (segment.isInit) {
            appendLine("#EXT-X-MAP:URI=\"${segment.fileName}\"")
        } else {
            appendLine("#EXTINF:${"%.3f".format(Locale.US, segment.durationMs / 1000.0)},")
            appendLine(segment.fileName)
        }
    }
    appendLine("#EXT-X-ENDLIST")
}

internal class DefaultLiveTimeshiftManager internal constructor(
    private val context: Context,
    appOkHttpClient: OkHttpClient,
    private val livePlaybackByteTap: LivePlaybackByteTap,
    /**
     * True while a recording of this channel needs the provider line: it takes over when the player
     * leaves live, so rewind capture then opens no connection of its own.
     */
    private val isChannelRecording: (LivePlaybackIdentity) -> Boolean = { false },
    /** Told about a connection rewind opens itself, so the connection limit counts it. */
    private val liveSessions: LivePlaybackSessionRegistry? = null,
    private val isPlayerPlaying: () -> Boolean = { false },
    private val retryPolicy: TimeshiftCaptureRetryPolicy = TimeshiftCaptureRetryPolicy(),
    /**
     * Monotonic clock for chunk duration, rotation, window trimming and throttling. Wall-clock changes (NTP sync,
     * DVB TDT) must never affect them. Injectable for tests.
     */
    private val monotonicClockMs: () -> Long
) : LiveTimeshiftManager, ComponentCallbacks2 {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        appOkHttpClient: OkHttpClient,
        livePlaybackByteTap: LivePlaybackByteTap
    ) : this(context, appOkHttpClient, livePlaybackByteTap, monotonicClockMs = { SystemClock.elapsedRealtime() })

    // Rewind capture downloads live media; keep it out of the app's HTTP disk cache.
    private val okHttpClient: OkHttpClient = appOkHttpClient.newBuilder().cache(null).build()
    private val unsafeOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .applyUnsafeTlsBypass()
            .build()
    }
    private val proxiedClients = ConcurrentHashMap<String, OkHttpClient>()

    /** When the app left the screen, or null while it is on it. */
    @Volatile private var hiddenSinceMs: Long? = null
    private val screenReturnCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            hiddenSinceMs = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    init {
        context.registerComponentCallbacks(this)
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(screenReturnCallbacks)
    }

    /**
     * A player left paused in the background stops downloading after a while and keeps what it has.
     * Background playback keeps capturing, also behind live.
     */
    private fun isLeftPausedInBackground(): Boolean {
        val since = hiddenSinceMs ?: return false
        return monotonicClockMs() - since >= BACKGROUND_PAUSED_CAPTURE_MS && !isPlayerPlaying()
    }

    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && hiddenSinceMs == null) {
            hiddenSinceMs = monotonicClockMs()
        }
        // Not ">= RUNNING_CRITICAL": UI_HIDDEN and BACKGROUND are higher numbers, and only say that
        // the app left the screen.
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            releaseMemoryBuffer()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    /** Android 14 and later send no RUNNING or COMPLETE trim levels; this is still delivered. */
    override fun onLowMemory() = releaseMemoryBuffer()

    private fun releaseMemoryBuffer() {
        scope.launch {
            mutex.withLock {
                val session = activeSession ?: return@withLock
                if (session.backend == LiveTimeshiftBackend.MEMORY) {
                    stopSessionLocked()
                    _state.value = _state.value.copy(
                        status = LiveTimeshiftStatus.FAILED,
                        message = text(R.string.player_timeshift_low_memory),
                        bufferReleased = true
                    )
                }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    /** One snapshot at a time, so each new one finds the one before it. Taken before [mutex]. */
    private val snapshotCreationMutex = Mutex()
    private val _state = MutableStateFlow(LiveTimeshiftState())
    override val state: StateFlow<LiveTimeshiftState> = _state.asStateFlow()
    private val diskManager = TimeshiftDiskManager(context)

    /** User-visible state messages are localized; log text stays English. */
    private fun text(@StringRes id: Int, vararg args: Any): String = context.getLocalizedPlayerString(id, *args)

    @Volatile private var activeSession: Session? = null
    @Volatile private var playbackSource: StreamInfo? = null
    @Volatile private var playerReadingLive: Boolean = true
    private val retiredSnapshots = ArrayDeque<SnapshotLease>()
    private var closed = false
    private val callbacksRegistered = AtomicBoolean(true)

    override suspend fun startSession(streamInfo: StreamInfo, channelKey: String, config: TimeshiftConfig) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (closed) return@withLock
                stopSessionLocked()
                playbackSource = streamInfo
                if (!config.enabled) {
                    _state.value = LiveTimeshiftState(enabled = false, status = LiveTimeshiftStatus.DISABLED)
                    return@withLock
                }
                val support = determineSupport(streamInfo)
                if (!support.supported) {
                    _state.value = LiveTimeshiftState(
                        enabled = true,
                        supported = false,
                        status = LiveTimeshiftStatus.UNSUPPORTED,
                        message = support.reason
                    )
                    return@withLock
                }
                val sessionRoot = context.cacheDir?.takeIf {
                    (it.exists() || it.mkdirs()) && it.canWrite()
                } ?: run {
                    _state.value = LiveTimeshiftState(
                        enabled = true,
                        supported = false,
                        status = LiveTimeshiftStatus.FAILED,
                        message = text(R.string.player_timeshift_storage_unavailable)
                    )
                    return@withLock
                }
                val sessionDir = File(
                    sessionRoot,
                    "timeshift/${channelKey.hashCode()}-${System.currentTimeMillis()}"
                ).apply { mkdirs() }

                // Crash-safe cleanup: delete all stale timeshift dirs from previous crashes/exits.
                diskManager.cleanupStaleDirectories(activeSessionDir = sessionDir)

                val backend = chooseBackend(config)
                if (backend == null) {
                    sessionDir.deleteRecursively()
                    _state.value = LiveTimeshiftState(
                        enabled = true,
                        supported = false,
                        status = LiveTimeshiftStatus.FAILED,
                        message = backendUnavailableMessage(config.backendPreference)
                    )
                    return@withLock
                }

                // Global budget guard: evict LRU stale dirs if needed, then hard-fail if still over.
                if (backend == LiveTimeshiftBackend.DISK && !diskManager.isWithinBudget()) {
                    diskManager.evictLruUntilWithinBudget(activeSessionDir = sessionDir)
                    if (!diskManager.isWithinBudget()) {
                        sessionDir.deleteRecursively()
                        _state.value = LiveTimeshiftState(
                            enabled = true,
                            supported = false,
                            status = LiveTimeshiftStatus.FAILED,
                            message = text(
                                R.string.player_timeshift_not_enough_storage,
                                diskManager.maxBudgetBytes / (1024 * 1024 * 1024)
                            )
                        )
                        return@withLock
                    }
                }
                val session = when (support.streamType) {
                    StreamType.HLS -> HlsSession(streamInfo, config, backend, sessionDir)
                    StreamType.DASH -> DashSession(streamInfo, config, backend, sessionDir)
                    StreamType.SMOOTH_STREAMING,
                    StreamType.MPEG_TS,
                    StreamType.PROGRESSIVE,
                    StreamType.UNKNOWN -> ProgressiveSession(streamInfo, config, backend, sessionDir)
                    StreamType.RTSP -> null
                }
                if (session == null) {
                    _state.value = LiveTimeshiftState(
                        enabled = true,
                        supported = false,
                        status = LiveTimeshiftStatus.UNSUPPORTED,
                        message = text(R.string.player_timeshift_stream_unsupported)
                    )
                    return@withLock
                }
                activeSession = session
                _state.value = LiveTimeshiftState(
                    enabled = true,
                    supported = true,
                    backend = backend,
                    status = LiveTimeshiftStatus.PREPARING,
                    message = text(R.string.player_timeshift_preparing)
                )
                // Started only once the job is set: a request made without it would be cancelled at once.
                val job = scope.launch(start = CoroutineStart.LAZY) { captureWithRetries(session) }
                session.job = job
                job.start()
            }
        }
    }

    /**
     * Runs the session's capture, and starts it again a few times after a failure. The buffer and its
     * snapshots are kept, and the state stays FAILED until a new run has captured something.
     * Stopping the session cancels the wait.
     */
    private suspend fun captureWithRetries(session: Session) {
        var retries = 0
        while (true) {
            val capturedBeforeMs = session.capturedTotalMs
            try {
                session.capture()
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                currentCoroutineContext().ensureActive()
                // The message can carry the stream URL.
                Log.w("LiveTimeshift", "Local live rewind capture failed: ${t.javaClass.simpleName}")
                _state.value = _state.value.copy(
                    enabled = true,
                    supported = true,
                    backend = session.backend,
                    status = LiveTimeshiftStatus.FAILED,
                    message = text(R.string.player_timeshift_failed)
                )
                session.releaseProviderConnection()
                if (session.capturedTotalMs - capturedBeforeMs >= retryPolicy.healthyCaptureMs) retries = 0
                val waitMs = retryPolicy.delaysMs.getOrNull(retries) ?: return
                if (!isWorthRetrying(t, session)) return
                retries++
                delay(waitMs)
                while (isRetryBlocked(session)) delay(retryPolicy.blockedRecheckMs)
            } finally {
                session.releaseProviderConnection()
            }
        }
    }

    /** False for failures that would only repeat: no memory, no storage, or a format we cannot capture. */
    private fun isWorthRetrying(error: Throwable, session: Session): Boolean {
        if (error !is Exception || error is TimeshiftUnsupportedFormatException) return false
        if (generateSequence<Throwable>(error) { it.cause }.any { it.message?.contains("ENOSPC") == true }) return false
        if (!session.sessionDir.isDirectory) return false
        return session.backend != LiveTimeshiftBackend.DISK ||
            runCatching { usableTimeshiftDiskBytes() >= MIN_FREE_DISK_BYTES }.getOrDefault(false)
    }

    /**
     * A retry waits while the app is left paused in the background. DASH always reads on its own
     * connection, so it also waits while a recording of the channel needs the provider.
     */
    private fun isRetryBlocked(session: Session): Boolean =
        isLeftPausedInBackground() ||
            session is DashSession && session.streamInfo.livePlaybackIdentity?.let(isChannelRecording) == true

    override suspend fun stopSession() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                stopSessionLocked()
                _state.value = LiveTimeshiftState(enabled = false, status = LiveTimeshiftStatus.DISABLED)
            }
        }
    }

    override suspend fun close() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (closed) return@withLock
                closed = true
                stopSessionLocked()
                _state.value = LiveTimeshiftState(enabled = false, status = LiveTimeshiftStatus.DISABLED)
            }
            detachComponentCallbacks()
            scope.coroutineContext[Job]?.cancel()
        }
    }

    override fun detachComponentCallbacks() {
        if (callbacksRegistered.compareAndSet(true, false)) {
            context.unregisterComponentCallbacks(this)
            (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(screenReturnCallbacks)
        }
    }

    override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
        return withContext(Dispatchers.IO) {
            snapshotCreationMutex.withLock {
                // File I/O runs outside the outer mutex so startSession/stopSession are not blocked
                // for hundreds of milliseconds.
                val session = mutex.withLock { activeSession } ?: return@withLock null
                val lease = session.writeSnapshot() ?: return@withLock null
                // The old snapshot is retired only once the new one exists: the player may still read it.
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (activeSession !== session) {
                            lease.release()
                            null
                        } else {
                            session.activeSnapshot?.let { retiredSnapshots.addLast(it) }
                            session.activeSnapshot = lease
                            lease.snapshot
                        }
                    }
                }
            }
        }
    }

    override fun capturedTotalMs(): Long = activeSession?.capturedTotalMs ?: 0L

    override fun updatePlaybackSource(streamInfo: StreamInfo) {
        playbackSource = streamInfo
    }

    override fun setPlayerReadingLive(reading: Boolean) {
        if (playerReadingLive == reading) return
        playerReadingLive = reading
        if (reading) activeSession?.releaseProviderConnection()
        activeSession?.onPlayerReadingLiveChanged(reading)
    }

    override suspend fun releaseRetiredSnapshots(playing: LiveTimeshiftSnapshot?) {
        withContext(Dispatchers.IO) {
            // Grab the list under the mutex, then release it before the potentially slow
            // deleteRecursively() calls so startSession/stopSession are not blocked.
            val leases = mutex.withLock {
                // Retired in the order they were made: only those older than the playing one are unused.
                val playingAt = retiredSnapshots.indexOfFirst { it.snapshot.url == playing?.url }
                val unused = if (playingAt >= 0) playingAt else retiredSnapshots.size
                List(unused) { retiredSnapshots.removeFirst() }
            }
            leases.forEach { it.release() }
        }
    }

    override suspend fun retireSnapshot(snapshot: LiveTimeshiftSnapshot) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val session = activeSession ?: return@withLock
                // Only the snapshot the player left: a newer one may already be active.
                val lease = session.activeSnapshot?.takeIf { it.snapshot.url == snapshot.url } ?: return@withLock
                session.activeSnapshot = null
                retiredSnapshots.addLast(lease)
            }
        }
    }

    private suspend fun stopSessionLocked() {
        retiredSnapshots.forEach { it.release() }
        retiredSnapshots.clear()
        activeSession?.activeSnapshot?.release()
        activeSession?.stop()
        activeSession = null
    }

    private fun chooseBackend(config: TimeshiftConfig): LiveTimeshiftBackend? =
        resolveLiveTimeshiftBackend(
            preference = config.backendPreference,
            snapshotStorageAvailable = isSnapshotStorageAvailableForTimeshift(),
            diskStorageAvailable = isDiskStorageAvailableForTimeshift()
        )

    private fun backendUnavailableMessage(preference: TimeshiftBackendPreference): String = when (preference) {
        TimeshiftBackendPreference.STORAGE ->
            text(R.string.player_timeshift_storage_backend_unavailable)

        TimeshiftBackendPreference.AUTOMATIC,
        TimeshiftBackendPreference.MEMORY ->
            text(R.string.player_timeshift_storage_unavailable)
    }

    private fun isSnapshotStorageAvailableForTimeshift(): Boolean {
        return try {
            context.cacheDir?.takeIf { (it.exists() || it.mkdirs()) && it.canWrite() } != null
        } catch (_: Throwable) {
            false
        }
    }

    private fun isDiskStorageAvailableForTimeshift(): Boolean {
        if (!isSnapshotStorageAvailableForTimeshift()) return false
        return try {
            usableTimeshiftDiskBytes() >= MIN_FREE_DISK_BYTES &&
                diskManager.isWithinBudget()
        } catch (_: Throwable) {
            false
        }
    }

    // The rolling cache budgets already-free bytes and prunes its own oldest segments.
    @SuppressLint("UsableSpace")
    private fun usableTimeshiftDiskBytes(): Long = context.cacheDir.usableSpace

    private fun determineSupport(streamInfo: StreamInfo): SupportResult {
        if (streamInfo.drmInfo != null) {
            return SupportResult(false, text(R.string.player_timeshift_drm_unsupported), streamInfo.streamType)
        }
        val type = inferType(streamInfo)
        return when (type) {
            StreamType.RTSP -> SupportResult(false, text(R.string.player_timeshift_rtsp_unsupported), type)
            StreamType.SMOOTH_STREAMING -> SupportResult(false, text(R.string.player_timeshift_smooth_unsupported), type)
            else -> SupportResult(true, null, type)
        }
    }

    private fun inferType(streamInfo: StreamInfo): StreamType {
        if (streamInfo.streamType != StreamType.UNKNOWN) return streamInfo.streamType
        val url = streamInfo.url.lowercase(Locale.ROOT)
        return when {
            url.endsWith(".m3u8") -> StreamType.HLS
            url.endsWith(".mpd") -> StreamType.DASH
            url.contains(".isml/manifest") || url.contains(".ism/manifest") || url.endsWith(".ism") || url.endsWith(".isml") ->
                StreamType.SMOOTH_STREAMING
            url.endsWith(".ts") -> StreamType.MPEG_TS
            url.startsWith("rtsp") -> StreamType.RTSP
            url.startsWith("udp://") || url.startsWith("rtp://") -> StreamType.MPEG_TS
            else -> StreamType.PROGRESSIVE
        }
    }

    private inner class SupportResult(
        val supported: Boolean,
        val reason: String?,
        val streamType: StreamType
    )

    /**
     * A snapshot pins the window items it plays (no bytes are copied); its directory only holds the
     * generated playlist or concat manifest. [release] deletes that directory and drops the pins,
     * which lets files the rolling window pruned meanwhile be deleted.
     */
    private class SnapshotLease(
        val snapshot: LiveTimeshiftSnapshot,
        val dir: File,
        private val releasePins: () -> Unit
    ) {
        private val released = AtomicBoolean(false)

        fun release() {
            if (!released.compareAndSet(false, true)) return
            releasePins()
            dir.deleteRecursively()
        }
    }

    private abstract inner class Session(
        val streamInfo: StreamInfo,
        val config: TimeshiftConfig,
        val backend: LiveTimeshiftBackend,
        val sessionDir: File
    ) {
        var job: Job? = null
        @Volatile var activeSnapshot: SnapshotLease? = null
        /** Monotonic total of appended media (includes pruned media). */
        @Volatile var capturedTotalMs: Long = 0L
        val effectiveDepthMs: Long = config.effectiveDepthMs(backend)
        protected val sequence = AtomicLong(0L)
        protected val stateStartMs = monotonicClockMs()
        private val activeCall = AtomicReference<okhttp3.Call?>()
        protected val references = TimeshiftFileReferences()

        /**
         * Rolling-window byte budget. Over budget the oldest media is pruned; capture never stops
         * for budget reasons. Disk: the global budget, limited by free space (see
         * [timeshiftWindowByteBudget]). Memory: half of the shared media-memory pool ([MediaMemoryBudget]).
         */
        val windowByteBudget: Long = if (backend == LiveTimeshiftBackend.DISK) {
            timeshiftWindowByteBudget(
                globalBudgetBytes = diskManager.maxBudgetBytes,
                usableSpaceBytes = runCatching { usableTimeshiftDiskBytes() }.getOrDefault(0L),
                minFreeBytes = MIN_FREE_DISK_BYTES
            )
        } else {
            MediaMemoryBudget.memoryTimeshiftBytes(Runtime.getRuntime().maxMemory())
        }
        @Volatile private var lastFreeSpaceCheckMs = 0L

        abstract suspend fun capture()
        abstract suspend fun createSnapshot(): SnapshotLease?

        /**
         * Held while a snapshot is written and while [stop] deletes the session files. Capture never
         * takes it, so writing a snapshot does not stall the live writer.
         */
        private val snapshotMutex = Mutex()
        @Volatile private var stopped = false
        /** Undoes the pins and directories of the snapshot being written, guarded by [snapshotMutex]. */
        private val snapshotRollback = mutableListOf<() -> Unit>()

        /**
         * [createSnapshot], but a failed write (full or unwritable storage) leaves nothing behind and
         * returns null. Also null once the session is stopping: its files are about to be deleted.
         */
        suspend fun writeSnapshot(): SnapshotLease? = snapshotMutex.withLock {
            if (stopped) return@withLock null
            try {
                createSnapshot().takeUnless { stopped }
            } catch (cancelled: CancellationException) {
                snapshotRollback.forEach { it() }
                throw cancelled
            } catch (error: Exception) {
                snapshotRollback.forEach { it() }
                // The message would carry local paths.
                Log.w("LiveTimeshift", "Live rewind snapshot failed: ${error.javaClass.simpleName}")
                null
            } finally {
                snapshotRollback.clear()
            }
        }

        /**
         * Registers the channel as playing while rewind reads it on its own connection. The player's
         * registration wins. It stays "shareable": a recording of this channel is not refused,
         * because capture stops as soon as one runs.
         */
        protected fun holdProviderConnection(identity: LivePlaybackIdentity) {
            liveSessions?.registerIfIdle(this, LivePlaybackSession(identity, (playbackSource ?: streamInfo).url))
            // The player may be taking the provider back right now.
            if (playerReadingLive) releaseProviderConnection()
        }

        fun releaseProviderConnection() {
            liveSessions?.clear(this)
        }

        /** See [LiveTimeshiftManager.setPlayerReadingLive]. */
        open fun onPlayerReadingLiveChanged(reading: Boolean) = Unit

        protected fun cancelActiveCall() {
            activeCall.get()?.cancel()
        }

        open suspend fun stop() {
            stopped = true
            stopOwnedTimeshiftCapture(activeCall, job) {
                snapshotMutex.withLock { sessionDir.deleteRecursively() }
            }
            releaseProviderConnection()
        }

        protected fun makeRequest(url: String, byteRange: HlsByteRange? = null) = Request.Builder().url(url).apply {
            streamInfo.userAgent?.takeIf { it.isNotBlank() }?.let { header("User-Agent", it) }
            streamInfo.headers.forEach { (key, value) -> header(key, value) }
            byteRange?.let { header("Range", it.rangeHeader) }
        }.build()

        protected fun trackCall(request: Request): okhttp3.Call {
            val call = httpClientFor(streamInfo).newCall(request)
            activeCall.set(call)
            if (job?.isActive != true) {
                activeCall.compareAndSet(call, null)
                call.cancel()
            }
            return call
        }

        private fun httpClientFor(streamInfo: StreamInfo): OkHttpClient {
            val proxy = streamInfo.httpProxy()
            if (proxy == null && streamInfo.playbackTransportPolicy == null) {
                return if (streamInfo.allowInvalidSsl) unsafeOkHttpClient else okHttpClient
            }
            val key = buildString {
                append(streamInfo.playbackTransportPolicy)
                append(':')
                append(streamInfo.allowInvalidSsl)
                append(':')
                append(streamInfo.proxyHost.trim())
                append(':')
                append(streamInfo.proxyPort)
            }
            return proxiedClients.computeIfAbsent(key) {
                val transportPolicy = streamInfo.playbackTransportPolicy
                val builder = when {
                    transportPolicy != null ->
                        okHttpClient.newBuilder()
                            .applyPlaybackTransportPolicy(transportPolicy)
                    streamInfo.allowInvalidSsl ->
                        okHttpClient.newBuilder().applyUnsafeTlsBypass()
                    else -> okHttpClient.newBuilder()
                }
                proxy?.let(builder::proxy)
                builder.build()
            }
        }

        private fun StreamInfo.httpProxy(): Proxy? {
            val host = proxyHost.trim().takeIf { it.isNotBlank() } ?: return null
            val port = proxyPort ?: return null
            return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
        }

        protected fun clearTrackedCall(call: okhttp3.Call) {
            activeCall.compareAndSet(call, null)
        }

        protected fun <T> executeRequest(request: Request, block: (Response) -> T): T {
            val call = trackCall(request)
            return try {
                call.execute().use(block)
            } finally {
                clearTrackedCall(call)
            }
        }

        protected fun fetchText(url: String): String {
            return executeRequest(makeRequest(url)) { response ->
                if (!response.isSuccessful) throw IOException("Timeshift playlist failed with HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
        }

        /** Downloads [url] (or its [byteRange]) to [target]; returns the bytes written. */
        protected fun downloadToFile(url: String, target: File, byteRange: HlsByteRange? = null): Long {
            return executeRequest(makeRequest(url, byteRange)) { response ->
                if (!response.isSuccessful) throw IOException("Timeshift segment failed with HTTP ${response.code}")
                val body = response.body ?: throw IOException("Timeshift segment returned an empty body")
                body.byteStream().use { input ->
                    target.outputStream().buffered().use { output ->
                        copyRange(input, output, if (response.code == 200) byteRange else null)
                    }
                }
            }
        }

        protected fun downloadBytes(url: String, byteRange: HlsByteRange? = null): ByteArray {
            return executeRequest(makeRequest(url, byteRange)) { response ->
                if (!response.isSuccessful) throw IOException("Timeshift segment failed with HTTP ${response.code}")
                val body = response.body ?: return@executeRequest ByteArray(0)
                val output = ByteArrayOutputStream()
                body.byteStream().use { input -> copyRange(input, output, if (response.code == 200) byteRange else null) }
                output.toByteArray()
            }
        }

        /** Copies [input]; when the server ignored the Range header (HTTP 200), cuts [ignoredRange] out locally. */
        private fun copyRange(input: java.io.InputStream, output: java.io.OutputStream, ignoredRange: HlsByteRange?): Long {
            if (ignoredRange == null) return input.copyTo(output, bufferSize = PROGRESSIVE_READ_BUFFER_SIZE)
            var toSkip = ignoredRange.offset
            while (toSkip > 0L) {
                val skipped = input.skip(toSkip)
                if (skipped <= 0L) {
                    if (input.read() < 0) throw IOException("Timeshift segment shorter than its byte range")
                    toSkip--
                } else {
                    toSkip -= skipped
                }
            }
            var remaining = ignoredRange.length
            val buffer = ByteArray(PROGRESSIVE_READ_BUFFER_SIZE)
            while (remaining > 0L) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
            return ignoredRange.length - remaining
        }

        // Wall-clock on purpose: bufferStartMs/bufferEndMs are displayed as clock times, not used for durations.
        protected fun updateWindow(windowDurationMs: Long, message: String? = null) {
            val now = System.currentTimeMillis()
            _state.value = _state.value.copy(
                enabled = true,
                supported = true,
                backend = backend,
                status = if (windowDurationMs > 0L) LiveTimeshiftStatus.LIVE else LiveTimeshiftStatus.PREPARING,
                bufferStartMs = (now - windowDurationMs).coerceAtLeast(0L),
                bufferEndMs = now,
                liveEdgePositionMs = windowDurationMs,
                bufferedDurationMs = windowDurationMs,
                currentOffsetFromLiveMs = 0L,
                message = message ?: if (windowDurationMs > 0L) {
                    text(R.string.player_timeshift_ready)
                } else {
                    text(R.string.player_timeshift_preparing)
                }
            )
        }

        protected fun resolveRelativeUrl(baseUrl: String, value: String): String {
            return runCatching { URI(baseUrl).resolve(value).toString() }.getOrDefault(value)
        }

        /**
         * Low free disk prunes the oldest media instead of failing capture. Pinned (snapshot) files
         * are only deleted once their snapshot retires. Checked at most once per second.
         */
        protected fun <T : TimeshiftWindowItem> pruneForFreeDisk(window: TimeshiftRollingWindow<T>) {
            if (backend != LiveTimeshiftBackend.DISK) return
            val now = monotonicClockMs()
            if (lastFreeSpaceCheckMs != 0L && now - lastFreeSpaceCheckMs < FREE_SPACE_CHECK_INTERVAL_MS) return
            lastFreeSpaceCheckMs = now
            var freeSpace = runCatching { usableTimeshiftDiskBytes() }.getOrDefault(Long.MAX_VALUE)
            while (freeSpace < MIN_FREE_DISK_BYTES) {
                val evicted = window.evictOldest() ?: break
                freeSpace += evicted.sizeBytes
            }
        }

        /**
         * Pins the current window for a snapshot. Memory-backend payloads are spilled to a file once
         * (later snapshots reuse it); disk-backend items are referenced in place.
         */
        protected fun <T : TimeshiftMediaItem> leaseWindow(
            window: TimeshiftRollingWindow<T>,
            extensionOf: (T) -> String
        ): TimeshiftWindowLease<T>? {
            val lease = window.lease() ?: return null
            snapshotRollback += { window.release(lease) }
            lease.items.forEach { item ->
                if (item.file != null) return@forEach
                val payload = item.payload ?: return@forEach
                val spilled = File(sessionDir, "spill-${item.id}.${extensionOf(item)}")
                try {
                    spilled.writeBytes(payload)
                } catch (error: IOException) {
                    spilled.delete()
                    throw error
                }
                window.pinSpilledFile(
                    lease = lease,
                    item = item,
                    spilled = spilled,
                    currentFile = { it.file },
                    attach = { target, file -> target.attachSpilledFile(file) }
                )
            }
            return lease
        }

        protected fun newSnapshotDir(): File =
            File(sessionDir, "snapshot-${sequence.incrementAndGet()}").apply {
                mkdirs()
                snapshotRollback += { deleteRecursively() }
            }
    }

    private class ProgressiveChunk(
        id: Long,
        durationMs: Long,
        sizeBytes: Long,
        file: File?,
        payload: ByteArray?
    ) : TimeshiftMediaItem(id, durationMs, sizeBytes, file, payload)

    private inner class ProgressiveSession(
        streamInfo: StreamInfo,
        config: TimeshiftConfig,
        backend: LiveTimeshiftBackend,
        sessionDir: File
    ) : Session(streamInfo, config, backend, sessionDir) {

        private val window = TimeshiftRollingWindow<ProgressiveChunk>(effectiveDepthMs, windowByteBudget, references)
        /** Re-bases timestamps after each connection join so the concatenated snapshot stays continuous. */
        private val continuity = TsTimestampContinuity()
        /** Captured total at the last snapshot: a player that stays paused stops at one window depth. */
        @Volatile private var awayFromMs = 0L
        private var awayFailures = 0
        private var awayRetryAtMs = 0L

        override fun onPlayerReadingLiveChanged(reading: Boolean) {
            // The player is about to reconnect to the provider: drop our own request so the two never overlap.
            if (reading && streamInfo.livePlaybackIdentity != null) cancelActiveCall()
        }

        override suspend fun capture() {
            val identity = streamInfo.livePlaybackIdentity
                ?.takeIf { streamInfo.playbackContentKind == PlaybackContentKind.LIVE }
            if (identity != null) {
                captureFromPlayback(identity)
            } else {
                // Without a playback identity the player publishes no byte tap for this source.
                captureFromOwnConnection()
            }
        }

        private suspend fun captureFromPlayback(identity: LivePlaybackIdentity) {
            // After a failed run the next bytes come from another connection: their timestamps restart.
            continuity.markJoin()
            var current: ActiveProgressiveChunk? = null
            captureFromLivePlaybackTap(
                attach = {
                    val source = playbackSource ?: streamInfo
                    val headers = effectivePlaybackRequestProperties(source.headers, source.userAgent)
                    livePlaybackByteTap.attach(identity, livePlaybackRequestFingerprint(source.url, headers))
                        ?: pausedConnection(identity, source.url, headers)
                },
                onBytes = { bytes ->
                    val packets = continuity.process(bytes)
                    if (packets.isNotEmpty()) {
                        val active = current ?: createChunk().also { current = it }
                        active.write(packets, packets.size)
                        if (monotonicClockMs() - active.startedAtMs >= PROGRESSIVE_CHUNK_MS) {
                            finalizeChunk(active)
                            current = null
                        }
                    }
                },
                onDetached = {
                    // The next attach is a different connection: its timestamps restart.
                    continuity.markJoin()
                    current?.let { active ->
                        current = null
                        if (active.bytesWritten > 0L) finalizeChunk(active)
                    }
                },
                attachPollMs = PLAYBACK_TAP_ATTACH_POLL_MS
            )
        }

        /**
         * The player shows a snapshot, so it holds no provider connection and publishes no bytes:
         * this one is read instead until the player goes back to live. Null while that is not wanted.
         */
        private fun pausedConnection(
            identity: LivePlaybackIdentity,
            url: String,
            headers: Map<String, String>
        ): LivePlaybackByteTap.Capture? {
            if (playerReadingLive) {
                awayFailures = 0
                awayRetryAtMs = 0L
                return null
            }
            if (!mayReadWhilePaused(identity) || awayFailures > MAX_PROGRESSIVE_RETRIES) {
                releaseProviderConnection()
                return null
            }
            if (monotonicClockMs() < awayRetryAtMs) return null
            return PausedConnection(identity, url, headers)
        }

        private fun mayReadWhilePaused(identity: LivePlaybackIdentity): Boolean =
            !playerReadingLive && !isChannelRecording(identity) && !isLeftPausedInBackground() &&
                window.capturedTotalMs - awayFromMs < effectiveDepthMs

        /** Failures only end this capture attempt; the buffer and the rewind session stay usable. */
        private inner class PausedConnection(
            private val identity: LivePlaybackIdentity,
            private val url: String,
            private val headers: Map<String, String>
        ) : LivePlaybackByteTap.Capture {
            private var call: okhttp3.Call? = null
            private var response: Response? = null
            private val buffer = ByteArray(PROGRESSIVE_READ_BUFFER_SIZE)
            private var receivedBytes = false

            override suspend fun readChunk(): ByteArray? {
                currentCoroutineContext().ensureActive()
                if (!mayReadWhilePaused(identity)) return null
                holdProviderConnection(identity)
                return try {
                    val input = (response ?: open()).body?.byteStream() ?: return null
                    val read = input.read(buffer)
                    if (read <= 0) return null
                    receivedBytes = true
                    buffer.copyOf(read)
                } catch (error: Exception) {
                    // The message would carry the stream URL.
                    Log.w("LiveTimeshift", "Live rewind capture while paused failed: ${error.javaClass.simpleName}")
                    null
                }
            }

            private fun open(): Response {
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (key, value) -> header(key, value) }
                }.build()
                val opened = trackCall(request)
                call = opened
                // The player may have gone back to live before the call was tracked.
                if (playerReadingLive) opened.cancel()
                val result = opened.execute()
                response = result
                if (!result.isSuccessful) throw IOException("Timeshift stream failed with HTTP ${result.code}")
                return result
            }

            override fun close() {
                val opened = call ?: return
                opened.cancel()
                response?.close()
                clearTrackedCall(opened)
                if (receivedBytes) {
                    awayFailures = 0
                    awayRetryAtMs = monotonicClockMs() + PROGRESSIVE_EOF_RECONNECT_DELAY_MS
                } else if (!playerReadingLive) {
                    awayFailures++
                    awayRetryAtMs = monotonicClockMs() +
                        (1_000L shl (awayFailures - 1).coerceAtMost(5)).coerceAtMost(MAX_RETRY_DELAY_MS)
                }
            }
        }

        private suspend fun captureFromOwnConnection() {
            var retryDelay = 1_000L
            var retryCount = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                var receivedBytes = false
                continuity.markJoin()
                try {
                    val request = makeRequest(streamInfo.url)
                    val call = trackCall(request)
                    try {
                        call.execute().use { response ->
                            if (!response.isSuccessful) throw IOException("Timeshift stream failed with HTTP ${response.code}")
                            val input = response.body?.byteStream() ?: throw IOException("Timeshift stream returned an empty body")
                            input.use { source ->
                                var current = createChunk()
                                val buffer = ByteArray(PROGRESSIVE_READ_BUFFER_SIZE)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = source.read(buffer)
                                    if (read <= 0) break
                                    if (!receivedBytes) {
                                        // Only a connection that delivered data resets the failure budget.
                                        receivedBytes = true
                                        retryDelay = 1_000L
                                        retryCount = 0
                                    }
                                    val packets = continuity.process(buffer, read)
                                    if (packets.isNotEmpty()) current.write(packets, packets.size)
                                    if (monotonicClockMs() - current.startedAtMs >= PROGRESSIVE_CHUNK_MS) {
                                        finalizeChunk(current)
                                        current = createChunk()
                                    }
                                }
                                if (current.bytesWritten > 0L) {
                                    finalizeChunk(current)
                                }
                            }
                        }
                    } finally {
                        clearTrackedCall(call)
                    }
                    // Live servers routinely close the socket cleanly; a live source never really ends, so
                    // reconnect instead of silently freezing the rewind window. An empty response counts as a failure.
                    if (!receivedBytes) throw IOException("Timeshift stream ended without data")
                    delay(PROGRESSIVE_EOF_RECONNECT_DELAY_MS)
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
                    retryCount++
                    if (retryCount > retryPolicy.maxConsecutiveErrors) throw t
                    delay(retryDelay)
                    retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                }
            }
        }

        /**
         * The snapshot is a concat manifest over the live chunk files (read back by
         * [TimeshiftConcatDataSource] as one continuous TS stream), not a copy of them.
         */
        override suspend fun createSnapshot(): SnapshotLease? {
            awayFromMs = window.capturedTotalMs
            val lease = leaseWindow(window) { "ts" } ?: return null
            val snapshotDir = newSnapshotDir()
            val manifest = File(snapshotDir, "buffer$TIMESHIFT_CONCAT_SUFFIX")
            val parts = lease.items.mapNotNull { chunk ->
                chunk.file?.let { TimeshiftConcatPart(it, chunk.sizeBytes) }
            }
            manifest.writeText(buildTimeshiftConcatManifest(parts))
            val url = manifest.toURI().toString()
            val snapshot = LiveTimeshiftSnapshot(
                url = url,
                durationMs = lease.durationMs,
                backend = backend,
                capturedEndMs = lease.capturedEndMs
            )
            return SnapshotLease(snapshot, snapshotDir) { window.release(lease) }
        }

        private fun createChunk(): ActiveProgressiveChunk {
            val id = sequence.incrementAndGet()
            val targetFile = if (backend == LiveTimeshiftBackend.DISK) {
                File(sessionDir, "chunk-$id.ts")
            } else {
                null
            }
            return ActiveProgressiveChunk(
                id = id,
                startedAtMs = monotonicClockMs(),
                file = targetFile
            )
        }

        private fun finalizeChunk(active: ActiveProgressiveChunk) {
            val output = active.output ?: return  // never written — nothing to finalize
            try {
                output.flush()
                output.close()
            } catch (error: IOException) {
                // A buffered stream often reports ENOSPC only on flush: drop the chunk without leaking it.
                active.abort()
                throw error
            }
            val endedAtMs = monotonicClockMs()
            val chunk = ProgressiveChunk(
                id = active.id,
                durationMs = (endedAtMs - active.startedAtMs).coerceAtLeast(1L),
                sizeBytes = active.bytesWritten,
                file = active.file,
                payload = if (backend == LiveTimeshiftBackend.MEMORY) (output as ByteArrayOutputStream).toByteArray() else null
            )
            window.append(chunk)
            pruneForFreeDisk(window)
            capturedTotalMs = window.capturedTotalMs
            updateWindow(window.retainedDurationMs)
        }

    }

    private class HlsSegmentItem(
        id: Long,
        val remote: RemoteHlsSegment,
        sizeBytes: Long,
        file: File?,
        payload: ByteArray?,
        val mapFile: File?,
        val keyFile: File?,
        val forceDiscontinuity: Boolean
    ) : TimeshiftMediaItem(id, remote.durationMs, sizeBytes, file, payload, listOfNotNull(mapFile, keyFile))

    /** One captured HLS media playlist (the video variant, or its separate audio rendition). */
    private class HlsTrack(
        val label: String,
        /** The playlist the capture follows; in shared mode it moves with the player's variant. */
        @Volatile var playlistUrl: String,
        depthMs: Long,
        maxBytes: Long,
        references: TimeshiftFileReferences
    ) {
        val window = TimeshiftRollingWindow<HlsSegmentItem>(depthMs, maxBytes, references)
        val cursor = HlsCaptureCursor()
        val mapFiles = HashMap<String, File>()
    }

    /**
     * HLS live rewind. With a live playback identity, capture reuses the playlists, segments, maps
     * and keys the foreground player already loads ([LivePlaybackByteTap.attachHls]), so it opens no
     * second provider connection while the player reads live; it follows the variant and audio
     * rendition the player is on. Only while the player shows a local rewind snapshot (it then has no
     * provider connection open) does capture poll the provider itself, and that request is cancelled
     * as soon as the player goes back to live ([onPlayerReadingLiveChanged]). Without an identity the
     * session polls the provider itself, as before.
     */
    private inner class HlsSession(
        streamInfo: StreamInfo,
        config: TimeshiftConfig,
        backend: LiveTimeshiftBackend,
        sessionDir: File
    ) : Session(streamInfo, config, backend, sessionDir) {

        @Volatile private var video = HlsTrack("video", streamInfo.url, effectiveDepthMs, windowByteBudget, references)
        @Volatile private var audio: HlsTrack? = null
        @Volatile private var master: ParsedHlsPlaylist.Master? = null
        /** The player's copy of the master playlist that [master] was last read from. */
        private var sharedMasterBytes: ByteArray? = null
        /** Attributes and audio rendition of the variant the snapshot master playlist describes. */
        @Volatile private var activeVariantAttributes: Map<String, String> = emptyMap()
        @Volatile private var activeAudio: HlsAudioRendition? = null
        /** Localized identity keys, by key URI. Never logged. */
        private val keyFiles = HashMap<String, File>()
        private val identity = streamInfo.livePlaybackIdentity
            ?.takeIf { streamInfo.playbackContentKind == PlaybackContentKind.LIVE }
        private var sharedCapture: LivePlaybackByteTap.HlsCapture? = null
        /** The source [sharedCapture] was attached with; a renewed address has another stream entry. */
        private var sharedSource: StreamInfo? = null
        private var sharedFingerprint: String? = null
        @Volatile private var ownRequestCancelledForLive = false

        override fun onPlayerReadingLiveChanged(reading: Boolean) {
            // The player is about to reconnect to the provider: drop our own request so the two never overlap.
            if (reading && identity != null) {
                ownRequestCancelledForLive = true
                cancelActiveCall()
            }
        }

        override suspend fun capture() {
            var consecutiveErrors = 0
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val nextPollMs = if (identity != null && playerReadingLive) {
                            ownRequestCancelledForLive = false
                            pollShared(identity)
                        } else {
                            closeSharedCapture()
                            // A recording of this channel has its own connection: add no second one.
                            if (identity != null && isChannelRecording(identity) ||
                                !playerReadingLive && isLeftPausedInBackground()
                            ) {
                                releaseProviderConnection()
                                SHARED_HLS_POLL_MS
                            } else {
                                if (identity != null) holdProviderConnection(identity)
                                pollOwnConnection()
                            }
                        }
                        consecutiveErrors = 0
                        if (nextPollMs < 0L) break
                        delay(nextPollMs)
                    } catch (t: Throwable) {
                        currentCoroutineContext().ensureActive()
                        // Our own request cancelled because the player went back to live is not a failure.
                        if (ownRequestCancelledForLive) {
                            ownRequestCancelledForLive = false
                            continue
                        }
                        consecutiveErrors++
                        if (consecutiveErrors > retryPolicy.maxConsecutiveErrors) throw t
                        delay(consecutiveErrors.coerceAtMost(5) * HLS_ERROR_RETRY_DELAY_MS)
                    }
                }
            } finally {
                closeSharedCapture()
            }
        }

        private fun closeSharedCapture() {
            sharedCapture?.close()
            sharedCapture = null
            sharedSource = null
            sharedFingerprint = null
        }

        /** Attaches to what the player loads for the current source, keeping the old entry until it does. */
        private fun attachSharedCapture(identity: LivePlaybackIdentity) {
            val current = playbackSource ?: streamInfo
            if (current === sharedSource) return
            val headers = effectivePlaybackRequestProperties(current.headers, current.userAgent)
            val fingerprint = livePlaybackRequestFingerprint(current.url, headers)
            if (fingerprint != sharedFingerprint) {
                val attached = livePlaybackByteTap.attachHls(identity, fingerprint) ?: return
                closeSharedCapture()
                sharedCapture = attached
                sharedFingerprint = fingerprint
            }
            sharedSource = current
        }

        /** First master playlist seen: set up the video track and, for demuxed audio, the audio track. */
        private fun adoptMaster(parsed: ParsedHlsPlaylist.Master) {
            if (master != null) return
            master = parsed
            activeVariantAttributes = parsed.variantAttributes
            activeAudio = parsed.audio
            // Demuxed audio gets its own capture; the video window keeps most of the byte budget.
            val hasAudio = parsed.audio != null || parsed.audioRenditions.isNotEmpty()
            video = HlsTrack(
                "video",
                parsed.variantUrl,
                effectiveDepthMs,
                if (hasAudio) windowByteBudget * 9 / 10 else windowByteBudget,
                references
            )
            audio = if (hasAudio) {
                HlsTrack("audio", parsed.audio?.uri ?: parsed.audioRenditions.first().uri, effectiveDepthMs, windowByteBudget / 10, references)
            } else {
                null
            }
        }

        /** Polls the provider directly. Returns the delay before the next poll, or -1 at the end of the stream. */
        private suspend fun pollOwnConnection(): Long {
            if (master == null) {
                when (val parsed = parseHlsTimeshiftPlaylist(video.playlistUrl, fetchText(video.playlistUrl))) {
                    is ParsedHlsPlaylist.Master -> {
                        adoptMaster(parsed)
                        return 0L
                    }
                    is ParsedHlsPlaylist.Media -> return captureOwnMedia(parsed)
                }
            }
            val parsed = parseHlsTimeshiftPlaylist(video.playlistUrl, fetchText(video.playlistUrl))
            return if (parsed is ParsedHlsPlaylist.Media) captureOwnMedia(parsed) else 0L
        }

        private suspend fun captureOwnMedia(parsed: ParsedHlsPlaylist.Media): Long {
            captureNewSegments(video, parsed)
            capturedTotalMs = video.window.capturedTotalMs
            updateWindow(video.window.retainedDurationMs)
            audio?.let { track -> captureAudioRendition(track) }
            if (parsed.endList) return -1L
            return (parsed.targetDurationSeconds.coerceAtLeast(2) * 1000L) / 2L
        }

        /**
         * Reads what the player loaded since the last poll. Returns the delay before the next poll,
         * or -1 when the stream ended.
         */
        private suspend fun pollShared(identity: LivePlaybackIdentity): Long {
            // Media loaded before an attach is not readable; a skipped media sequence becomes a
            // discontinuity in the snapshot playlist.
            attachSharedCapture(identity)
            val capture = sharedCapture ?: return SHARED_HLS_POLL_MS
            try {
                capture.throwIfFailed()
            } catch (backpressure: LivePlaybackCaptureBackpressureException) {
                // The tap's bounded cache overflowed; re-attach (later media follows a gap).
                closeSharedCapture()
                return SHARED_HLS_POLL_MS
            }
            val source = sharedSource ?: return SHARED_HLS_POLL_MS
            val top = capture.resource(source.url)?.takeIf { it.isPlaylist }
            if (master == null) {
                if (top == null) return SHARED_HLS_POLL_MS
                when (val parsed = parseHlsTimeshiftPlaylist(top.url, top.bytes.toString(Charsets.UTF_8))) {
                    is ParsedHlsPlaylist.Master -> {
                        adoptMaster(parsed)
                        sharedMasterBytes = top.bytes
                    }
                    is ParsedHlsPlaylist.Media -> {
                        // A media playlist without a master: capture it directly.
                        video.playlistUrl = source.url
                        return captureSharedMedia(video, capture, parsed, isVideo = true)
                    }
                }
            } else if (top != null && top.bytes !== sharedMasterBytes) {
                // The player loaded the master again (back to live, retry): its variant URLs may be new.
                sharedMasterBytes = top.bytes
                val parsed = parseHlsTimeshiftPlaylist(top.url, top.bytes.toString(Charsets.UTF_8))
                if (parsed is ParsedHlsPlaylist.Master) master = parsed
            }
            val masterInfo = master ?: return SHARED_HLS_POLL_MS
            val variant = newestSharedVariant(capture, masterInfo) ?: return SHARED_HLS_POLL_MS
            val (activeVariant, videoResource) = variant
            // The player switched variants (ABR): keep one window. Variants share the media timeline
            // (an fMP4 map change is re-declared with EXT-X-MAP in the snapshot).
            video.playlistUrl = activeVariant.url
            activeVariantAttributes = activeVariant.attributes
            val parsed = parseHlsTimeshiftPlaylist(videoResource.url, videoResource.bytes.toString(Charsets.UTF_8))
                as? ParsedHlsPlaylist.Media ?: return SHARED_HLS_POLL_MS
            val next = captureSharedMedia(video, capture, parsed, isVideo = true)
            val audioTrack = audio
            if (audioTrack != null) {
                try {
                    captureSharedAudio(audioTrack, capture, masterInfo, activeVariant)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.w("LiveTimeshift", "Live rewind shared audio capture failed: ${t.javaClass.simpleName}")
                }
            }
            return next
        }

        private fun newestSharedVariant(
            capture: LivePlaybackByteTap.HlsCapture,
            masterInfo: ParsedHlsPlaylist.Master
        ): Pair<HlsVariant, LivePlaybackByteTap.HlsResource>? {
            val variants = masterInfo.variants.ifEmpty {
                listOf(HlsVariant(masterInfo.variantUrl, masterInfo.variantAttributes))
            }
            return variants.mapNotNull { variant ->
                capture.resource(variant.url)?.takeIf { it.isPlaylist }?.let { variant to it }
            }.maxWithOrNull(compareBy<Pair<HlsVariant, LivePlaybackByteTap.HlsResource>> { it.second.updatedAtMs }
                .thenBy { it.second.resourceId })
        }

        private suspend fun captureSharedAudio(
            track: HlsTrack,
            capture: LivePlaybackByteTap.HlsCapture,
            masterInfo: ParsedHlsPlaylist.Master,
            variant: HlsVariant
        ) {
            val renditions = masterInfo.audioRenditionsFor(variant).ifEmpty { listOfNotNull(masterInfo.audio) }
            val (rendition, resource) = renditions.mapNotNull { rendition ->
                capture.resource(rendition.uri)?.takeIf { it.isPlaylist }?.let { rendition to it }
            }.maxByOrNull { it.second.updatedAtMs } ?: return
            track.playlistUrl = rendition.uri
            activeAudio = rendition
            val parsed = parseHlsTimeshiftPlaylist(resource.url, resource.bytes.toString(Charsets.UTF_8))
                as? ParsedHlsPlaylist.Media ?: return
            captureSharedMedia(track, capture, parsed, isVideo = false)
        }

        /** Takes the segments of [parsed] the player has loaded since attach, in order. */
        private suspend fun captureSharedMedia(
            track: HlsTrack,
            capture: LivePlaybackByteTap.HlsCapture,
            parsed: ParsedHlsPlaylist.Media,
            isVideo: Boolean
        ): Long {
            val selected = track.cursor.selectNew(parsed)
            val available = selected.map { remote -> capture.recordingResource(remote.uri, remote.rangeStart, remote.rangeLength) }
            for ((index, remote) in selected.withIndex()) {
                currentCoroutineContext().ensureActive()
                val resource = available[index]
                if (resource == null) {
                    // Not loaded (yet). If a later one is, the player skipped this one: leave a gap (the
                    // media sequence jump becomes EXT-X-DISCONTINUITY in the snapshot).
                    if (available.drop(index + 1).any { it != null }) {
                        track.cursor.markCaptured(remote)
                        continue
                    }
                    break
                }
                val restarted = track.cursor.markCaptured(remote)
                val mapFile = remote.map?.let { map -> localMapFile(track, map, capture) }
                val keyFile = remote.key?.takeIf(HlsKeyInfo::isLocalizable)?.let { key -> localKeyFile(key, capture) }
                val id = sequence.incrementAndGet()
                val item = if (backend == LiveTimeshiftBackend.DISK) {
                    val target = File(sessionDir, "${track.label}-$id.${hlsLocalFileExtension(remote.uri)}")
                    target.writeBytes(resource.bytes)
                    HlsSegmentItem(id, remote, resource.bytes.size.toLong(), target, null, mapFile, keyFile, restarted)
                } else {
                    HlsSegmentItem(id, remote, resource.bytes.size.toLong(), null, resource.bytes, mapFile, keyFile, restarted)
                }
                track.window.append(item)
                pruneForFreeDisk(track.window)
                capture.consume(resource)
            }
            // Segments the cursor already passed will never be taken: release them from the shared cache.
            parsed.segments.filter { it.mediaSequence <= track.cursor.lastMediaSequence }.forEach { remote ->
                capture.recordingResource(remote.uri, remote.rangeStart, remote.rangeLength)?.let(capture::consume)
            }
            if (isVideo) {
                capturedTotalMs = video.window.capturedTotalMs
                updateWindow(video.window.retainedDurationMs)
            }
            if (parsed.endList && selected.isEmpty()) return -1L
            // Poll faster than the player refreshes so its segments are taken soon after they land.
            return (parsed.targetDurationSeconds.coerceAtLeast(2) * 1000L / 4L).coerceAtLeast(SHARED_HLS_POLL_MS)
        }

        /** Audio failures degrade the snapshot to video-only; they never stop video capture. */
        private suspend fun captureAudioRendition(track: HlsTrack) {
            try {
                val parsed = parseHlsTimeshiftPlaylist(track.playlistUrl, fetchText(track.playlistUrl))
                if (parsed is ParsedHlsPlaylist.Media) captureNewSegments(track, parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.w("LiveTimeshift", "Live rewind audio rendition poll failed: ${t.javaClass.simpleName}")
            }
        }

        private suspend fun captureNewSegments(track: HlsTrack, playlist: ParsedHlsPlaylist.Media) {
            track.cursor.selectNew(playlist).forEach { remote ->
                currentCoroutineContext().ensureActive()
                // Marked before the download: a segment that keeps failing is skipped next poll (the
                // sequence gap becomes a discontinuity in the snapshot) instead of failing capture.
                val restarted = track.cursor.markCaptured(remote)
                val mapFile = remote.map?.let { map -> localMapFile(track, map, null) }
                val keyFile = remote.key?.takeIf(HlsKeyInfo::isLocalizable)?.let { key -> localKeyFile(key, null) }
                val id = sequence.incrementAndGet()
                val extension = hlsLocalFileExtension(remote.uri)
                val item = if (backend == LiveTimeshiftBackend.DISK) {
                    val target = File(sessionDir, "${track.label}-$id.$extension")
                    val size = downloadToFile(remote.uri, target, remote.byteRange)
                    HlsSegmentItem(id, remote, size, target, null, mapFile, keyFile, restarted)
                } else {
                    val bytes = downloadBytes(remote.uri, remote.byteRange)
                    HlsSegmentItem(id, remote, bytes.size.toLong(), null, bytes, mapFile, keyFile, restarted)
                }
                track.window.append(item)
                pruneForFreeDisk(track.window)
            }
        }

        /**
         * The init segment is stored once per `EXT-X-MAP` change and shared by its segments. In shared
         * mode it comes from the player's load; only a map the shared cache no longer holds is fetched.
         */
        private fun localMapFile(track: HlsTrack, map: HlsMapInfo, capture: LivePlaybackByteTap.HlsCapture?): File {
            track.mapFiles[map.dedupeKey]?.takeIf { it.exists() }?.let { return it }
            val target = File(sessionDir, "${track.label}-init-${sequence.incrementAndGet()}.${hlsLocalFileExtension(map.uri, "mp4")}")
            val shared = capture?.resource(map.uri, map.byteRange?.offset ?: 0L, map.byteRange?.length ?: -1L)
            if (shared != null) {
                target.writeBytes(shared.bytes)
                capture.consume(shared)
            } else {
                downloadToFile(map.uri, target, map.byteRange)
            }
            track.mapFiles[map.dedupeKey] = target
            return target
        }

        /**
         * AES-128 identity keys are stored once per key URI and served from the session directory
         * (app-private cache, deleted with the session), because key URIs often carry short-lived
         * tokens. Key bytes and key URIs are never logged.
         */
        private fun localKeyFile(key: HlsKeyInfo, capture: LivePlaybackByteTap.HlsCapture?): File {
            val uri = key.uri ?: throw IOException("Timeshift key without URI")
            keyFiles[uri]?.takeIf { it.exists() }?.let { return it }
            val bytes = capture?.resource(uri)?.bytes ?: downloadBytes(uri)
            if (bytes.isEmpty()) throw IOException("Timeshift key response was empty")
            val target = File(sessionDir, "key-${sequence.incrementAndGet()}.key")
            target.writeBytes(bytes)
            keyFiles[uri] = target
            return target
        }

        override suspend fun createSnapshot(): SnapshotLease? {
            val videoTrack = video
            val videoLease = leaseWindow(videoTrack.window) { hlsLocalFileExtension(it.remote.uri) } ?: return null
            val audioTrack = audio
            val audioLease = audioTrack?.let { track -> leaseWindow(track.window) { hlsLocalFileExtension(it.remote.uri, "aac") } }
            val snapshotDir = newSnapshotDir()
            val index = File(snapshotDir, "index.m3u8")
            val masterAudio = activeAudio
            val withAudio = audioLease != null && masterAudio != null
            if (audioLease != null && masterAudio != null) {
                val videoPlaylist = File(snapshotDir, "video.m3u8").apply { writeText(snapshotMediaPlaylist(videoLease)) }
                val audioPlaylist = File(snapshotDir, "audio.m3u8").apply { writeText(snapshotMediaPlaylist(audioLease)) }
                index.writeText(
                    buildHlsSnapshotMasterPlaylist(
                        videoPlaylistUri = videoPlaylist.toURI().toString(),
                        audioPlaylistUri = audioPlaylist.toURI().toString(),
                        variantAttributes = activeVariantAttributes,
                        audio = masterAudio
                    )
                )
            } else {
                audioLease?.let { lease -> audioTrack.window.release(lease) }
                index.writeText(snapshotMediaPlaylist(videoLease))
            }
            val url = index.toURI().toString()
            val snapshot = LiveTimeshiftSnapshot(
                url = url,
                durationMs = videoLease.durationMs,
                backend = backend,
                capturedEndMs = videoLease.capturedEndMs
            )
            return SnapshotLease(snapshot, snapshotDir) {
                videoTrack.window.release(videoLease)
                if (withAudio && audioLease != null) audioTrack?.window?.release(audioLease)
            }
        }

        private fun snapshotMediaPlaylist(lease: TimeshiftWindowLease<HlsSegmentItem>): String =
            buildHlsSnapshotMediaPlaylist(
                lease.items.mapNotNull { item ->
                    val file = item.file ?: return@mapNotNull null
                    HlsSnapshotSegment(
                        uri = file.toURI().toString(),
                        durationMs = item.durationMs,
                        mediaSequence = item.remote.mediaSequence,
                        discontinuitySequence = item.remote.discontinuitySequence,
                        forceDiscontinuity = item.forceDiscontinuity,
                        key = item.remote.key?.let { key ->
                            item.keyFile?.let { key.copy(uri = it.toURI().toString()) } ?: key
                        },
                        mapUri = item.mapFile?.toURI()?.toString()
                    )
                }
            )
    }

    private class DashSegmentItem(
        id: Long,
        val remoteUrl: String,
        durationMs: Long,
        sizeBytes: Long,
        file: File?,
        payload: ByteArray?,
        val initFile: File?
    ) : TimeshiftMediaItem(id, durationMs, sizeBytes, file, payload, listOfNotNull(initFile))

    /**
     * Captures a DASH live stream by polling the MPD manifest, resolving segments via
     * SegmentTemplate+SegmentTimeline, and writing them to disk/memory. The median video
     * representation and the default audio adaptation set (when separate) are captured. On snapshot,
     * the captured segments are referenced from static HLS playlists (a master with one audio
     * rendition when audio was captured) so ExoPlayer plays them the same way as HLS snapshots.
     */
    private inner class DashSession(
        streamInfo: StreamInfo,
        config: TimeshiftConfig,
        backend: LiveTimeshiftBackend,
        sessionDir: File
    ) : Session(streamInfo, config, backend, sessionDir) {

        /** One captured adaptation set (video, or the default audio one). */
        private inner class DashTrack(val label: String, maxBytes: Long) {
            val window = TimeshiftRollingWindow<DashSegmentItem>(effectiveDepthMs, maxBytes, references)
            // Bounded and never trimmed by pruning: a pruned segment still listed in the MPD must not be re-fetched.
            private val seenSegments = LinkedHashSet<String>()
            private var initUrl: String? = null
            private var initFile: File? = null

            fun hasSeen(uri: String) = uri in seenSegments
            val isFirstPass: Boolean get() = seenSegments.isEmpty()

            fun rememberSeen(uri: String) {
                seenSegments += uri
                while (seenSegments.size > MAX_REMEMBERED_DASH_SEGMENTS) seenSegments.remove(seenSegments.first())
            }

            /** Downloaded once per init URL; shared (ref-counted) by the media segments that need it. */
            fun localInitFile(url: String): File {
                initFile?.takeIf { initUrl == url && it.exists() }?.let { return it }
                val target = File(sessionDir, "$label-init-${sequence.incrementAndGet()}.mp4")
                downloadToFile(url, target)
                initUrl = url
                initFile = target
                return target
            }
        }

        // The video window keeps most of the byte budget, as for HLS demuxed audio.
        private val video = DashTrack("video", windowByteBudget * 9 / 10)
        private val audio = DashTrack("audio", windowByteBudget / 10)
        @Volatile private var lastManifest: ParsedDashTimeshiftManifest? = null

        override suspend fun capture() {
            var consecutiveErrors = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!playerReadingLive && isLeftPausedInBackground()) {
                    delay(DASH_ERROR_RETRY_DELAY_MS)
                    continue
                }
                try {
                    val mpdText = fetchText(streamInfo.url)
                    consecutiveErrors = 0
                    val parsed = parseDashTimeshiftManifest(
                        baseUrl = streamInfo.url,
                        rawXml = mpdText,
                        nowMs = System.currentTimeMillis(),
                        depthMs = effectiveDepthMs
                    )
                    lastManifest = parsed
                    captureTrack(video, parsed.video)
                    parsed.audio?.let { audioManifest ->
                        // Audio failures degrade the snapshot to video-only; they never stop video capture.
                        try {
                            captureTrack(audio, audioManifest)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            Log.w("LiveTimeshift", "Live rewind DASH audio capture failed: ${t.javaClass.simpleName}")
                        }
                    }

                    if (!parsed.isDynamic) break  // VOD / static — no need to re-poll
                    delay(parsed.minimumUpdatePeriodMs.coerceAtLeast(1_000L))
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
                    consecutiveErrors++
                    if (consecutiveErrors > retryPolicy.maxConsecutiveErrors) throw t
                    delay(consecutiveErrors.coerceAtMost(5) * DASH_ERROR_RETRY_DELAY_MS)
                }
            }
        }

        private suspend fun captureTrack(track: DashTrack, manifest: DashTimeshiftTrack) {
            val currentInit = manifest.initSegmentUrl?.let(track::localInitFile)
            val fresh = manifest.mediaSegments.filter { !track.hasSeen(it.uri) }
            // First pass: start near the live edge rather than downloading the whole timeline window.
            val toCapture = if (track.isFirstPass) dashLiveEdgeTail(fresh) else fresh
            fresh.forEach { track.rememberSeen(it.uri) }
            toCapture.forEach { remote ->
                currentCoroutineContext().ensureActive()
                val id = sequence.incrementAndGet()
                val item = if (backend == LiveTimeshiftBackend.DISK) {
                    val target = File(sessionDir, "${track.label}-segment-$id.mp4")
                    val size = downloadToFile(remote.uri, target)
                    DashSegmentItem(id, remote.uri, remote.durationMs, size, target, null, currentInit)
                } else {
                    val bytes = downloadBytes(remote.uri)
                    DashSegmentItem(id, remote.uri, remote.durationMs, bytes.size.toLong(), null, bytes, currentInit)
                }
                track.window.append(item)
                pruneForFreeDisk(track.window)
                if (track === video) {
                    capturedTotalMs = video.window.capturedTotalMs
                    updateWindow(video.window.retainedDurationMs)
                }
            }
        }

        override suspend fun createSnapshot(): SnapshotLease? {
            val videoLease = leaseWindow(video.window) { "mp4" } ?: return null
            val manifest = lastManifest
            val audioInfo = manifest?.audio
            val audioLease = if (audioInfo != null) leaseWindow(audio.window) { "mp4" } else null
            val snapshotDir = newSnapshotDir()
            val index = File(snapshotDir, "index.m3u8")
            val withAudio = audioLease != null && audioInfo != null
            if (audioLease != null && audioInfo != null) {
                val videoPlaylist = File(snapshotDir, "video.m3u8").apply { writeText(dashSnapshotPlaylist(videoLease)) }
                val audioPlaylist = File(snapshotDir, "audio.m3u8").apply { writeText(dashSnapshotPlaylist(audioLease)) }
                index.writeText(
                    buildHlsSnapshotMasterPlaylist(
                        videoPlaylistUri = videoPlaylist.toURI().toString(),
                        audioPlaylistUri = audioPlaylist.toURI().toString(),
                        variantAttributes = dashSnapshotVariantAttributes(manifest.video, audioInfo),
                        audio = HlsAudioRendition(
                            uri = audioPlaylist.toURI().toString(),
                            name = audioInfo.label,
                            language = audioInfo.language,
                            channels = audioInfo.channels
                        )
                    )
                )
            } else {
                audioLease?.let { audio.window.release(it) }
                index.writeText(dashSnapshotPlaylist(videoLease))
            }
            val url = index.toURI().toString()
            val snapshot = LiveTimeshiftSnapshot(
                url = url,
                durationMs = videoLease.durationMs,
                backend = backend,
                capturedEndMs = videoLease.capturedEndMs
            )
            return SnapshotLease(snapshot, snapshotDir) {
                video.window.release(videoLease)
                if (withAudio && audioLease != null) audio.window.release(audioLease)
            }
        }

        private fun dashSnapshotPlaylist(lease: TimeshiftWindowLease<DashSegmentItem>): String =
            buildDashSnapshotPlaylist(
                targetDurationSeconds = lease.items.maxOf { ((it.durationMs + 999L) / 1000L).toInt().coerceAtLeast(1) },
                segments = dashSnapshotPlaylistSegments(lease.items.map { it.initFile to it.file }, lease.items.map { it.durationMs })
            )
    }

    private companion object {
        private const val PROGRESSIVE_CHUNK_MS = 2_000L
        private const val PLAYBACK_TAP_ATTACH_POLL_MS = 250L
        private const val SHARED_HLS_POLL_MS = 500L
        private const val PROGRESSIVE_READ_BUFFER_SIZE = 65_536
        private const val MAX_PROGRESSIVE_RETRIES = 10
        private const val PROGRESSIVE_EOF_RECONNECT_DELAY_MS = 500L
        private const val BACKGROUND_PAUSED_CAPTURE_MS = 5 * 60_000L
        private const val MAX_RETRY_DELAY_MS = 30_000L
        private const val HLS_ERROR_RETRY_DELAY_MS = 2_000L
        private const val DASH_ERROR_RETRY_DELAY_MS = 2_000L
        private const val MIN_FREE_DISK_BYTES = 200L * 1024 * 1024  // 200 MB
        private const val FREE_SPACE_CHECK_INTERVAL_MS = 1_000L
        private const val MAX_REMEMBERED_DASH_SEGMENTS = 4_096
    }
}

/** The chunk currently being captured; a failed write abandons it so no stream or partial file leaks. */
internal class ActiveProgressiveChunk(
    val id: Long,
    val startedAtMs: Long,
    val file: File?,
    var output: java.io.OutputStream? = null,
    var bytesWritten: Long = 0L
) {
    @Throws(IOException::class)
    fun write(buffer: ByteArray, read: Int) {
        try {
            val out = output ?: run {
                val target = file
                val created = if (target != null) target.outputStream().buffered() else ByteArrayOutputStream()
                output = created
                created
            }
            out.write(buffer, 0, read)
            bytesWritten += read
        } catch (error: IOException) {
            // e.g. ENOSPC: close the stream and drop the partial chunk before the capture loop exits or retries.
            abort()
            throw error
        }
    }

    /** Closes the stream (ignoring close errors) and discards the partial chunk. */
    fun abort() {
        val out = output
        output = null
        bytesWritten = 0L
        if (out != null) runCatching { out.close() }
        file?.let { f -> runCatching { f.delete() } }
    }
}
