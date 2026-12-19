package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastBridgeSegmenterTest {

    private fun video(timeUs: Long, key: Boolean) = BridgeSample(timeUs, timeUs, key, ByteArray(1))

    private fun audio(timeUs: Long) = BridgeSample(timeUs, timeUs, true, ByteArray(1))

    /** Feeds 25 fps video (keyframe every [gopFrames]) and 48 kHz AAC frames interleaved up to [untilUs]. */
    private fun feed(segmenter: CastBridgeSegmenter, fromUs: Long, untilUs: Long, gopFrames: Int = 25) {
        var videoUs = fromUs
        var audioUs = fromUs
        var frame = 0
        while (videoUs < untilUs || audioUs < untilUs) {
            if (audioUs <= videoUs) {
                segmenter.onAudio(audio(audioUs)); audioUs += 21_333
            } else {
                segmenter.onVideo(video(videoUs, frame % gopFrames == 0)); videoUs += 40_000; frame++
            }
        }
    }

    @Test
    fun `dts assigner turns reordered presentation times into increasing decode times`() {
        val out = mutableListOf<BridgeSample>()
        val assigner = VideoDtsAssigner(reorderDepth = 4) { out += it }
        // Decode order I P B B with presentation order I B B P.
        listOf(0L, 120L, 40L, 80L, 240L, 160L, 200L).forEach { assigner.push(it, it == 0L, ByteArray(1)) }
        assigner.flush()

        assertThat(out.map { it.ptsUs }).containsExactly(0L, 120L, 40L, 80L, 240L, 160L, 200L).inOrder()
        assertThat(out.map { it.dtsUs }).containsExactly(0L, 40L, 80L, 120L, 160L, 200L, 240L).inOrder()
    }

    @Test
    fun `dts assigner never goes backwards when reordering is deeper than expected`() {
        val out = mutableListOf<BridgeSample>()
        val assigner = VideoDtsAssigner(reorderDepth = 1) { out += it }
        listOf(0L, 300L, 200L, 100L).forEach { assigner.push(it, false, ByteArray(1)) }
        assigner.flush()

        val dts = out.map { it.dtsUs }
        assertThat(dts).isInOrder()
        assertThat(dts.toSet()).hasSize(dts.size)
    }

    @Test
    fun `live segments start at keyframes once the target duration is reached`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Live(targetDurationUs = 2_000_000L)) { segments += it }

        feed(segmenter, fromUs = 0L, untilUs = 7_000_000L)

        assertThat(segments.map { it.startUs }).containsExactly(0L, 2_000_000L, 4_000_000L).inOrder()
        segments.forEach { segment ->
            assertThat(segment.durationUs).isEqualTo(2_000_000L)
            assertThat(segment.video.first().isSync).isTrue()
            assertThat(segment.video.all { it.dtsUs >= segment.startUs && it.dtsUs < segment.startUs + segment.durationUs }).isTrue()
            assertThat(segment.audio.all { it.dtsUs >= segment.startUs && it.dtsUs < segment.startUs + segment.durationUs }).isTrue()
            assertThat(segment.nextVideoDtsUs).isEqualTo(segment.startUs + segment.durationUs)
        }
        assertThat(segments.map { it.index }).containsExactly(0L, 1L, 2L).inOrder()
    }

    @Test
    fun `video before the first keyframe and audio before it are dropped`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Live(2_000_000L)) { segments += it }

        segmenter.onAudio(audio(0L))
        segmenter.onVideo(video(0L, key = false))
        segmenter.onVideo(video(40_000L, key = true))
        segmenter.onAudio(audio(20_000L))
        feed(segmenter, fromUs = 80_000L, untilUs = 3_000_000L, gopFrames = 50)

        val first = segments.first()
        assertThat(first.startUs).isEqualTo(40_000L)
        assertThat(first.video.first().dtsUs).isEqualTo(40_000L)
        assertThat(first.audio.none { it.dtsUs < 40_000L }).isTrue()
    }

    @Test
    fun `a segment waits for audio to pass its end`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Live(1_000_000L)) { segments += it }

        segmenter.onVideo(video(0L, true))
        segmenter.onAudio(audio(0L))
        segmenter.onVideo(video(1_000_000L, true))
        assertThat(segments).isEmpty()

        segmenter.onAudio(audio(1_000_000L))
        assertThat(segments).hasSize(1)
    }

    @Test
    fun `video is not held back forever when audio stops`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Live(1_000_000L)) { segments += it }

        segmenter.onVideo(video(0L, true))
        segmenter.onAudio(audio(0L))
        var t = 40_000L
        while (t <= 5_000_000L) {
            segmenter.onVideo(video(t, t % 1_000_000L == 0L)); t += 40_000L
        }

        assertThat(segments).isNotEmpty()
        assertThat(segments.first().audio).hasSize(1)
    }

    @Test
    fun `vod segments cut exactly on the window grid from the first index`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Vod(segmentDurationUs = 6_000_000L, firstIndex = 3)) { segments += it }

        // A seek to segment 3 (18 s) lands on the keyframe at 16 s.
        feed(segmenter, fromUs = 16_000_000L, untilUs = 37_000_000L, gopFrames = 250)

        assertThat(segments.map { it.index }).containsExactly(3L, 4L, 5L).inOrder()
        assertThat(segments.map { it.startUs }).containsExactly(18_000_000L, 24_000_000L, 30_000_000L).inOrder()
        // The first segment keeps the video from its keyframe so it can be decoded.
        assertThat(segments[0].video.first().dtsUs).isEqualTo(16_000_000L)
        assertThat(segments[1].video.first().dtsUs).isEqualTo(24_000_000L)
        // Later segments may start mid-GOP: the grid wins over keyframes.
        assertThat(segments[1].video.first().isSync).isFalse()
    }

    @Test
    fun `finish emits the rest as the last segment`() {
        val segments = mutableListOf<SegmentedMedia>()
        val segmenter = CastBridgeSegmenter(SegmentationPolicy.Vod(6_000_000L, 0)) { segments += it }

        feed(segmenter, fromUs = 0L, untilUs = 8_000_000L)
        segmenter.finish()

        assertThat(segments.map { it.index }).containsExactly(0L, 1L).inOrder()
        assertThat(segments.last().nextVideoDtsUs).isNull()
    }
}
