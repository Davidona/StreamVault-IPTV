package com.streamvault.data.manager

import com.streamvault.domain.manager.TorrentStorageFullException
import com.streamvault.domain.model.DownloadFailureReasonCodes
import com.streamvault.domain.model.DownloadStatus
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Pure lifecycle decisions for a download transfer.
 *
 * Keeping these transitions independent from Room, OkHttp, SAF, and Android services makes
 * process-death, retry, cancellation, and quota behavior deterministic to test. The manager
 * remains responsible for applying the returned transition to durable state.
 */
internal class DownloadTransferStateMachine(
    private val maxRetries: Int = 5,
    private val retryDelayMillis: (retryCount: Int) -> Long = ::defaultDownloadRetryDelayMillis
) {
    init {
        require(maxRetries >= 0) { "maxRetries must be non-negative" }
    }

    /**
     * Besides PENDING, only a download held for playback starts by itself. One that the system or the
     * user stopped stays PAUSED until the user resumes it, also after a restart of the app.
     */
    fun canStartQueued(status: DownloadStatus, retryCount: Int, pauseReason: String?): Boolean =
        (status == DownloadStatus.PENDING ||
            (status == DownloadStatus.PAUSED && retryCount == 0 &&
                pauseReason == DownloadFailureReasonCodes.WAITING_FOR_PLAYBACK)) &&
            retryCount <= maxRetries

    /**
     * A download PAUSED for an automatic retry is only moved back to PENDING by an in-memory
     * back-off timer. When no live timer exists for it (the process that scheduled it died), it
     * must be queued again or it stays paused forever.
     */
    fun shouldRequeueOrphanedRetry(
        status: DownloadStatus,
        retryCount: Int,
        hasLiveRetryTimer: Boolean
    ): Boolean = status == DownloadStatus.PAUSED &&
        retryCount in 1..maxRetries &&
        !hasLiveRetryTimer

    /**
     * @param outputResumable the partial output is byte-exact and the server advertised Range
     * support. Any failure but a permanent one then keeps the bytes so a later attempt resumes with `Range`;
     * the 200/206/Content-Range checks on that attempt discard them if the server no longer honours it.
     */
    fun failure(
        currentRetryCount: Int,
        kind: DownloadFailureKind,
        reason: String,
        outputResumable: Boolean = false
    ): DownloadFailureTransition {
        require(currentRetryCount >= 0) { "currentRetryCount must be non-negative" }
        val resetOutput = kind == DownloadFailureKind.PERMANENT || !outputResumable
        if (kind != DownloadFailureKind.TRANSIENT || currentRetryCount >= maxRetries) {
            return DownloadFailureTransition(
                status = DownloadStatus.FAILED,
                retryCount = 0,
                resetOutput = resetOutput,
                retryAfterMillis = null,
                reason = reason
            )
        }

        val nextRetryCount = currentRetryCount + 1
        return DownloadFailureTransition(
            status = DownloadStatus.PAUSED,
            retryCount = nextRetryCount,
            resetOutput = resetOutput,
            retryAfterMillis = retryDelayMillis(nextRetryCount),
            reason = reason
        )
    }

    fun cancellation(kind: DownloadCancellationKind): DownloadCancellationTransition = when (kind) {
        DownloadCancellationKind.USER -> DownloadCancellationTransition(
            status = DownloadStatus.CANCELLED,
            resetOutput = false,
            reason = null
        )
        DownloadCancellationKind.PLAYBACK_STARTED -> DownloadCancellationTransition(
            status = DownloadStatus.PAUSED,
            // A playback pause is not a failure: keep the bytes so the download resumes with Range.
            resetOutput = false,
            reason = DownloadFailureReasonCodes.WAITING_FOR_PLAYBACK
        )
        DownloadCancellationKind.FOREGROUND_SERVICE_TIMEOUT -> DownloadCancellationTransition(
            status = DownloadStatus.PAUSED,
            resetOutput = false,
            reason = DownloadFailureReasonCodes.SERVICE_TIMEOUT
        )
        DownloadCancellationKind.HOST_LOST -> DownloadCancellationTransition(
            status = DownloadStatus.PAUSED,
            resetOutput = false,
            reason = DownloadFailureReasonCodes.HOST_LOST
        )
    }
}

