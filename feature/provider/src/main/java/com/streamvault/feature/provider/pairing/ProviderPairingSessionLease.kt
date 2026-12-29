package com.streamvault.feature.provider.pairing

internal fun pairingSecondsLeft(expiresAtMs: Long, nowMs: Long): Long =
    (expiresAtMs - nowMs + 999L).coerceAtLeast(0L) / 1_000L

internal class ProviderPairingSessionLease(
    private val token: String,
    private val expiresAtMs: Long,
) {
    private val lock = Any()
    private var active = true
    private var submissionInProgress = false
    private var detached = false

    fun isValid(candidate: String?, nowMs: Long): Boolean = synchronized(lock) {
        isValidLocked(candidate, nowMs)
    }

    fun isExpired(nowMs: Long): Boolean = nowMs >= expiresAtMs

    /** Whole seconds until the session expires, rounded up, for the countdown. */
    fun secondsLeft(nowMs: Long): Long = pairingSecondsLeft(expiresAtMs, nowMs)

    fun tryBeginSubmission(candidate: String?, nowMs: Long): Boolean = synchronized(lock) {
        if (!isValidLocked(candidate, nowMs) || submissionInProgress) {
            false
        } else {
            submissionInProgress = true
            true
        }
    }

    fun endSubmission() = synchronized(lock) {
        submissionInProgress = false
    }

    /**
     * True once the lease has expired and no submission is running. An add that started before
     * expiry (it may already have saved the provider and be syncing) must be allowed to finish.
     */
    fun canExpire(nowMs: Long): Boolean = synchronized(lock) {
        nowMs >= expiresAtMs && !submissionInProgress
    }

    /**
     * Asks to stop the session on behalf of a screen that is going away. A submission already in
     * flight (it may have saved the provider and be syncing) must not be cancelled: in that case
     * the session is marked detached and `false` is returned, so the caller leaves it running and
     * the result is surfaced the next time the screen is shown. Returns `true` when it is safe to
     * tear the session down immediately.
     */
    fun requestStop(): Boolean = synchronized(lock) {
        if (submissionInProgress) {
            detached = true
            false
        } else {
            true
        }
    }

    /** True when a screen asked to stop while a submission was running. */
    fun isDetached(): Boolean = synchronized(lock) { detached }

    /**
     * Called when a screen starts pairing again while a detached submission is still running.
     * Returns true if there was such a submission and it is now attached to the new screen.
     */
    fun reattachIfSubmitting(): Boolean = synchronized(lock) {
        if (submissionInProgress) {
            detached = false
            true
        } else {
            false
        }
    }

    fun invalidate() = synchronized(lock) {
        active = false
    }

    private fun isValidLocked(candidate: String?, nowMs: Long): Boolean =
        active && candidate == token && nowMs < expiresAtMs
}
