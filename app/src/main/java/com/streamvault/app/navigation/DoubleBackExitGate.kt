package com.streamvault.app.navigation

/**
 * Requires two Back presses within [windowMillis] before the app exits, so a stray press on the
 * last screen does not drop the user out of the app.
 */
internal class DoubleBackExitGate(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {
    private var firstBackAtMillis: Long? = null

    /** Returns true when this press confirms the exit; false when it only arms the gate. */
    fun onBack(nowMillis: Long): Boolean {
        val first = firstBackAtMillis
        if (first != null && nowMillis - first <= windowMillis) {
            firstBackAtMillis = null
            return true
        }
        firstBackAtMillis = nowMillis
        return false
    }

    fun reset() {
        firstBackAtMillis = null
    }

    companion object {
        // Matches the lifetime of a short Toast, so the prompt is gone when the gate disarms.
        const val DEFAULT_WINDOW_MILLIS = 2_000L
    }
}
