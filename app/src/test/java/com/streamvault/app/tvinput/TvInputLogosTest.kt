package com.streamvault.app.tvinput

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class TvInputLogosTest {
    private val today = 20_000L

    @Test
    fun unknownChannelAndInsertedRowNeedDownload() {
        val record = TvLogoRecord(mapOf("k" to "h1"))
        assertTrue(record.needsDownload("other", "h1", rowInserted = false, today = today))
        assertTrue(record.needsDownload("k", "h1", rowInserted = true, today = today))
    }

    @Test
    fun unchangedUrlIsNotDownloadedAgain() {
        val record = TvLogoRecord(mapOf("k" to "h1"))
        assertFalse(record.needsDownload("k", "h1", rowInserted = false, today = today))
    }

    @Test
    fun changedUrlIsDownloadedAgain() {
        val record = TvLogoRecord(mapOf("k" to "h1"))
        assertTrue(record.needsDownload("k", "h2", rowInserted = false, today = today))
    }

    @Test
    fun failedLogoIsRetriedOnlyOnALaterDay() {
        val record = TvLogoRecord()
        record.recordFailure("k", "h1", today)
        assertFalse(record.needsDownload("k", "h1", rowInserted = false, today = today))
        assertTrue(record.needsDownload("k", "h1", rowInserted = false, today = today + 1))
        assertTrue(record.needsDownload("k", "h2", rowInserted = false, today = today))
    }

    @Test
    fun recordRoundTripsAndDropsChannelsNoLongerExported() {
        val record = TvLogoRecord()
        record.recordSuccess("a:1", "h1")
        record.recordFailure("a:2", "h2", today)
        record.recordSuccess("a:3", "h3")
        record.retainOnly(setOf("a:1", "a:2"))
        val parsed = TvLogoRecord.parse(record.serialize())
        assertEquals(2, parsed.size)
        assertFalse(parsed.needsDownload("a:1", "h1", false, today))
        assertFalse(parsed.needsDownload("a:2", "h2", false, today))
    }

    @Test
    fun malformedRecordLinesAreIgnored() {
        assertEquals(1, TvLogoRecord.parse("garbage\n\nk\tv\n\t\nnovalue\t").size)
    }

    @Test
    fun onlyHttpLogoUrlsAreFetched() {
        assertTrue(isHttpLogoUrl("https://x/logo.png"))
        assertTrue(isHttpLogoUrl(" HTTP://x/logo.png"))
        assertFalse(isHttpLogoUrl("file:///sdcard/a.png"))
        assertFalse(isHttpLogoUrl("content://x"))
        assertFalse(isHttpLogoUrl(null))
        assertFalse(isHttpLogoUrl(""))
    }

    @Test
    fun contentTypeFilterRejectsMarkupAndVectors() {
        assertTrue(isAcceptableLogoContentType("image/png"))
        assertTrue(isAcceptableLogoContentType("image/jpeg; charset=binary"))
        assertTrue(isAcceptableLogoContentType(null))
        assertFalse(isAcceptableLogoContentType("text/html"))
        assertFalse(isAcceptableLogoContentType("image/svg+xml"))
    }

    @Test
    fun readCappedStopsAtTheLimit() {
        assertEquals(10, readCapped(ByteArrayInputStream(ByteArray(10)), 10)?.size)
        assertNull(readCapped(ByteArrayInputStream(ByteArray(11)), 10))
        assertNull(readCapped(ByteArrayInputStream(ByteArray(0)), 10))
    }

    @Test
    fun urlHashIsStableAndTrimmed() {
        assertEquals(tvLogoUrlHash("https://x/a.png"), tvLogoUrlHash(" https://x/a.png "))
        assertTrue(tvLogoUrlHash("https://x/a.png") != tvLogoUrlHash("https://x/b.png"))
    }
}
