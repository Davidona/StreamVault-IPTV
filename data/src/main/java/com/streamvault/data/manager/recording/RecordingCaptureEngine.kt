package com.streamvault.data.manager.recording

import android.content.ContentResolver
import android.util.Log
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import com.streamvault.domain.util.FailedPlaybackLinks
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.util.effectiveHttpRequestProperties
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

data class CaptureProgress(
    val bytesWritten: Long,
    val averageThroughputBytesPerSecond: Long,
    val lastProgressAtMs: Long,
    val retryCount: Int = 0
)

private const val MAX_TRANSIENT_RETRIES = 3
private const val RETRY_BACKOFF_BASE_MS = 15_000L
private const val RETRY_BACKOFF_MAX_MS = 60_000L
private const val RETRY_WAIT_SLICE_MS = 500L
private const val STALL_TIMEOUT_MS = 60_000L
private const val HEALTHY_STREAM_RESET_MS = 60_000L

/**
 * MPEG-TS: a paused player whose buffer is full reads nothing more. After this long without data the
 * recording opens its own connection.
 */
private const val PAUSED_PLAYER_QUIET_MS = 5_000L
private const val SHARED_QUIET_CHECK_MS = 500L
private const val HLS_SHARED_POLL_INTERVAL_MS = 500L
/** How long a segment the player went past may still arrive before the recording leaves it out. */
private const val HLS_SHARED_GAP_WAIT_MS = 2_000L

/** The player loading nothing for this long (at most) is taken as paused with a full buffer. */
private const val HLS_PLAYER_IDLE_MS = 20_000L

/** Like a player: a recording that has to load for itself starts this many segments from the end. */
private const val HLS_LIVE_START_SEGMENTS = 3
/**
 * A capture that never received anything gives up after this long. As long as the largest "extra
 * minutes before", so a channel that only comes on when the programme starts is still recorded.
 */
internal const val EMPTY_CAPTURE_LIMIT_MS = 30 * 60_000L
private const val MAX_HLS_RANGE_BYTES = 32 * 1024 * 1024L
/** How long a recording waits for the player to start publishing its stream before using its own connection. */
internal const val HANDOVER_WAIT_MS = 20_000L

/** Monotonic milliseconds for elapsed/timeout math; immune to wall-clock (NTP) jumps. */
private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L
private const val HANDOVER_POLL_MS = 100L
/** HLS: with the player gone from the channel, shared data this stale means the recording must go direct. */
private const val HLS_PLAYER_GONE_MS = 10_000L
private const val RECORDING_CAPTURE_TAG = "RecordingCapture"
private val HLS_CONTENT_RANGE_PATTERN = Regex("""bytes\s+(\d+)-(\d+)/(?:\d+|\*)""", RegexOption.IGNORE_CASE)

/**
 * Lets the player take over a channel this recording reads over its own connection. Registered with
 * [LivePlaybackSessionRegistry] for the whole capture; when the player prepares the same channel the
 * registry synchronously calls back here, which cancels the in-flight upstream call (see [track]) before
 * the player opens its own, so a one-connection provider never sees two.
 */
internal class DirectConnectionHandover(
    registry: LivePlaybackSessionRegistry,
    identity: LivePlaybackIdentity,
    kind: LivePlaybackStreamKind
) : Closeable {
    private val preempted = AtomicBoolean(false)
    private val inFlight = AtomicReference<Call?>(null)
    private val registration = registry.registerDirectConnection(identity, kind) {
        preempted.set(true)
        inFlight.get()?.cancel()
    }

    val isPreempted: Boolean get() = preempted.get()

    /** Registers [call] as the current direct request; cancels it right away if the player already took over. */
    fun track(call: Call): Call {
        inFlight.set(call)
        if (preempted.get()) call.cancel()
        return call
    }

    /** True once if the player took the channel over since the last call. */
    fun consumePreempt(): Boolean = preempted.getAndSet(false)

    /** Forget a hand-over request that predates the current direct phase. */
    fun reset() {
        preempted.set(false)
    }

    override fun close() = registration.close()
}

class UnexpectedRecordingStreamEndException : IOException()

/** Non-2xx upstream response. The message format is relied on by [inferFailureCategory]. */
internal class RecordingHttpStatusException(val code: Int) :
    IOException("Recording stream failed with HTTP $code")

/**
 * Back-off between reconnects of one live capture: 15, 30, then every 60 seconds. The number of
 * reconnects is not limited, the scheduled end is. Once data has flowed for [healthyResetMs] after
 * a failure, the back-off starts over.
 */
internal class RetryBackoff(
    private val healthyResetMs: Long = HEALTHY_STREAM_RESET_MS
) {
    var retryCount: Int = 0
        private set
    private var healthySinceMs: Long? = null

    /** Records a failure and returns how long to wait before the next attempt. */
    fun nextDelayMs(): Long {
        healthySinceMs = null
        retryCount++
        return (RETRY_BACKOFF_BASE_MS shl (retryCount - 1).coerceAtMost(2))
            .coerceAtMost(RETRY_BACKOFF_MAX_MS)
    }

    /** Records that stream data arrived at [nowMs]. */
    fun onData(nowMs: Long) {
        if (retryCount == 0) return
        val since = healthySinceMs ?: nowMs.also { healthySinceMs = it }
        if (nowMs - since >= healthyResetMs) reset()
    }

    fun reset() {
        retryCount = 0
        healthySinceMs = null
    }
}

/** True while the player has the channel open and publishes it, so a recording can read along. */
private fun playerPublishes(
    identity: LivePlaybackIdentity?,
    kind: LivePlaybackStreamKind,
    registry: LivePlaybackSessionRegistry,
    tap: LivePlaybackByteTap
): Boolean {
    val session = identity?.let(registry::currentFor)?.takeIf { it.streamKind == kind } ?: return false
    return tap.isPublishing(identity, session.requestFingerprint(), kind)
}

/**
 * Waits before a reconnect, but not past the scheduled end. Returns early when the player takes the
 * channel over or [readAlong] says that its data can be read. Stop and cancel interrupt the delay.
 */
private suspend fun awaitRetry(
    delayMs: Long,
    remainingMs: Long,
    handover: DirectConnectionHandover?,
    readAlong: () -> Boolean = { false }
) {
    var leftMs = minOf(delayMs, remainingMs)
    while (leftMs > 0L && handover?.isPreempted != true && !readAlong()) {
        val stepMs = minOf(leftMs, RETRY_WAIT_SLICE_MS)
        delay(stepMs)
        leftMs -= stepMs
    }
}

/** The answers a panel or CDN gives for a link that has run out. */
private val LINK_DENIED_HTTP_CODES = setOf(401, 403, 410)
private const val LINK_RENEWAL_MIN_INTERVAL_MS = 60_000L

internal fun isLinkDeniedFailure(error: Throwable): Boolean =
    error is RecordingHttpStatusException && error.code in LINK_DENIED_HTTP_CODES

/**
 * The link a capture reads from. It is looked up again when it has expired or is refused, at most
 * once a minute; what a repeated refusal means is left to the usual retry rules.
 */
internal class RecordingLink(
    initial: ResolvedRecordingSource,
    private val engineType: RecordingSourceType,
    private val clock: () -> Long
) {
    var source: ResolvedRecordingSource = initial
        private set
    private var renewedAtMs: Long? = null

    /** True when a new link was fetched for a refused one, so the request is worth repeating at once. */
    suspend fun renewAfter(error: Throwable): Boolean = isLinkDeniedFailure(error) && renew()

    /** True when an expired link was replaced. */
    suspend fun renewIfExpired(): Boolean {
        val expiresAtMs = source.expirationTime ?: return false
        return clock() >= expiresAtMs && renew()
    }

    private suspend fun renew(): Boolean {
        val renewer = source.renew ?: return false
        val now = clock()
        renewedAtMs?.let { if (now - it < LINK_RENEWAL_MIN_INTERVAL_MS) return false }
        renewedAtMs = now
        FailedPlaybackLinks.report(source.url)
        val renewed = try {
            renewer()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Do not log exception messages here: source errors can contain credentials.
            Log.w(RECORDING_CAPTURE_TAG, "Unable to renew the recording link (${error.javaClass.simpleName})")
            null
        } ?: return false
        // This engine cannot switch to another container in the middle of a file.
        if (renewed.sourceType != engineType && renewed.sourceType != RecordingSourceType.UNKNOWN) return false
        source = renewed.copy(renew = renewer)
        return true
    }
}

private fun checkRecordingResponse(response: okhttp3.Response, source: ResolvedRecordingSource) {
    if (response.isSuccessful) return
    if (response.code == 403 || response.code == 401) {
        val request = response.request
        val policyMode = source.networkProfile.playbackTransportPolicy?.mode?.name
            ?: if (source.networkProfile.allowInvalidSsl) "LEGACY_UNVERIFIED" else "STRICT"
        Log.w(
            RECORDING_CAPTURE_TAG,
            "Upstream denied recording with HTTP ${response.code} host=${request.url.host} type=${source.sourceType} " +
                "ua=${request.header("User-Agent") != null} referer=${request.header("Referer") != null} " +
                "cookie=${request.header("Cookie") != null} auth=${request.header("Authorization") != null} " +
                "xua=${request.header("X-User-Agent") != null} proxy=${source.networkProfile.proxyHost.isNotBlank()} " +
                "transport=$policyMode"
        )
    }
    throw RecordingHttpStatusException(response.code)
}

private val TEXT_ANSWER_STARTS = listOf("<", "{", "#EXTM3U")

