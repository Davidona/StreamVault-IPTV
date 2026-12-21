package com.streamvault.data.manager.recording

import android.annotation.SuppressLint
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import java.io.File

/**
 * Free space that must remain while a capture runs. Below it the capture is stopped gracefully and
 * the part already written is kept. Lower than the 512 MB needed to start, so a recording that
 * began with enough room is not stopped immediately by normal fluctuation.
 */
internal const val MIN_FREE_SPACE_DURING_CAPTURE_BYTES = 256L * 1024L * 1024L

/** How often free space is probed during a capture. At 50 Mbit/s this is about 190 MB of data. */
internal const val RECORDING_SPACE_CHECK_INTERVAL_MS = 30_000L

/** Thrown from the capture progress callback when storage is nearly full. Not an IOException, so engines never retry it. */
internal class InsufficientRecordingStorageException(val availableBytes: Long) :
    RuntimeException("Recording stopped: storage is almost full (${availableBytes / 1_048_576} MB free).")

/**
 * Probes free space at most once per [checkIntervalMs]. [probe] returns null when the free space
 * cannot be determined (SMB, some SAF volumes); such targets are never stopped by this check.
 */
internal class RecordingStorageMonitor(
    private val minFreeBytes: Long = MIN_FREE_SPACE_DURING_CAPTURE_BYTES,
    private val checkIntervalMs: Long = RECORDING_SPACE_CHECK_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val probe: () -> Long?
) {
    private var lastCheckAtMs: Long? = null

    /** Returns the available bytes when they are below the minimum, otherwise null. */
    @Synchronized
    fun lowSpaceBytesOrNull(): Long? {
        val now = clock()
        val last = lastCheckAtMs
        if (last != null && now - last < checkIntervalMs) return null
        lastCheckAtMs = now
        val available = runCatching(probe).getOrNull() ?: return null
        return available.takeIf { it < minFreeBytes }
    }
}

/** Best-effort free bytes for the volume that holds [target]; null when it cannot be determined. */
internal fun availableBytesFor(target: RecordingOutputTarget): Long? = when (target) {
    is RecordingOutputTarget.FileTarget -> statFsAvailable(target.file.parentFile)
    is RecordingOutputTarget.DocumentTarget -> documentVolumeDirectory(target.uri)?.let(::statFsAvailable)
    is RecordingOutputTarget.SmbTarget -> null
}

// A low-space check for a recording target, which may be removable storage or a SAF volume:
// StorageManager.getAllocatableBytes only covers app-specific internal volumes, so it can't stand in.
@SuppressLint("UsableSpace")
private fun statFsAvailable(directory: File?): Long? {
    if (directory == null) return null
    return runCatching { StatFs(directory.absolutePath).availableBytes }.getOrNull()
        ?: directory.usableSpace.takeIf { it > 0L }
}

/** Maps an external-storage SAF document to its volume root; other providers are not measurable. */
private fun documentVolumeDirectory(uri: android.net.Uri): File? {
    if (uri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY) return null
    val volume = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        ?.substringBefore(':')
        ?.takeIf { it.isNotBlank() }
        ?: return null
    return if (volume.equals("primary", ignoreCase = true)) {
        Environment.getExternalStorageDirectory()
    } else {
        File("/storage/$volume")
    }
}

private const val EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"
