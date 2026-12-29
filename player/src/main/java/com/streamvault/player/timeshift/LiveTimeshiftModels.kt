package com.streamvault.player.timeshift

import com.streamvault.domain.model.TimeshiftBackendPreference
import java.io.IOException

data class TimeshiftConfig(
    val enabled: Boolean = false,
    val depthMinutes: Int = 30,
    val backendPreference: TimeshiftBackendPreference = TimeshiftBackendPreference.AUTOMATIC
) {
    val depthMs: Long = depthMinutes.coerceIn(15, 60) * 60_000L

    fun effectiveDepthMs(backend: LiveTimeshiftBackend): Long =
        if (backend == LiveTimeshiftBackend.MEMORY)
            depthMinutes.coerceIn(1, MAX_MEMORY_BACKEND_DEPTH_MINUTES) * 60_000L
        else
            depthMs

    companion object {
        const val MAX_MEMORY_BACKEND_DEPTH_MINUTES = 5
    }
}

enum class LiveTimeshiftBackend {
    NONE,
    DISK,
    MEMORY
}

internal fun resolveLiveTimeshiftBackend(
    preference: TimeshiftBackendPreference,
    snapshotStorageAvailable: Boolean,
    diskStorageAvailable: Boolean
): LiveTimeshiftBackend? {
    if (!snapshotStorageAvailable) return null

    return when (preference) {
        TimeshiftBackendPreference.AUTOMATIC ->
            if (diskStorageAvailable) LiveTimeshiftBackend.DISK else LiveTimeshiftBackend.MEMORY

        TimeshiftBackendPreference.STORAGE ->
            LiveTimeshiftBackend.DISK.takeIf { diskStorageAvailable }

        TimeshiftBackendPreference.MEMORY -> LiveTimeshiftBackend.MEMORY
    }
}

enum class LiveTimeshiftStatus {
    DISABLED,
    UNSUPPORTED,
    PREPARING,
    LIVE,
    PAUSED_BEHIND_LIVE,
    PLAYING_BEHIND_LIVE,
    BUFFERING,
    FAILED
}

data class LiveTimeshiftState(
    val enabled: Boolean = false,
    val supported: Boolean = false,
    val backend: LiveTimeshiftBackend = LiveTimeshiftBackend.NONE,
    val status: LiveTimeshiftStatus = LiveTimeshiftStatus.DISABLED,
    val bufferStartMs: Long = 0L,
    val bufferEndMs: Long = 0L,
    val liveEdgePositionMs: Long = 0L,
    val currentOffsetFromLiveMs: Long = 0L,
    val bufferedDurationMs: Long = 0L,
    val message: String? = null,
    /** The buffer was dropped to free memory; a snapshot still loaded has lost its files. */
    val bufferReleased: Boolean = false
) {
    val canSeekToLive: Boolean = supported && currentOffsetFromLiveMs > 1_000L
    val isActive: Boolean = enabled && supported && status != LiveTimeshiftStatus.DISABLED && status != LiveTimeshiftStatus.UNSUPPORTED

    /** True while the rolling window lives on the Java heap, so the player buffer must shrink to its share. */
    fun isMemoryTimeshiftHoldingMedia(): Boolean =
        isActive && backend == LiveTimeshiftBackend.MEMORY && status != LiveTimeshiftStatus.FAILED
}

/** When rewind capture that failed is started again. The limits keep it from reconnecting for ever. */
internal data class TimeshiftCaptureRetryPolicy(
    /** The wait before each new start; after the last one rewind stays off. */
    val delaysMs: List<Long> = listOf(30_000L, 60_000L, 120_000L),
    /** A run that captured this much media earns all the retries again. */
    val healthyCaptureMs: Long = 5 * 60_000L,
    /** Failed polls or connections in a row before one run gives up. */
    val maxConsecutiveErrors: Int = 10,
    /** How often a waiting retry checks whether it may connect again. */
    val blockedRecheckMs: Long = 5_000L
)

/** The stream has a layout rewind cannot capture; trying again would not help. */
internal class TimeshiftUnsupportedFormatException(message: String) : IOException(message)

internal data class LiveTimeshiftSnapshot(
    val url: String,
    val durationMs: Long,
    val backend: LiveTimeshiftBackend,
    /** Session-wide captured media total at the snapshot's last sample (monotonic, includes pruned media). */
    val capturedEndMs: Long = durationMs
) {
    /** Session-wide captured position of this snapshot's first sample. */
    val capturedStartMs: Long get() = (capturedEndMs - durationMs).coerceAtLeast(0L)

    fun capturedPositionOf(snapshotPositionMs: Long): Long =
        capturedStartMs + snapshotPositionMs.coerceIn(0L, durationMs)

    fun snapshotPositionFor(capturedPositionMs: Long): Long =
        (capturedPositionMs - capturedStartMs).coerceIn(0L, durationMs)
}

/** What to do when playback reaches the end of a static timeshift snapshot. */
internal sealed interface TimeshiftSnapshotEndAction {
    /** More media was captured since the snapshot was cut: continue from [capturedPositionMs] in a fresh one. */
    data class ContinueInFreshSnapshot(val capturedPositionMs: Long) : TimeshiftSnapshotEndAction

    /** Little or nothing new was captured (or the snapshot is unknown): back to the live source. */
    data object ReturnToLive : TimeshiftSnapshotEndAction
}

/**
 * With less than this waiting at a snapshot's end, playback goes back to live. A short fresh
 * snapshot would end as soon as it had played, and the player would be prepared again and again.
 */
internal const val MIN_TIMESHIFT_SNAPSHOT_GROWTH_MS = 30_000L

/** [overshootMs] is how far past the snapshot end a fast-forward aimed. */
internal fun resolveTimeshiftSnapshotEnd(
    snapshot: LiveTimeshiftSnapshot?,
    capturedTotalMs: Long,
    overshootMs: Long = 0L
): TimeshiftSnapshotEndAction {
    if (snapshot == null) return TimeshiftSnapshotEndAction.ReturnToLive
    val targetMs = snapshot.capturedEndMs + overshootMs
    return if (capturedTotalMs - targetMs >= MIN_TIMESHIFT_SNAPSHOT_GROWTH_MS) {
        TimeshiftSnapshotEndAction.ContinueInFreshSnapshot(targetMs)
    } else {
        TimeshiftSnapshotEndAction.ReturnToLive
    }
}
