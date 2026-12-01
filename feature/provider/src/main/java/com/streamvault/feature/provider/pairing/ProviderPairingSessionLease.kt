package com.streamvault.feature.provider.pairing

internal class ProviderPairingSessionLease(
    private val token: String,
    private val expiresAtMs: Long,
) {
    private val lock = Any()
    private var active = true
    private var submissionInProgress = false

    fun isValid(candidate: String?, nowMs: Long): Boolean = synchronized(lock) {
        isValidLocked(candidate, nowMs)
    }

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

    fun invalidate() = synchronized(lock) {
        active = false
    }

    private fun isValidLocked(candidate: String?, nowMs: Long): Boolean =
        active && candidate == token && nowMs < expiresAtMs
}