/**
 * Whether the first [length] bytes of a stream are a message instead of video. Providers send a web
 * page or an empty playlist with "200 OK" for a channel that is off.
 */
private fun isTextAnswer(bytes: ByteArray, length: Int = bytes.size): Boolean {
    if (length < 16) return false // Too little to tell it from the middle of a packet.
    val start = String(bytes, 0, minOf(length, 64), Charsets.ISO_8859_1)
        .removePrefix("\u00EF\u00BB\u00BF") // Byte order mark
        .trimStart()
    return TEXT_ANSWER_STARTS.any(start::startsWith) && start.none { it < ' ' && it !in "\r\n\t" }
}

/** No data arrived for [STALL_TIMEOUT_MS]. */
internal class RecordingStalledException(message: String) : IOException(message)

internal fun isTransientFailure(error: Throwable): Boolean {
    if (error is RecordingHttpStatusException) {
        // Server-side errors and throttling are routinely momentary on IPTV panels and CDNs.
        return error.code >= 500 || error.code == 408 || error.code == 429
    }
    val msg = error.message.orEmpty().lowercase(Locale.ROOT)
    return error is java.net.SocketTimeoutException ||
        error is java.net.SocketException ||
        error is java.net.ConnectException ||
        error is java.net.UnknownHostException ||
        error is UnexpectedRecordingStreamEndException ||
        error is RecordingStalledException ||
        (error is IOException && ("timeout" in msg || "reset" in msg || "broken pipe" in msg))
}

/**
 * Whether a failed read of the stream is tried again. Before anything was captured only momentary
 * failures are, so a wrong link, a refused login or an unsupported stream fails at once. Once data
 * was captured the stream is known to work, so every network or server answer is retried: after an
 * outage a provider may answer 401, 403 or 404 for a while.
 */
internal fun isRetryableCaptureFailure(error: Throwable, hasData: Boolean): Boolean = when (error) {
    // Both are IOExceptions that another attempt cannot fix.
    is UnsupportedRecordingException, is LivePlaybackCaptureBackpressureException -> false
    is IOException -> hasData || isTransientFailure(error)
    else -> false
}

/** A live HLS media segment can 404 briefly around a playlist rollover. */
internal fun isTransientSegmentFailure(error: Throwable): Boolean =
    isTransientFailure(error) || (error is RecordingHttpStatusException && error.code == 404)

interface RecordingCaptureEngine {
    val sourceType: RecordingSourceType

    suspend fun capture(
        source: ResolvedRecordingSource,
        outputTarget: RecordingOutputTarget,
        contentResolver: ContentResolver,
        scheduledEndMs: Long,
        onProgress: suspend (CaptureProgress) -> Unit,
        qualityLimit: PlaybackQualityLimit = PlaybackQualityLimit.NONE
    )
}

@Singleton
class TsPassThroughCaptureEngine @Inject constructor(
    private val recordingHttpClientFactory: RecordingHttpClientFactory,
    private val livePlaybackByteTap: LivePlaybackByteTap,
    private val livePlaybackSessionRegistry: LivePlaybackSessionRegistry
) : RecordingCaptureEngine {
    constructor(
        recordingHttpClientFactory: RecordingHttpClientFactory,
        livePlaybackByteTap: LivePlaybackByteTap
    ) : this(recordingHttpClientFactory, livePlaybackByteTap, LivePlaybackSessionRegistry())

    constructor(okHttpClient: OkHttpClient) : this(
        RecordingHttpClientFactory { okHttpClient },
        LivePlaybackByteTap(),
        LivePlaybackSessionRegistry()
    )

    override val sourceType: RecordingSourceType = RecordingSourceType.TS

    /** Wall clock; tests use virtual time. */
    internal var clock: () -> Long = System::currentTimeMillis

    override suspend fun capture(
        source: ResolvedRecordingSource,
        outputTarget: RecordingOutputTarget,
        contentResolver: ContentResolver,
        scheduledEndMs: Long,
        onProgress: suspend (CaptureProgress) -> Unit,
        qualityLimit: PlaybackQualityLimit
    ) {
        val startMs = clock()
        var bytesWritten = 0L
        fun gaveNothingForTooLong() = bytesWritten == 0L && clock() - startMs >= EMPTY_CAPTURE_LIMIT_MS
        val retryBackoff = RetryBackoff()
        var lastFailure: Throwable? = null
        // Set when the file could not be written; such an error is not a network outage.
        var outputFailed = false
        val link = RecordingLink(source, sourceType, clock)
        var client = recordingHttpClientFactory.create(source.networkProfile)
        var headers = effectiveHttpRequestProperties(source.headers, source.userAgent)
        var requestFingerprint = source.livePlaybackIdentity?.let {
            livePlaybackRequestFingerprint(source.url, headers)
        }
        fun useRenewedLink() {
            val renewed = link.source
            client = recordingHttpClientFactory.create(renewed.networkProfile)
            headers = effectiveHttpRequestProperties(renewed.headers, renewed.userAgent)
            requestFingerprint = source.livePlaybackIdentity?.let {
                livePlaybackRequestFingerprint(renewed.url, headers)
            }
        }
        val output = outputTarget.openOutputStream(contentResolver, append = false)
            ?: throw IOException("Could not open recording output target")
        output.use { sink ->
            suspend fun reportBytes(count: Int) {
                bytesWritten += count
                lastFailure = null
                val now = clock()
                val elapsedMs = (now - startMs).coerceAtLeast(1L)
                onProgress(
                    CaptureProgress(
                        bytesWritten = bytesWritten,
                        averageThroughputBytesPerSecond = (bytesWritten * 1000L) / elapsedMs,
                        lastProgressAtMs = now,
                        retryCount = retryBackoff.retryCount
                    )
                )
                retryBackoff.onData(now)
            }

            fun writeOutput(write: () -> Unit) {
                try {
                    write()
                } catch (e: IOException) {
                    outputFailed = true
                    throw e
                }
            }

            val identity = source.livePlaybackIdentity
            val handover = identity?.let {
                DirectConnectionHandover(livePlaybackSessionRegistry, it, LivePlaybackStreamKind.MPEG_TS)
            }
            try {
                var preferShared = identity != null
                var waitStartMs = 0L
                // The provider refused a connection besides the player's.
                var ownRefused = false
                fun playerPublishes() = playerPublishes(
                    identity, LivePlaybackStreamKind.MPEG_TS, livePlaybackSessionRegistry, livePlaybackByteTap
                )
                fun playerPlays() =
                    identity != null && !livePlaybackSessionRegistry.isPaused(identity) && playerPublishes()
                while (kotlinx.coroutines.currentCoroutineContext().isActive && clock() < scheduledEndMs) {
                    if (preferShared && identity != null) {
                        // The player's request when it is playing this channel (it may differ from ours),
                        // otherwise the one this recording was resolved with.
                        val session = livePlaybackSessionRegistry.currentFor(identity)
                            ?.takeIf { it.streamKind == LivePlaybackStreamKind.MPEG_TS }
                        val fingerprint = session?.requestFingerprint() ?: requestFingerprint
                        val sharedCapture = fingerprint?.let { livePlaybackByteTap.attach(identity, it) }
                        if (sharedCapture != null) {
                            waitStartMs = 0L
                            val stalled = sharedCapture.use { capture ->
                                pumpSharedCapture(
                                    capture, sink, scheduledEndMs,
                                    quietLimitMs = {
                                        if (!ownRefused && livePlaybackSessionRegistry.isPaused(identity)) {
                                            PAUSED_PLAYER_QUIET_MS
                                        } else {
                                            STALL_TIMEOUT_MS
                                        }
                                    }
                                ) {
                                    ownRefused = false
                                    reportBytes(it)
                                }
                            }
                            // Stream end with the player still on this channel is a reconnect: re-attach.
                            // A stall (nothing for a minute, or a paused player) falls back to our own
                            // connection.
                            if (stalled) {
                                preferShared = false
                                Log.i(
                                    RECORDING_CAPTURE_TAG,
                                    "MPEG-TS recording source=direct-upstream reason=no-shared-data"
                                )
                            }
                            continue
                        }
                        if (session != null) {
                            // The player has taken the channel but is not publishing yet. Our own
                            // connection is closed (or never opened); do not open one while it connects.
                            if (waitStartMs == 0L) waitStartMs = monotonicNowMs()
                            if (monotonicNowMs() - waitStartMs < HANDOVER_WAIT_MS) {
                                delay(HANDOVER_POLL_MS)
                                continue
                            }
                        }
                        preferShared = false
                        waitStartMs = 0L
                    }

                    // Own connection. A hand-over request older than this phase is stale.
                    handover?.reset()
                    var handedOver = false
                    directLoop@ while (kotlinx.coroutines.currentCoroutineContext().isActive &&
                        clock() < scheduledEndMs
                    ) {
                        try {
                            if (link.renewIfExpired()) useRenewedLink()
                            val request = Request.Builder().url(link.source.url).apply {
                                headers.forEach { (key, value) -> header(key, value) }
                            }.build()
                            val call = client.newCall(request).let { handover?.track(it) ?: it }
                            call.useCancellableResponse { response ->
                                checkRecordingResponse(response, link.source)
                                val body = response.body ?: throw IOException("Recording stream returned an empty body")
                                body.byteStream().use { input ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    var lastDataAt = clock()
                                    var isVideo = false
                                    while (true) {
                                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                        if (scheduledEndMs <= clock()) break
                                        if (clock() - lastDataAt > STALL_TIMEOUT_MS) {
                                            throw RecordingStalledException("Recording stream stalled — no data received for ${STALL_TIMEOUT_MS / 1000}s")
                                        }
                                        val read = input.read(buffer)
                                        if (read < 0) {
                                            if (clock() < scheduledEndMs) {
                                                throw UnexpectedRecordingStreamEndException()
                                            }
                                            break
                                        }
                                        if (read == 0) continue
                                        if (!isVideo && isTextAnswer(buffer, read)) {
                                            throw UnexpectedRecordingStreamEndException()
                                        }
                                        isVideo = true
                                        lastDataAt = clock()
                                        writeOutput { sink.write(buffer, 0, read) }
                                        reportBytes(read)
                                    }
                                    writeOutput { sink.flush() }
                                }
                            }
                            break // Normal completion
                        } catch (e: Throwable) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (handover?.consumePreempt() == true) {
                                // The player opened this channel: our request was cancelled for it.
                                handedOver = true
                                break@directLoop
                            }
                            // With the player on this channel its data is better than another attempt: that
                            // would be refused again, or cost the viewer the only connection. While it is
                            // paused nothing comes from it, so then a new link is tried first.
                            val playing = playerPlays()
                            if (!outputFailed && !playing && link.renewAfter(e)) {
                                useRenewedLink()
                                continue
                            }
                            val refused = e is RecordingHttpStatusException
                            if (!outputFailed && !gaveNothingForTooLong() && (playing || refused && playerPublishes())) {
                                lastFailure = e
                                ownRefused = refused
                                handedOver = true
                                Log.i(
                                    RECORDING_CAPTURE_TAG,
                                    "MPEG-TS recording source=foreground-playback reason=own-connection-failed"
                                )
                                break@directLoop
                            }
                            val retry = if (outputFailed) {
                                isTransientFailure(e) && retryBackoff.retryCount < MAX_TRANSIENT_RETRIES
                            } else {
                                isRetryableCaptureFailure(e, hasData = bytesWritten > 0L)
                            }
                            if (!retry || gaveNothingForTooLong()) throw e
                            outputFailed = false
                            lastFailure = e
                            awaitRetry(retryBackoff.nextDelayMs(), scheduledEndMs - clock(), handover, ::playerPlays)
                            if (handover?.consumePreempt() == true || playerPlays()) {
                                handedOver = true
                                break@directLoop
                            }
                        }
                    }
                    if (!handedOver) break
                    sink.flush()
                    preferShared = true
                    waitStartMs = 0L
                }
                // The window ended during an outage: a recording with data is kept, an empty one failed.
                if (bytesWritten == 0L) lastFailure?.let { throw it }
            } finally {
                handover?.close()
            }
        }
    }

    /**
     * Copies the player's bytes until the stream ends. Returns true when nothing came for
     * [quietLimitMs] instead, which may change while it waits: the viewer can pause at any time.
     */
    private suspend fun pumpSharedCapture(
        capture: LivePlaybackByteTap.Capture,
        sink: java.io.OutputStream,
        scheduledEndMs: Long,
        quietLimitMs: () -> Long,
        onBytes: suspend (Int) -> Unit
    ): Boolean {
        var stalled = false
        coroutineScope {
            // Goes up when a read starts and when it ends, so it is odd while waiting for the player.
            val reads = AtomicLong()
            val reader = launch {
                var isText: Boolean? = null
                while (clock() < scheduledEndMs) {
                    reads.incrementAndGet()
                    val chunk = capture.readChunk() ?: break
                    reads.incrementAndGet()
                    if (chunk.isEmpty()) continue
                    if (isText ?: isTextAnswer(chunk).also { isText = it }) continue
                    sink.write(chunk)
                    onBytes(chunk.size)
                }
            }
            var lastReads = 0L
            var quietMs = 0L
            while (withTimeoutOrNull(SHARED_QUIET_CHECK_MS) { reader.join() } == null) {
                val current = reads.get()
                quietMs = if (current == lastReads && current % 2L == 1L) quietMs + SHARED_QUIET_CHECK_MS else 0L
                lastReads = current
                val ended = quietMs > 0L && clock() >= scheduledEndMs
                if (!ended && quietMs < quietLimitMs()) continue
                stalled = !ended
                reader.cancelAndJoin()
                break
            }
        }
        sink.flush()
        return stalled
    }
}

