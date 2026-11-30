package com.streamvault.data.manager.recording

internal const val RECORDING_PROGRESS_WRITE_INTERVAL_MS = 2_000L

/**
 * Limits how often capture progress is persisted. Engines report every buffer read (about 8 KB),
 * and each database write re-runs every recording observer and re-posts the service notification.
 * The first report and any change of retry count are written at once; other reports are written
 * at most once per [minIntervalMs]. The latest unwritten report is kept for a final flush.
 */
internal class RecordingProgressThrottle(
    private val minIntervalMs: Long = RECORDING_PROGRESS_WRITE_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var lastWrittenAtMs: Long? = null
    private var lastWrittenRetryCount = 0
    private var pending: CaptureProgress? = null

    /** Returns true when [progress] should be written now. Otherwise it is kept as pending. */
    @Synchronized
    fun offer(progress: CaptureProgress): Boolean {
        val now = clock()
        val last = lastWrittenAtMs
        val due = last == null ||
            now - last >= minIntervalMs ||
            progress.retryCount != lastWrittenRetryCount
        if (due) {
            lastWrittenAtMs = now
            lastWrittenRetryCount = progress.retryCount
            pending = null
        } else {
            pending = progress
        }
        return due
    }

    /** Returns the latest report that was not written yet, and clears it. */
    @Synchronized
    fun takePending(): CaptureProgress? = pending.also { pending = null }
}
