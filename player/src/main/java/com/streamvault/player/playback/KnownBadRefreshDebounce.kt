package com.streamvault.player.playback

/**
 * Skips repeating a known-bad compatibility lookup for the same media, format and retry generation
 * shortly after it ran. Main-thread confined, like the engine that owns it.
 */
internal class KnownBadRefreshDebounce(private val windowMs: Long = DEFAULT_WINDOW_MS) {
    private var lastKey: String? = null
    private var lastAtMs = 0L

    fun shouldRefresh(key: String, nowMs: Long): Boolean {
        if (key == lastKey && nowMs - lastAtMs in 0 until windowMs) return false
        lastKey = key
        lastAtMs = nowMs
        return true
    }

    fun reset() {
        lastKey = null
        lastAtMs = 0L
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 15_000L
    }
}
