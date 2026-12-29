package com.streamvault.data.manager

import java.io.File

/**
 * Keeps the ETag of each partly downloaded file, so a resume can ask the server to send the rest
 * only when the file is still the same one. Best effort: a download without one resumes as before.
 */
internal class DownloadValidatorStore(filesDir: File) {

    private val directory = File(filesDir, "download_validators")

    fun get(downloadId: String): String? = runCatching {
        File(directory, downloadId).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Stores [etag], or forgets the old one when the server sent none that If-Range accepts. */
    fun put(downloadId: String, etag: String?) {
        runCatching {
            val file = File(directory, downloadId)
            // A weak ETag does not promise identical bytes and must not be sent in If-Range.
            val strong = etag?.trim()?.takeIf { it.startsWith("\"") }
            if (strong == null) {
                file.delete()
            } else {
                directory.mkdirs()
                file.writeText(strong)
            }
        }
    }
}
