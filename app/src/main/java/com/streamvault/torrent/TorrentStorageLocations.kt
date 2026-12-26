package com.streamvault.torrent

import android.content.Context
import java.io.File

internal data class TorrentStorageLocation(
    val label: String,
    val directory: File
)

/** Torrent data may use all free space on its volume except a reserve. */
internal object TorrentCachePolicy {
    const val MIN_FREE_STORAGE_BYTES = 512L * 1024L * 1024L
    private const val RESUME_HEADROOM_BYTES = 128L * 1024L * 1024L

    /** Data already on the device ([newBytes] of zero) always fits. */
    fun fits(newBytes: Long, availableBytes: Long): Boolean =
        newBytes <= 0L || availableBytes - newBytes >= MIN_FREE_STORAGE_BYTES

    /** Free space that new torrent data may still take. */
    fun usableBytes(availableBytes: Long): Long =
        (availableBytes - MIN_FREE_STORAGE_BYTES).coerceAtLeast(0L)

    /** Resuming needs some headroom, so downloading does not flap around the reserve. */
    fun shouldPauseDownloading(availableBytes: Long, paused: Boolean): Boolean =
        availableBytes < MIN_FREE_STORAGE_BYTES + if (paused) RESUME_HEADROOM_BYTES else 0L
}

internal object TorrentStorageLocations {
    private val cacheLock = Any()

    fun <T> withCacheLock(action: () -> T): T = synchronized(cacheLock, action)

    fun available(context: Context): List<TorrentStorageLocation> {
        val locations = mutableListOf(TorrentStorageLocation("Private app storage", context.filesDir))
        val seen = locations.mapTo(mutableSetOf()) { canonicalPath(it.directory) }
        context.getExternalFilesDirs(null).filterNotNull().forEachIndexed { index, directory ->
            val canonical = canonicalPath(directory)
            if (seen.add(canonical)) {
                val label = if (index == 0) {
                    "Device storage (app-private)"
                } else {
                    "Removable storage ${index}"
                }
                locations += TorrentStorageLocation(label, directory)
            }
        }
        return locations
    }

    fun torrentDirectory(context: Context, selectedIndex: Int): File {
        val location = available(context).getOrNull(selectedIndex)
            ?: available(context).first()
        return File(location.directory, "torrent-cache").canonicalFile
    }

    /** Removes the data of torrents that have no session; [liveNames] are left alone. */
    fun cleanupOrphanedSessionDirectories(root: File, liveNames: Set<String> = emptySet()): Boolean = withCacheLock {
        removeSessionDirectories(root, liveNames)
    }

    fun clearSessionDirectories(root: File): Boolean = withCacheLock {
        removeSessionDirectories(root)
    }

    private fun removeSessionDirectories(root: File, keep: Set<String> = emptySet()): Boolean {
        if (!root.exists() && !root.mkdirs()) return false
        val entries = root.listFiles() ?: return false
        var success = true
        entries
            .filter { it.isDirectory && TORRENT_DIRECTORY_NAME.matches(it.name) && it.name !in keep }
            .forEach { directory ->
                if (!directory.deleteRecursively()) success = false
            }
        return success
    }

    private fun canonicalPath(file: File): String =
        runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    private val TORRENT_DIRECTORY_NAME = Regex("[a-f0-9]{40}")
}
