package com.streamvault.data.manager

import com.streamvault.domain.model.Result

data class DriveAppDataFile(
    val id: String,
    val name: String,
    val modifiedAtMs: Long?,
    val sizeBytes: Long,
)

/** Operations inside one authorized Drive session. All names are files in the app's private appDataFolder. */
interface DriveAppDataSession {
    /** Non-trashed files whose name starts with [namePrefix]. Follows pageToken so >100 files work. */
    suspend fun list(namePrefix: String): List<DriveAppDataFile>

    /** Downloads one file; throws IOException if it is larger than [maxBytes]. */
    suspend fun download(fileId: String, maxBytes: Long): ByteArray

    /** Creates [name] (when [existingId] is null) or overwrites file [existingId]; returns the file id. JSON content. */
    suspend fun upload(name: String, existingId: String?, bytes: ByteArray): String

    suspend fun delete(fileId: String)
}

interface DriveAppDataAccess {
    /** True while a Google account with the drive.appdata scope is signed in (no network call). */
    val isSignedIn: Boolean

    /**
     * Runs [block] under the same mutex as backup operations, with a fresh token and the same auth retry
     * (one token refresh on 401; permanent failures set authState to NeedsConsent). Returns Result.Error
     * with code DriveSyncError.NOT_SIGNED_IN / AUTH_FAILED / NETWORK as the backup operations do. Never throws
     * except CancellationException.
     *
     * [block] may run twice (once more after a 401 token refresh), so it must be safe to repeat. It must not
     * call backup operations or [withSession] itself: the mutex is not reentrant.
     */
    suspend fun <T> withSession(block: suspend (DriveAppDataSession) -> T): Result<T>
}