internal enum class DownloadFailureKind {
    /** Can pass by itself: retried with back-off, the partial output kept. */
    TRANSIENT,

    /** Will not pass by itself (an expired login, say): no retry, but the partial output is kept. */
    BLOCKED,

    /** The file is gone or the output cannot be written: the partial output is discarded. */
    PERMANENT
}

/** A successful reply whose content is not a video; it can pass, so it is retried like a network failure. */
internal class DownloadRejectedReplyException(reason: String) : IOException(reason)

/** The source is a streaming manifest, not a file: asking again changes nothing. */
internal class DownloadStreamOnlyException : Exception(DownloadFailureReasonCodes.STREAM_ONLY)

/** The stream is encrypted: a copy of it could not be played. */
internal class DownloadDrmProtectedException : Exception(DownloadFailureReasonCodes.DRM_PROTECTED)

internal const val DOWNLOAD_SNIFF_BYTES = 512

/** For a reply [isVideoReply] refused: whether it was an HLS or DASH manifest. */
internal fun isPlaylistReply(contentType: String?, head: ByteArray): Boolean =
    head.isNotEmpty() && (
        head.decodeToString().removePrefix("\uFEFF").trimStart().startsWith("#EXTM3U") ||
            contentType.orEmpty().lowercase().let { "mpegurl" in it || "dash+xml" in it }
        )

/**
 * Whether a successful reply can be a video, judged mostly by its first bytes: some servers label real
 * video `text/plain`, `text/html` or `application/octet-stream`. Video containers carry binary bytes, so
 * only an empty reply, or plain text that is declared as text or looks like markup or a playlist, is refused.
 */
internal fun isVideoReply(contentType: String?, head: ByteArray): Boolean {
    if (head.isEmpty()) return false
    val isText = head.all { byte ->
        val value = byte.toInt() and 0xff
        value >= 0x20 || value == '\t'.code || value == '\n'.code || value == '\r'.code ||
            value == 0x0C || value == 0x1B
    }
    if (!isText) return true
    val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (type.startsWith("text/") || listOf("json", "xml", "mpegurl").any { it in type }) return false
    val start = head.decodeToString().removePrefix("\uFEFF").trimStart()
    return listOf("<", "{", "[", "#EXTM3U").none { start.startsWith(it) }
}

internal class HttpDownloadException(val code: Int) : Exception("HTTP $code")

/**
 * 403, 456 and 458 are how providers refuse a second connection on a one-connection account, so
 * they pass once that other stream closes; 408, 423 and 429 ask to come back later.
 */
private val PASSING_HTTP_CODES = setOf(403, 408, 423, 429, 456, 458)
private val GONE_HTTP_CODES = setOf(404, 410)

internal fun classifyDownloadFailure(error: Throwable, networkAvailable: Boolean): DownloadFailureKind {
    if (isPermanentDownloadStorageFailure(error)) return DownloadFailureKind.PERMANENT
    if (error is DownloadStreamOnlyException || error is DownloadDrmProtectedException) {
        return DownloadFailureKind.BLOCKED
    }
    if (error is HttpDownloadException) {
        return when {
            error.code in GONE_HTTP_CODES -> DownloadFailureKind.PERMANENT
            error.code in PASSING_HTTP_CODES || error.code >= 500 -> DownloadFailureKind.TRANSIENT
            !networkAvailable -> DownloadFailureKind.TRANSIENT
            else -> DownloadFailureKind.BLOCKED
        }
    }
    // Sockets, DNS, TLS, stream resets and a body that ended early are all IOExceptions.
    return if (error is IOException || !networkAvailable) {
        DownloadFailureKind.TRANSIENT
    } else {
        DownloadFailureKind.PERMANENT
    }
}