@Singleton
class HlsLiveCaptureEngine @Inject constructor(
    private val recordingHttpClientFactory: RecordingHttpClientFactory,
    private val livePlaybackByteTap: LivePlaybackByteTap,
    private val livePlaybackSessionRegistry: LivePlaybackSessionRegistry
) : RecordingCaptureEngine {
    constructor(
        recordingHttpClientFactory: RecordingHttpClientFactory,
        livePlaybackByteTap: LivePlaybackByteTap
    ) : this(recordingHttpClientFactory, livePlaybackByteTap, LivePlaybackSessionRegistry())

    constructor(okHttpClient: OkHttpClient) : this(
        RecordingHttpClientFactory { okHttpClient },
        LivePlaybackByteTap(),
        LivePlaybackSessionRegistry()
    )

    override val sourceType: RecordingSourceType = RecordingSourceType.HLS

    /** How long shared data may be stale once the player left the channel before going direct. */
    internal var playerGoneAfterMs: Long = HLS_PLAYER_GONE_MS

    /** Wall clock; tests use virtual time. */
    internal var clock: () -> Long = System::currentTimeMillis

    override suspend fun capture(
        source: ResolvedRecordingSource,
        outputTarget: RecordingOutputTarget,
        contentResolver: ContentResolver,
        scheduledEndMs: Long,
        onProgress: suspend (CaptureProgress) -> Unit,
        qualityLimit: PlaybackQualityLimit
    ) {
        val startMs = monotonicNowMs()
        val captureStartedAt = clock()
        var bytesWritten = 0L
        val retryBackoff = RetryBackoff()
        var lastFailure: Throwable? = null
        val link = RecordingLink(source, sourceType, clock)
        var client = recordingHttpClientFactory.create(source.networkProfile)
        var headers = effectiveHttpRequestProperties(source.headers, source.userAgent)
        var requestFingerprint = source.livePlaybackIdentity?.let {
            livePlaybackRequestFingerprint(source.url, headers)
        }
        fun useRenewedLink() {
            val renewed = link.source
            client = recordingHttpClientFactory.create(renewed.networkProfile)
            headers = effectiveHttpRequestProperties(renewed.headers, renewed.userAgent)
            requestFingerprint = source.livePlaybackIdentity?.let {
                livePlaybackRequestFingerprint(renewed.url, headers)
            }
        }
        val output = outputTarget.openOutputStream(contentResolver)
            ?: throw IOException("Could not open recording output target")
        val identity = source.livePlaybackIdentity
        val handover = identity?.let {
            DirectConnectionHandover(livePlaybackSessionRegistry, it, LivePlaybackStreamKind.HLS)
        }
        var sharedViaSession = false
        var sharedHlsCapture: LivePlaybackByteTap.HlsCapture? = null
        var startPlaylistUrl = source.url
        if (identity != null) {
            val attached = attachSharedHls(identity, requestFingerprint)
            if (attached != null) {
                sharedHlsCapture = attached.capture
                sharedViaSession = attached.viaSession
                attached.sessionUrl?.let { startPlaylistUrl = it }
            }
        }
        Log.i(
            RECORDING_CAPTURE_TAG,
            if (sharedHlsCapture != null) {
                "HLS recording source=foreground-playback"
            } else {
                "HLS recording source=direct-upstream"
            }
        )
        try {
            output.use { sink ->
                var currentPlaylistUrl = startPlaylistUrl
                var activeVariantUrls = emptyList<String>()
                // Own connection, playlist without variants: the address that led to currentPlaylistUrl.
                var redirectedFromUrl: String? = null
                var redirectedAtMs = 0L
                var redirectStuckAfterMs = 0L
                // Redirects in a row that brought nothing.
                var stuckRedirects = 0
                // Shared data: the master playlist last read, and which of its variants is followed.
                var sharedMasterUrl: String? = null
                var sharedMasterId = -1L
                var followedVariantUrl: String? = null
                var finishingVariant = false
                // Since when the player has not loaded the segment the recording needs next.
                var missingSinceMs: Long? = null
                var loadingSkipped = false
                // What tells each variant of the last master playlist apart when its link changes.
                var variantSignatures = emptyMap<String, String>()
                var unrecordableVariantUrls = emptySet<String>()
                var onlyUnrecordableSinceMs: Long? = null
                // A numbered segment is remembered twice: by its address and by its number alone.
                val maxSeenSegments = 20_000
                val seenSegments = object : LinkedHashSet<String>() {
                    override fun add(element: String): Boolean {
                        val added = super.add(element)
                        if (size > maxSeenSegments) remove(first())
                        return added
                    }
                }
                var lastWrittenMapIdentity: String? = null
                var lastWrittenMapBytes: ByteArray? = null
                var sharedRecordingStarted = false
                val byteRangeState = HlsByteRangeState()
                var highestWrittenSequence = -1L
                var lastWrittenVariant: String? = null
                var lastSharedSegmentId = -1L
                var lastDataAt = clock()
                // The own connection failed while the player publishes this channel.
                var readPlayerAgain = false

                /** The last segment of [variantUrl] that the player loaded and the recording has not read. */
                fun newestLoadedSegmentId(capture: LivePlaybackByteTap.HlsCapture, variantUrl: String): Long? {
                    val variant = capture.resource(variantUrl) ?: return null
                    val media = try {
                        val text = variant.bytes.toString(Charsets.UTF_8)
                        parsePlaylist(variant.url, text, qualityLimit, byteRangeState)
                    } catch (_: IOException) {
                        null // Only matters once the recording follows it.
                    } as? ParsedHlsPlaylist.Media ?: return null
                    return media.segments.mapNotNull { segment ->
                        capture.recordingResource(
                            segment.uri,
                            segment.byteRange?.offset ?: 0L,
                            segment.byteRange?.length ?: -1L
                        )?.resourceId
                    }.maxOrNull()
                }

                /** Starts over from [url], forgetting the variant or redirect that was followed. */
                fun openPlaylist(url: String) {
                    currentPlaylistUrl = url
                    activeVariantUrls = emptyList()
                    redirectedFromUrl = null
                    sharedMasterUrl = null
                    followedVariantUrl = null
                    finishingVariant = false
                    missingSinceMs = null
                }

                fun playerPublishes() = playerPublishes(
                    identity, LivePlaybackStreamKind.HLS, livePlaybackSessionRegistry, livePlaybackByteTap
                )
                fun playerPlays() =
                    identity != null && !livePlaybackSessionRegistry.isPaused(identity) && playerPublishes()

                suspend fun retryAfter(failure: Throwable) {
                    if (sharedHlsCapture == null && bytesWritten == 0L &&
                        clock() - captureStartedAt >= EMPTY_CAPTURE_LIMIT_MS
                    ) {
                        throw failure
                    }
                    lastFailure = failure
                    val delayMs = retryBackoff.nextDelayMs()
                    if (sharedHlsCapture != null) {
                        // Keep reading the player's data; a long wait would overflow its buffer.
                        delay(HLS_SHARED_POLL_INTERVAL_MS)
                    } else {
                        awaitRetry(delayMs, scheduledEndMs - clock(), handover, ::playerPublishes)
                        readPlayerAgain = playerPublishes()
                        // A variant link can die with the outage, so ask the source again.
                        openPlaylist(link.source.url)
                    }
                    lastDataAt = clock()
                }

                while (kotlinx.coroutines.currentCoroutineContext().isActive && clock() < scheduledEndMs) {
                    val now = clock()
                    val sharedCapture = sharedHlsCapture
                    val stalled = if (now - lastDataAt > STALL_TIMEOUT_MS) {
                        RecordingStalledException(
                            "HLS recording stalled — no new segments for ${STALL_TIMEOUT_MS / 1000}s"
                        )
                    } else {
                        null
                    }
                    if (stalled != null && sharedCapture == null) {
                        retryAfter(stalled)
                        continue
                    }
                    sharedCapture?.throwIfFailed()
                    if (sharedCapture != null) {
                        val playerGone = sharedViaSession && identity != null &&
                            livePlaybackSessionRegistry.currentFor(identity)?.streamKind != LivePlaybackStreamKind.HLS
                        val inactive = !sharedCapture.isPlaybackActive()
                        if (inactive && stalled == null) {
                            delay(HLS_SHARED_POLL_INTERVAL_MS)
                            continue
                        }
                        if (stalled != null || (playerGone && now - lastDataAt > playerGoneAfterMs)) {
                            // The player left the channel (what we had buffered is written), or nothing
                            // came through it for a minute: own connection, like the MPEG-TS engine.
                            stalled?.let { lastFailure = it }
                            sharedCapture.close()
                            sharedHlsCapture = null
                            sharedViaSession = false
                            openPlaylist(link.source.url)
                            lastDataAt = now
                            retryBackoff.reset()
                            handover?.reset()
                            Log.i(
                                RECORDING_CAPTURE_TAG,
                                "HLS recording source=direct-upstream reason=" + when {
                                    playerGone -> "player-left-channel"
                                    inactive -> "playback-inactive"
                                    else -> "no-shared-data"
                                }
                            )
                        }
                    } else if (identity != null && (handover?.consumePreempt() == true || readPlayerAgain)) {
                        // The player opened this channel; our own requests are cancelled. Read its data
                        // instead, waiting for it to publish rather than opening a second connection.
                        // Also when our own connection fails while the player still has the channel.
                        readPlayerAgain = false
                        val attached = attachSharedHls(identity, requestFingerprint)
                        if (attached != null) {
                            sharedHlsCapture = attached.capture
                            sharedViaSession = attached.viaSession
                            openPlaylist(attached.sessionUrl ?: link.source.url)
                            sharedRecordingStarted = false
                            lastSharedSegmentId = -1L // Each player session counts from the start.
                            retryBackoff.reset()
                            lastDataAt = clock()
                            Log.i(RECORDING_CAPTURE_TAG, "HLS recording source=foreground-playback reason=handover")
                            continue
                        }
                    }
                    val activeCapture = sharedHlsCapture
                    val masterUrl = sharedMasterUrl
                    if (activeCapture != null && masterUrl != null &&
                        activeCapture.resource(masterUrl)?.let { it.resourceId != sharedMasterId } == true
                    ) {
                        // The player opened the channel again: its links may be new, and it starts at the
                        // live edge, so what it left out is not coming.
                        openPlaylist(masterUrl)
                        sharedRecordingStarted = false
                    }
                    if (activeCapture != null && activeVariantUrls.isNotEmpty()) {
                        // The player may refresh the playlists of several variants, so what counts is
                        // whose segments it loads.
                        val loading = activeVariantUrls
                            .mapNotNull { url -> newestLoadedSegmentId(activeCapture, url)?.let { url to it } }
                            .filter { (_, segmentId) -> segmentId > lastSharedSegmentId }
                            .maxByOrNull { (_, segmentId) -> segmentId }
                            ?.first
                        val variantUrl = loading
                            ?: followedVariantUrl?.takeIf { activeCapture.resource(it) != null }
                            ?: activeCapture.newestResource(activeVariantUrls)?.let { newest ->
                                activeVariantUrls.firstOrNull { activeCapture.resource(it)?.resourceId == newest.resourceId }
                            }
                            ?: followedVariantUrl
                        val changed = followedVariantUrl != null && variantUrl != followedVariantUrl
                        if (changed && sharedRecordingStarted && !finishingVariant &&
                            activeCapture.resource(currentPlaylistUrl) != null
                        ) {
                            // One more round for what the player loaded before it changed the quality.
                            finishingVariant = true
                        } else {
                            // Of the new variant the player only loads what comes next.
                            if (changed) sharedRecordingStarted = false
                            finishingVariant = false
                            followedVariantUrl = variantUrl
                            variantUrl?.let(activeCapture::resource)?.let { currentPlaylistUrl = it.url }
                        }
                    }
                    val sharedPlaylist = activeCapture?.resource(currentPlaylistUrl)
                    if (activeCapture != null && sharedPlaylist == null) {
                        // The player shows a variant that cannot be recorded and never loads another,
                        // so nothing would arrive. It gets a moment to switch first.
                        if (bytesWritten == 0L && activeVariantUrls.isNotEmpty() &&
                            activeCapture.newestResource(unrecordableVariantUrls) != null &&
                            activeCapture.newestResource(activeVariantUrls) == null
                        ) {
                            val since = onlyUnrecordableSinceMs ?: clock().also { onlyUnrecordableSinceMs = it }
                            if (clock() - since >= playerGoneAfterMs) {
                                throw UnsupportedRecordingException(
                                    RecordingFailureReasonCodes.SEPARATE_AUDIO,
                                    RecordingFailureCategory.FORMAT_UNSUPPORTED
                                )
                            }
                        } else {
                            onlyUnrecordableSinceMs = null
                        }
                        delay(HLS_SHARED_POLL_INTERVAL_MS)
                        continue
                    }
                    var fetched: FetchedPlaylist? = null
                    if (redirectedFromUrl != null &&
                        clock() - maxOf(lastDataAt, redirectedAtMs) > redirectStuckAfterMs
                    ) {
                        // The redirected address still answers but has nothing new.
                        openPlaylist(link.source.url)
                        stuckRedirects++
                    }
                    val viaRedirect = redirectedFromUrl != null
                    val playlistText = if (activeCapture != null) {
                        requireNotNull(sharedPlaylist).bytes.toString(Charsets.UTF_8)
                    } else {
                        try {
                            // While the redirected address works there is no need for a new link.
                            if (!viaRedirect && link.renewIfExpired()) {
                                useRenewedLink()
                                openPlaylist(link.source.url)
                            }
                            fetchText(currentPlaylistUrl, headers, client, link.source, handover)
                                .also { fetched = it }
                                .text
                        } catch (e: Throwable) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (handover?.isPreempted == true) continue
                            if (viaRedirect && e is IOException) {
                                // Redirected addresses run out: ask where the stream is now.
                                openPlaylist(link.source.url)
                                continue
                            }
                            if (!playerPlays() && link.renewAfter(e)) {
                                useRenewedLink()
                                openPlaylist(link.source.url)
                                continue
                            }
                            if (!isRetryableCaptureFailure(e, hasData = bytesWritten > 0L) && !playerPublishes()) throw e
                            retryAfter(e)
                            continue
                        }
                    }
                    val playlistBaseUrl = sharedPlaylist?.url ?: fetched?.finalUrl ?: currentPlaylistUrl
                    val playlist = parsePlaylist(playlistBaseUrl, playlistText, qualityLimit, byteRangeState)
                    when (playlist) {
                        is ParsedHlsPlaylist.Master -> {
                            activeVariantUrls = playlist.variantUrls
                            variantSignatures = playlist.variantSignatures
                            unrecordableVariantUrls = playlist.unrecordableVariantUrls
                            if (sharedPlaylist != null) {
                                sharedMasterUrl = currentPlaylistUrl
                                sharedMasterId = sharedPlaylist.resourceId
                            }
                            currentPlaylistUrl = activeCapture
                                ?.newestResource(playlist.variantUrls)
                                ?.url
                                ?: playlist.bestVariantUrl
                        }
                        is ParsedHlsPlaylist.Media -> {
                            // Validate that all encryption methods are supported
                            if (playlist.segments.any { segment ->
                                    segment.initializationSection?.key?.let { key ->
                                        key.method.equals("AES-128", ignoreCase = true) && key.iv == null
                                    } == true
                                }
                            ) {
                                throw UnsupportedRecordingException(
                                    "This HLS stream uses unsupported DRM or encryption.",
                                    RecordingFailureCategory.DRM_UNSUPPORTED
                                )
                            }
                            playlist.segments.flatMap { segment ->
                                listOfNotNull(segment.key, segment.initializationSection?.key)
                            }
                                .distinctBy { it.uri }
                                .forEach { key ->
                                    if (!key.method.equals("NONE", ignoreCase = true) &&
                                        !key.method.equals("AES-128", ignoreCase = true)
                                    ) {
                                        throw UnsupportedRecordingException(
                                            "This HLS stream uses unsupported DRM or encryption.",
                                            RecordingFailureCategory.DRM_UNSUPPORTED
                                        )
                                    }
                                }
                            val redirectedUrl = fetched?.takeIf { it.redirected }?.finalUrl
                            if (redirectedUrl != null && activeVariantUrls.isEmpty() && !viaRedirect) {
                                // Refresh it there, like the player does. Asking the first address every
                                // time opens a new session with the provider on every refresh.
                                redirectedFromUrl = currentPlaylistUrl
                                currentPlaylistUrl = redirectedUrl
                                redirectedAtMs = clock()
                                // When the player calls a playlist stuck: 3.5 target durations. Longer each
                                // time, or a channel without a stream gets a new session every few seconds.
                                redirectStuckAfterMs =
                                    (playlist.targetDurationSeconds.coerceAtLeast(2) * 3_500L) shl minOf(stuckRedirects, 3)
                            }
                            // Cache key bytes by URI so rotated keys are fetched once each
                            val keyCache = mutableMapOf<String, ByteArray>()
                            var newSegmentsThisRound = false
                            var resourceFailure: Throwable? = null
                            // A server that restarted numbers its segments from the start again.
                            val newest = playlist.segments.lastOrNull()?.mediaSequenceNumber
                            var numberingRestarted = newest != null &&
                                newest < highestWrittenSequence - playlist.segments.size
                            if (retryBackoff.retryCount > 0 && numberingRestarted) {
                                numberingRestarted = false
                                seenSegments.clear()
                                highestWrittenSequence = -1L
                            }
                            // Which variant these segments are from, also when its link is not as listed.
                            val variantSignature = variantSignatures[currentPlaylistUrl]
                                ?: variantSignatures.entries
                                    .firstOrNull { activeCapture?.resource(it.key)?.url == playlistBaseUrl }?.value
                                ?: if (variantSignatures.isEmpty()) {
                                    ""
                                } else {
                                    (redirectedFromUrl ?: currentPlaylistUrl).substringBefore('?')
                                }
                            // Numbers that went back may be a restarted server: then the address decides.
                            val numberingHolds = newest != null && newest >= highestWrittenSequence
                            // Variants normally number their segments alike. Then what another variant
                            // already put in the file is not written again.
                            val writtenByOtherVariant = highestWrittenSequence.takeIf { highest ->
                                lastWrittenVariant != null && lastWrittenVariant != variantSignature &&
                                    newest != null && newest >= highest - 1 &&
                                    playlist.segments.first().mediaSequenceNumber <= highest + 1
                            } ?: -1L
                            // This window goes on where the file ends, so none of it may be left out.
                            val continuesFile = newest != null && highestWrittenSequence >= 0L &&
                                newest >= highestWrittenSequence &&
                                playlist.segments.first().let {
                                    it.numbered && it.mediaSequenceNumber <= highestWrittenSequence + 1
                                }
                            val playerIdleAfterMs = (playlist.segments.size * playlist.targetDurationSeconds * 500L)
                                .coerceIn(HLS_SHARED_GAP_WAIT_MS, HLS_PLAYER_IDLE_MS)
                            val skippedBeforeStart = ArrayList<String>()
                            val lastSharedIndex by lazy(LazyThreadSafetyMode.NONE) {
                                playlist.segments.indexOfLast { segment ->
                                    activeCapture?.recordingResource(
                                        segment.uri,
                                        segment.byteRange?.offset ?: 0L,
                                        segment.byteRange?.length ?: -1L
                                    ) != null
                                }
                            }
                            for ((segmentIndex, segment) in playlist.segments.withIndex()) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val rangeIdentity = segment.byteRange?.let { "@${it.offset}:${it.length}" }.orEmpty()
                                val addressIdentity = "${segment.mediaSequenceNumber}:${segment.identityUri}$rangeIdentity"
                                // Some servers put the changing part of the link in the path. Without
                                // EXT-X-MEDIA-SEQUENCE every refresh counts from 0, so the number says nothing.
                                val numberIdentity = if (segment.numbered) {
                                    "#$variantSignature#${segment.mediaSequenceNumber}$rangeIdentity"
                                } else {
                                    null
                                }
                                val segmentIdentities = listOfNotNull(addressIdentity, numberIdentity)
                                activeCapture?.throwIfFailed()
                                val segmentRangeStart = segment.byteRange?.offset ?: 0L
                                val segmentRangeLength = segment.byteRange?.length ?: -1L
                                val capturedSegment = activeCapture?.recordingResource(
                                    segment.uri,
                                    segmentRangeStart,
                                    segmentRangeLength
                                )
                                if (addressIdentity in seenSegments ||
                                    (numberingHolds && numberIdentity != null && numberIdentity in seenSegments)
                                ) {
                                    // Loaded again, for example after the viewer went back: free its memory.
                                    capturedSegment?.let {
                                        activeCapture?.consume(it)
                                        // The player is on its way to what comes next.
                                        missingSinceMs = null
                                        lastDataAt = clock()
                                    }
                                    continue
                                }
                                if (segment.numbered && segment.mediaSequenceNumber <= writtenByOtherVariant) {
                                    seenSegments.addAll(segmentIdentities)
                                    capturedSegment?.let { activeCapture?.consume(it) }
                                    continue
                                }
                                // A segment the player does not load, which the recording then loads itself.
                                val skippedByPlayer = activeCapture != null && capturedSegment == null
                                var playerWentPast = false
                                if (activeCapture != null && capturedSegment == null) {
                                    if (finishingVariant) continue
                                    val needed = sharedRecordingStarted || continuesFile &&
                                        segment.mediaSequenceNumber > highestWrittenSequence
                                    // The foreground player may already have downloaded the beginning of
                                    // this live window before recording attached. Choose the first
                                    // available post-attachment segment once.
                                    if (!needed && lastSharedIndex >= 0) {
                                        skippedBeforeStart += segmentIdentities
                                        continue
                                    }
                                    val missingForMs = clock() -
                                        (missingSinceMs ?: clock().also { missingSinceMs = it })
                                    val playerIdle = missingForMs >= playerIdleAfterMs
                                    if (!needed) {
                                        // Nothing at all since the recording attached.
                                        val start = playlist.segments.size - HLS_LIVE_START_SEGMENTS
                                        if (playerIdle && segmentIndex >= start && playlist.segments.none {
                                                activeCapture.isLoading(it)
                                            }
                                        ) {
                                            // Falls through to load it.
                                        } else {
                                            skippedBeforeStart += segmentIdentities
                                            continue
                                        }
                                    } else {
                                        // The player loads in order. It went past this one when it has a later
                                        // one: the viewer jumped to live, or it reconnected.
                                        playerWentPast = segmentIndex < lastSharedIndex
                                        val leavesSoon = segmentIndex <= maxOf(1, playlist.segments.size / 3)
                                        if (missingForMs < HLS_SHARED_GAP_WAIT_MS ||
                                            !(playerWentPast || leavesSoon || playerIdle) ||
                                            activeCapture.isLoading(segment)
                                        ) {
                                            break // The player is about to load it.
                                        }
                                    }
                                    if (!loadingSkipped) {
                                        loadingSkipped = true
                                        Log.i(RECORDING_CAPTURE_TAG, "HLS recording loads what the player skips")
                                    }
                                }
                                // The player's data is read, so these requests are not what it takes over.
                                val requestHandover = handover.takeUnless { skippedByPlayer }
                                val requestHeaders = if (skippedByPlayer) {
                                    identity?.let(livePlaybackSessionRegistry::currentFor)?.requestHeaders ?: headers
                                } else {
                                    headers
                                }
                                val bytes = if (capturedSegment != null) {
                                    capturedSegment.bytes
                                } else if (skippedByPlayer) {
                                    try {
                                        fetchBytes(segment.uri, requestHeaders, client, link.source, segment.byteRange)
                                    } catch (_: IOException) {
                                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                        missingSinceMs = clock() // Not again at once.
                                        // The player may still load it, unless it went past it.
                                        if (!playerWentPast) break
                                        seenSegments.addAll(segmentIdentities)
                                        continue
                                    }
                                } else {
                                    try {
                                        fetchBytes(segment.uri, headers, client, link.source, segment.byteRange, handover)
                                    } catch (e: Throwable) {
                                        if (handover?.isPreempted == true) break
                                        val rollover = isTransientSegmentFailure(e) &&
                                            retryBackoff.retryCount < MAX_TRANSIENT_RETRIES
                                        if (!rollover && !isLinkDeniedFailure(e) &&
                                            !isRetryableCaptureFailure(e, bytesWritten > 0L)
                                        ) {
                                            throw e
                                        }
                                        resourceFailure = e
                                        break // Retry this segment on the next playlist refresh.
                                    }
                                }
                                val segKey = segment.key?.takeIf { it.method.equals("AES-128", ignoreCase = true) }
                                val payload = if (segKey != null) {
                                    val keyBytes = try {
                                        resolveKeyBytes(
                                            segKey,
                                            activeCapture?.takeUnless { skippedByPlayer && it.resource(segKey.uri) == null },
                                            keyCache, requestHeaders, client, link.source, requestHandover
                                        )
                                    } catch (e: Throwable) {
                                        if (handover?.isPreempted == true) break
                                        if (skippedByPlayer && e is IOException) {
                                            missingSinceMs = clock()
                                            break
                                        }
                                        if (!isLinkDeniedFailure(e) && !isRetryableCaptureFailure(e, bytesWritten > 0L)) throw e
                                        resourceFailure = e
                                        break
                                    } ?: break
                                    decryptAes128(bytes, keyBytes, segKey.iv, segment.mediaSequenceNumber)
                                } else {
                                    bytes
                                }
                                val map = segment.initializationSection
                                val mapIdentity = map?.let { section ->
                                    val mapRangeIdentity = section.byteRange
                                        ?.let { "@${it.offset}:${it.length}" }
                                        .orEmpty()
                                    val mapKeyIdentity = section.key?.let { key ->
                                        "|${key.method}:${key.uri}:${key.iv.orEmpty()}"
                                    }.orEmpty()
                                    "${section.uri}$mapRangeIdentity$mapKeyIdentity"
                                }
                                val mapRangeStart = map?.byteRange?.offset ?: 0L
                                val mapRangeLength = map?.byteRange?.length ?: -1L
                                val capturedMap = if (map != null) {
                                    activeCapture?.resource(map.uri, mapRangeStart, mapRangeLength)
                                } else {
                                    null
                                }
                                val initializationPayload = if (map != null && mapIdentity != lastWrittenMapIdentity) {
                                    val mapBytes = if (capturedMap != null) {
                                        capturedMap.bytes
                                    } else if (activeCapture != null && !skippedByPlayer) {
                                        break
                                    } else {
                                        try {
                                            fetchBytes(
                                                map.uri, requestHeaders, client, link.source, map.byteRange, requestHandover
                                            )
                                        } catch (e: Throwable) {
                                            if (handover?.isPreempted == true) break
                                            if (skippedByPlayer && e is IOException) {
                                                missingSinceMs = clock()
                                                break
                                            }
                                            if (!isLinkDeniedFailure(e) && !isRetryableCaptureFailure(e, bytesWritten > 0L)) throw e
                                            resourceFailure = e
                                            break
                                        }
                                    }
                                    val mapKey = map.key?.takeIf { it.method.equals("AES-128", ignoreCase = true) }
                                    if (mapKey == null) {
                                        mapBytes
                                    } else {
                                        val mapKeyBytes = try {
                                            resolveKeyBytes(
                                                mapKey,
                                                activeCapture?.takeUnless { skippedByPlayer && it.resource(mapKey.uri) == null },
                                                keyCache, requestHeaders, client, link.source, requestHandover
                                            )
                                        } catch (e: Throwable) {
                                            if (handover?.isPreempted == true) break
                                            if (skippedByPlayer && e is IOException) {
                                                missingSinceMs = clock()
                                                break
                                            }
                                            if (!isLinkDeniedFailure(e) && !isRetryableCaptureFailure(e, bytesWritten > 0L)) throw e
                                            resourceFailure = e
                                            break
                                        } ?: break
                                        decryptAes128(
                                            mapBytes,
                                            mapKeyBytes,
                                            mapKey.iv,
                                            map.mediaSequenceNumber
                                        )
                                    }
                                } else {
                                    null
                                }
                                initializationPayload?.let { initBytes ->
                                    // A new link may still lead to the section already in the file.
                                    if (!initBytes.contentEquals(lastWrittenMapBytes)) {
                                        sink.write(initBytes)
                                        bytesWritten += initBytes.size
                                        lastWrittenMapBytes = initBytes
                                    }
                                    lastWrittenMapIdentity = mapIdentity
                                }
                                capturedMap?.let { activeCapture?.consume(it) }
                                sink.write(payload)
                                if (activeCapture != null && !sharedRecordingStarted) {
                                    seenSegments.addAll(skippedBeforeStart)
                                    sharedRecordingStarted = true
                                }
                                if (numberingRestarted) {
                                    // Follow the new numbers, or the next retry takes this window for a restart again.
                                    numberingRestarted = false
                                    seenSegments.removeAll { it.startsWith("#") }
                                    highestWrittenSequence = -1L
                                }
                                seenSegments.addAll(segmentIdentities)
                                highestWrittenSequence = maxOf(highestWrittenSequence, segment.mediaSequenceNumber)
                                lastWrittenVariant = variantSignature
                                capturedSegment?.let {
                                    lastSharedSegmentId = it.resourceId
                                    activeCapture?.consume(it)
                                    missingSinceMs = null
                                    loadingSkipped = false
                                }
                                bytesWritten += payload.size
                                stuckRedirects = 0
                                newSegmentsThisRound = true
                                lastDataAt = clock()
                                lastFailure = null
                                val elapsedMs = (monotonicNowMs() - startMs).coerceAtLeast(1L)
                                onProgress(
                                    CaptureProgress(
                                        bytesWritten = bytesWritten,
                                        averageThroughputBytesPerSecond = (bytesWritten * 1000L) / elapsedMs,
                                        lastProgressAtMs = clock(),
                                        retryCount = retryBackoff.retryCount
                                    )
                                )
                                if (clock() >= scheduledEndMs) break
                            }
                            sink.flush()
                            if (newSegmentsThisRound) retryBackoff.reset()
                            if (finishingVariant) continue
                            val failure = resourceFailure
                            if (failure != null) {
                                if (activeCapture == null && isLinkDeniedFailure(failure) && playerPlays()) {
                                    retryAfter(failure)
                                    continue
                                }
                                if (viaRedirect && isLinkDeniedFailure(failure)) {
                                    // Its links ran out with the redirected address.
                                    openPlaylist(link.source.url)
                                    continue
                                }
                                if (link.renewAfter(failure)) {
                                    useRenewedLink()
                                    openPlaylist(link.source.url)
                                    continue
                                }
                                // Refused again before anything arrived: the new link is no better.
                                if (isLinkDeniedFailure(failure) && bytesWritten == 0L && !playerPublishes()) throw failure
                                // The first retries go at the refresh pace; a longer outage backs off.
                                if (retryBackoff.retryCount >= MAX_TRANSIENT_RETRIES) {
                                    retryAfter(failure)
                                    continue
                                }
                                lastFailure = failure
                                retryBackoff.nextDelayMs()
                            }
                            if (playlist.endList) {
                                if (clock() < scheduledEndMs) {
                                    retryAfter(UnexpectedRecordingStreamEndException())
                                    continue
                                }
                                break
                            }
                            // Stays set while the player's data is read: then there is nothing to hand over.
                            if (activeCapture == null && handover?.isPreempted == true) continue
                            delay((playlist.targetDurationSeconds.coerceAtLeast(2) * 1000L) / 2L)
                        }
                    }
                }
                // The window ended during an outage: a recording with data is kept, an empty one failed.
                if (bytesWritten == 0L) lastFailure?.let { throw it }
            }
        } finally {
            sharedHlsCapture?.close()
            handover?.close()
        }
    }

    private fun LivePlaybackByteTap.HlsCapture.isLoading(segment: HlsSegment): Boolean =
        isLoading(segment.uri, segment.byteRange?.offset ?: 0L, segment.byteRange?.length ?: -1L)

    private class AttachedHls(
        val capture: LivePlaybackByteTap.HlsCapture,
        val viaSession: Boolean,
        val sessionUrl: String?
    )

    /**
     * Attaches to the player's HLS data. When the player is on this channel but has not published yet,
     * waits for it (up to [HANDOVER_WAIT_MS]) instead of letting the caller open its own connection.
     */
    private suspend fun attachSharedHls(identity: LivePlaybackIdentity, sourceFingerprint: String?): AttachedHls? {
        val startMs = monotonicNowMs()
        while (true) {
            val session = livePlaybackSessionRegistry.currentFor(identity)
                ?.takeIf { it.streamKind == LivePlaybackStreamKind.HLS }
            val fingerprint = session?.requestFingerprint() ?: sourceFingerprint
            fingerprint?.let { livePlaybackByteTap.attachHls(identity, it) }?.let {
                return AttachedHls(it, viaSession = session != null, sessionUrl = session?.url)
            }
            if (session == null || monotonicNowMs() - startMs >= HANDOVER_WAIT_MS) return null
            delay(HANDOVER_POLL_MS)
        }
    }

    private suspend fun fetchText(
        url: String,
        headers: Map<String, String>,
        client: OkHttpClient,
        source: ResolvedRecordingSource,
        handover: DirectConnectionHandover?
    ): FetchedPlaylist {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.build()
        client.newCall(request).let { handover?.track(it) ?: it }.useCancellableResponse { response ->
            checkRecordingResponse(response, source)
            // response.request is the last request after redirects, so its URL is the correct
            // base for resolving relative variant/segment URIs.
            return FetchedPlaylist(
                text = response.body?.string().orEmpty(),
                finalUrl = response.request.url.toString(),
                redirected = response.request.url != request.url
            )
        }
    }

    private class FetchedPlaylist(val text: String, val finalUrl: String, val redirected: Boolean)

    private suspend fun fetchBytes(
        url: String,
        headers: Map<String, String>,
        client: OkHttpClient,
        source: ResolvedRecordingSource,
        byteRange: HlsByteRange? = null,
        handover: DirectConnectionHandover? = null
    ): ByteArray {
        val expectedRangeEndExclusive = byteRange?.let { range ->
            if (range.offset < 0L || range.length <= 0L || range.length > MAX_HLS_RANGE_BYTES) {
                throw IOException()
            }
            runCatching { Math.addExact(range.offset, range.length) }
                .getOrElse { throw IOException() }
        }
        val request = Request.Builder().url(url).apply {
            headers.forEach { (key, value) -> header(key, value) }
            byteRange?.let { range ->
                val endInclusive = requireNotNull(expectedRangeEndExclusive) - 1L
                header("Range", "bytes=${range.offset}-$endInclusive")
            }
        }.build()
        client.newCall(request).let { handover?.track(it) ?: it }.useCancellableResponse { response ->
            checkRecordingResponse(response, source)
            val body = response.body ?: if (byteRange == null) return ByteArray(0) else throw IOException()
            if (byteRange == null) return body.bytes()
            val endExclusive = requireNotNull(expectedRangeEndExclusive)
            if (response.code == 206) {
                val bytes = body.bytes()
                response.header("Content-Range")?.let { contentRange ->
                    val match = HLS_CONTENT_RANGE_PATTERN.matchEntire(contentRange.trim()) ?: throw IOException()
                    val actualStart = match.groupValues[1].toLongOrNull() ?: throw IOException()
                    val actualEndInclusive = match.groupValues[2].toLongOrNull() ?: throw IOException()
                    if (actualStart != byteRange.offset || actualEndInclusive != endExclusive - 1L) {
                        throw IOException()
                    }
                }
                if (bytes.size.toLong() != byteRange.length) throw IOException()
                return bytes
            }
            return body.byteStream().use { input ->
                readByteRange(input, byteRange.offset, byteRange.length)
            }
        }
    }

    private fun readByteRange(input: InputStream, offset: Long, length: Long): ByteArray {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var skipped = 0L
        while (skipped < offset) {
            val requestedSkip = offset - skipped
            val count = input.skip(requestedSkip)
            if (count > 0L) {
                skipped += count
            } else {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), requestedSkip).toInt())
                if (read < 0) throw IOException()
                skipped += read
            }
        }

        val output = ByteArrayOutputStream(minOf(length, DEFAULT_BUFFER_SIZE.toLong()).toInt())
        var remaining = length
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException()
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray()
    }

    private suspend fun resolveKeyBytes(
        key: HlsKey,
        capture: LivePlaybackByteTap.HlsCapture?,
        keyCache: MutableMap<String, ByteArray>,
        headers: Map<String, String>,
        client: OkHttpClient,
        source: ResolvedRecordingSource,
        handover: DirectConnectionHandover? = null
    ): ByteArray? {
        keyCache[key.uri]?.let { return it }
        val bytes = if (capture != null) {
            capture.throwIfFailed()
            capture.resource(key.uri)?.bytes
        } else {
            fetchBytes(key.uri, headers, client, source, handover = handover)
        } ?: return null
        keyCache[key.uri] = bytes
        return bytes
    }

    private fun decryptAes128(payload: ByteArray, keyBytes: ByteArray, ivHex: String?, mediaSequenceNumber: Long): ByteArray {
        val iv = if (ivHex != null) {
            ivHex.removePrefix("0x")
                .chunked(2)
                .mapNotNull { it.toIntOrNull(16)?.toByte() }
                .toByteArray()
                .takeIf { it.size == 16 }
                ?: throw IOException("Malformed AES-128 IV in HLS key: $ivHex")
        } else {
            // Per RFC 8216 §5.2: use media sequence number as big-endian 128-bit integer
            java.nio.ByteBuffer.allocate(16).apply {
                position(8)
                putLong(mediaSequenceNumber)
            }.array()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(payload)
    }

    private fun parsePlaylist(
        baseUrl: String,
        rawText: String,
        qualityLimit: PlaybackQualityLimit,
        byteRangeState: HlsByteRangeState
    ): ParsedHlsPlaylist {
        val lines = rawText.lineSequence().map(String::trim).filter { it.isNotEmpty() }.toList()
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }) {
            // Audio groups whose every track has a playlist of its own. A variant that uses one
            // carries no sound, and only the variant is captured here.
            val separateAudioGroups = lines
                .filter { it.startsWith("#EXT-X-MEDIA:", ignoreCase = true) }
                .map { parseHlsAttributes(it.substringAfter(':')) }
                .filter { it["TYPE"].equals("AUDIO", ignoreCase = true) }
                .groupBy { it["GROUP-ID"] }
                .filterValues { tracks -> tracks.all { !it["URI"].isNullOrBlank() } }
                .keys
            val variants = mutableListOf<HlsVariant>()
            val silentVariantUrls = mutableSetOf<String>()
            lines.forEachIndexed { index, line ->
                if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                    val bandwidth = Regex("""BANDWIDTH=(\d+)""")
                        .find(line)
                        ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                    val height = Regex("""RESOLUTION=\d+x(\d+)""")
                        .find(line)
                        ?.groupValues?.getOrNull(1)?.toIntOrNull()
                    val next = lines.getOrNull(index + 1)?.takeIf { !it.startsWith("#") } ?: return@forEachIndexed
                    val variantUrl = resolveRelativeUrl(baseUrl, next)
                    variants += HlsVariant(bandwidth, height, variantUrl)
                    val audioGroup = parseHlsAttributes(line.substringAfter(':'))["AUDIO"]
                    if (audioGroup != null && audioGroup in separateAudioGroups) silentVariantUrls += variantUrl
                }
            }
            // Next to silent variants, one without a resolution is the sound alone.
            val recordable = if (silentVariantUrls.isEmpty()) {
                variants
            } else {
                variants.filter { it.url !in silentVariantUrls && it.height != null }
            }
            if (recordable.isEmpty() && variants.isNotEmpty()) {
                throw UnsupportedRecordingException(
                    RecordingFailureReasonCodes.SEPARATE_AUDIO,
                    RecordingFailureCategory.FORMAT_UNSUPPORTED
                )
            }
            val bestVariantUrl = selectRecordingVariant(recordable, qualityLimit)?.url
                ?: throw IOException("No playable HLS variants were available.")
            return ParsedHlsPlaylist.Master(
                bestVariantUrl = bestVariantUrl,
                variantUrls = recordable.map { it.url },
                variantSignatures = recordable.associate { it.url to "${it.bandwidth}x${it.height}" },
                unrecordableVariantUrls = variants.map { it.url }.toSet() - recordable.map { it.url }.toSet()
            )
        }

        var targetDuration = 6
        var endList = false
        var currentKey: HlsKey? = null
        var currentMap: HlsInitializationSection? = null
        var mediaSequence = 0L
        var numbered = false
        val segments = mutableListOf<HlsSegment>()
        val previousSegmentRangeEndByUri = mutableMapOf<String, Long>()
        val previousMapRangeEndByUri = mutableMapOf<String, Long>()
        val mapRangeOccurrenceCounts = mutableMapOf<String, Int>()
        var pendingSegmentByteRange: HlsByteRangeDeclaration? = null
        var segmentIndex = 0L
        lines.forEach { line ->
            when {
                line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) -> {
                    targetDuration = line.substringAfter(':', "6").toIntOrNull() ?: 6
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE", ignoreCase = true) -> {
                    numbered = true
                    mediaSequence = line.substringAfter(':', "0").toLongOrNull() ?: 0L
                    segmentIndex = 0L
                }
                line.startsWith("#EXT-X-ENDLIST", ignoreCase = true) -> {
                    endList = true
                }
                line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                    val attrs = parseHlsAttributes(line.substringAfter(':'))
                    currentKey = HlsKey(
                        method = attrs["METHOD"].orEmpty(),
                        uri = attrs["URI"]?.let { resolveRelativeUrl(baseUrl, it) }.orEmpty(),
                        iv = attrs["IV"]
                    )
                }
                line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                    val attrs = parseHlsAttributes(line.substringAfter(':'))
                    val mapUrl = attrs["URI"]
                        ?.let { resolveRelativeUrl(baseUrl, it) }
                        ?: throw IOException()
                    val mapRange = attrs["BYTERANGE"]?.let { range ->
                        byteRangeState.resolveMapRange(
                            declaration = parseByteRangeDeclaration(range),
                            resourceUrl = mapUrl,
                            previousRangeEnd = previousMapRangeEndByUri[mapUrl],
                            key = currentKey,
                            occurrenceCounts = mapRangeOccurrenceCounts
                        )
                    }
                    mapRange?.let { previousMapRangeEndByUri[mapUrl] = it.endExclusive() }
                    currentMap = HlsInitializationSection(
                        uri = mapUrl,
                        byteRange = mapRange,
                        key = currentKey?.copy(),
                        mediaSequenceNumber = mediaSequence
                    )
                }
                line.startsWith("#EXT-X-BYTERANGE", ignoreCase = true) -> {
                    pendingSegmentByteRange = parseByteRangeDeclaration(line.substringAfter(':'))
                }
                line.startsWith("#") -> Unit
                else -> {
                    val segmentUrl = resolveRelativeUrl(baseUrl, line)
                    val segmentSequence = mediaSequence + segmentIndex
                    val segmentRange = pendingSegmentByteRange?.let { declaration ->
                        byteRangeState.resolveSegmentRange(
                            declaration = declaration,
                            resourceUrl = segmentUrl,
                            sequenceNumber = segmentSequence,
                            previousRangeEnd = previousSegmentRangeEndByUri[segmentUrl]
                        )
                    }
                    segmentRange?.let { previousSegmentRangeEndByUri[segmentUrl] = it.endExclusive() }
                    segments += HlsSegment(
                        uri = segmentUrl,
                        // Some servers sign the links anew on every refresh. A numbered segment is
                        // then the same one; unnumbered ones can only be told apart by the full link.
                        identityUri = if (numbered) segmentUrl.substringBefore('?') else segmentUrl,
                        key = currentKey?.copy(),
                        mediaSequenceNumber = segmentSequence,
                        numbered = numbered,
                        byteRange = segmentRange,
                        initializationSection = currentMap?.copy()
                    )
                    pendingSegmentByteRange = null
                    segmentIndex++
                }
            }
        }
        return ParsedHlsPlaylist.Media(
            targetDurationSeconds = targetDuration,
            endList = endList,
            segments = segments
        )
    }

    private fun parseHlsAttributes(raw: String): Map<String, String> {
        val attrs = mutableMapOf<String, String>()
        var cursor = 0
        while (cursor < raw.length) {
            while (cursor < raw.length && (raw[cursor] == ',' || raw[cursor].isWhitespace())) cursor++
            val keyStart = cursor
            while (cursor < raw.length && raw[cursor] != '=' && raw[cursor] != ',') cursor++
            val key = raw.substring(keyStart, cursor).trim()
            if (cursor >= raw.length || raw[cursor] != '=') {
                while (cursor < raw.length && raw[cursor] != ',') cursor++
                continue
            }
            cursor++
            while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
            val value = if (cursor < raw.length && raw[cursor] == '"') {
                cursor++
                val valueStart = cursor
                while (cursor < raw.length && raw[cursor] != '"') {
                    if (raw[cursor] == '\\' && cursor + 1 < raw.length) cursor++
                    cursor++
                }
                raw.substring(valueStart, cursor).replace("\\\"", "\"").also {
                    if (cursor < raw.length) cursor++
                }
            } else {
                val valueStart = cursor
                while (cursor < raw.length && raw[cursor] != ',') cursor++
                raw.substring(valueStart, cursor).trim()
            }
            if (key.isNotBlank()) attrs[key.uppercase(Locale.ROOT)] = value
        }
        return attrs
    }

    private fun parseByteRangeDeclaration(raw: String): HlsByteRangeDeclaration {
        val length = raw.substringBefore('@').trim().toLongOrNull()
            ?.takeIf { it > 0L }
            ?: throw IOException()
        val offset = raw.substringAfter('@', missingDelimiterValue = "")
            .takeIf { it.isNotBlank() }
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it >= 0L }
        if ('@' in raw && offset == null) throw IOException()
        return HlsByteRangeDeclaration(length = length, offset = offset)
    }

    private fun resolveRelativeUrl(baseUrl: String, value: String): String {
        return runCatching { URI(baseUrl).resolve(value).toString() }.getOrDefault(value)
    }
}

