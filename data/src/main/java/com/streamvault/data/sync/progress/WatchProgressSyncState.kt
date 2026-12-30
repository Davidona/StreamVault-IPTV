package com.streamvault.data.sync.progress

/**
 * Device-local bookkeeping of watch progress sync. Never part of a configuration backup: a second device
 * restored from this device's backup must keep its own device id and markers.
 */
interface WatchProgressSyncState {
    /** Random id of this installation, created on first use. */
    suspend fun deviceId(): String

    /** Hash of the last payload uploaded successfully (excluding its write time), or null. */
    suspend fun lastUploadHash(): String?
    suspend fun setLastUploadHash(hash: String)

    /** Per remote file id: marker of the version already applied here. */
    suspend fun appliedMarkers(): Map<String, String>
    suspend fun setAppliedMarkers(markers: Map<String, String>)

    /** Google's clock minus this device's clock as last measured; 0 while unknown or negligible. */
    suspend fun clockOffsetMs(): Long
    suspend fun setClockOffsetMs(value: Long)

    suspend fun setLastSyncedAtMs(value: Long)
}
