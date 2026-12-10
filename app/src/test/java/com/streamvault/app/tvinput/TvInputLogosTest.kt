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

    private class FakeSink(val exported: List<String>? = null, val hang: Boolean = false) : TvLogoSink {
        val calls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())
        var saves = 0
        var savedSizes = mutableListOf<Int>()
        override suspend fun exportLogo(url: String, channelRowId: Long): Boolean {
            if (hang) kotlinx.coroutines.awaitCancellation()
            calls += url
            return true
        }
        override suspend fun saveRecord(record: TvLogoRecord) {
            saves++
            savedSizes += record.size
        }
    }

    private fun runWith(sink: TvLogoSink, count: Int, record: TvLogoRecord): TvLogoRun {
        val run = TvLogoRun(sink, record, now = today * 24L * 60L * 60L * 1000L, log = {})
        repeat(count) { run.consider("k$it", "https://x/$it.png", rowInserted = true) }
        return run
    }

    @Test
    fun publishSavesTheRecordAfterEachBatch() = kotlinx.coroutines.runBlocking {
        val sink = FakeSink()
        val record = TvLogoRecord()
        val run = runWith(sink, 45, record)
        run.publish((0 until 45).associate { "k$it" to it.toLong() })
        assertEquals(45, sink.calls.size)
        // 3 batches of 20/20/5 plus the final save; sizes grow batch by batch.
        assertEquals(listOf(20, 40, 45, 45), sink.savedSizes)
    }

    @Test
    fun publishStopsAtTheDeadlineButKeepsEarlierBatches() = kotlinx.coroutines.runBlocking {
        val sink = FakeSink(hang = true)
        val record = TvLogoRecord()
        val run = runWith(sink, 5, record)
        val startedAt = System.nanoTime()
        run.publish((0 until 5).associate { "k$it" to it.toLong() }, deadlineMs = 100L)
        assertTrue((System.nanoTime() - startedAt) / 1_000_000L < 5_000L)
        assertEquals(0, record.size)
        // The pruned record is still persisted once.
        assertEquals(1, sink.saves)
    }

    @Test
    fun urlHashIsStableAndTrimmed() {
        assertEquals(tvLogoUrlHash("https://x/a.png"), tvLogoUrlHash(" https://x/a.png "))
        assertTrue(tvLogoUrlHash("https://x/a.png") != tvLogoUrlHash("https://x/b.png"))
    }
}
