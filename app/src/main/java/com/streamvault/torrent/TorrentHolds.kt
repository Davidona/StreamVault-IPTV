package com.streamvault.torrent

/** Who asks the engine for a file. [NONE] opens it without keeping it alive. */
internal enum class TorrentHold { PLAYER, DOWNLOAD, NONE }

/** A session nobody holds ends after this long without a read. */
private const val IDLE_TIMEOUT_MILLIS = 30L * 60L * 1_000L

/** A held one only as a backstop for a hold that was never released: a paused player does not read. */
private const val HELD_IDLE_TIMEOUT_MILLIS = 12L * 60L * 60L * 1_000L
private const val FAILED_TIMEOUT_MILLIS = 60L * 1_000L

/** Whether a session that was last read [idleMillis] ago is to be ended. */
internal fun TorrentHolds.isExpired(failed: Boolean, idleMillis: Long): Boolean = idleMillis >= when {
    failed -> FAILED_TIMEOUT_MILLIS
    isHeld -> HELD_IDLE_TIMEOUT_MILLIS
    else -> IDLE_TIMEOUT_MILLIS
}

/**
 * Users of one file of one torrent. A player and a download share the file's session, so it ends
 * only when neither needs it any more, and one can never release the other's hold.
 */
internal class TorrentHolds {
    private var players = 0
    private var downloads = 0

    val isHeld: Boolean get() = players > 0 || downloads > 0
    val isDownload: Boolean get() = downloads > 0

    fun acquire(hold: TorrentHold) {
        when (hold) {
            TorrentHold.PLAYER -> players++
            TorrentHold.DOWNLOAD -> downloads++
            TorrentHold.NONE -> Unit
        }
    }

    fun release(hold: TorrentHold) {
        when (hold) {
            TorrentHold.PLAYER -> if (players > 0) players--
            TorrentHold.DOWNLOAD -> if (downloads > 0) downloads--
            TorrentHold.NONE -> Unit
        }
    }
}
