package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric: Media3's muxer, which writes the init segment, uses android.util classes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CastBridgeMuxPipelineTest {

    private val store = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Live(waitMs = 0L))
    private val failures = mutableListOf<CastBridgeFailure>()
    private val pipeline = CastBridgeMuxPipeline(store, SegmentationPolicy.Live(2_000_000L), onFailure = { failures += it })

    /** 25 fps video with a keyframe each second, and 48 kHz AAC frames, from [fromUs] to [untilUs]. */
    private fun feed(fromUs: Long, untilUs: Long) {
        var videoUs = fromUs
        var audioUs = fromUs
        var frame = 0
        while (videoUs < untilUs || audioUs < untilUs) {
            if (audioUs <= videoUs) {
                pipeline.onAudioFrame(audioUs, ByteArray(20) { 3 })
                audioUs += 21_333
            } else {
                pipeline.onVideoSample(videoUs, frame % 25 == 0, annexBFrame(frame % 25 == 0))
                videoUs += 40_000
                frame++
            }
        }
    }

    @Test
    fun `live input becomes an init segment and keyframe-aligned fragments`() {
        pipeline.onVideoFormat(testVideoFormat())
        pipeline.onAudioFormat(testAudioFormat())
        feed(fromUs = 7_000_000L, untilUs = 14_000_000L)

        assertThat(failures).isEmpty()
        val playlist = store.playlist()!!
        assertThat(playlist).contains("#EXT-X-MAP:URI=\"init-0.mp4\"")
        assertThat(store.liveSegmentCount).isAtLeast(2)

        val tracks = parseFmp4InitTracks(store.read("init-0.mp4")!!.body)
        val videoTrack = tracks.first { it.handler == Fmp4Handler.VIDEO }
        val audioTrack = tracks.first { it.handler == Fmp4Handler.AUDIO }
        val first = parseFragment(store.read("live-0.m4s")!!.body)
        val second = parseFragment(store.read("live-1.m4s")!!.body)

        val firstVideo = first.trafs.first { it.trackId == videoTrack.trackId }
        val firstAudio = first.trafs.first { it.trackId == audioTrack.trackId }
        // The live timeline starts at 10 s whatever the source's timestamps.
        assertThat(firstVideo.baseDecodeTime).isEqualTo(10L * videoTrack.timescale)
        assertThat(firstVideo.trun.flags.first()).isEqualTo(0x02000000)
        assertThat(firstVideo.trun.sampleCount).isEqualTo(50)
        assertThat(firstVideo.trun.durations.sum()).isEqualTo(2L * videoTrack.timescale)
        // Annex-B start codes became 4-byte lengths: same size, length-prefixed.
        assertThat(firstVideo.trun.sizes.first()).isEqualTo(annexBFrame(true).size)
        assertThat(firstAudio.trun.sampleCount).isAtLeast(90)

        val secondVideo = second.trafs.first { it.trackId == videoTrack.trackId }
        assertThat(secondVideo.baseDecodeTime).isEqualTo(12L * videoTrack.timescale)
        assertThat(second.sequence).isEqualTo(first.sequence + 1)
    }

    @Test
    fun `nothing is written until the aac format is known`() {
        pipeline.onVideoFormat(testVideoFormat())
        feed(fromUs = 0L, untilUs = 3_000_000L)
        assertThat(store.playlist()).isNull()

        pipeline.onAudioFormat(testAudioFormat())
        feed(fromUs = 3_000_000L, untilUs = 7_000_000L)
        assertThat(store.playlist()).isNotNull()
        assertThat(failures).isEmpty()
    }

    @Test
    fun `video without any audio format fails with no audio`() {
        pipeline.onVideoFormat(testVideoFormat())
        var t = 0L
        var frame = 0
        while (t < 10_000_000L) {
            pipeline.onVideoSample(t, frame % 25 == 0, annexBFrame(frame % 25 == 0))
            t += 40_000L
            frame++
        }

        assertThat(failures).containsExactly(CastBridgeFailure.NO_AUDIO)
    }

    @Test
    fun `a restart continues the timeline after a discontinuity`() {
        pipeline.onVideoFormat(testVideoFormat())
        pipeline.onAudioFormat(testAudioFormat())
        feed(fromUs = 0L, untilUs = 5_000_000L)
        val before = store.liveSegmentCount

        pipeline.restartTimeline(discontinuity = true)
        // The source came back with unrelated timestamps.
        feed(fromUs = 90_000_000L, untilUs = 95_000_000L)

        val playlist = store.playlist()!!
        assertThat(playlist).contains("#EXT-X-DISCONTINUITY")
        val tracks = parseFmp4InitTracks(store.read("init-0.mp4")!!.body)
        val videoTrack = tracks.first { it.handler == Fmp4Handler.VIDEO }
        val afterRestart = parseFragment(store.read(liveSegmentName(before.toLong()))!!.body)
        val decodeTimeS = afterRestart.trafs.first { it.trackId == videoTrack.trackId }.baseDecodeTime / videoTrack.timescale
        assertThat(decodeTimeS).isIn(12L..16L)
    }
}