private sealed interface ParsedHlsPlaylist {
    data class Master(
        val bestVariantUrl: String,
        val variantUrls: List<String>,
        val variantSignatures: Map<String, String>,
        /** Variants without their own sound. */
        val unrecordableVariantUrls: Set<String>
    ) : ParsedHlsPlaylist
    data class Media(
        val targetDurationSeconds: Int,
        val endList: Boolean,
        val segments: List<HlsSegment>
    ) : ParsedHlsPlaylist
}

private data class HlsSegment(
    val uri: String,
    val identityUri: String,
    val key: HlsKey? = null,
    val mediaSequenceNumber: Long = 0,
    /** The playlist carries EXT-X-MEDIA-SEQUENCE, so the number stays with the segment. */
    val numbered: Boolean = false,
    val byteRange: HlsByteRange? = null,
    val initializationSection: HlsInitializationSection? = null
)

private data class HlsInitializationSection(
    val uri: String,
    val byteRange: HlsByteRange? = null,
    val key: HlsKey? = null,
    val mediaSequenceNumber: Long = 0
)

private data class HlsByteRange(
    val offset: Long,
    val length: Long
) {
    fun endExclusive(): Long = runCatching { Math.addExact(offset, length) }
        .getOrElse { throw IOException() }
}

private data class HlsByteRangeDeclaration(
    val length: Long,
    val offset: Long?
)

