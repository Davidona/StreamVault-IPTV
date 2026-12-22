package com.streamvault.torrent

/** Who asks the engine for a file. [NONE] opens it without keeping it alive. */
internal enum class TorrentHold { PLAYER, DOWNLOAD, NONE }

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
