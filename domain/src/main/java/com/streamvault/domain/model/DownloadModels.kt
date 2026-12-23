package com.streamvault.domain.model

/**
 * Status of a download item in the download lifecycle.
 */
enum class DownloadStatus {
    PENDING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

/**
 * Type of content being downloaded.
 */
enum class DownloadContentType {
    MOVIE,
    SERIES_EPISODE
}

/** Identifies how the download worker should resolve the persisted stream URL. */
enum class DownloadSourceType {
    PROVIDER,
    DIRECT_URL,
    TORRENT_MAGNET
}

/** Stored in [DownloadItem.failureReason] when the app words the reason itself, in the user's language. */
object DownloadFailureReasonCodes {
    const val NOT_A_VIDEO = "streamvault:download_reply_not_a_video"
    const val STREAM_ONLY = "streamvault:download_stream_only"
    const val DRM_PROTECTED = "streamvault:download_drm_protected"
    const val STORAGE_FULL = "streamvault:download_storage_full"
    const val STORAGE = "streamvault:download_storage_error"
    const val NETWORK = "streamvault:download_network_error"
    // Stored as plain English since before the codes above; kept so old rows are still understood.
    const val WAITING_FOR_PLAYBACK = "Waiting for playback to stop"
    const val HOST_LOST = "Download paused because the download service was stopped."
    const val SERVICE_TIMEOUT =
        "Download paused because Android exhausted the foreground-service time allowance."
    const val INTERRUPTED_RESUME =
        "Interrupted after app process stopped; validated output queued to resume."
    const val INTERRUPTED_RESTART =
        "Interrupted output could not be validated; queued to restart safely."
}

/** What stopped a download, as far as the user can act on it. */
enum class DownloadProblem {
    STORAGE_FULL,
    STORAGE,
    ACCESS_REFUSED,
    NOT_FOUND,
    SERVER,
    NETWORK,
    NOT_A_VIDEO,
    STREAM_ONLY,
    DRM_PROTECTED,
    WAITING_FOR_PLAYBACK,
    INTERRUPTED
}

private val HTTP_REASON = Regex("HTTP (\\d{3})")

/** Reads [DownloadItem.failureReason]; null when it is not something that can be worded. */
fun downloadProblemOf(storedReason: String?): DownloadProblem? = when (storedReason) {
    null -> null
    DownloadFailureReasonCodes.STORAGE_FULL -> DownloadProblem.STORAGE_FULL
    DownloadFailureReasonCodes.STORAGE, "Download storage operation failed" -> DownloadProblem.STORAGE
    DownloadFailureReasonCodes.NETWORK -> DownloadProblem.NETWORK
    DownloadFailureReasonCodes.NOT_A_VIDEO -> DownloadProblem.NOT_A_VIDEO
    DownloadFailureReasonCodes.STREAM_ONLY -> DownloadProblem.STREAM_ONLY
    DownloadFailureReasonCodes.DRM_PROTECTED -> DownloadProblem.DRM_PROTECTED
    DownloadFailureReasonCodes.WAITING_FOR_PLAYBACK -> DownloadProblem.WAITING_FOR_PLAYBACK
    DownloadFailureReasonCodes.HOST_LOST,
    DownloadFailureReasonCodes.SERVICE_TIMEOUT,
    DownloadFailureReasonCodes.INTERRUPTED_RESUME,
    DownloadFailureReasonCodes.INTERRUPTED_RESTART -> DownloadProblem.INTERRUPTED
    else -> when (HTTP_REASON.matchEntire(storedReason)?.groupValues?.get(1)?.toInt()) {
        null -> null
        // 456 and 458 are how providers refuse a second connection.
        401, 403, 456, 458 -> DownloadProblem.ACCESS_REFUSED
        404, 410 -> DownloadProblem.NOT_FOUND
        else -> DownloadProblem.SERVER
    }
}

/**
 * Represents a single download item with its current state and metadata.
 */
data class DownloadItem(
    val id: String,
    val providerId: Long,
    val contentType: DownloadContentType,
    val contentId: Long,
    val contentName: String,
    val streamUrl: String,
    val sourceStreamUrl: String? = null,
    val sourceStreamId: Long? = null,
    val containerExtension: String? = null,
    val posterUrl: String? = null,
    val outputUri: String? = null,
    val outputDisplayPath: String? = null,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val bytesWritten: Long = 0L,
    val totalBytes: Long? = null,
    val supportsResume: Boolean = false,
    val retryCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val failureReason: String? = null,
    val seriesId: Long? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val sourceType: DownloadSourceType = DownloadSourceType.PROVIDER,
    /** Name of the series an episode belongs to; the Downloads screen groups episodes by it. */
    val seriesName: String? = null,
    /** Set on the answer to an enqueue that found this download in the list instead of adding one. */
    val alreadyListed: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(bytesWritten >= 0) { "bytesWritten must be non-negative" }
        require(retryCount >= 0) { "retryCount must be non-negative" }
    }
}

/**
 * Request to enqueue a new download.
 */
data class DownloadRequest(
    val providerId: Long,
    val contentType: DownloadContentType,
    val contentId: Long,
    val contentName: String,
    val streamUrl: String,
    val sourceStreamUrl: String? = null,
    val sourceStreamId: Long? = null,
    val containerExtension: String? = null,
    val posterUrl: String? = null,
    val seriesId: Long? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val sourceType: DownloadSourceType = DownloadSourceType.PROVIDER,
    val requestHeaders: Map<String, String> = emptyMap(),
    val seriesName: String? = null
)

/**
 * Configuration for download storage output.
 */
data class DownloadStorageConfig(
    val treeUri: String? = null,
    val displayName: String? = null,
    val outputDirectory: String? = null,
    val availableBytes: Long? = null,
    val isWritable: Boolean = false
)
