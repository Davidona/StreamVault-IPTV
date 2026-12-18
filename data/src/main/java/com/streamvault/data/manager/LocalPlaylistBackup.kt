package com.streamvault.data.manager

import com.streamvault.data.playlist.ManagedPlaylistFileStore
import com.streamvault.domain.model.ManagedPlaylists
import java.io.File
import java.io.IOException
import java.util.Locale

internal enum class LocalPlaylistKind { MANAGED, IMPORTED }

/** A local playlist file identified only by kind and plain file name, never by a path. */
internal data class LocalPlaylistRef(val kind: LocalPlaylistKind, val fileName: String)

/**
 * Backup support for M3U providers whose playlist is a file in app storage: hand-made managed
 * playlists (`files/user_playlists/<name>.m3u`) and imported M3U files (`files/m3u_<millis>.m3u`).
 *
 * A backup is untrusted input. Nothing here follows a path from it: a URL is reduced to a validated
 * plain file name, and the file is always looked up in or written to this device's own folders
 * through [ManagedPlaylistFileStore], which refuses names that leave its folder.
 */
internal object LocalPlaylistBackup {
    const val MAX_FILE_BYTES = 2 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 4 * 1024 * 1024

    /**
     * The importer rejects any JSON string longer than 8192 characters, counted after escaping
     * (Gson may write one character as 6). Short chunks stay far below that in the worst case.
     */
    const val CHUNK_CHARS = 1024

    private val MANAGED_NAME = Regex("^[A-Za-z0-9_-]{1,64}\\.${ManagedPlaylists.FILE_EXTENSION}$")
    private val IMPORTED_NAME = Regex("^m3u_[0-9]{1,19}\\.(m3u|m3u8)$", RegexOption.IGNORE_CASE)

    /** The local playlist [url] names, or null for remote URLs and files this feature does not own. */
    fun classify(url: String?): LocalPlaylistRef? {
        val value = url?.trim().orEmpty()
        if (!value.startsWith("file:", ignoreCase = true)) return null
        val path = value.substringAfter(':').substringBefore('?').substringBefore('#')
        val segments = path.split('/').filter { it.isNotEmpty() }
        val name = segments.lastOrNull() ?: return null
        val parent = segments.getOrNull(segments.size - 2)
        return when {
            parent == ManagedPlaylists.DIRECTORY_NAME && MANAGED_NAME.matches(name) ->
                LocalPlaylistRef(LocalPlaylistKind.MANAGED, name.lowercase(Locale.ROOT))
            IMPORTED_NAME.matches(name) -> LocalPlaylistRef(LocalPlaylistKind.IMPORTED, name.lowercase(Locale.ROOT))
            else -> null
        }
    }

    /**
     * Device-independent identity of a local playlist. The folder differs between installs and
     * users, so identity uses the file name only. That is what lets references in a backup keep
     * resolving to the provider after its file was restored at a new path.
     */
    fun stableIdentity(url: String): String? = classify(url)?.let {
        "file:local-playlist/${it.kind.name.lowercase(Locale.ROOT)}/${it.fileName}"
    }

    private fun storeFor(filesDir: File, kind: LocalPlaylistKind) = ManagedPlaylistFileStore(
        if (kind == LocalPlaylistKind.MANAGED) File(filesDir, ManagedPlaylists.DIRECTORY_NAME) else filesDir
    )

    /** Splits [text] into chunks of at most [CHUNK_CHARS] characters, never inside a surrogate pair. */
    fun chunk(text: String): List<String> {
        val chunks = ArrayList<String>(text.length / CHUNK_CHARS + 1)
        var start = 0
        while (start < text.length) {
            var end = minOf(start + CHUNK_CHARS, text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end -= 1
            chunks += text.substring(start, end)
            start = end
        }
        return chunks
    }

    /** Text for [chunks], or null when it is too large, blank, or not plain text (NUL bytes). */
    fun assemble(chunks: List<String>): String? {
        var length = 0L
        for (chunk in chunks) {
            length += chunk.length
            // UTF-8 never uses fewer bytes than characters, so this bound is safe to check early.
            if (length > MAX_FILE_BYTES) return null
        }
        val text = buildString(length.toInt()) { chunks.forEach(::append) }
        if (text.isBlank() || text.indexOf('\u0000') >= 0) return null
        if (text.toByteArray(Charsets.UTF_8).size > MAX_FILE_BYTES) return null
        return text
    }

    /**
     * Writes [text] for the playlist [url] names into this device's own storage and returns the
     * new `file://` URL, or null when [url] is not a local playlist URL or writing failed.
     *
     * The file keeps the validated name from the backup (a plain name in our own folder), so the
     * provider's identity is unchanged and a second restore finds the provider it already created.
     * A managed playlist whose name is not plain gets a fresh `user_playlists/<uuid>.m3u` instead.
     */
    fun restore(filesDir: File, url: String, text: String): String? {
        val ref = classify(url)
        return try {
            if (ref != null) {
                val store = storeFor(filesDir, ref.kind)
                val file = store.fileNamed(ref.fileName) ?: return null
                store.writeText(file, text)
                store.fileUrl(file)
            } else if (ManagedPlaylists.isManagedPlaylistUrl(url)) {
                val store = storeFor(filesDir, LocalPlaylistKind.MANAGED)
                val file = store.newPlaylistFile()
                store.writeText(file, text)
                store.fileUrl(file)
            } else {
                null
            }
        } catch (e: IOException) {
            android.util.Log.w("BackupManager", "Could not restore a local playlist file", e)
            null
        } catch (e: SecurityException) {
            android.util.Log.w("BackupManager", "Could not restore a local playlist file", e)
            null
        }
    }

    /** Reads local playlist files for export within a shared size budget. */
    class Exporter(private val filesDir: File?) {
        private var remainingBytes = MAX_TOTAL_BYTES

        /** Chunked content of the file [url] names, or null when there is none to embed. */
        fun read(url: String): List<String>? {
            val ref = classify(url) ?: return null
            val root = filesDir ?: return null
            return try {
                val file = storeFor(root, ref.kind).fileNamed(ref.fileName)?.takeIf { it.isFile } ?: return null
                val size = file.length()
                if (size > MAX_FILE_BYTES || size > remainingBytes) {
                    android.util.Log.w("BackupManager", "Local playlist ${ref.fileName} is too large to embed ($size bytes)")
                    return null
                }
                val text = String(file.readBytes(), Charsets.UTF_8)
                if (text.isBlank() || text.indexOf('\u0000') >= 0) return null
                remainingBytes -= size.toInt()
                chunk(text)
            } catch (e: IOException) {
                android.util.Log.w("BackupManager", "Could not read local playlist ${ref.fileName}", e)
                null
            } catch (e: SecurityException) {
                android.util.Log.w("BackupManager", "Could not read local playlist ${ref.fileName}", e)
                null
            }
        }
    }
}
