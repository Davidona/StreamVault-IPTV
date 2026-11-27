package com.streamvault.player.timeshift

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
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
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import com.streamvault.player.playback.applyUnsafeTlsBypass
import com.streamvault.player.playback.applyPlaybackTransportPolicy
import com.streamvault.player.playback.effectivePlaybackRequestProperties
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
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    suspend fun releaseRetiredSnapshots()

    /** The player left [snapshot] (back to live): release its pins at the next [releaseRetiredSnapshots]. */
    suspend fun retireSnapshot(snapshot: LiveTimeshiftSnapshot)

    /** Total media duration appended to the active session since it started, including pruned media. */
    fun capturedTotalMs(): Long

    /** The live source the player is currently reading; MPEG-TS capture follows its byte tap. */
    fun updatePlaybackSource(streamInfo: StreamInfo)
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
    deleteSessionFiles: () -> Unit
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
 * renewal). While the player is not reading live (for example while it plays a snapshot),
 * nothing is captured; [onDetached] lets the caller close the partial chunk so the gap is not
 * counted as buffered media.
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

internal class DefaultLiveTimeshiftManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val livePlaybackByteTap: LivePlaybackByteTap
) : LiveTimeshiftManager, ComponentCallbacks2 {
    private val unsafeOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .applyUnsafeTlsBypass()
            .build()
    }
    private val proxiedClients = ConcurrentHashMap<String, OkHttpClient>()

    init {
        context.registerComponentCallbacks(this)
    }

    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            scope.launch {
                mutex.withLock {
                    val session = activeSession ?: return@withLock
                    if (session.backend == LiveTimeshiftBackend.MEMORY) {
                        stopSessionLocked()
                        _state.value = _state.value.copy(
                            status = LiveTimeshiftStatus.FAILED,
                            message = text(R.string.player_timeshift_low_memory)
                        )
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
    override fun onLowMemory() = Unit

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _state = MutableStateFlow(LiveTimeshiftState())
    override val state: StateFlow<LiveTimeshiftState> = _state.asStateFlow()
    private val diskManager = TimeshiftDiskManager(context)

    /** User-visible state messages are localized; log text stays English. */
    private fun text(@StringRes id: Int, vararg args: Any): String = context.getLocalizedPlayerString(id, *args)

    @Volatile private var activeSession: Session? = null
    @Volatile private var playbackSource: StreamInfo? = null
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
                session.job = scope.launch {
                    try {
                        session.capture()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        Log.w("LiveTimeshift", "Local live rewind capture failed: ${t.message}", t)
                        _state.value = _state.value.copy(
                            enabled = true,
                            supported = true,
                            backend = session.backend,
                            status = LiveTimeshiftStatus.FAILED,
                            message = text(R.string.player_timeshift_failed)
                        )
                    }
                }
            }
        }
    }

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
        }
    }

    override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
        return withContext(Dispatchers.IO) {
            // Hold the outer mutex only long enough to register the old snapshot as retired
            // and grab a reference to the active session. File I/O runs outside the lock
            // so startSession/stopSession are not blocked for hundreds of milliseconds.
            val session = mutex.withLock {
                val s = activeSession ?: return@withLock null
                s.activeSnapshot?.let { retiredSnapshots.addLast(it) }
                s.activeSnapshot = null
                s
            } ?: return@withContext null
            session.createSnapshot()
        }
    }

    override fun capturedTotalMs(): Long = activeSession?.capturedTotalMs ?: 0L

    override fun updatePlaybackSource(streamInfo: StreamInfo) {
        playbackSource = streamInfo
    }

    override suspend fun releaseRetiredSnapshots() {
        withContext(Dispatchers.IO) {
            // Grab the list under the mutex, then release it before the potentially slow
            // deleteRecursively() calls so startSession/stopSession are not blocked.
            val leases = mutex.withLock {
                val copy = retiredSnapshots.toList()
                retiredSnapshots.clear()
                copy
            }
            leases.forEach { it.release() }
        }
    }

    override suspend fun retireSnapshot(snapshot: LiveTimeshiftSnapshot) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val session = activeSession ?: return@withLock
                // Only the snapshot the player left: a newer one may already be active.
                val lease = session.activeSnapshot?.takeIf { it.url == snapshot.url } ?: return@withLock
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
            context.cacheDir.usableSpace >= MIN_FREE_DISK_BYTES &&
                diskManager.isWithinBudget()
        } catch (_: Throwable) {
            false
        }
    }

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
        val url: String,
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
        protected val stateStartMs = System.currentTimeMillis()
        private val activeCall = AtomicReference<okhttp3.Call?>()
        protected val references = TimeshiftFileReferences()

        /**
         * Rolling-window byte budget. Over budget the oldest media is pruned; capture never stops
         * for budget reasons. Disk: the global budget, limited by free space (see
         * [timeshiftWindowByteBudget]). Memory: a quarter of the heap.
         */
        val windowByteBudget: Long = if (backend == LiveTimeshiftBackend.DISK) {
            timeshiftWindowByteBudget(
                globalBudgetBytes = diskManager.maxBudgetBytes,
                usableSpaceBytes = runCatching { context.cacheDir.usableSpace }.getOrDefault(0L),
                minFreeBytes = MIN_FREE_DISK_BYTES
            )
        } else {
            (Runtime.getRuntime().maxMemory() / 4).coerceAtLeast(MIN_TIMESHIFT_WINDOW_BYTES)
        }
        @Volatile private var lastFreeSpaceCheckMs = 0L

        abstract suspend fun capture()
        abstract suspend fun createSnapshot(): LiveTimeshiftSnapshot?

        open suspend fun stop() {
            stopOwnedTimeshiftCapture(activeCall, job) {
                sessionDir.deleteRecursively()
            }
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
            val now = System.currentTimeMillis()
            if (now - lastFreeSpaceCheckMs < FREE_SPACE_CHECK_INTERVAL_MS) return
            lastFreeSpaceCheckMs = now
            var freeSpace = runCatching { context.cacheDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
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
            lease.items.forEach { item ->
                if (item.file != null) return@forEach
                val payload = item.payload ?: return@forEach
                val spilled = File(sessionDir, "spill-${item.id}.${extensionOf(item)}")
                spilled.writeBytes(payload)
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
            File(sessionDir, "snapshot-${sequence.incrementAndGet()}").apply { mkdirs() }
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
            var current: ActiveProgressiveChunk? = null
            captureFromLivePlaybackTap(
                attach = {
                    val source = playbackSource ?: streamInfo
                    val headers = effectivePlaybackRequestProperties(source.headers, source.userAgent)
                    livePlaybackByteTap.attach(identity, livePlaybackRequestFingerprint(source.url, headers))
                },
                onBytes = { bytes ->
                    val active = current ?: createChunk().also { current = it }
                    active.write(bytes, bytes.size)
                    if (System.currentTimeMillis() - active.startedAtMs >= PROGRESSIVE_CHUNK_MS) {
                        finalizeChunk(active)
                        current = null
                    }
                },
                onDetached = {
                    current?.let { active ->
                        current = null
                        if (active.bytesWritten > 0L) finalizeChunk(active)
                    }
                },
                attachPollMs = PLAYBACK_TAP_ATTACH_POLL_MS
            )
        }

        private suspend fun captureFromOwnConnection() {
            var retryDelay = 1_000L
            var retryCount = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                var receivedBytes = false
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
                                    current.write(buffer, read)
                                    if (System.currentTimeMillis() - current.startedAtMs >= PROGRESSIVE_CHUNK_MS) {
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
                    if (retryCount > MAX_PROGRESSIVE_RETRIES) throw t
                    delay(retryDelay)
                    retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                }
            }
        }

        /**
         * The snapshot is a concat manifest over the live chunk files (read back by
         * [TimeshiftConcatDataSource] as one continuous TS stream), not a copy of them.
         */
        override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
            val lease = leaseWindow(window) { "ts" } ?: run {
                activeSnapshot = null
                return null
            }
            val snapshotDir = newSnapshotDir()
            val manifest = File(snapshotDir, "buffer$TIMESHIFT_CONCAT_SUFFIX")
            val parts = lease.items.mapNotNull { chunk ->
                chunk.file?.let { TimeshiftConcatPart(it, chunk.sizeBytes) }
            }
            manifest.writeText(buildTimeshiftConcatManifest(parts))
            val url = manifest.toURI().toString()
            activeSnapshot = SnapshotLease(url, snapshotDir) { window.release(lease) }
            return LiveTimeshiftSnapshot(
                url = url,
                durationMs = lease.durationMs,
                backend = backend,
                capturedEndMs = lease.capturedEndMs
            )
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
                startedAtMs = System.currentTimeMillis(),
                file = targetFile
            )
        }

        private fun finalizeChunk(active: ActiveProgressiveChunk) {
            val output = active.output ?: return  // never written — nothing to finalize
            output.flush()
            output.close()
            val endedAtMs = System.currentTimeMillis()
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

        private fun ActiveProgressiveChunk.write(buffer: ByteArray, read: Int) {
            val out = output ?: run {
                val created = if (file != null) file.outputStream().buffered() else ByteArrayOutputStream()
                output = created
                created
            }
            out.write(buffer, 0, read)
            bytesWritten += read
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
        val playlistUrl: String,
        depthMs: Long,
        maxBytes: Long,
        references: TimeshiftFileReferences
    ) {
        val window = TimeshiftRollingWindow<HlsSegmentItem>(depthMs, maxBytes, references)
        val cursor = HlsCaptureCursor()
        val mapFiles = HashMap<String, File>()
    }

    private inner class HlsSession(
        streamInfo: StreamInfo,
        config: TimeshiftConfig,
        backend: LiveTimeshiftBackend,
        sessionDir: File
    ) : Session(streamInfo, config, backend, sessionDir) {

        @Volatile private var video = HlsTrack("video", streamInfo.url, effectiveDepthMs, windowByteBudget, references)
        @Volatile private var audio: HlsTrack? = null
        @Volatile private var master: ParsedHlsPlaylist.Master? = null
        /** Localized identity keys, by key URI. Never logged. */
        private val keyFiles = HashMap<String, File>()

        override suspend fun capture() {
            var consecutiveErrors = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                try {
                    val parsed = parseHlsTimeshiftPlaylist(video.playlistUrl, fetchText(video.playlistUrl))
                    consecutiveErrors = 0
                    when (parsed) {
                        is ParsedHlsPlaylist.Master -> {
                            master = parsed
                            // Demuxed audio gets its own capture; the video window keeps most of the byte budget.
                            val audioRendition = parsed.audio
                            video = HlsTrack(
                                "video",
                                parsed.variantUrl,
                                effectiveDepthMs,
                                if (audioRendition != null) windowByteBudget * 9 / 10 else windowByteBudget,
                                references
                            )
                            audio = audioRendition?.let { HlsTrack("audio", it.uri, effectiveDepthMs, windowByteBudget / 10, references) }
                        }
                        is ParsedHlsPlaylist.Media -> {
                            captureNewSegments(video, parsed)
                            capturedTotalMs = video.window.capturedTotalMs
                            updateWindow(video.window.retainedDurationMs)
                            audio?.let { track -> captureAudioRendition(track) }
                            if (parsed.endList) break
                            delay((parsed.targetDurationSeconds.coerceAtLeast(2) * 1000L) / 2L)
                        }
                    }
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
                    consecutiveErrors++
                    if (consecutiveErrors > MAX_HLS_CONSECUTIVE_ERRORS) throw t
                    delay(consecutiveErrors.coerceAtMost(5) * HLS_ERROR_RETRY_DELAY_MS)
                }
            }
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
                val mapFile = remote.map?.let { map -> localMapFile(track, map) }
                val keyFile = remote.key?.takeIf(HlsKeyInfo::isLocalizable)?.let(::localKeyFile)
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

        /** The init segment is downloaded once per `EXT-X-MAP` change and shared by its segments. */
        private fun localMapFile(track: HlsTrack, map: HlsMapInfo): File {
            track.mapFiles[map.dedupeKey]?.takeIf { it.exists() }?.let { return it }
            val target = File(sessionDir, "${track.label}-init-${sequence.incrementAndGet()}.${hlsLocalFileExtension(map.uri, "mp4")}")
            downloadToFile(map.uri, target, map.byteRange)
            track.mapFiles[map.dedupeKey] = target
            return target
        }

        /**
         * AES-128 identity keys are fetched once per key URI and served from the session directory
         * (app-private cache, deleted with the session), because key URIs often carry short-lived
         * tokens. Key bytes and key URIs are never logged.
         */
        private fun localKeyFile(key: HlsKeyInfo): File {
            val uri = key.uri ?: throw IOException("Timeshift key without URI")
            keyFiles[uri]?.takeIf { it.exists() }?.let { return it }
            val bytes = downloadBytes(uri)
            if (bytes.isEmpty()) throw IOException("Timeshift key response was empty")
            val target = File(sessionDir, "key-${sequence.incrementAndGet()}.key")
            target.writeBytes(bytes)
            keyFiles[uri] = target
            return target
        }

        override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
            val videoTrack = video
            val videoLease = leaseWindow(videoTrack.window) { hlsLocalFileExtension(it.remote.uri) } ?: run {
                activeSnapshot = null
                return null
            }
            val audioTrack = audio
            val audioLease = audioTrack?.let { track -> leaseWindow(track.window) { hlsLocalFileExtension(it.remote.uri, "aac") } }
            val masterInfo = master
            val snapshotDir = newSnapshotDir()
            val index = File(snapshotDir, "index.m3u8")
            val masterAudio = masterInfo?.audio
            val withAudio = audioLease != null && masterAudio != null
            if (audioLease != null && masterAudio != null) {
                val videoPlaylist = File(snapshotDir, "video.m3u8").apply { writeText(snapshotMediaPlaylist(videoLease)) }
                val audioPlaylist = File(snapshotDir, "audio.m3u8").apply { writeText(snapshotMediaPlaylist(audioLease)) }
                index.writeText(
                    buildHlsSnapshotMasterPlaylist(
                        videoPlaylistUri = videoPlaylist.toURI().toString(),
                        audioPlaylistUri = audioPlaylist.toURI().toString(),
                        variantAttributes = masterInfo?.variantAttributes.orEmpty(),
                        audio = masterAudio
                    )
                )
            } else {
                audioLease?.let { lease -> audioTrack?.window?.release(lease) }
                index.writeText(snapshotMediaPlaylist(videoLease))
            }
            val url = index.toURI().toString()
            activeSnapshot = SnapshotLease(url, snapshotDir) {
                videoTrack.window.release(videoLease)
                if (withAudio && audioLease != null) audioTrack?.window?.release(audioLease)
            }
            return LiveTimeshiftSnapshot(
                url = url,
                durationMs = videoLease.durationMs,
                backend = backend,
                capturedEndMs = videoLease.capturedEndMs
            )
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

    private class ActiveProgressiveChunk(
        val id: Long,
        val startedAtMs: Long,
        val file: File?,
        var output: java.io.OutputStream? = null,
        var bytesWritten: Long = 0L
    )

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
     * SegmentTemplate+SegmentTimeline, and writing them to disk/memory. On snapshot,
     * the captured segments are referenced from a static HLS playlist so ExoPlayer can
     * play them the same way as HLS snapshots.
     */
    private inner class DashSession(
        streamInfo: StreamInfo,
        config: TimeshiftConfig,
        backend: LiveTimeshiftBackend,
        sessionDir: File
    ) : Session(streamInfo, config, backend, sessionDir) {

        private val window = TimeshiftRollingWindow<DashSegmentItem>(effectiveDepthMs, windowByteBudget, references)
        // Bounded and never trimmed by pruning: a pruned segment still listed in the MPD must not be re-fetched.
        private val seenSegments = LinkedHashSet<String>()
        private var initUrl: String? = null
        private var initFile: File? = null

        override suspend fun capture() {
            var consecutiveErrors = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                try {
                    val mpdText = fetchText(streamInfo.url)
                    consecutiveErrors = 0
                    val parsed = parseMpd(streamInfo.url, mpdText)

                    val currentInit = parsed.initSegmentUrl?.let { url -> localInitFile(url) }
                    val fresh = parsed.mediaSegments.filter { it.uri !in seenSegments }
                    // First pass: start near the live edge rather than downloading the whole timeline window.
                    val toCapture = if (seenSegments.isEmpty()) liveEdgeTail(fresh) else fresh
                    fresh.forEach { rememberSeen(it.uri) }
                    toCapture.forEach { remote ->
                        currentCoroutineContext().ensureActive()
                        val id = sequence.incrementAndGet()
                        val item = if (backend == LiveTimeshiftBackend.DISK) {
                            val target = File(sessionDir, "segment-$id.mp4")
                            val size = downloadToFile(remote.uri, target)
                            DashSegmentItem(id, remote.uri, remote.durationMs, size, target, null, currentInit)
                        } else {
                            val bytes = downloadBytes(remote.uri)
                            DashSegmentItem(id, remote.uri, remote.durationMs, bytes.size.toLong(), null, bytes, currentInit)
                        }
                        window.append(item)
                        pruneForFreeDisk(window)
                        capturedTotalMs = window.capturedTotalMs
                        updateWindow(window.retainedDurationMs)
                    }

                    if (!parsed.isDynamic) break  // VOD / static — no need to re-poll
                    delay(parsed.minimumUpdatePeriodMs.coerceAtLeast(1_000L))
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
                    consecutiveErrors++
                    if (consecutiveErrors > MAX_DASH_CONSECUTIVE_ERRORS) throw t
                    delay(consecutiveErrors.coerceAtMost(5) * DASH_ERROR_RETRY_DELAY_MS)
                }
            }
        }

        private fun rememberSeen(uri: String) {
            seenSegments += uri
            while (seenSegments.size > MAX_REMEMBERED_DASH_SEGMENTS) seenSegments.remove(seenSegments.first())
        }

        private fun liveEdgeTail(segments: List<RemoteHlsSegment>): List<RemoteHlsSegment> {
            val longest = segments.maxOfOrNull { it.durationMs } ?: return segments
            val budgetMs = longest * HLS_FIRST_PASS_TARGET_DURATIONS
            val tail = ArrayDeque<RemoteHlsSegment>()
            var accumulated = 0L
            for (segment in segments.asReversed()) {
                if (tail.isNotEmpty() && accumulated + segment.durationMs > budgetMs) break
                tail.addFirst(segment)
                accumulated += segment.durationMs
            }
            return tail.toList()
        }

        /** Downloaded once per init URL; shared (ref-counted) by the media segments that need it. */
        private fun localInitFile(url: String): File {
            initFile?.takeIf { initUrl == url && it.exists() }?.let { return it }
            val target = File(sessionDir, "init-${sequence.incrementAndGet()}.mp4")
            downloadToFile(url, target)
            initUrl = url
            initFile = target
            return target
        }

        override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
            val lease = leaseWindow(window) { "mp4" } ?: run {
                activeSnapshot = null
                return null
            }
            val snapshotDir = newSnapshotDir()
            val playlist = File(snapshotDir, "index.m3u8")
            val targetDurationSeconds = lease.items.maxOf { ((it.durationMs + 999L) / 1000L).toInt().coerceAtLeast(1) }
            val playlistSegments = mutableListOf<DashSnapshotPlaylistSegment>()
            var lastInit: File? = null
            lease.items.forEach { item ->
                val init = item.initFile
                if (init != null && init != lastInit) {
                    playlistSegments += DashSnapshotPlaylistSegment(init.toURI().toString(), 0L, isInit = true)
                    lastInit = init
                }
                val file = item.file ?: return@forEach
                playlistSegments += DashSnapshotPlaylistSegment(file.toURI().toString(), item.durationMs, isInit = false)
            }
            playlist.writeText(buildDashSnapshotPlaylist(targetDurationSeconds, playlistSegments))
            val url = playlist.toURI().toString()
            activeSnapshot = SnapshotLease(url, snapshotDir) { window.release(lease) }
            return LiveTimeshiftSnapshot(
                url = url,
                durationMs = lease.durationMs,
                backend = backend,
                capturedEndMs = lease.capturedEndMs
            )
        }

        /**
         * Parses a DASH MPD and extracts:
         * - Whether it is a live (dynamic) stream
         * - The minimumUpdatePeriod in ms (for live re-poll timing)
         * - The init segment URL for the selected representation
         * - The list of new media segments via SegmentTemplate + SegmentTimeline
         *
         * Selects the middle-bandwidth video Adaptation Set to balance quality vs storage,
         * consistent with the HLS variant selection policy.
         */
        private fun parseMpd(baseUrl: String, rawXml: String): ParsedDashManifest {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
            val xpp = factory.newPullParser()
            xpp.setInput(rawXml.reader())

            var isDynamic = false
            var minimumUpdatePeriodMs = 5_000L
            var availabilityStartTimeMs = 0L
            var timescale = 1L
            var segmentDuration = 0L
            var startNumber = 1L
            var mediaTemplate = ""
            var initTemplate = ""
            var representationBandwidth = 0
            var representationId = ""

            // Collect all Representations from the first video AdaptationSet.
            // Structure: MPD > Period > AdaptationSet (contentType=video) > Representation
            data class RepresentationInfo(val id: String, val bandwidth: Int, val initTemplate: String, val mediaTemplate: String, val timescale: Long, val segmentDuration: Long, val startNumber: Long)
            val representations = mutableListOf<RepresentationInfo>()
            val timelineSegments = mutableListOf<Pair<Long, Long>>()  // (t, d) pairs

            var inAdaptationSet = false
            var inVideoAdaptationSet = false
            var inRepresentation = false
            var inSegmentTemplate = false
            var inSegmentTimeline = false
            var currentRepBandwidth = 0
            var currentRepId = ""
            var currentInitTemplate = ""
            var currentMediaTemplate = ""
            var currentTimescale = 1L
            var currentSegDuration = 0L
            var currentStartNumber = 1L
            var currentTimelineSegments = mutableListOf<Pair<Long, Long>>()
            // SegmentTimeline declared on the AdaptationSet's SegmentTemplate; inherited by its Representations.
            var adaptationTimelineSegments = mutableListOf<Pair<Long, Long>>()

            var eventType = xpp.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> when (xpp.name) {
                        "MPD" -> {
                            isDynamic = xpp.getAttributeValue(null, "type")?.equals("dynamic", ignoreCase = true) == true
                            val mup = xpp.getAttributeValue(null, "minimumUpdatePeriod")
                            if (mup != null) minimumUpdatePeriodMs = parsePtDuration(mup)
                            val ast = xpp.getAttributeValue(null, "availabilityStartTime")
                            if (ast != null) availabilityStartTimeMs = parseIso8601ToMs(ast)
                        }
                        "AdaptationSet" -> {
                            inAdaptationSet = true
                            adaptationTimelineSegments = mutableListOf()
                            val contentType = xpp.getAttributeValue(null, "contentType")
                                ?: xpp.getAttributeValue(null, "mimeType") ?: ""
                            inVideoAdaptationSet = contentType.contains("video", ignoreCase = true)
                        }
                        "Representation" -> if (inVideoAdaptationSet) {
                            inRepresentation = true
                            currentRepBandwidth = xpp.getAttributeValue(null, "bandwidth")?.toIntOrNull() ?: 0
                            currentRepId = xpp.getAttributeValue(null, "id") ?: ""
                            currentInitTemplate = initTemplate
                            currentMediaTemplate = mediaTemplate
                            currentTimescale = timescale
                            currentSegDuration = segmentDuration
                            currentStartNumber = startNumber
                            currentTimelineSegments = adaptationTimelineSegments.toMutableList()
                        }
                        "SegmentTemplate" -> {
                            inSegmentTemplate = true
                            val ts = xpp.getAttributeValue(null, "timescale")?.toLongOrNull() ?: 1L
                            val sd = xpp.getAttributeValue(null, "duration")?.toLongOrNull() ?: 0L
                            val sn = xpp.getAttributeValue(null, "startNumber")?.toLongOrNull() ?: 1L
                            val it = xpp.getAttributeValue(null, "initialization") ?: ""
                            val mt = xpp.getAttributeValue(null, "media") ?: ""
                            if (inRepresentation) {
                                currentTimescale = ts; currentSegDuration = sd; currentStartNumber = sn
                                currentInitTemplate = it; currentMediaTemplate = mt
                            } else {
                                timescale = ts; segmentDuration = sd; startNumber = sn
                                initTemplate = it; mediaTemplate = mt
                            }
                        }
                        "SegmentTimeline" -> {
                            inSegmentTimeline = true
                            // A Representation-level timeline replaces the inherited AdaptationSet one.
                            if (inRepresentation) currentTimelineSegments = mutableListOf()
                        }
                        "S" -> if (inSegmentTimeline) {
                            val targetTimeline = if (inRepresentation) currentTimelineSegments else adaptationTimelineSegments
                            val t = xpp.getAttributeValue(null, "t")?.toLongOrNull()
                                ?: (targetTimeline.lastOrNull()?.let { it.first + it.second } ?: 0L)
                            val d = xpp.getAttributeValue(null, "d")?.toLongOrNull() ?: 0L
                            val r = xpp.getAttributeValue(null, "r")?.toIntOrNull() ?: 0
                            var tCurrent = t
                            repeat(r + 1) {
                                targetTimeline += tCurrent to d
                                tCurrent += d
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> when (xpp.name) {
                        "Representation" -> if (inVideoAdaptationSet && inRepresentation) {
                            representations += RepresentationInfo(
                                id = currentRepId,
                                bandwidth = currentRepBandwidth,
                                initTemplate = currentInitTemplate,
                                mediaTemplate = currentMediaTemplate,
                                timescale = currentTimescale,
                                segmentDuration = currentSegDuration,
                                startNumber = currentStartNumber
                            )
                            if (currentTimelineSegments.isNotEmpty()) {
                                timelineSegments.clear()
                                timelineSegments += currentTimelineSegments
                            }
                            inRepresentation = false
                        }
                        "AdaptationSet" -> { inAdaptationSet = false; inVideoAdaptationSet = false }
                        "SegmentTemplate" -> inSegmentTemplate = false
                        "SegmentTimeline" -> inSegmentTimeline = false
                    }
                }
                eventType = xpp.next()
            }

            // Pick the median-bandwidth representation (same policy as HLS variant selection).
            val rep = representations.sortedBy { it.bandwidth }.getOrNull(representations.size / 2)
                ?: throw IOException("No video representations found in MPD.")

            val resolvedInit: String? = rep.initTemplate.takeIf { it.isNotEmpty() }
                ?.replace("\$RepresentationID\$", rep.id)
                ?.replace("\$Bandwidth\$", rep.bandwidth.toString())
                ?.let { resolveRelativeUrl(baseUrl, it) }

            val ts = rep.timescale.takeIf { it > 0L } ?: 1L
            val mediaSegments: List<RemoteHlsSegment> = if (timelineSegments.isNotEmpty()) {
                // SegmentTimeline mode: each (t, d) pair is one segment.
                timelineSegments.mapIndexed { index, (t, d) ->
                    val number = rep.startNumber + index
                    val uri = rep.mediaTemplate
                        .replace("\$RepresentationID\$", rep.id)
                        .replace("\$Bandwidth\$", rep.bandwidth.toString())
                        .let { substituteDashTemplateIdentifier(it, "Number", number) }
                        .let { substituteDashTemplateIdentifier(it, "Time", t) }
                        .let { resolveRelativeUrl(baseUrl, it) }
                    RemoteHlsSegment(uri = uri, durationMs = if (ts > 0L) d * 1000L / ts else d)
                }
            } else if (rep.segmentDuration > 0L) {
                // Fixed-duration mode: compute number from wall clock and availabilityStartTime.
                val nowMs = System.currentTimeMillis()
                val elapsedSecs = ((nowMs - availabilityStartTimeMs) / 1000L).coerceAtLeast(0L)
                val totalSegments = elapsedSecs * ts / rep.segmentDuration
                val windowSegments = (effectiveDepthMs / 1000L * ts / rep.segmentDuration + 2L).toInt()
                val firstNumber = (totalSegments - windowSegments).coerceAtLeast(rep.startNumber)
                (firstNumber..totalSegments).map { number ->
                    val uri = rep.mediaTemplate
                        .replace("\$RepresentationID\$", rep.id)
                        .replace("\$Bandwidth\$", rep.bandwidth.toString())
                        .let { substituteDashTemplateIdentifier(it, "Number", number) }
                        .let { resolveRelativeUrl(baseUrl, it) }
                    RemoteHlsSegment(uri = uri, durationMs = rep.segmentDuration * 1000L / ts)
                }
            } else {
                emptyList()
            }

            return ParsedDashManifest(
                isDynamic = isDynamic,
                minimumUpdatePeriodMs = minimumUpdatePeriodMs,
                initSegmentUrl = resolvedInit,
                mediaSegments = mediaSegments
            )
        }

        /** Parses ISO 8601 duration strings like `PT2.5S`, `PT1M30S`, `P1DT2H`. */
        private fun parsePtDuration(value: String): Long {
            val upper = value.uppercase(Locale.ROOT)
            if (!upper.startsWith("P")) return 5_000L
            var ms = 0L
            val afterP = upper.removePrefix("P")
            val (datePart, timePart) = if (afterP.contains('T')) {
                afterP.substringBefore('T') to afterP.substringAfter('T')
            } else {
                afterP to ""
            }
            Regex("""(\d+(?:\.\d+)?)D""").find(datePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 86_400_000).toLong() }
            Regex("""(\d+(?:\.\d+)?)H""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 3_600_000).toLong() }
            Regex("""(\d+(?:\.\d+)?)M""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 60_000).toLong() }
            Regex("""(\d+(?:\.\d+)?)S""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 1_000).toLong() }
            return ms.takeIf { it > 0L } ?: 5_000L
        }

        /** Parses an ISO 8601 datetime string to milliseconds since epoch, best-effort. */
        private fun parseIso8601ToMs(value: String): Long = runCatching {
            java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    private data class ParsedDashManifest(
        val isDynamic: Boolean,
        val minimumUpdatePeriodMs: Long,
        val initSegmentUrl: String?,
        val mediaSegments: List<RemoteHlsSegment>
    )

    private companion object {
        private const val PROGRESSIVE_CHUNK_MS = 2_000L
        private const val PLAYBACK_TAP_ATTACH_POLL_MS = 250L
        private const val PROGRESSIVE_READ_BUFFER_SIZE = 65_536
        private const val MAX_PROGRESSIVE_RETRIES = 10
        private const val PROGRESSIVE_EOF_RECONNECT_DELAY_MS = 500L
        private const val MAX_HLS_CONSECUTIVE_ERRORS = 10
        private const val MAX_DASH_CONSECUTIVE_ERRORS = 10
        private const val MAX_RETRY_DELAY_MS = 30_000L
        private const val HLS_ERROR_RETRY_DELAY_MS = 2_000L
        private const val DASH_ERROR_RETRY_DELAY_MS = 2_000L
        private const val MIN_FREE_DISK_BYTES = 200L * 1024 * 1024  // 200 MB
        private const val FREE_SPACE_CHECK_INTERVAL_MS = 1_000L
        private const val MAX_REMEMBERED_DASH_SEGMENTS = 4_096
    }
}
