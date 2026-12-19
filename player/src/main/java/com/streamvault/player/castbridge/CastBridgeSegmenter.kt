package com.streamvault.player.castbridge

import java.util.PriorityQueue

/** An encoded sample on the bridge's media timeline (microseconds). */
internal class BridgeSample(
    val ptsUs: Long,
    val dtsUs: Long,
    val isSync: Boolean,
    val data: ByteArray
)

/**
 * Media3 gives video samples in decode order with presentation times only. MP4 needs decode times
 * too, so this derives them: the n-th decode time is the n-th smallest presentation time, which
 * holds whenever frames are reordered by at most [reorderDepth] positions (B-frame pyramids are
 * far shallower). Decode times never go backwards.
 */
internal class VideoDtsAssigner(
    private val reorderDepth: Int = 8,
    private val emit: (BridgeSample) -> Unit
) {
    private class Pending(val ptsUs: Long, val isSync: Boolean, val data: ByteArray)

    private val pending = ArrayDeque<Pending>()
    private val presentationTimes = PriorityQueue<Long>()
    private var lastDtsUs = Long.MIN_VALUE

    fun push(ptsUs: Long, isSync: Boolean, data: ByteArray) {
        pending.addLast(Pending(ptsUs, isSync, data))
        presentationTimes.add(ptsUs)
        while (pending.size > reorderDepth) emitOne()
    }

    fun flush() {
        while (pending.isNotEmpty()) emitOne()
    }

    fun reset() {
        pending.clear()
        presentationTimes.clear()
        lastDtsUs = Long.MIN_VALUE
    }

    private fun emitOne() {
        val sample = pending.removeFirst()
        var dts = presentationTimes.poll() ?: sample.ptsUs
        if (lastDtsUs != Long.MIN_VALUE && dts <= lastDtsUs) dts = lastDtsUs + 1
        lastDtsUs = dts
        emit(BridgeSample(sample.ptsUs, dts, sample.isSync, sample.data))
    }
}

internal sealed interface SegmentationPolicy {
    /** Cut at the first video keyframe once a segment holds at least [targetDurationUs]. */
    data class Live(val targetDurationUs: Long = 2_000_000L) : SegmentationPolicy

    /** Cut exactly at multiples of [segmentDurationUs], starting with segment [firstIndex]. */
    data class Vod(val segmentDurationUs: Long, val firstIndex: Int) : SegmentationPolicy
}

/** A finished segment: its samples, and the decode time that follows each track's last sample. */
internal class SegmentedMedia(
    /** Live: running count from 0. VOD: the segment's index in the playlist. */
    val index: Long,
    val startUs: Long,
    val durationUs: Long,
    val video: List<BridgeSample>,
    val nextVideoDtsUs: Long?,
    val audio: List<BridgeSample>,
    val nextAudioDtsUs: Long?
)

/**
 * Splits timed video and audio samples into HLS segments. A segment is emitted once both tracks
 * have passed its end, so every sample's duration is known. Video before the first keyframe is
 * dropped, and so is audio before the first segment's start.
 */
