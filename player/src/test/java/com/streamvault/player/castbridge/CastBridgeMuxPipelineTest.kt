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
    fun `delimiter-only units from a transport stream are not written as frames`() {
        pipeline.onVideoFormat(testVideoFormat())
        pipeline.onAudioFormat(testAudioFormat())
        val delimiterOnly = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())
        var audioUs = 7_000_000L
        for (frame in 0 until 150) {
            val ptsUs = 7_000_000L + frame * 40_000L
            // Media3's TS reader can hand out a delimiter-only unit with the frame's time.
            pipeline.onVideoSample(ptsUs, false, delimiterOnly)
            pipeline.onVideoSample(ptsUs, frame % 25 == 0, annexBFrame(frame % 25 == 0))
            while (audioUs <= ptsUs) {
                pipeline.onAudioFrame(audioUs, ByteArray(20) { 3 })
                audioUs += 21_333
            }
        }

        val tracks = parseFmp4InitTracks(store.read("init-0.mp4")!!.body)
        val videoTrack = tracks.first { it.handler == Fmp4Handler.VIDEO }
        val video = parseFragment(store.read("live-0.m4s")!!.body).trafs.first { it.trackId == videoTrack.trackId }
        assertThat(video.trun.sampleCount).isEqualTo(50)
        assertThat(video.trun.sizes).doesNotContain(0)
        assertThat(video.trun.durations.toSet()).containsExactly(videoTrack.timescale / 25L)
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
    fun `a jump back in the source timestamps starts a new timeline`() {
        pipeline.onVideoFormat(testVideoFormat())
        pipeline.onAudioFormat(testAudioFormat())
        feed(fromUs = 100_000_000L, untilUs = 105_000_000L)
        val before = store.liveSegmentCount

        // The panel started the source over, and one old audio frame is still on its way out.
        pipeline.onVideoSample(10_000_000L, true, annexBFrame(true))
        pipeline.onAudioFrame(105_000_000L, ByteArray(20) { 3 })
        feed(fromUs = 10_040_000L, untilUs = 17_000_000L)

        assertThat(store.liveSegmentCount).isAtLeast(before + 2)
        assertThat(store.playlist()!!).contains("#EXT-X-DISCONTINUITY")
        val tracks = parseFmp4InitTracks(store.read("init-0.mp4")!!.body)
        val audioTrack = tracks.first { it.handler == Fmp4Handler.AUDIO }
        val last = parseFragment(store.read(liveSegmentName(store.liveSegmentCount - 1L))!!.body)
        assertThat(last.trafs.first { it.trackId == audioTrack.trackId }.trun.sampleCount).isAtLeast(90)
    }

    @Test
    fun `old-position samples after a seek request do not reach the new vod segments`() {
        val vodStore = CastBridgeSegmentStore(CastBridgeSegmentStore.Mode.Vod(120_000_000L, 6_000_000L, waitMs = 0L))
        val vod = CastBridgeMuxPipeline(vodStore, SegmentationPolicy.Vod(6_000_000L, 10), onFailure = { failures += it })
        fun feedVod(fromUs: Long, untilUs: Long) {
            var videoUs = fromUs
            var audioUs = fromUs
            var frame = 0
            while (videoUs < untilUs || audioUs < untilUs) {
                if (audioUs <= videoUs) {
                    vod.onAudioFrame(audioUs, ByteArray(20) { 3 })
                    audioUs += 21_333
                } else {
                    vod.onVideoSample(videoUs, frame % 25 == 0, annexBFrame(frame % 25 == 0))
                    videoUs += 40_000
                    frame++
                }
            }
        }
        vod.onVideoFormat(testVideoFormat())
        vod.onAudioFormat(testAudioFormat())
        feedVod(fromUs = 60_000_000L, untilUs = 62_000_000L)

        vod.requestRestart(discontinuity = false, newPolicy = SegmentationPolicy.Vod(6_000_000L, 1))
        // The player has not sought yet.
        feedVod(fromUs = 62_000_000L, untilUs = 64_000_000L)
        vod.onPositionReset()
        feedVod(fromUs = 6_000_000L, untilUs = 13_000_000L)

        assertThat(failures).isEmpty()
        val tracks = parseFmp4InitTracks(vodStore.read(BRIDGE_VOD_INIT_NAME)!!.body)
        val videoTrack = tracks.first { it.handler == Fmp4Handler.VIDEO }
        val first = parseFragment(vodStore.read(vodSegmentName(1))!!.body)
            .trafs.first { it.trackId == videoTrack.trackId }
        assertThat(first.baseDecodeTime).isEqualTo(6L * videoTrack.timescale)
        assertThat(first.trun.sampleCount).isEqualTo(150)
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