private data class HlsSegmentRangeKey(
    val sequenceNumber: Long,
    val resourceUrl: String
)

private class HlsByteRangeState {
    private val segmentRanges = LinkedHashMap<HlsSegmentRangeKey, HlsByteRange>()
    private val latestSegmentRangeByUrl = LinkedHashMap<String, Pair<Long, HlsByteRange>>()
    private val mapRangesBySignature = LinkedHashMap<String, MutableList<HlsByteRange>>()
    private val latestMapRangeByUrl = LinkedHashMap<String, HlsByteRange>()

    fun resolveSegmentRange(
        declaration: HlsByteRangeDeclaration,
        resourceUrl: String,
        sequenceNumber: Long,
        previousRangeEnd: Long?
    ): HlsByteRange {
        val key = HlsSegmentRangeKey(sequenceNumber, resourceUrl)
        val knownRange = segmentRanges[key]
        val priorRangeEnd = previousRangeEnd
            ?: latestSegmentRangeByUrl[resourceUrl]
                ?.takeIf { (knownSequence, _) -> knownSequence < sequenceNumber }
                ?.second
                ?.endExclusive()
        val range = resolveRange(declaration, knownRange, priorRangeEnd)
        segmentRanges[key] = range
        while (segmentRanges.size > MAX_RANGE_HISTORY) {
            segmentRanges.remove(segmentRanges.keys.first())
        }
        val latest = latestSegmentRangeByUrl[resourceUrl]
        if (latest == null || sequenceNumber >= latest.first) {
            latestSegmentRangeByUrl[resourceUrl] = sequenceNumber to range
        }
        while (latestSegmentRangeByUrl.size > MAX_RANGE_HISTORY) {
            latestSegmentRangeByUrl.remove(latestSegmentRangeByUrl.keys.first())
        }
        return range
    }