/** What is kept in the row: a code where the message alone would not say what happened. */
internal fun storedDownloadFailureReason(error: Throwable, networkAvailable: Boolean): String {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    val full = causes.any { cause ->
        cause is TorrentStorageFullException ||
            listOf("ENOSPC", "No space left").any { it in cause.message.orEmpty() }
    }
    return when {
        full -> DownloadFailureReasonCodes.STORAGE_FULL
        isPermanentDownloadStorageFailure(error) -> DownloadFailureReasonCodes.STORAGE
        error is HttpDownloadException || error is DownloadStreamOnlyException ||
            error is DownloadRejectedReplyException || error is DownloadDrmProtectedException -> error.message.orEmpty()
        !networkAvailable || error is SocketException || error is InterruptedIOException ||
            error is UnknownHostException || error is SSLException || error is EOFException ||
            error is ProtocolException -> DownloadFailureReasonCodes.NETWORK
        else -> error.message ?: error::class.java.simpleName
    }
}

/** An attempt that added this much to the file starts the retry budget over. */
internal const val DOWNLOAD_RETRY_PROGRESS_BYTES = 4L * 1024L * 1024L

/**
 * [bytesBefore] is the most an earlier attempt had saved. Only a resumable file that grew past it
 * counts, so a server that keeps restarting from zero cannot retry for ever.
 */
internal fun retryCountAfterAttempt(
    retryCount: Int,
    outputResumable: Boolean,
    bytesBefore: Long,
    bytesAfter: Long
): Int =
    if (outputResumable && bytesAfter - bytesBefore >= DOWNLOAD_RETRY_PROGRESS_BYTES) 0 else retryCount

/** A resumed response that names another size belongs to another file. */
internal fun isChangedDownloadSize(previousTotal: Long?, currentTotal: Long?): Boolean =
    previousTotal != null && currentTotal != null && previousTotal != currentTotal

internal enum class DownloadCancellationKind {
    USER,
    PLAYBACK_STARTED,
    FOREGROUND_SERVICE_TIMEOUT,
    HOST_LOST
}

internal data class DownloadFailureTransition(
    val status: DownloadStatus,
    val retryCount: Int,
    val resetOutput: Boolean,
    val retryAfterMillis: Long?,
    val reason: String
)

internal data class DownloadCancellationTransition(
    val status: DownloadStatus,
    val resetOutput: Boolean,
    val reason: String?
)

internal fun defaultDownloadRetryDelayMillis(retryCount: Int): Long = when (retryCount) {
    1 -> 5_000L
    2 -> 15_000L
    3 -> 45_000L
    else -> 300_000L
}

/**
 * Cancellable, dispatcher-injected copy loop shared by the production transfer path and
 * deterministic tests. The callback is invoked for every read, and identifies durable
 * progress checkpoints separately from in-memory progress.
 */
internal class DownloadTransferCopier(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val bufferSize: Int = 64 * 1024,
    private val checkpointBytes: Long = 512 * 1024
) {
    init {
        require(bufferSize > 0) { "bufferSize must be positive" }
        require(checkpointBytes > 0L) { "checkpointBytes must be positive" }
    }

    suspend fun copy(
        input: InputStream,
        output: OutputStream,
        startingBytes: Long,
        onProgress: suspend (DownloadCopyProgress) -> Unit = {}
    ): Long = withContext(ioDispatcher) {
        require(startingBytes >= 0L) { "startingBytes must be non-negative" }
        var bytesWritten = startingBytes
        var lastCheckpoint = startingBytes
        val buffer = ByteArray(bufferSize)

        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read == -1) break

            try {
                output.write(buffer, 0, read)
            } catch (error: IOException) {
                throw DownloadStorageException(error)
            } catch (error: SecurityException) {
                throw DownloadStorageException(error)
            }
            bytesWritten += read.toLong()
            val shouldCheckpoint = bytesWritten - lastCheckpoint >= checkpointBytes
            if (shouldCheckpoint) lastCheckpoint = bytesWritten
            onProgress(DownloadCopyProgress(bytesWritten, shouldCheckpoint))
        }

        bytesWritten
    }
}

internal data class DownloadCopyProgress(
    val bytesWritten: Long,
    val shouldCheckpoint: Boolean
)

/** A local output/SAF failure must not be retried as if it were a network failure. */
internal class DownloadStorageException(cause: Throwable) : IOException(
    "Download storage operation failed",
    cause
)

internal fun isPermanentDownloadStorageFailure(error: Throwable): Boolean =
    error is DownloadStorageException ||
        error is FileNotFoundException ||
        error is SecurityException
