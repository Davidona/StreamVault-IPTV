package com.streamvault.feature.provider.setup

import android.content.Context
import com.streamvault.feature.provider.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun cleanupOldImportedM3uFiles(
    filesDir: java.io.File,
    protectedFileUris: Set<String>,
    keepLatest: Int
) {
    val protectedPaths = protectedFileUris
        .mapNotNull { it.removePrefix("file://").takeIf { p -> p.isNotBlank() } }
        .toSet()

    val importedFiles = filesDir
        .listFiles { file ->
            file.isFile && file.name.startsWith("m3u_") &&
                (file.name.endsWith(".m3u") || file.name.endsWith(".m3u8"))
        }
        ?.sortedByDescending { it.lastModified() }
        ?: return

    importedFiles.drop(keepLatest).forEach { stale ->
        if (stale.absolutePath !in protectedPaths) runCatching { stale.delete() }
    }
}

/**
 * Local M3U files that must survive cleanup after setup completes. The previously saved file is
 * released only once the replacement is committed ([committed], i.e. READY). While a staged edit
 * is still pending or failed the committed provider row keeps pointing at it, and a rejected edit
 * would otherwise be left without its file. Stale files are collected later by the age-based
 * cleanup once no provider references them.
 */
internal fun protectedLocalM3uUris(
    knownLocalM3uUrls: Set<String>,
    previousLocal: String?,
    selectedLocal: String?,
    committed: Boolean
): Set<String> = buildSet {
    knownLocalM3uUrls.forEach { knownUri ->
        if (!committed || knownUri != previousLocal || previousLocal == selectedLocal) add(knownUri)
    }
    selectedLocal?.let(::add)
}

internal suspend fun cleanupOldImportedM3uFilesAsync(
    filesDir: java.io.File,
    protectedFileUris: Set<String>,
    keepLatest: Int
) = withContext(Dispatchers.IO) {
    cleanupOldImportedM3uFiles(filesDir, protectedFileUris, keepLatest)
}

internal fun resolveFileImportError(context: Context, error: Throwable): String {
    val msg = error.message.orEmpty()
    val isStorageFull = msg.contains("ENOSPC", ignoreCase = true) ||
        msg.contains("no space", ignoreCase = true) ||
        msg.contains("space left", ignoreCase = true)
    return if (isStorageFull) context.getString(R.string.setup_file_import_storage_full)
    else context.getString(R.string.setup_file_import_failed)
}
