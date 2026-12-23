package com.streamvault.player.playback

import androidx.media3.common.ParserException
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamType
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HlsSniffMemoryTest {

    private val memory = HlsSniffMemory(maxEntries = 2)
    private val notHls = IOException(ParserException.createForMalformedManifest("no #EXTM3U", null))

    @Test
    fun `a source recovered as hls opens as hls after zapping away and back`() {
        play("a")
        memory.beginSession("other", StreamType.UNKNOWN)

        assertThat(memory.beginSession("a", StreamType.UNKNOWN)).isEqualTo(StreamType.HLS)
    }

    @Test
    fun `a new session may sniff again but one session retries only once`() {
        memory.beginSession("broken", StreamType.UNKNOWN)
        memory.onRetriedAsHls("broken")
        assertThat(memory.hasRetried("broken")).isTrue()

        assertThat(memory.beginSession("broken", StreamType.UNKNOWN)).isEqualTo(StreamType.UNKNOWN)
        assertThat(memory.hasRetried("broken")).isFalse()
    }

    @Test
    fun `a remembered source that stopped being hls is forgotten`() {
        play("a")
        memory.beginSession("a", StreamType.UNKNOWN)

        assertThat(memory.forgetIfStale("a", IOException("reset"), playbackStarted = false)).isFalse()
        assertThat(memory.forgetIfStale("a", notHls, playbackStarted = true)).isFalse()
        assertThat(memory.forgetIfStale("a", notHls, playbackStarted = false)).isTrue()
        assertThat(memory.forgetIfStale("a", notHls, playbackStarted = false)).isFalse()
        assertThat(memory.beginSession("a", StreamType.UNKNOWN)).isEqualTo(StreamType.UNKNOWN)
    }

    @Test
    fun `the memory is bounded and never overrides a declared type`() {
        play("a")
        play("b")
        play("c")

        assertThat(memory.beginSession("a", StreamType.UNKNOWN)).isEqualTo(StreamType.UNKNOWN)
        assertThat(memory.beginSession("c", StreamType.UNKNOWN)).isEqualTo(StreamType.HLS)
        assertThat(memory.beginSession("c", StreamType.MPEG_TS)).isEqualTo(StreamType.MPEG_TS)
    }

    @Test
    fun `a renewed url of a sniffed source stays hls`() {
        memory.beginSession("a", StreamType.UNKNOWN)
        memory.onRetriedAsHls("a")

        assertThat(memory.renewedStreamType(StreamType.HLS, StreamType.UNKNOWN)).isEqualTo(StreamType.HLS)
        memory.beginSession("b", StreamType.UNKNOWN)
        assertThat(memory.renewedStreamType(StreamType.HLS, StreamType.UNKNOWN)).isEqualTo(StreamType.UNKNOWN)
    }

    @Test
    fun `preparing again within a session keeps a source that played as hls`() {
        memory.beginSession("a", StreamType.UNKNOWN)
        assertThat(memory.knownStreamType("a", StreamType.UNKNOWN)).isEqualTo(StreamType.UNKNOWN)

        memory.onRetriedAsHls("a")
        memory.onReady("a", StreamType.HLS)

        assertThat(memory.knownStreamType("a", StreamType.UNKNOWN)).isEqualTo(StreamType.HLS)
        assertThat(memory.knownStreamType("a", StreamType.MPEG_TS)).isEqualTo(StreamType.MPEG_TS)
    }

    private fun play(mediaId: String) {
        memory.beginSession(mediaId, StreamType.UNKNOWN)
        memory.onRetriedAsHls(mediaId)
        memory.onReady(mediaId, StreamType.HLS)
    }
}
