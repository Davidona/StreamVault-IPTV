package com.streamvault.app.tvinput

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TvInputGuideResolutionTest {
    private companion object {
        const val WINDOW_START = 0L
        const val WINDOW_END = 1_000_000L
    }

    private fun channel(id: Long, streamId: Long = 0L, epg: String? = null) =
        Channel(id = id, name = "C$id", streamId = streamId, epgChannelId = epg)

    private fun program(id: Long, start: Long = id * 1000) =
        Program(id = id, channelId = "x", title = "P$id", startTime = start, endTime = start + 500)

    @Test
    fun resolvedGuideIsKeyedByStreamIdLikeTheInAppGuide() = runBlocking {
        val external = listOf(program(1))
        var nativeCalled = false
        val result = resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
            channels = listOf(channel(10, streamId = 77, epg = "bbc")),
            loadResolved = { ids -> assertEquals(listOf(10L), ids); mapOf("77" to external) },
            loadProviderNative = { _, _, _ -> nativeCalled = true; emptyMap() }
        )
        assertEquals(mapOf(10L to external), result)
        assertTrue(!nativeCalled)
    }

    @Test
    fun resolvedGuideFallsBackToEpgIdKeyWhenNoStreamId() = runBlocking {
        val external = listOf(program(2))
        val result = resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
            channels = listOf(channel(10, epg = " bbc ")),
            loadResolved = { mapOf("bbc" to external) },
            loadProviderNative = { _, _, _ -> emptyMap() }
        )
        assertEquals(mapOf(10L to external), result)
    }

    @Test
    fun uncoveredChannelsFallBackToProviderGuideByEpgIdAndStreamId() = runBlocking {
        val shared = program(3)
        var requested: List<String> = emptyList()
        val result = resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
            channels = listOf(channel(1, streamId = 5, epg = "e1"), channel(2, streamId = 6, epg = "e2")),
            loadResolved = { mapOf("6" to listOf(program(9))) },
            loadProviderNative = { keys, _, _ -> requested = keys; mapOf("e1" to listOf(shared), "5" to listOf(shared)) }
        )
        assertEquals(listOf("e1", "5"), requested)
        assertEquals(listOf(shared), result[1L])
        assertEquals(listOf(program(9)), result[2L])
    }

    @Test
    fun failingResolvedLookupPropagatesSoChannelsWithoutEpgIdAreNotWiped() {
        var nativeCalled = false
        try {
            runBlocking {
                resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
                    channels = listOf(channel(1, streamId = 5, epg = null)),
                    loadResolved = { error("boom") },
                    loadProviderNative = { _, _, _ -> nativeCalled = true; emptyMap() }
                )
            }
            fail("expected failure")
        } catch (expected: IllegalStateException) {
            assertEquals("boom", expected.message)
        }
        assertTrue(!nativeCalled)
    }

    @Test
    fun failingProviderLookupPropagatesSoNothingIsDeleted() {
        try {
            runBlocking {
                resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
                    channels = listOf(channel(1, epg = "e1")),
                    loadResolved = { emptyMap() },
                    loadProviderNative = { _, _, _ -> error("db") }
                )
            }
            fail("expected failure")
        } catch (expected: IllegalStateException) {
            assertEquals("db", expected.message)
        }
    }

    @Test
    fun cancellationOfResolvedLookupIsNotSwallowed() {
        try {
            runBlocking {
                resolveTvChannelPrograms(
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
                    channels = listOf(channel(1, epg = "e1")),
                    loadResolved = { throw CancellationException("stop") },
                    loadProviderNative = { _, _, _ -> emptyMap() }
                )
            }
            fail("expected cancellation")
        } catch (expected: CancellationException) {
            // expected
        }
    }

    @Test
    fun providerGuideFallbackAppliesEachChannelsOwnShiftAndWidensTheFetchWindow() = runBlocking {
        val hour = 3_600_000L
        // Shared XMLTV programme stored at 10:00-11:00; "+1" channel shows it at 11:00-12:00.
        val stored = Program(id = 1, channelId = "euro", title = "Match", startTime = 10 * hour, endTime = 11 * hour)
        var fetched: Pair<Long, Long>? = null
        val result = resolveTvChannelPrograms(
            channels = listOf(
                Channel(id = 1, name = "Eurosport", epgChannelId = "euro"),
                Channel(id = 2, name = "Eurosport +1", epgChannelId = "euro", epgShiftMinutes = 60)
            ),
            windowStart = 11 * hour + 30 * 60_000L,
            windowEnd = 12 * hour,
            loadResolved = { emptyMap() },
            loadProviderNative = { _, fetchStart, fetchEnd ->
                fetched = fetchStart to fetchEnd
                mapOf("euro" to listOf(stored))
            }
        )
        assertEquals((10 * hour + 30 * 60_000L) to (12 * hour), fetched)
        assertTrue(result[1L] == null)
        assertEquals(listOf(stored.copy(startTime = 11 * hour, endTime = 12 * hour)), result[2L])
    }
}
