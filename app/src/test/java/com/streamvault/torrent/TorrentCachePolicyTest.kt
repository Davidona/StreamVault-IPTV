package com.streamvault.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentCachePolicyTest {
    private val gib = 1024L * 1024L * 1024L
    private val reserve = TorrentCachePolicy.MIN_FREE_STORAGE_BYTES

    @Test
    fun `a file larger than 8 GiB fits when the volume has room for it`() {
        assertTrue(TorrentCachePolicy.fits(newBytes = 12 * gib, availableBytes = 20 * gib))
        assertFalse(TorrentCachePolicy.fits(newBytes = 12 * gib, availableBytes = 12 * gib))
    }

    @Test
    fun `data already on the device is never refused`() {
        assertTrue(TorrentCachePolicy.fits(newBytes = 0L, availableBytes = 0L))
    }

    @Test
    fun `the reserve is not usable`() {
        assertEquals(0L, TorrentCachePolicy.usableBytes(reserve / 2))
        assertEquals(gib, TorrentCachePolicy.usableBytes(gib + reserve))
    }

    @Test
    fun `downloading pauses at the reserve and resumes only with headroom`() {
        assertTrue(TorrentCachePolicy.shouldPauseDownloading(reserve - 1, paused = false))
        assertFalse(TorrentCachePolicy.shouldPauseDownloading(reserve, paused = false))
        assertTrue(TorrentCachePolicy.shouldPauseDownloading(reserve + 1, paused = true))
        assertFalse(TorrentCachePolicy.shouldPauseDownloading(reserve + gib, paused = true))
    }
}
