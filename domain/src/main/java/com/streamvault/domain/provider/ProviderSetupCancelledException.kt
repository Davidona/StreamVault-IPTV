package com.streamvault.domain.provider

import kotlinx.coroutines.CancellationException

/**
 * Cancellation cause used when the user explicitly presses Cancel during provider setup.
 *
 * Ordinary coroutine cancellation (screen torn down, a newer submit replacing the job) does not
 * carry this cause, so the repository can tell a deliberate abort, which discards a brand-new
 * half-onboarded provider, from incidental cancellation, which leaves the saved row to be resumed.
 */
class ProviderSetupCancelledException : CancellationException("Provider setup cancelled by user") {
    companion object {
        /** True when [error] or anything in its cause chain is a [ProviderSetupCancelledException]. */
        fun isCausedBy(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 16) {
                if (current is ProviderSetupCancelledException) return true
                current = current.cause
                depth++
            }
            return false
        }
    }
}
