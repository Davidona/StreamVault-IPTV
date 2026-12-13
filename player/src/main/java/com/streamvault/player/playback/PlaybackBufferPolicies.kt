package com.streamvault.player.playback

import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import java.util.Locale

internal data class PlaybackBufferPolicy(
    val label: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackBufferMs: Int,
    val rebufferMs: Int,
    val targetBufferBytes: Int,
    val prioritizeTimeOverSizeThresholds: Boolean,
    val qualityReason: String = "baseline",
    val lowMemoryCapped: Boolean = false,
    /**
     * Already-played media kept in memory, so a short seek back plays without a new request.
     * Media3 reads it once when the player is built. 0 for live, raw TS and local timeshift.
     */
    val backBufferMs: Int = 0
)

internal object PlaybackBufferPolicies {
    private const val DEFAULT_TARGET_BUFFER_BYTES = -1
    private const val MPEG_TS_LIVE_TARGET_BUFFER_BYTES = 16 * 1024 * 1024
    private const val MEDIUM_LIVE_TARGET_BUFFER_BYTES = 32 * 1024 * 1024
    private const val LARGE_LIVE_TARGET_BUFFER_BYTES = 64 * 1024 * 1024
    private const val MPEG_TS_LIVE_MIN_BUFFER_MS = 5_000
    private const val MPEG_TS_LIVE_MAX_BUFFER_MS = 10_000

    private const val LOW_MEMORY_LIVE_MIN_BUFFER_MS = 4_000
    private const val LOW_MEMORY_LIVE_MAX_BUFFER_MS = 12_000
    private const val LOW_MEMORY_COMPAT_LIVE_MIN_BUFFER_MS = 6_000
    private const val LOW_MEMORY_COMPAT_LIVE_MAX_BUFFER_MS = 15_000
    private const val LOW_MEMORY_VOD_MIN_BUFFER_MS = 15_000
    private const val LOW_MEMORY_VOD_MAX_BUFFER_MS = 45_000
    private const val LOW_MEMORY_PLAYBACK_BUFFER_MS = 1_000
    private const val LOW_MEMORY_REBUFFER_MS = 3_000

    private const val LIVE_MIN_BUFFER_MS = 8_000
    private const val LIVE_MAX_BUFFER_MS = 30_000
    private const val COMPAT_LIVE_MIN_BUFFER_MS = 15_000
    private const val COMPAT_LIVE_MAX_BUFFER_MS = 45_000
    private const val VOD_MIN_BUFFER_MS = 90_000
    private const val VOD_MAX_BUFFER_MS = 240_000
    private const val MEDIUM_VOD_MIN_BUFFER_MS = 45_000
    private const val MEDIUM_VOD_MAX_BUFFER_MS = 90_000
    private const val MEDIUM_VOD_PLAYBACK_BUFFER_MS = 30_000
    private const val MEDIUM_VOD_REBUFFER_MS = 6_000
    private const val PLAYBACK_BUFFER_MS = 1_500
    private const val REBUFFER_MS = 5_000
    private const val VOD_PLAYBACK_BUFFER_MS = 8_000
    private const val VOD_REBUFFER_MS = 18_000
    private const val MEDIUM_LIVE_MIN_BUFFER_MS = 15_000
    private const val MEDIUM_LIVE_MAX_BUFFER_MS = 45_000
    private const val MEDIUM_LIVE_PLAYBACK_BUFFER_MS = 3_000
    private const val MEDIUM_LIVE_REBUFFER_MS = 10_000
    private const val LARGE_LIVE_MIN_BUFFER_MS = 30_000
    private const val LARGE_LIVE_MAX_BUFFER_MS = 90_000
    private const val LARGE_LIVE_PLAYBACK_BUFFER_MS = 5_000
    private const val LARGE_LIVE_REBUFFER_MS = 15_000
    private const val RAW_TS_LOADING_WINDOW_MS = 2_000
    // Back buffer: three 10 s seek-back steps, fewer on smaller buffers and low-memory devices.
    private const val VOD_BACK_BUFFER_MS = 30_000
    private const val MEDIUM_VOD_BACK_BUFFER_MS = 20_000
    private const val LOW_MEMORY_VOD_BACK_BUFFER_MS = 10_000

    fun forPlayback(
        isLive: Boolean,
        compatibilityMode: Boolean,
        lowMemoryDevice: Boolean
    ): PlaybackBufferPolicy = forPlayback(
        resolvedStreamType = if (isLive) ResolvedStreamType.HLS else ResolvedStreamType.PROGRESSIVE,
        compatibilityMode = compatibilityMode,
        lowMemoryDevice = lowMemoryDevice
    )