    fun resolveMapRange(
        declaration: HlsByteRangeDeclaration,
        resourceUrl: String,
        previousRangeEnd: Long?,
        key: HlsKey?,
        occurrenceCounts: MutableMap<String, Int>
    ): HlsByteRange {
        val signature = listOf(
            resourceUrl,
            declaration.length.toString(),
            key?.method.orEmpty(),
            key?.uri.orEmpty(),
            key?.iv.orEmpty()
        ).joinToString("\u0000")
        val occurrence = occurrenceCounts.getOrDefault(signature, 0)
        occurrenceCounts[signature] = occurrence + 1
        val knownRange = mapRangesBySignature[signature]?.getOrNull(occurrence)
        val offset = declaration.offset
            ?: previousRangeEnd
            ?: knownRange?.offset
            ?: latestMapRangeByUrl[resourceUrl]?.endExclusive()
            ?: throw IOException()
        val range = HlsByteRange(offset, declaration.length).also { it.endExclusive() }
        val rangesForSignature = mapRangesBySignature.getOrPut(signature) { mutableListOf() }
        while (rangesForSignature.size <= occurrence) rangesForSignature += range
        rangesForSignature[occurrence] = range
        latestMapRangeByUrl[resourceUrl] = range
        while (mapRangesBySignature.size > MAX_RANGE_HISTORY) {
            mapRangesBySignature.remove(mapRangesBySignature.keys.first())
        }
        while (latestMapRangeByUrl.size > MAX_RANGE_HISTORY) {
            latestMapRangeByUrl.remove(latestMapRangeByUrl.keys.first())
        }
        return range
    }

