package com.streamvault.torrent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentHoldsTest {
    @Test
    fun `leaving the player does not end a file a download uses`() {
        val holds = TorrentHolds()
        holds.acquire(TorrentHold.DOWNLOAD)
        holds.acquire(TorrentHold.PLAYER)

        holds.release(TorrentHold.PLAYER)
        holds.release(TorrentHold.PLAYER)

        assertTrue(holds.isHeld)
        assertTrue(holds.isDownload)
        holds.release(TorrentHold.DOWNLOAD)
        assertFalse(holds.isHeld)
    }

    @Test
    fun `preparing the same file again survives releasing the earlier hold`() {
        val holds = TorrentHolds()
        holds.acquire(TorrentHold.PLAYER)
        holds.acquire(TorrentHold.PLAYER)

        holds.release(TorrentHold.PLAYER)

        assertTrue(holds.isHeld)
    }

    @Test
    fun `a file a paused player holds outlives the idle timeout`() {
        val holds = TorrentHolds()
        holds.acquire(TorrentHold.PLAYER)

        assertFalse(holds.isExpired(failed = false, idleMillis = 60L * 60L * 1_000L))
        assertTrue(holds.isExpired(failed = false, idleMillis = 12L * 60L * 60L * 1_000L))
        holds.release(TorrentHold.PLAYER)
        assertTrue(holds.isExpired(failed = false, idleMillis = 30L * 60L * 1_000L))
    }

    @Test
    fun `a failed file ends soon even while held`() {
        val holds = TorrentHolds()
        holds.acquire(TorrentHold.PLAYER)

        assertTrue(holds.isExpired(failed = true, idleMillis = 60L * 1_000L))
    }
}