    fun forPlayback(
        isLive: Boolean,
        compatibilityMode: Boolean
    ): PlaybackBufferPolicy = forPlayback(
        isLive = isLive,
        compatibilityMode = compatibilityMode,
        lowMemoryDevice = false
    )

    fun forPlayback(
        resolvedStreamType: ResolvedStreamType,
        compatibilityMode: Boolean
    ): PlaybackBufferPolicy = forPlayback(
        resolvedStreamType = resolvedStreamType,
        compatibilityMode = compatibilityMode,
        lowMemoryDevice = false
    )

    fun forPlayback(
        resolvedStreamType: ResolvedStreamType,
        compatibilityMode: Boolean,
        lowMemoryDevice: Boolean
    ): PlaybackBufferPolicy = forPlayback(
        resolvedStreamType = resolvedStreamType,
        compatibilityMode = compatibilityMode,
        lowMemoryDevice = lowMemoryDevice,
        bufferMode = PlaybackBufferMode.AUTO,
        streamInfo = null
    )

    fun forPlayback(
        resolvedStreamType: ResolvedStreamType,
        compatibilityMode: Boolean,
        lowMemoryDevice: Boolean,
        bufferMode: PlaybackBufferMode,
        streamInfo: StreamInfo? = null
    ): PlaybackBufferPolicy {
        val kind = streamInfo?.playbackContentKind ?: PlaybackContentKind.UNKNOWN
        val policy = selectPolicy(resolvedStreamType, compatibilityMode, lowMemoryDevice, bufferMode, streamInfo, kind)
        // Raw TS holds one continuous response open, and local timeshift media is already on the
        // device (or the heap, for memory timeshift), so keeping played media buys nothing there.
        return if (resolvedStreamType == ResolvedStreamType.MPEG_TS_LIVE || kind == PlaybackContentKind.TIMESHIFT_LOCAL) {
            policy.copy(backBufferMs = 0)
        } else {
            policy
        }
    }

    private fun selectPolicy(
        resolvedStreamType: ResolvedStreamType,
        compatibilityMode: Boolean,
        lowMemoryDevice: Boolean,
        bufferMode: PlaybackBufferMode,
        streamInfo: StreamInfo?,
        kind: PlaybackContentKind
    ): PlaybackBufferPolicy {
        val isLive = isLivePlayback(kind, resolvedStreamType)
        // A user-selected MEDIUM/LARGE buffer preference overrides the low-memory VOD policy.
        // Live routes already honor MEDIUM/LARGE above; VOD previously stayed capped regardless
        // of the preference, leaving low-memory-marked devices with ~3 s VOD buffers.
        if (bufferMode == PlaybackBufferMode.MEDIUM && !isLive) {
            return PlaybackBufferPolicy(
                label = "medium-vod",
                minBufferMs = MEDIUM_VOD_MIN_BUFFER_MS,
                maxBufferMs = MEDIUM_VOD_MAX_BUFFER_MS,
                playbackBufferMs = MEDIUM_VOD_PLAYBACK_BUFFER_MS,
                rebufferMs = MEDIUM_VOD_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-medium",
                backBufferMs = MEDIUM_VOD_BACK_BUFFER_MS
            )
        }
        if (bufferMode == PlaybackBufferMode.LARGE && !isLive) {
            return PlaybackBufferPolicy(
                label = "large-vod",
                minBufferMs = VOD_MIN_BUFFER_MS,
                maxBufferMs = VOD_MAX_BUFFER_MS,
                playbackBufferMs = VOD_PLAYBACK_BUFFER_MS,
                rebufferMs = VOD_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-large",
                backBufferMs = VOD_BACK_BUFFER_MS
            )
        }
        if (bufferMode == PlaybackBufferMode.MEDIUM && isLive) {
            return mediumLivePolicy(label = "medium-live", qualityReason = "user-medium")
                .withRawTsLoadingWindow(resolvedStreamType)
        }
        if (bufferMode == PlaybackBufferMode.LARGE && isLive) {
            return largeLivePolicy(label = "large-live", qualityReason = "user-large")
                .withRawTsLoadingWindow(resolvedStreamType)
        }
        if (!isLive && resolvedStreamType == ResolvedStreamType.HLS) {
            return baselineLivePolicy(
                resolvedStreamType = resolvedStreamType,
                compatibilityMode = compatibilityMode,
                lowMemoryDevice = lowMemoryDevice,
                isLive = true
            ).copy(
                label = "vod-hls-initial",
                qualityReason = "finite-content",
                backBufferMs = if (lowMemoryDevice) LOW_MEMORY_VOD_BACK_BUFFER_MS else VOD_BACK_BUFFER_MS
            )
        }
        if (bufferMode == PlaybackBufferMode.AUTO && resolvedStreamType == ResolvedStreamType.HLS) {
            val qualityReason = highQualityLiveHlsReason(streamInfo)
            return when {
                qualityReason == null -> baselineLivePolicy(
                    resolvedStreamType = resolvedStreamType,
                    compatibilityMode = compatibilityMode,
                    lowMemoryDevice = lowMemoryDevice,
                    isLive = isLive
                )
                lowMemoryDevice -> mediumLivePolicy(
                    label = "auto-uhd-live-hls-capped",
                    qualityReason = qualityReason,
                    lowMemoryCapped = true
                )
                else -> largeLivePolicy(label = "auto-uhd-live-hls", qualityReason = qualityReason)
            }
        }
        return baselineLivePolicy(
            resolvedStreamType = resolvedStreamType,
            compatibilityMode = compatibilityMode,
            lowMemoryDevice = lowMemoryDevice,
            isLive = isLive
        )
    }