    private fun resolveRange(
        declaration: HlsByteRangeDeclaration,
        knownRange: HlsByteRange?,
        previousRangeEnd: Long?
    ): HlsByteRange {
        val offset = declaration.offset ?: knownRange?.offset ?: previousRangeEnd ?: throw IOException()
        return HlsByteRange(offset, declaration.length).also { it.endExclusive() }
    }

    private companion object {
        const val MAX_RANGE_HISTORY = 10_000
    }
}

private data class HlsKey(
    val method: String,
    val uri: String,
    val iv: String? = null
)

class UnsupportedRecordingException(
    message: String,
    val category: RecordingFailureCategory
) : IOException(message)

internal data class HlsVariant(val bandwidth: Int, val height: Int?, val url: String)

/** The best variant within the limit, or the lowest one when every variant is above it. */
internal fun selectRecordingVariant(variants: List<HlsVariant>, limit: PlaybackQualityLimit): HlsVariant? {
    val maxHeight = limit.maxVideoHeight
    val maxBitrate = limit.maxVideoBitrateBps
    return variants
        .filter { maxHeight == null || (it.height ?: 0) <= maxHeight }
        .filter { maxBitrate == null || it.bandwidth <= maxBitrate }
        .maxByOrNull { it.bandwidth }
        ?: variants.minWithOrNull(compareBy<HlsVariant> { it.height ?: Int.MAX_VALUE }.thenBy { it.bandwidth })
}
