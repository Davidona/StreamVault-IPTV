package com.streamvault.torrent

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.text.format.Formatter
import com.streamvault.app.R
import com.streamvault.domain.model.TorrentCacheClearResult
import com.streamvault.domain.model.TorrentCacheStatus
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class PreparedTorrent(
    val token: String,
    val outputUrl: String,
    val displayName: String
)

internal data class TorrentStatusSnapshot(
    val activeCount: Int,
    val downloadBytesPerSecond: Long,
    val uploadBytesPerSecond: Long,
    val peers: Int,
    val label: String,
    /** File or torrent names; null while the torrent has no name yet. */
    val activeSessions: List<String?>
) {
    val summary: String
        get() = buildString {
            append(label)
            append(" · ")
            append(peers)
            append(if (peers == 1) " peer" else " peers")
            append(" · ↓ ")
            append(formatRate(downloadBytesPerSecond))
            append(" · ↑ ")
            append(formatRate(uploadBytesPerSecond))
            if (activeSessions.isNotEmpty()) {
                append("\n")
                append(activeSessions.filterNotNull().joinToString("\n"))
            }
        }

    private fun formatRate(bytesPerSecond: Long): String {
        if (bytesPerSecond < 1024L) return "$bytesPerSecond B/s"
        val kib = bytesPerSecond / 1024.0
        if (kib < 1024.0) return "%.0f KiB/s".format(kib)
        return "%.1f MiB/s".format(kib / 1024.0)
    }
}

internal data class TorrentFileInfo(
    val name: String,
    val size: Long,
    val contentType: String
)

internal sealed interface TorrentReadiness {
    data object Pending : TorrentReadiness
    data object Ready : TorrentReadiness
    data class Failed(val message: String, val storageFull: Boolean) : TorrentReadiness
}

internal interface TorrentFileStreamer {
    /** Both calls may wait for the torrent; they give up once [isClientConnected] turns false. */
    fun fileInfo(token: String, isClientConnected: () -> Boolean): TorrentFileInfo
    fun stream(
        token: String,
        start: Long,
        endInclusive: Long,
        output: java.io.OutputStream,
        isClientConnected: () -> Boolean
    )
}