    private fun baselineLivePolicy(
        resolvedStreamType: ResolvedStreamType,
        compatibilityMode: Boolean,
        lowMemoryDevice: Boolean,
        isLive: Boolean = resolvedStreamType.isLive
    ): PlaybackBufferPolicy = when {
        lowMemoryDevice && resolvedStreamType == ResolvedStreamType.MPEG_TS_LIVE ->
            PlaybackBufferPolicy(
                label = "lowmem-mpeg-ts-live",
                minBufferMs = LOW_MEMORY_LIVE_MIN_BUFFER_MS,
                maxBufferMs = LOW_MEMORY_LIVE_MAX_BUFFER_MS,
                playbackBufferMs = LOW_MEMORY_PLAYBACK_BUFFER_MS,
                rebufferMs = LOW_MEMORY_REBUFFER_MS,
                targetBufferBytes = MPEG_TS_LIVE_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        lowMemoryDevice && compatibilityMode && isLive ->
            PlaybackBufferPolicy(
                label = "lowmem-compat-live",
                minBufferMs = LOW_MEMORY_COMPAT_LIVE_MIN_BUFFER_MS,
                maxBufferMs = LOW_MEMORY_COMPAT_LIVE_MAX_BUFFER_MS,
                playbackBufferMs = LOW_MEMORY_PLAYBACK_BUFFER_MS,
                rebufferMs = LOW_MEMORY_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        lowMemoryDevice && isLive ->
            PlaybackBufferPolicy(
                label = "lowmem-live",
                minBufferMs = LOW_MEMORY_LIVE_MIN_BUFFER_MS,
                maxBufferMs = LOW_MEMORY_LIVE_MAX_BUFFER_MS,
                playbackBufferMs = LOW_MEMORY_PLAYBACK_BUFFER_MS,
                rebufferMs = LOW_MEMORY_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        lowMemoryDevice ->
            PlaybackBufferPolicy(
                label = "lowmem-vod",
                minBufferMs = LOW_MEMORY_VOD_MIN_BUFFER_MS,
                maxBufferMs = LOW_MEMORY_VOD_MAX_BUFFER_MS,
                playbackBufferMs = LOW_MEMORY_PLAYBACK_BUFFER_MS,
                rebufferMs = LOW_MEMORY_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false,
                backBufferMs = LOW_MEMORY_VOD_BACK_BUFFER_MS
            )
        resolvedStreamType == ResolvedStreamType.MPEG_TS_LIVE ->
            PlaybackBufferPolicy(
                label = "mpeg-ts-live",
                minBufferMs = MPEG_TS_LIVE_MIN_BUFFER_MS,
                maxBufferMs = MPEG_TS_LIVE_MAX_BUFFER_MS,
                playbackBufferMs = PLAYBACK_BUFFER_MS,
                rebufferMs = REBUFFER_MS,
                targetBufferBytes = MPEG_TS_LIVE_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        compatibilityMode && isLive ->
            PlaybackBufferPolicy(
                label = "compat-live",
                minBufferMs = COMPAT_LIVE_MIN_BUFFER_MS,
                maxBufferMs = COMPAT_LIVE_MAX_BUFFER_MS,
                playbackBufferMs = PLAYBACK_BUFFER_MS,
                rebufferMs = REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        isLive ->
            PlaybackBufferPolicy(
                label = "stable-live",
                minBufferMs = LIVE_MIN_BUFFER_MS,
                maxBufferMs = LIVE_MAX_BUFFER_MS,
                playbackBufferMs = PLAYBACK_BUFFER_MS,
                rebufferMs = REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false
            )
        else ->
            PlaybackBufferPolicy(
                label = "stable-vod",
                minBufferMs = VOD_MIN_BUFFER_MS,
                maxBufferMs = VOD_MAX_BUFFER_MS,
                playbackBufferMs = VOD_PLAYBACK_BUFFER_MS,
                rebufferMs = VOD_REBUFFER_MS,
                targetBufferBytes = DEFAULT_TARGET_BUFFER_BYTES,
                prioritizeTimeOverSizeThresholds = false,
                backBufferMs = VOD_BACK_BUFFER_MS
            )
    }

    private fun PlaybackBufferPolicy.withRawTsLoadingWindow(
        resolvedStreamType: ResolvedStreamType
    ): PlaybackBufferPolicy {
        if (resolvedStreamType != ResolvedStreamType.MPEG_TS_LIVE) return this
        // Continuous TS keeps one response open while loading pauses. Retain the existing
        // ceiling and restart loading near it to avoid prolonged socket backpressure.
        // Startup/refill thresholds and byte limits are independent of this loading floor.
        // Progressive loading checks can overshoot this duration window.
        return copy(minBufferMs = maxOf(minBufferMs, maxBufferMs - RAW_TS_LOADING_WINDOW_MS))
    }

    private fun mediumLivePolicy(
        label: String,
        qualityReason: String,
        lowMemoryCapped: Boolean = false
    ): PlaybackBufferPolicy = PlaybackBufferPolicy(
        label = label,
        minBufferMs = MEDIUM_LIVE_MIN_BUFFER_MS,
        maxBufferMs = MEDIUM_LIVE_MAX_BUFFER_MS,
        playbackBufferMs = MEDIUM_LIVE_PLAYBACK_BUFFER_MS,
        rebufferMs = MEDIUM_LIVE_REBUFFER_MS,
        targetBufferBytes = if (lowMemoryCapped) DEFAULT_TARGET_BUFFER_BYTES else MEDIUM_LIVE_TARGET_BUFFER_BYTES,
        prioritizeTimeOverSizeThresholds = false,
        qualityReason = qualityReason,
        lowMemoryCapped = lowMemoryCapped
    )

    private fun largeLivePolicy(label: String, qualityReason: String): PlaybackBufferPolicy = PlaybackBufferPolicy(
        label = label,
        minBufferMs = LARGE_LIVE_MIN_BUFFER_MS,
        maxBufferMs = LARGE_LIVE_MAX_BUFFER_MS,
        playbackBufferMs = LARGE_LIVE_PLAYBACK_BUFFER_MS,
        rebufferMs = LARGE_LIVE_REBUFFER_MS,
        targetBufferBytes = LARGE_LIVE_TARGET_BUFFER_BYTES,
        prioritizeTimeOverSizeThresholds = false,
        qualityReason = qualityReason
    )

    fun highQualityLiveHlsReason(streamInfo: StreamInfo?): String? {
        // Whole-token match only: substrings of ids or credentials ("21604", base64 "...4k...")
        // must not select the large live buffer. The query string and fragment (auth tokens) are ignored.
        val urlPath = streamInfo?.url?.substringBefore('#')?.substringBefore('?')
        val tokens = listOfNotNull(streamInfo?.title, urlPath, streamInfo?.containerExtension)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
            .split(NON_ALPHANUMERIC)
            .filter { it.isNotEmpty() }
            .toSet()
        if (tokens.isEmpty()) return null
        return when {
            "2160p" in tokens -> "metadata-2160p"
            "2160" in tokens -> "metadata-2160"
            "uhd" in tokens -> "metadata-uhd"
            "4k" in tokens -> "metadata-4k"
            "hdr" in tokens -> "metadata-hdr"
            else -> null
        }
    }

    private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")

    private val ResolvedStreamType.isLive: Boolean
        get() = this == ResolvedStreamType.HLS ||
            this == ResolvedStreamType.SMOOTH_STREAMING ||
            this == ResolvedStreamType.MPEG_TS_LIVE ||
            this == ResolvedStreamType.RTSP
}
