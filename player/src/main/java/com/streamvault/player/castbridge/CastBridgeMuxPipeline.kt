@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.FragmentedMp4Muxer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Turns passed-through video samples and AAC frames into fMP4 HLS segments in [store].
 *
 * The video renderer and the AAC sink call in from the bridge player's playback thread. Another
 * thread only asks for a new timeline with [requestRestart], which the playback thread applies.
 */
internal class CastBridgeMuxPipeline(
    private val store: CastBridgeSegmentStore,
    private var policy: SegmentationPolicy,
    private val onFailure: (CastBridgeFailure) -> Unit = {},
    private val onSegmentStored: () -> Unit = {}
) {
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var initId = -1
    private var initTracks: InitTracks? = null
    private var initVideoFormat: Format? = null
    private var initAudioFormat: Format? = null
    private var discontinuityPending = false
    private var timeOffsetUs: Long? = null
    private var lastOutputEndUs = Long.MIN_VALUE
    /** Live: the latest video time of this timeline, to notice a source that starts over. */
    private var latestVideoPtsUs = Long.MIN_VALUE
    private var fragmentSequence = 1
    /** Timed video waiting for the AAC format, from the first keyframe on. */
    private val heldVideo = ArrayList<BridgeSample>()
    /** AAC frames that arrived before the init segment could be made. */
    private val heldAudio = ArrayList<BridgeSample>()
    private var segmenter = CastBridgeSegmenter(policy, ::onSegment)
    private val dtsAssigner = VideoDtsAssigner(emit = ::onTimedVideo)
    private var failed = false
    private var pendingRestart: PendingRestart? = null

    private class InitTracks(val video: Fmp4TrackInfo, val audio: Fmp4TrackInfo)
    private class PendingRestart(val discontinuity: Boolean, val policy: SegmentationPolicy)

    val isHevc: Boolean get() = videoFormat?.sampleMimeType == MimeTypes.VIDEO_H265

    @Synchronized
    fun onVideoFormat(format: Format) {
        val previous = videoFormat
        videoFormat = format
        if (previous != null && !sameVideoSetup(previous, format) && initTracks != null) {
            // New resolution or parameter sets: the receiver needs a new init segment.
            restartTimeline(discontinuity = true)
        }
    }

    @Synchronized
    fun onAudioFormat(format: Format) {
        val previous = audioFormat
        audioFormat = format
        if (previous != null && !sameAudioSetup(previous, format) && initTracks != null) {
            restartTimeline(discontinuity = true)
        }
        if (initTracks == null) maybeBuildInit()
    }

    @Synchronized
    fun onVideoSample(ptsUs: Long, isKeyFrame: Boolean, data: ByteArray) {
        // While a restart waits, the player has not moved yet: these samples are the old position's.
        if (failed || pendingRestart != null) return
        val converted = annexBToLengthPrefixed(data, isHevc)
        // A delimiter-only or parameter-set-only unit is not a frame; it would also give the next
        // frame a 1-tick decode slot.
        if (!containsVideoSlice(converted, isHevc)) return
        if (policy is SegmentationPolicy.Live) {
            // Decode times cannot go back, so after a jump back nothing would fill a segment.
            if (latestVideoPtsUs != Long.MIN_VALUE && latestVideoPtsUs - ptsUs > MAX_BACKWARD_JUMP_US) {
                restartTimeline(discontinuity = true)
            }
            latestVideoPtsUs = maxOf(latestVideoPtsUs, ptsUs)
        }
        dtsAssigner.push(ptsUs, isKeyFrame, converted)
    }

    @Synchronized
    fun onAudioFrame(ptsUs: Long, data: ByteArray) {
        if (failed || pendingRestart != null) return
        // Audio still in the encoder from before a jump back would block all audio that follows it.
        if (policy is SegmentationPolicy.Live && latestVideoPtsUs != Long.MIN_VALUE &&
            ptsUs - latestVideoPtsUs > MAX_AUDIO_LEAD_US
        ) {
            return
        }
        val sample = BridgeSample(ptsUs, ptsUs, true, data)
        if (initTracks == null) {
            heldAudio += sample
            trimHeld(heldAudio)
            return
        }
        segmenter.onAudio(sample)
    }

    @Synchronized
    fun onEndOfStream() {
        if (pendingRestart != null) return
        dtsAssigner.flush()
        segmenter.finish()
    }

    /**
     * Starts a new timeline: after a source restart (live) or a seek to another segment (VOD).
     * Pending samples are dropped; the next segment starts at the next keyframe.
     */
    @Synchronized
    fun restartTimeline(discontinuity: Boolean, newPolicy: SegmentationPolicy = policy) {
        pendingRestart = null
        policy = newPolicy
        latestVideoPtsUs = Long.MIN_VALUE
        dtsAssigner.reset()
        heldVideo.clear()
        heldAudio.clear()
        segmenter = CastBridgeSegmenter(policy, ::onSegment)
        if (discontinuity) discontinuityPending = true
        if (policy is SegmentationPolicy.Live) {
            // Re-anchored at the next keyframe, so the output timeline keeps running forwards.
            timeOffsetUs = null
        }
        if (initTracks != null && !initMatchesCurrentFormats()) {
            initTracks = null
        }
    }

    /**
     * Asks for a new timeline from any thread, before the player seeks or prepares again. Samples
     * are dropped until the playback thread applies it with [applyPendingRestart].
     */
    @Synchronized
    fun requestRestart(discontinuity: Boolean, newPolicy: SegmentationPolicy? = null) {
        val earlier = pendingRestart
        pendingRestart = PendingRestart(
            discontinuity = discontinuity || earlier?.discontinuity == true,
            policy = newPolicy ?: earlier?.policy ?: policy
        )
    }

    @Synchronized
    fun applyPendingRestart() {
        pendingRestart?.let { restartTimeline(it.discontinuity, it.policy) }
    }

    /** The player jumped (playback thread): what was collected for a VOD segment no longer fits. */
    @Synchronized
    fun onPositionReset() {
        if (pendingRestart != null) {
            applyPendingRestart()
        } else if (policy is SegmentationPolicy.Vod) {
            restartTimeline(discontinuity = false)
        }
    }

    private fun onTimedVideo(sample: BridgeSample) {
        if (initTracks == null) {
            if (heldVideo.isEmpty() && !sample.isSync) return
            heldVideo += sample
            if (heldVideo.last().dtsUs - heldVideo.first().dtsUs > MAX_HOLD_US) {
                // Video keeps coming but no audio format: the audio cannot be converted.
                fail(CastBridgeFailure.NO_AUDIO)
                return
            }
            maybeBuildInit()
            return
        }
        segmenter.onVideo(sample)
    }

    private fun maybeBuildInit() {
        val video = videoFormat ?: return
        val audio = audioFormat ?: return
        val firstKeyframe = heldVideo.firstOrNull { it.isSync } ?: return
        val init = try {
            buildFmp4InitSegment(video, audio, firstKeyframe.data)
        } catch (error: Exception) {
            fail(CastBridgeFailure.UNSUPPORTED_VIDEO)
            return
        }
        val tracks = try {
            parseFmp4InitTracks(init)
        } catch (error: Fmp4ParseException) {
            fail(CastBridgeFailure.UNSUPPORTED_VIDEO)
            return
        }
        val videoTrack = tracks.firstOrNull { it.handler == Fmp4Handler.VIDEO }
        val audioTrack = tracks.firstOrNull { it.handler == Fmp4Handler.AUDIO }
        if (videoTrack == null || audioTrack == null) {
            fail(CastBridgeFailure.UNSUPPORTED_VIDEO)
            return
        }
        initId++
        initTracks = InitTracks(videoTrack, audioTrack)
        initVideoFormat = video
        initAudioFormat = audio
        store.putInit(initId, init)
        val video0 = ArrayList(heldVideo)
        val audio0 = ArrayList(heldAudio)
        heldVideo.clear()
        heldAudio.clear()
        // Replay in time order so the segmenter sees both tracks advance together.
        var a = 0
        for (sample in video0) {
            while (a < audio0.size && audio0[a].dtsUs <= sample.dtsUs) segmenter.onAudio(audio0[a++])
            segmenter.onVideo(sample)
        }
        while (a < audio0.size) segmenter.onAudio(audio0[a++])
    }

    private fun onSegment(segment: SegmentedMedia) {
        val tracks = initTracks ?: return
        val offset = timeOffsetUs ?: chooseTimeOffset(segment).also { timeOffsetUs = it }
        val fragment = writeFmp4Fragment(
            sequenceNumber = fragmentSequence++,
            runs = listOf(
                trackRun(tracks.video, segment.video, segment.nextVideoDtsUs, offset, MAX_VIDEO_SAMPLE_GAP_US),
                trackRun(tracks.audio, segment.audio, segment.nextAudioDtsUs, offset, MAX_AUDIO_SAMPLE_GAP_US)
            )
        )
        lastOutputEndUs = maxOf(lastOutputEndUs, segment.startUs + segment.durationUs + offset)
        when (val current = policy) {
            is SegmentationPolicy.Live -> {
                store.addLiveSegment(initId, segment.durationUs, discontinuityPending, fragment)
            }
            is SegmentationPolicy.Vod -> {
                if (segment.index >= current.firstIndex) store.putVodSegment(segment.index.toInt(), fragment)
            }
        }
        discontinuityPending = false
        onSegmentStored()
    }

    /**
     * Live output starts at [LIVE_TIMELINE_START_US] and continues from the previous end after a
     * restart, so decode times stay positive and only move forwards. VOD keeps media time, which
     * matches the playlist's positions.
     */
    private fun chooseTimeOffset(segment: SegmentedMedia): Long {
        if (policy is SegmentationPolicy.Vod) return 0L
        val firstUs = minOf(
            segment.video.firstOrNull()?.dtsUs ?: Long.MAX_VALUE,
            segment.audio.firstOrNull()?.dtsUs ?: Long.MAX_VALUE,
            segment.startUs
        )
        val targetStart = if (lastOutputEndUs == Long.MIN_VALUE) LIVE_TIMELINE_START_US else lastOutputEndUs
        return targetStart - firstUs
    }

    private fun trackRun(
        track: Fmp4TrackInfo,
        samples: List<BridgeSample>,
        nextDtsUs: Long?,
        offsetUs: Long,
        maxGapUs: Long
    ): Fmp4TrackRun {
        if (samples.isEmpty()) return Fmp4TrackRun(track.trackId, 0L, emptyList(), ByteArray(0))
        val timescale = track.timescale
        fun ticks(us: Long): Long = Math.floorDiv((us + offsetUs).coerceAtLeast(0L) * timescale, 1_000_000L)
        var previousDurationUs = DEFAULT_SAMPLE_DURATION_US
        val out = ByteArrayOutputStream(samples.sumOf { it.data.size })
        val runSamples = samples.mapIndexed { i, sample ->
            val nextUs = if (i + 1 < samples.size) samples[i + 1].dtsUs else nextDtsUs ?: (sample.dtsUs + previousDurationUs)
            var durationUs = nextUs - sample.dtsUs
            if (durationUs <= 0 || durationUs > maxGapUs) durationUs = previousDurationUs
            previousDurationUs = durationUs
            out.write(sample.data)
            Fmp4Sample(
                size = sample.data.size,
                duration = (ticks(sample.dtsUs + durationUs) - ticks(sample.dtsUs)).coerceAtLeast(1L),
                isSync = sample.isSync,
                compositionOffset = ticks(sample.ptsUs) - ticks(sample.dtsUs)
            )
        }
        return Fmp4TrackRun(track.trackId, ticks(samples.first().dtsUs), runSamples, out.toByteArray())
    }

    private fun initMatchesCurrentFormats(): Boolean {
        val video = videoFormat ?: return false
        val audio = audioFormat ?: return false
        val initVideo = initVideoFormat ?: return false
        val initAudio = initAudioFormat ?: return false
        return sameVideoSetup(initVideo, video) && sameAudioSetup(initAudio, audio)
    }

    private fun trimHeld(samples: ArrayList<BridgeSample>) {
        while (samples.size > 1 && samples.last().dtsUs - samples.first().dtsUs > MAX_HOLD_US) samples.removeAt(0)
    }

    private fun fail(reason: CastBridgeFailure) {
        if (failed) return
        failed = true
        onFailure(reason)
    }

    companion object {
        /** Output timelines start here so reordered decode times never go negative. */
        const val LIVE_TIMELINE_START_US = 10_000_000L
        private const val MAX_HOLD_US = 8_000_000L
        /** Far beyond B-frame reordering, and short enough that a smaller jump only stalls briefly. */
        private const val MAX_BACKWARD_JUMP_US = 3_000_000L
        private const val MAX_AUDIO_LEAD_US = 5_000_000L
        private const val MAX_VIDEO_SAMPLE_GAP_US = 1_000_000L
        private const val MAX_AUDIO_SAMPLE_GAP_US = 200_000L
        private const val DEFAULT_SAMPLE_DURATION_US = 40_000L

        fun isPassthroughVideoMimeType(mimeType: String?): Boolean =
            mimeType == MimeTypes.VIDEO_H264 || mimeType == MimeTypes.VIDEO_H265
    }
}

