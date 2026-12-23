package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Test

class CastBridgeSegmentStoreTest {

    @Test
    fun `live playlist lists the window with its init and discontinuities`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(windowSegments = 3))
        store.putInit(0, byteArrayOf(1))
        store.addLiveSegment(0, 2_000_000L, discontinuity = false, bytes = byteArrayOf(2))
        store.addLiveSegment(0, 2_400_000L, discontinuity = false, bytes = byteArrayOf(3))
        store.putInit(1, byteArrayOf(4))
        store.addLiveSegment(1, 2_000_000L, discontinuity = true, bytes = byteArrayOf(5))

        val playlist = store.playlist()!!

        assertThat(playlist).isEqualTo(
            """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:2
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-DISCONTINUITY-SEQUENCE:0
            #EXT-X-INDEPENDENT-SEGMENTS
            #EXT-X-MAP:URI="init-0.mp4"
            #EXTINF:2.000,
            live-0.m4s
            #EXTINF:2.400,
            live-1.m4s
            #EXT-X-DISCONTINUITY
            #EXT-X-MAP:URI="init-1.mp4"
            #EXTINF:2.000,
            live-2.m4s

            """.trimIndent()
        )
    }

    @Test
    fun `sliding the window advances media and discontinuity sequences and drops unused inits`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(windowSegments = 2))
        store.putInit(0, byteArrayOf(1))
        store.addLiveSegment(0, 2_000_000L, discontinuity = true, bytes = byteArrayOf(2))
        store.putInit(1, byteArrayOf(3))
        store.addLiveSegment(1, 2_000_000L, discontinuity = true, bytes = byteArrayOf(4))
        store.addLiveSegment(1, 2_000_000L, discontinuity = false, bytes = byteArrayOf(5))

        val playlist = store.playlist()!!

        assertThat(playlist).contains("#EXT-X-MEDIA-SEQUENCE:1\n")
        assertThat(playlist).contains("#EXT-X-DISCONTINUITY-SEQUENCE:1\n")
        assertThat(playlist).doesNotContain("live-0.m4s")
        assertThat(store.read("init-0.mp4")).isNull()
        assertThat(store.read("init-1.mp4")!!.body).isEqualTo(byteArrayOf(3))
        assertThat(store.read("live-0.m4s")).isNull()
        assertThat(store.read("live-2.m4s")!!.contentType).isEqualTo(CastBridgeSegmentStore.CONTENT_TYPE_SEGMENT)
    }

    @Test
    fun `the default live window keeps a minute and more for a paused receiver`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live())
        store.putInit(0, byteArrayOf(1))
        repeat(60) { store.addLiveSegment(0, 2_000_000L, discontinuity = false, bytes = byteArrayOf(2)) }

        assertThat(store.liveSegmentCount).isEqualTo(60)
        assertThat(store.read("live-0.m4s")).isNotNull()
    }

    @Test
    fun `target duration grows with the longest segment and never shrinks`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(windowSegments = 1))
        store.putInit(0, byteArrayOf(1))
        store.addLiveSegment(0, 5_600_000L, false, byteArrayOf(1))
        store.addLiveSegment(0, 2_000_000L, false, byteArrayOf(1))

        assertThat(store.playlist()).contains("#EXT-X-TARGETDURATION:6\n")
    }

    @Test
    fun `the next live segment is waited for and a later one is not`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(waitMs = 5_000L))
        store.putInit(0, byteArrayOf(1))
        store.addLiveSegment(0, 2_000_000L, false, byteArrayOf(1))
        val started = CountDownLatch(1)
        var result: CastBridgeResource? = null
        val reader = thread {
            started.countDown()
            result = store.read("live-1.m4s")
        }
        started.await()
        Thread.sleep(100)
        store.addLiveSegment(0, 2_000_000L, false, byteArrayOf(42))
        reader.join(TimeUnit.SECONDS.toMillis(5))

        assertThat(result!!.body).isEqualTo(byteArrayOf(42))
        assertThat(store.read("live-9.m4s")).isNull()
    }

    @Test
    fun `waiting stops when the store closes`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(waitMs = 30_000L))
        var result: CastBridgeResource? = CastBridgeResource(ByteArray(0), "")
        val reader = thread { result = store.read("live-0.m4s") }
        Thread.sleep(100)
        store.close()
        reader.join(5_000L)

        assertThat(reader.isAlive).isFalse()
        assertThat(result).isNull()
    }

    @Test
    fun `unknown names are not served`() {
        val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live())

        assertThat(store.read("../secret")).isNull()
        assertThat(store.read("live-x.m4s")).isNull()
        assertThat(store.read(BRIDGE_PLAYLIST_NAME)).isNull()
    }

    @Test
    fun `vod requests are reported and served when made`() {
        val store = CastBridgeSegmentStore(
            CastBridgeSegmentStore.Mode.Vod(totalDurationUs = 60_000_000L, segmentDurationUs = 6_000_000L, waitMs = 50L)
        )
        val requested = mutableListOf<Int>()
        store.onVodSegmentRequested = { requested += it }
        store.putVodSegment(4, byteArrayOf(4))

        assertThat(store.read("vod-4.m4s")!!.body).isEqualTo(byteArrayOf(4))
        assertThat(store.read("vod-7.m4s")).isNull()
        assertThat(store.read("vod-10.m4s")).isNull()
        assertThat(requested).containsExactly(4, 7).inOrder()
        assertThat(store.lastRequestedVodIndex).isEqualTo(7)
    }

    @Test
    fun `vod keeps segments near the receiver within its byte budget`() {
        val store = CastBridgeSegmentStore(
            CastBridgeSegmentStore.Mode.Vod(totalDurationUs = 600_000_000L, segmentDurationUs = 6_000_000L, maxBytes = 30L, waitMs = 0L)
        )
        store.anchorVod(10)
        (5..14).forEach { store.putVodSegment(it, ByteArray(10)) }

        assertThat(store.hasVodSegment(5)).isFalse()
        assertThat(store.hasVodSegment(7)).isFalse()
        assertThat(store.hasVodSegment(14)).isTrue()
        assertThat(store.vodSegmentsReadyAhead()).isAtMost(3)
    }

    @Test
    fun `seeking back to an evicted vod segment restarts production`() {
        val store = CastBridgeSegmentStore(
            CastBridgeSegmentStore.Mode.Vod(totalDurationUs = 900_000_000L, segmentDurationUs = 6_000_000L, waitMs = 0L)
        )
        store.startVodProductionAt(0)
        for (index in 0..100) {
            store.read("vod-$index.m4s")
            store.putVodSegment(index, ByteArray(1))
        }

        assertThat(store.hasVodSegment(5)).isFalse()
        assertThat(store.vodProducingIndex).isEqualTo(101)
        assertThat(needsVodProductionRestart(5, store.vodProducingIndex, waitAhead = 3)).isTrue()
    }

    @Test
    fun `retries and neighbours after a vod restart wait for it`() {
        val store = CastBridgeSegmentStore(
            CastBridgeSegmentStore.Mode.Vod(totalDurationUs = 900_000_000L, segmentDurationUs = 6_000_000L)
        )
        store.putVodSegment(100, ByteArray(1))
        store.startVodProductionAt(5)

        for (index in 5..8) {
            assertThat(needsVodProductionRestart(index, store.vodProducingIndex, waitAhead = 3)).isFalse()
        }
        assertThat(needsVodProductionRestart(9, store.vodProducingIndex, waitAhead = 3)).isTrue()
        assertThat(needsVodProductionRestart(4, store.vodProducingIndex, waitAhead = 3)).isTrue()
    }

    @Test
    fun `vod playlist is complete from the start`() {
        val playlist = buildVodPlaylist(totalDurationUs = 13_500_000L, segmentDurationUs = 6_000_000L)

        assertThat(playlist).isEqualTo(
            """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.000,
            vod-0.m4s
            #EXTINF:6.000,
            vod-1.m4s
            #EXTINF:1.500,
            vod-2.m4s
            #EXT-X-ENDLIST

            """.trimIndent()
        )
    }
}