/** Owns the torrent session and exposes only selected files through loopback HTTP. */
internal class TorrentEngine(
    context: Context,
    private val preferences: TorrentPreferences
) : Closeable, TorrentFileStreamer {
    private val appContext = context.applicationContext
    private val root = TorrentStorageLocations.torrentDirectory(context, preferences.storageLocationIndex)
        .apply { mkdirs() }
        .canonicalFile
    private val sessionManager = SessionManager()
    private val resolverExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "torrent-metadata").apply { isDaemon = true }
    }
    private val sessions = ConcurrentHashMap<String, TorrentSession>()
    private val byHash = ConcurrentHashMap<String, SharedTorrent>()
    private val closed = AtomicBoolean(false)
    @Volatile private var loopbackBaseUrl: String? = null

    init {
        check(root.isDirectory && root.canWrite()) { "Torrent storage is not writable" }
        TorrentStorageLocations.cleanupOrphanedSessionDirectories(root)
        sessionManager.start(SessionParams())
        sessionManager.startDht()
        applyPreferences()
    }

    @Synchronized
    fun prepare(rawMagnet: String, hold: TorrentHold): PreparedTorrent = TorrentStorageLocations.withCacheLock {
        check(!closed.get()) { "Torrent engine is stopping" }
        val magnet = MagnetLinkParser.parse(rawMagnet)
            ?: throw IllegalArgumentException("The add-on returned an invalid or unsupported magnet link")
        fun sameFile(session: TorrentSession) =
            session.shared.infoHash == magnet.infoHash &&
                session.magnet.selectedFileIndex == magnet.selectedFileIndex
        // A failed session cannot recover, so asking again must start over.
        sessions.entries.toList()
            .filter { (_, session) -> sameFile(session) && session.failure != null }
            .forEach { (token, session) -> if (sessions.remove(token, session)) stopSession(session) }
        sessions.values.firstOrNull(::sameFile)?.let { existing ->
            existing.holds.acquire(hold)
            existing.touch()
            return@withCacheLock existing.prepared
        }
        val running = byHash[magnet.infoHash]

        val token = UUID.randomUUID().toString().replace("-", "")
        val serverBaseUrl = checkNotNull(loopbackBaseUrl) { "Loopback stream server is not ready" }
        val prepared = PreparedTorrent(
            token = token,
            outputUrl = "$serverBaseUrl/stream/$token",
            displayName = magnet.displayName ?: "Torrent stream"
        )
        // Another file of a running torrent joins it; its priorities follow once it is resolved.
        val shared = running ?: SharedTorrent(magnet.infoHash, saveDirectoryFor(magnet.infoHash))
        val torrent = TorrentSession(shared, magnet, prepared).apply { holds.acquire(hold) }
        sessions[token] = torrent
        byHash[magnet.infoHash] = shared
        try {
            if (running == null) {
                // Upload mode allows peer discovery and metadata exchange without downloading unwanted files.
                sessionManager.download(magnet.toEngineUri(), shared.saveDirectory, TorrentFlags.UPLOAD_MODE)
            }
            resolverExecutor.execute { resolveMetadata(torrent) }
        } catch (error: Throwable) {
            sessions.remove(token)
            if (running == null) {
                byHash.remove(magnet.infoHash, shared)
                shared.saveDirectory.deleteRecursively()
            }
            throw IllegalStateException("Unable to start torrent: ${safeMessage(error)}", error)
        }
        prepared
    }

    private fun saveDirectoryFor(infoHash: String): File {
        val saveDirectory = File(root, infoHash.lowercase()).canonicalFile
        require(saveDirectory.path.startsWith(root.path + File.separator)) {
            "Torrent storage path is outside the configured directory"
        }
        check(saveDirectory.mkdirs() || saveDirectory.isDirectory) { "Torrent storage could not be created" }
        return saveDirectory
    }

    fun setLoopbackBaseUrl(value: String) {
        val uri = URI(value)
        require(uri.scheme.equals("http", ignoreCase = true))
        require(uri.host == "127.0.0.1" && uri.port in 1..65535)
        require(uri.rawUserInfo == null && uri.rawPath.orEmpty().isEmpty())
        loopbackBaseUrl = value
    }

    /** Gives up one [hold] on the file behind [outputUrl]; the last one ends its session. */
    fun release(outputUrl: String, hold: TorrentHold): Unit = TorrentStorageLocations.withCacheLock {
        val token = tokenOf(outputUrl) ?: return@withCacheLock
        val session = sessions[token] ?: return@withCacheLock
        session.holds.release(hold)
        if (!session.holds.isHeld && sessions.remove(token, session)) stopSession(session)
    }

    fun stopAll() = TorrentStorageLocations.withCacheLock {
        sessions.entries.toList().forEach { (token, session) ->
            if (sessions.remove(token, session)) stopSession(session)
        }
    }

    fun isIdle(): Boolean = sessions.isEmpty()

    /** Whether the file behind [outputUrl] has its metadata and can be downloaded. */
    fun readiness(outputUrl: String): TorrentReadiness {
        val torrent = sessionFor(outputUrl)
            ?: return TorrentReadiness.Failed("Stream session has ended", storageFull = false)
        torrent.failure?.let { return TorrentReadiness.Failed(it, torrent.storageFull) }
        return if (torrent.resolvedFile == null) TorrentReadiness.Pending else TorrentReadiness.Ready
    }

    /**
     * Stops fetching new data while the volume is down to its reserve, and carries on once space is
     * free again. Whatever is already downloaded stays playable.
     */
    fun enforceStorageLimit() = TorrentStorageLocations.withCacheLock {
        val available = availableStorageBytes() ?: return@withCacheLock
        sessions.values.filter { it.resolvedFile != null }.map { it.shared }.distinct().forEach { torrent ->
            setDownloadPaused(
                torrent,
                TorrentCachePolicy.shouldPauseDownloading(available, torrent.downloadPaused)
            )
        }
    }

    private fun setDownloadPaused(torrent: SharedTorrent, paused: Boolean) {
        if (torrent.downloadPaused == paused) return
        val handle = torrent.handle ?: return
        runCatching {
            if (paused) handle.setFlags(TorrentFlags.UPLOAD_MODE) else handle.unsetFlags(TorrentFlags.UPLOAD_MODE)
        }.onSuccess { torrent.downloadPaused = paused }
    }

    private fun sessionFor(outputUrl: String): TorrentSession? {
        val token = tokenOf(outputUrl) ?: return null
        return sessions[token]
    }

    private fun tokenOf(outputUrl: String): String? =
        runCatching { URI(outputUrl).rawPath.orEmpty().substringAfterLast('/') }
            .getOrNull()
            ?.takeIf { it.length == TOKEN_LENGTH && it.all(Char::isLetterOrDigit) }

    fun expireIdleSessions(nowElapsedRealtime: Long = SystemClock.elapsedRealtime()): Int =
        TorrentStorageLocations.withCacheLock {
            var expired = 0
            sessions.entries.toList().forEach { (token, session) ->
                val idleMillis = nowElapsedRealtime - session.lastTouchedElapsedRealtime
                if (session.holds.isExpired(session.failure != null, idleMillis) &&
                    sessions.remove(token, session)
                ) {
                    stopSession(session)
                    expired++
                }
            }
            expired
        }

    fun statusSnapshot(): TorrentStatusSnapshot {
        val rateDown = runCatching { sessionManager.downloadRate() }.getOrDefault(0L).coerceAtLeast(0L)
        val rateUp = runCatching { sessionManager.uploadRate() }.getOrDefault(0L).coerceAtLeast(0L)
        val currentSessions = sessions.values.toList()
        val torrentCount = currentSessions.map { it.shared }.distinct().size
        val peers = currentSessions.map { it.shared }.distinct().sumOf { torrent ->
            runCatching { torrent.handle?.peerInfo()?.size ?: 0 }.getOrDefault(0)
        }
        val label = when {
            currentSessions.isEmpty() -> "Ready; no active torrent sessions"
            currentSessions.any { it.failure != null } -> "A torrent could not be prepared"
            currentSessions.any { it.resolvedFile == null } -> "Waiting for torrent metadata"
            else -> "Streaming $torrentCount torrent${if (torrentCount == 1) "" else "s"}"
        }
        val names = currentSessions.map { session ->
            session.resolvedFile?.name ?: session.magnet.displayName
        }
        return TorrentStatusSnapshot(currentSessions.size, rateDown, rateUp, peers, label, names)
    }

    fun applyPreferences() {
        if (!sessionManager.isRunning()) return
        runCatching { sessionManager.downloadRateLimit(preferences.downloadLimitBytesPerSecond) }
        runCatching { sessionManager.uploadRateLimit(preferences.uploadLimitBytesPerSecond) }
        runCatching { sessionManager.maxPeers(MAX_PEERS) }
    }

    override fun fileInfo(token: String, isClientConnected: () -> Boolean): TorrentFileInfo {
        val torrent = sessions[token] ?: throw StreamHttpException(404, "Stream session has ended")
        torrent.touch()
        val file = awaitResolvedFile(torrent, isClientConnected)
        return TorrentFileInfo(file.name, file.size, contentType(file.name))
    }

    override fun stream(
        token: String,
        start: Long,
        endInclusive: Long,
        output: java.io.OutputStream,
        isClientConnected: () -> Boolean
    ) {
        val torrent = sessions[token] ?: throw StreamHttpException(404, "Stream session has ended")
        val file = awaitResolvedFile(torrent, isClientConnected)
        if (start < 0 || start >= file.size || endInclusive < start || endInclusive >= file.size) {
            throw StreamHttpException(416, "Requested range is outside the selected file")
        }

        var cursor = start
        while (cursor <= endInclusive) {
            if (torrent.cancelled.get()) throw StreamHttpException(410, "Playback session has ended")
            torrent.touch()
            val length = minOf(CHUNK_BYTES.toLong(), endInclusive - cursor + 1L).toInt()
            awaitPieces(torrent, file, cursor, length, isClientConnected)
            torrent.handle?.flushCache()
            RandomAccessFile(file.file, "r").use { input ->
                input.seek(cursor)
                var remaining = length
                val buffer = ByteArray(minOf(length, IO_BUFFER_BYTES))
                while (remaining > 0) {
                    if (torrent.cancelled.get()) throw StreamHttpException(410, "Playback session has ended")
                    val read = input.read(buffer, 0, minOf(remaining, buffer.size))
                    if (read < 0) throw StreamHttpException(503, "Downloaded torrent data is not ready yet")
                    output.write(buffer, 0, read)
                    remaining -= read
                }
            }
            output.flush()
            cursor += length
        }
        torrent.touch()
    }

    fun cacheStatus(): TorrentCacheStatus = TorrentStorageLocations.withCacheLock {
        val cached = downloadedTemporaryTorrentBytes()
        val available = availableStorageBytes()
        TorrentCacheStatus(
            cachedBytes = cached,
            cacheLimitBytes = cached + TorrentCachePolicy.usableBytes(available ?: 0L),
            availableStorageBytes = available,
            activeSessionCount = sessions.size
        )
    }

    fun clearDownloadedData(): TorrentCacheClearResult = TorrentStorageLocations.withCacheLock {
        if (!isIdle()) return@withCacheLock TorrentCacheClearResult.PLAYBACK_ACTIVE
        val cleared = TorrentStorageLocations.clearSessionDirectories(root)
        if (cleared) TorrentCacheClearResult.CLEARED else TorrentCacheClearResult.FAILED
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        stopAll()
        resolverExecutor.shutdownNow()
        runCatching { sessionManager.stop() }
    }

    private fun resolveMetadata(torrent: TorrentSession) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(METADATA_TIMEOUT_SECONDS)
        try {
            var handle: TorrentHandle? = null
            var info: TorrentInfo? = null
            val hash = Sha1Hash.parseHex(torrent.magnet.infoHash)
            while (!torrent.cancelled.get() && System.nanoTime() < deadline) {
                handle = runCatching { sessionManager.find(hash) }.getOrNull()
                if (handle?.isValid() == true) {
                    torrent.handle = handle
                    info = runCatching { handle.torrentFile() }.getOrNull()
                }
                if (info?.isValid() == true && info.numFiles() > 0) break
                if (torrent.cancelled.get()) {
                    removeIfAbandoned(torrent.shared, handle)
                    return
                }
                Thread.sleep(METADATA_POLL_MILLIS)
            }
            if (torrent.cancelled.get()) {
                removeIfAbandoned(torrent.shared, handle)
                return
            }
            if (handle?.isValid() != true || info?.isValid() != true || info.numFiles() == 0) {
                throw IllegalStateException("No torrent metadata arrived; check tracker and peer availability")
            }
            torrent.handle = handle
            torrent.info = info
            val files = info.files()
            val selectedIndex = selectFile(torrent.magnet.selectedFileIndex, info)
            val virtualPath = files.filePath(selectedIndex)
            val file = File(torrent.saveDirectory, virtualPath).canonicalFile
            require(file.path.startsWith(torrent.saveDirectory.path + File.separator)) {
                "Torrent path is outside private storage"
            }
            val size = files.fileSize(selectedIndex)
            require(size > 0L) { "Selected torrent file is empty" }

            val fileOffset = files.fileOffset(selectedIndex)
            val pieceLength = info.pieceLength().toLong()
            require(pieceLength > 0L) { "Torrent has an invalid piece size" }
            val resolved = ResolvedTorrentFile(
                index = selectedIndex,
                name = File(virtualPath).name,
                file = file,
                size = size,
                fileOffset = fileOffset,
                pieceLength = pieceLength,
                info = info
            )
            checkFileFits(torrent, handle, resolved)

            val readyHandle: TorrentHandle = handle
            val fileCount = info.numFiles()
            TorrentStorageLocations.withCacheLock {
                if (torrent.cancelled.get()) return@withCacheLock
                torrent.resolvedFile = resolved
                applyFilePriorities(torrent.shared, fileCount)
                if (!torrent.shared.downloadPaused) readyHandle.unsetFlags(TorrentFlags.UPLOAD_MODE)
                readyHandle.resume()
                readyHandle.setSequentialRange((fileOffset / pieceLength).toInt())
            }
            torrent.touch()
            torrent.readyMonitor.synchronizedNotifyAll()
        } catch (error: Throwable) {
            if (!torrent.cancelled.get()) {
                torrent.failure = safeMessage(error)
                torrent.readyMonitor.synchronizedNotifyAll()
            }
        }
    }

    /** Rejects a file that cannot fit before any of it is downloaded. */
    private fun checkFileFits(torrent: TorrentSession, handle: TorrentHandle, file: ResolvedTorrentFile): Unit =
        TorrentStorageLocations.withCacheLock {
            val firstPiece = (file.fileOffset / file.pieceLength).toInt()
            val lastPiece = ((file.fileOffset + file.size - 1L) / file.pieceLength).toInt()
            val missing = (firstPiece..lastPiece)
                .filterNot(handle::havePiece)
                .sumOf { pieceBytesInSelectedFile(file, it) }
            // A download also writes its own copy of the file.
            val required = missing * if (torrent.holds.isDownload) 2L else 1L
            var available = availableStorageBytes()
                ?: throw IllegalStateException(appContext.getString(R.string.torrent_storage_check_failed))
            if (!TorrentCachePolicy.fits(required, available)) {
                TorrentStorageLocations.cleanupOrphanedSessionDirectories(
                    root,
                    liveNames = byHash.keys.mapTo(mutableSetOf()) { it.lowercase() }
                )
                available = availableStorageBytes() ?: available
            }
            if (!TorrentCachePolicy.fits(required, available)) {
                torrent.storageFull = true
                throw IllegalStateException(
                    appContext.getString(
                        R.string.torrent_file_too_large,
                        Formatter.formatShortFileSize(appContext, required),
                        Formatter.formatShortFileSize(appContext, TorrentCachePolicy.usableBytes(available))
                    )
                )
            }
        }

    /** Ends one file's session; the torrent itself goes with its last file. */
    private fun stopSession(torrent: TorrentSession) {
        torrent.cancelled.set(true)
        torrent.readyMonitor.synchronizedNotifyAll()
        val shared = torrent.shared
        if (sessions.values.any { it.shared === shared }) {
            val info = torrent.resolvedFile?.info ?: return
            runCatching {
                applyFilePriorities(shared, info.numFiles())
                shared.handle?.clearPieceDeadlines()
            }
            return
        }
        byHash.remove(shared.infoHash, shared)
        val handle = shared.handle
            ?: runCatching { sessionManager.find(Sha1Hash.parseHex(shared.infoHash)) }.getOrNull()
        removeFromEngine(handle)
        shared.saveDirectory.deleteRecursively()
    }

    /** A cancelled metadata wait must not remove a torrent that other files or a new session use. */
    private fun removeIfAbandoned(torrent: SharedTorrent, handle: TorrentHandle?): Unit =
        TorrentStorageLocations.withCacheLock {
            if (byHash[torrent.infoHash] == null) removeFromEngine(handle)
        }

    private fun removeFromEngine(handle: TorrentHandle?) {
        if (handle == null || !runCatching { handle.isValid() }.getOrDefault(false)) return
        runCatching { handle.pause() }
        runCatching { sessionManager.remove(handle) }
    }

    /** Downloads exactly the files that still have a session. */
    private fun applyFilePriorities(torrent: SharedTorrent, fileCount: Int) {
        val handle = torrent.handle ?: return
        val priorities = Priority.array(Priority.IGNORE, fileCount)
        sessions.values
            .filter { it.shared === torrent }
            .mapNotNull { it.resolvedFile?.index }
            .forEach { priorities[it] = Priority.DEFAULT }
        handle.prioritizeFiles(priorities)
    }

    private fun selectFile(requestedIndex: Int?, info: TorrentInfo): Int {
        val storage = info.files()
        if (requestedIndex != null) {
            require(requestedIndex in 0 until info.numFiles()) { "Selected file index is not in this torrent" }
            require(!storage.padFileAt(requestedIndex)) { "Selected torrent file is padding data" }
            return requestedIndex
        }
        val videoExtensions = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "mpg", "mpeg", "ts", "wmv")
        return (0 until info.numFiles())
            .filterNot(storage::padFileAt)
            .filter { File(storage.filePath(it)).extension.lowercase() in videoExtensions }
            .maxByOrNull(storage::fileSize)
            ?: throw IllegalStateException("Torrent metadata contains no supported video file")
    }

    private fun contentType(fileName: String): String = when (File(fileName).extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "mpg", "mpeg" -> "video/mpeg"
        "ts" -> "video/mp2t"
        "wmv" -> "video/x-ms-wmv"
        else -> "application/octet-stream"
    }

    private fun awaitResolvedFile(
        torrent: TorrentSession,
        isClientConnected: () -> Boolean
    ): ResolvedTorrentFile {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(STREAM_READY_TIMEOUT_SECONDS)
        fun isPending() = torrent.resolvedFile == null && torrent.failure == null && !torrent.cancelled.get()
        while (isPending()) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) throw StreamHttpException(503, "Timed out waiting for torrent metadata")
            if (!isClientConnected()) throw StreamHttpException(499, "Client closed the connection")
            synchronized(torrent.readyMonitor) {
                if (isPending()) {
                    TimeUnit.NANOSECONDS.timedWait(
                        torrent.readyMonitor,
                        minOf(remaining, TimeUnit.MILLISECONDS.toNanos(CLIENT_CHECK_MILLIS))
                    )
                }
            }
        }
        if (torrent.cancelled.get()) throw StreamHttpException(410, "Playback session has ended")
        torrent.resolvedFile?.let { return it }
        throw StreamHttpException(503, torrent.failure ?: "Torrent metadata is unavailable")
    }

    private fun awaitPieces(
        torrent: TorrentSession,
        file: ResolvedTorrentFile,
        offset: Long,
        length: Int,
        isClientConnected: () -> Boolean
    ) {
        val handle = torrent.handle ?: throw StreamHttpException(503, "Torrent engine is not ready")
        val absoluteStart = file.fileOffset + offset
        val absoluteEnd = absoluteStart + length - 1L
        val firstPiece = (absoluteStart / file.pieceLength).toInt()
        val lastPiece = (absoluteEnd / file.pieceLength).toInt()
        val prefetchEnd = minOf(file.size - 1L, offset + preferences.bufferMiB * BYTES_PER_MIB)
        val prefetchLast = ((file.fileOffset + prefetchEnd) / file.pieceLength).toInt()
        val targetLast = maxOf(lastPiece, prefetchLast)
        requireStorageFor(torrent, file, firstPiece..lastPiece)
        handle.setSequentialRange(firstPiece, targetLast)
        for (piece in firstPiece..targetLast) {
            if (!handle.havePiece(piece)) {
                val relativePiece = piece - firstPiece
                handle.setPieceDeadline(
                    piece,
                    (relativePiece * PIECE_DEADLINE_STEP_MS).coerceAtMost(MAX_PIECE_DEADLINE_MS)
                )
            }
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(PIECE_TIMEOUT_SECONDS)
        while (System.nanoTime() < deadline) {
            if (torrent.cancelled.get()) throw StreamHttpException(410, "Playback session has ended")
            var ready = true
            for (piece in firstPiece..lastPiece) {
                if (!handle.havePiece(piece)) {
                    ready = false
                    break
                }
            }
            if (ready) return
            // Downloading stopped for lack of space: these pieces are not coming.
            if (torrent.shared.downloadPaused) requireStorageFor(torrent, file, firstPiece..lastPiece)
            // An abandoned request (seek, retry, player closed) must free its worker.
            if (!isClientConnected()) throw StreamHttpException(499, "Client closed the connection")
            Thread.sleep(PIECE_POLL_MILLIS)
        }
        throw StreamHttpException(503, "Timed out waiting for torrent pieces")
    }

    /**
     * Fails a read that needs new data there is no room for. Data already on the device is never
     * refused, and the session and its files are kept.
     */
    private fun requireStorageFor(torrent: TorrentSession, file: ResolvedTorrentFile, pieces: IntRange): Unit =
        TorrentStorageLocations.withCacheLock {
            val handle = torrent.handle ?: throw StreamHttpException(503, "Torrent engine is not ready")
            val missing = pieces
                .filterNot(handle::havePiece)
                .sumOf { pieceBytesInSelectedFile(file, it) }
            if (missing <= 0L) return@withCacheLock
            val available = availableStorageBytes()
                ?: throw StreamHttpException(507, appContext.getString(R.string.torrent_storage_check_failed))
            val required = missing * if (torrent.holds.isDownload) 2L else 1L
            if (!TorrentCachePolicy.fits(required, available)) {
                setDownloadPaused(torrent.shared, true)
                throw StreamHttpException(507, appContext.getString(R.string.torrent_cache_capacity_reached))
            }
        }

    private fun pieceBytesInSelectedFile(file: ResolvedTorrentFile, pieceIndex: Int): Long {
        val pieceStart = pieceIndex.toLong() * file.pieceLength
        val pieceEnd = pieceStart + file.pieceLength
        val fileEnd = file.fileOffset + file.size
        return (minOf(pieceEnd, fileEnd) - maxOf(pieceStart, file.fileOffset)).coerceAtLeast(0L)
    }

    private fun downloadedTemporaryTorrentBytes(): Long = sessions.values
        .groupBy { it.shared }
        .filterValues { files -> files.none { it.holds.isDownload } }
        .keys
        .sumOf { torrent ->
            runCatching { torrent.handle?.status()?.totalDone()?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        }

    private fun availableStorageBytes(): Long? =
        runCatching { StatFs(root.absolutePath).availableBytes }.getOrNull()

    private data class ResolvedTorrentFile(
        val index: Int,
        val name: String,
        val file: File,
        val size: Long,
        val fileOffset: Long,
        val pieceLength: Long,
        val info: TorrentInfo
    )

    /** One torrent in libtorrent, shared by the sessions of the files being used from it. */
    private class SharedTorrent(val infoHash: String, val saveDirectory: File) {
        @Volatile var handle: TorrentHandle? = null
        @Volatile var downloadPaused = false
    }

    private class TorrentSession(
        val shared: SharedTorrent,
        val magnet: MagnetLink,
        val prepared: PreparedTorrent
    ) {
        val holds = TorrentHolds()
        var handle: TorrentHandle?
            get() = shared.handle
            set(value) { shared.handle = value }
        val saveDirectory: File get() = shared.saveDirectory
        val cancelled = AtomicBoolean(false)
        val readyMonitor = Object()
        @Volatile var info: TorrentInfo? = null
        @Volatile var resolvedFile: ResolvedTorrentFile? = null
        @Volatile var failure: String? = null
        @Volatile var storageFull = false
        @Volatile var lastTouchedElapsedRealtime: Long = SystemClock.elapsedRealtime()

        fun touch() {
            lastTouchedElapsedRealtime = SystemClock.elapsedRealtime()
        }
    }

    private fun Object.synchronizedNotifyAll() {
        synchronized(this) { notifyAll() }
    }

    private fun safeMessage(error: Throwable): String =
        error.message?.take(240)?.takeIf(String::isNotBlank) ?: "Torrent operation failed"

    companion object {
        private const val TOKEN_LENGTH = 32
        private const val MAX_PEERS = 80
        private const val MAX_PIECE_DEADLINE_MS = 20_000
        private const val PIECE_DEADLINE_STEP_MS = 500
        private const val PIECE_POLL_MILLIS = 125L
        private const val CLIENT_CHECK_MILLIS = 500L
        private const val METADATA_POLL_MILLIS = 250L
        private const val METADATA_TIMEOUT_SECONDS = 180L
        private const val STREAM_READY_TIMEOUT_SECONDS = 180L
        private const val PIECE_TIMEOUT_SECONDS = 90L
        private const val CHUNK_BYTES = 256 * 1024
        private const val IO_BUFFER_BYTES = 64 * 1024
        private const val BYTES_PER_MIB = 1024L * 1024L
    }
}

internal data class ByteRange(val start: Long, val endInclusive: Long)

internal class StreamHttpException(val statusCode: Int, override val message: String) : Exception(message)