private fun sameVideoSetup(a: Format, b: Format): Boolean =
    a.sampleMimeType == b.sampleMimeType &&
        a.width == b.width &&
        a.height == b.height &&
        a.initializationData.size == b.initializationData.size &&
        a.initializationData.indices.all { a.initializationData[it].contentEquals(b.initializationData[it]) }

private fun sameAudioSetup(a: Format, b: Format): Boolean =
    a.sampleRate == b.sampleRate &&
        a.channelCount == b.channelCount &&
        a.initializationData.size == b.initializationData.size &&
        a.initializationData.indices.all { a.initializationData[it].contentEquals(b.initializationData[it]) }

/**
 * Builds ftyp + moov for one video and one AAC track with Media3's muxer, which writes its
 * header when the first sample arrives. Only that header is kept.
 */
internal fun buildFmp4InitSegment(video: Format, audio: Format, firstKeyframe: ByteArray): ByteArray {
    val bytes = ByteArrayOutputStream()
    val muxer = FragmentedMp4Muxer.Builder(bytes).build()
    val videoTrack = muxer.addTrack(video)
    muxer.addTrack(audio)
    muxer.writeSampleData(
        videoTrack,
        ByteBuffer.wrap(firstKeyframe),
        BufferInfo(0L, firstKeyframe.size, C.BUFFER_FLAG_KEY_FRAME)
    )
    // The muxer is dropped without close(): close() would append a fragment we do not want.
    val header = bytes.toByteArray()
    check(header.isNotEmpty()) { "muxer wrote no header" }
    return header
}
