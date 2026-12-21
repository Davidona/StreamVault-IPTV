package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric: Media3's muxer uses android.util classes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Fmp4InitSegmentTest {

    @Test
    fun `init segment from Media3's muxer declares one video and one audio track`() {
        val init = buildFmp4InitSegment(testVideoFormat(), testAudioFormat(), annexBToLengthPrefixed(annexBFrame(true), false))

        val boxes = childBoxes(init, 0, init.size).map { it.type }
        val tracks = parseFmp4InitTracks(init)

        assertThat(boxes).containsExactly("ftyp", "moov").inOrder()
        assertThat(tracks.map { it.handler }).containsExactly(Fmp4Handler.VIDEO, Fmp4Handler.AUDIO).inOrder()
        assertThat(tracks.map { it.trackId }.toSet()).hasSize(2)
        assertThat(tracks.first { it.handler == Fmp4Handler.AUDIO }.timescale).isEqualTo(48_000L)
        assertThat(tracks.first { it.handler == Fmp4Handler.VIDEO }.timescale).isGreaterThan(0L)
    }
}
