package com.streamvault.data.playlist

import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylists
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Owns the folder of managed playlist files. Writes go to a temp file in the same folder and are
 * renamed over the target, so a crash mid-write never leaves a half-written playlist for the
 * importer to read.
 *
 * The folder is separate from imported M3U files (`files/m3u_*.m3u`), which setup cleans up when
 * no provider references them; nothing here is touched by that cleanup.
 */
class ManagedPlaylistFileStore(private val directory: File) {

    fun newPlaylistFile(): File {
        ensureDirectory()
        return File(directory, "${UUID.randomUUID()}.${ManagedPlaylists.FILE_EXTENSION}")
    }

    /** `file:///…` with forward slashes, the same shape setup uses for imported M3U files. */
    fun fileUrl(file: File): String {
        val path = file.absolutePath.replace(File.separatorChar, '/')
        return "file://" + if (path.startsWith("/")) path else "/$path"
    }

    /** The file behind [url], or null when [url] is not a managed playlist in this folder. */
    fun fileFor(url: String): File? {
        if (!ManagedPlaylists.isManagedPlaylistUrl(url)) return null
        val file = runCatching { File(java.net.URI(url.trim())) }
            .getOrElse { File(url.trim().removePrefix("file://")) }
        return file.takeIf { it.parentFile?.canonicalPath == directory.canonicalPath }
    }

    fun read(file: File): List<ManagedPlaylistEntry> =
        if (file.isFile) ManagedPlaylistCodec.parse(file.readText(Charsets.UTF_8)) else emptyList()

    /**
     * A file named [name] directly inside this folder, or null when [name] is not a plain file name
     * (separators, `..`, empty) or would resolve outside the folder through a symlink.
     */
    fun fileNamed(name: String): File? {
        if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it == '\u0000' }) {
            return null
        }
        val file = File(directory, name)
        return file.takeIf { it.canonicalFile.parentFile == directory.canonicalFile }
    }

    fun write(file: File, entries: List<ManagedPlaylistEntry>) {
        writeText(file, ManagedPlaylistCodec.encode(entries))
    }

    /** Replaces [file] with [text] using the same temp-file-and-rename step as [write]. */
    fun writeText(file: File, text: String) {
        ensureDirectory()
        val temp = File(directory, "${file.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            // Some file systems refuse to rename over an existing file.
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                throw IOException("Could not replace ${file.name}")
            }
        }
    }

    /**
     * Deletes playlist files no provider points at any more (a playlist deleted from provider
     * settings leaves its file behind). [referencedUrls] are the playlist URLs of all providers.
     */
    fun pruneUnreferenced(referencedUrls: Collection<String>) {
        val referenced = referencedUrls.mapNotNull { fileFor(it)?.canonicalPath }.toSet()
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.canonicalPath !in referenced) file.delete()
        }
    }

    fun delete(file: File) {
        file.delete()
        File(directory, "${file.name}.tmp").delete()
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Could not create ${directory.name}")
        }
    }
}