internal class CastBridgeSegmenter(
    private val policy: SegmentationPolicy,
    private val emit: (SegmentedMedia) -> Unit
) {
    private val video = ArrayList<BridgeSample>()
    private val audio = ArrayList<BridgeSample>()
    private val boundaries = ArrayDeque<Long>()
    private var segmentStartUs: Long? = null
    private var lastBoundaryUs = Long.MIN_VALUE
    private var nextVodWindowEndUs = Long.MIN_VALUE
    private var nextIndex: Long = when (policy) {
        is SegmentationPolicy.Live -> 0L
        is SegmentationPolicy.Vod -> policy.firstIndex.toLong()
    }
    private var maxVideoDtsUs = Long.MIN_VALUE
    private var maxAudioDtsUs = Long.MIN_VALUE

    val hasStarted: Boolean get() = segmentStartUs != null

    fun onVideo(sample: BridgeSample) {
        if (segmentStartUs == null) {
            if (!sample.isSync) return
            start(sample)
        }
        when (policy) {
            is SegmentationPolicy.Live -> {
                if (sample.isSync && sample.dtsUs - lastBoundaryUs >= policy.targetDurationUs) {
                    boundaries.addLast(sample.dtsUs)
                    lastBoundaryUs = sample.dtsUs
                }
            }
            is SegmentationPolicy.Vod -> {
                while (sample.dtsUs >= nextVodWindowEndUs) {
                    boundaries.addLast(nextVodWindowEndUs)
                    nextVodWindowEndUs += policy.segmentDurationUs
                }
            }
        }
        video += sample
        maxVideoDtsUs = maxOf(maxVideoDtsUs, sample.dtsUs)
        finishReadySegments()
    }

    fun onAudio(sample: BridgeSample) {
        val start = segmentStartUs ?: return
        if (sample.dtsUs < start) return
        audio += sample
        maxAudioDtsUs = maxOf(maxAudioDtsUs, sample.dtsUs)
        finishReadySegments()
    }

    /** End of input: emits what is left as the last segment. */
    fun finish() {
        finishReadySegments(force = true)
        val start = segmentStartUs ?: return
        if (video.isEmpty() && audio.isEmpty()) return
        val endUs = maxOf(maxVideoDtsUs, maxAudioDtsUs) + 1
        emitSegment(start, endUs, takeVideoBefore(Long.MAX_VALUE), takeAudioBefore(Long.MAX_VALUE))
    }

    private fun start(firstKeyframe: BridgeSample) {
        val start = when (policy) {
            is SegmentationPolicy.Live -> firstKeyframe.dtsUs
            // After a seek the keyframe can sit before the requested segment: keep its video, so the
            // segment starts decodable, but count the segment from its nominal start.
            is SegmentationPolicy.Vod -> minOf(firstKeyframe.dtsUs, policy.firstIndex * policy.segmentDurationUs)
        }
        segmentStartUs = start
        lastBoundaryUs = firstKeyframe.dtsUs
        if (policy is SegmentationPolicy.Vod) {
            nextVodWindowEndUs = (policy.firstIndex + 1) * policy.segmentDurationUs
        }
    }

    private fun finishReadySegments(force: Boolean = false) {
        while (boundaries.isNotEmpty()) {
            val boundary = boundaries.first()
            val audioPassed = maxAudioDtsUs >= boundary
            // Audio may stop or lag; do not hold video back forever.
            val audioGivenUp = maxVideoDtsUs - boundary > AUDIO_WAIT_US
            if (!force && !audioPassed && !audioGivenUp) return
            boundaries.removeFirst()
            val start = segmentStartUs ?: return
            val segmentVideo = takeVideoBefore(boundary)
            val segmentAudio = takeAudioBefore(boundary)
            if (segmentVideo.isEmpty() && segmentAudio.isEmpty()) {
                // Nothing fell in this window (a long gap); skip it rather than emit an empty file.
                segmentStartUs = boundary
                nextIndex++
                continue
            }
            emitSegment(start, boundary, segmentVideo, segmentAudio)
            segmentStartUs = boundary
        }
    }

    private fun emitSegment(startUs: Long, endUs: Long, segmentVideo: List<BridgeSample>, segmentAudio: List<BridgeSample>) {
        val vodStart = (policy as? SegmentationPolicy.Vod)?.let { nextIndex * it.segmentDurationUs }
        val nominalStart = vodStart ?: startUs
        emit(
            SegmentedMedia(
                index = nextIndex,
                startUs = nominalStart,
                durationUs = (endUs - nominalStart).coerceAtLeast(1L),
                video = segmentVideo,
                nextVideoDtsUs = video.firstOrNull()?.dtsUs,
                audio = segmentAudio,
                nextAudioDtsUs = audio.firstOrNull()?.dtsUs
            )
        )
        nextIndex++
    }

    private fun takeVideoBefore(boundary: Long): List<BridgeSample> = takeBefore(video, boundary)

    private fun takeAudioBefore(boundary: Long): List<BridgeSample> = takeBefore(audio, boundary)

    private fun takeBefore(samples: ArrayList<BridgeSample>, boundary: Long): List<BridgeSample> {
        val count = samples.indexOfFirst { it.dtsUs >= boundary }.let { if (it < 0) samples.size else it }
        if (count == 0) return emptyList()
        val taken = ArrayList(samples.subList(0, count))
        samples.subList(0, count).clear()
        return taken
    }

    private companion object {
        const val AUDIO_WAIT_US = 3_000_000L
    }
}
