package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackBufferPoliciesTest {

    @Test
    fun `low-memory adaptive live delegates byte sizing to selected tracks`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.invalid/live/index.m3u8",
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE
            )
        )

        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `low-memory learned heavy live delegates byte sizing to selected tracks`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.invalid/live/index.m3u8",
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE
            ),
            learnedHeavyLive = true
        )

        assertThat(policy.lowMemoryCapped).isTrue()
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `buffer policy matrix keeps content intent and explicit modes predictable`() {
        val resolvedTypes = listOf(
            ResolvedStreamType.HLS to StreamType.HLS,
            ResolvedStreamType.DASH to StreamType.DASH,
            ResolvedStreamType.SMOOTH_STREAMING to StreamType.SMOOTH_STREAMING,
            ResolvedStreamType.PROGRESSIVE to StreamType.PROGRESSIVE,
            ResolvedStreamType.MPEG_TS_LIVE to StreamType.MPEG_TS,
            ResolvedStreamType.RTSP to StreamType.RTSP
        )
        val kinds = PlaybackContentKind.entries
        val modes = PlaybackBufferMode.entries

        for (kind in kinds) {
            for ((resolvedType, declaredType) in resolvedTypes) {
                for (lowMemory in listOf(false, true)) {
                    for (mode in modes) {
                        val context = "$kind / $resolvedType / lowMemory=$lowMemory / $mode"
                        val info = StreamInfo(
                            url = "https://example.invalid/content/index.m3u8",
                            streamType = declaredType,
                            playbackContentKind = kind
                        )
                        val actual = PlaybackBufferPolicies.forPlayback(
                            resolvedStreamType = resolvedType,
                            compatibilityMode = false,
                            lowMemoryDevice = lowMemory,
                            bufferMode = mode,
                            streamInfo = info
                        )

                        assertEquals("$context policy", expectedPolicy(kind, resolvedType, lowMemory, mode), actual)
                    }
                }
            }
        }
    }

    @Test
    fun `manual raw TS live retains existing buffer ceilings with a two second loading window`() {
        for (lowMemory in listOf(false, true)) {
            for (mode in listOf(PlaybackBufferMode.MEDIUM, PlaybackBufferMode.LARGE)) {
                val actual = PlaybackBufferPolicies.forPlayback(
                    resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
                    compatibilityMode = false,
                    lowMemoryDevice = lowMemory,
                    bufferMode = mode,
                    streamInfo = StreamInfo(
                        url = "http://fixture.invalid/live.ts",
                        streamType = StreamType.MPEG_TS,
                        playbackContentKind = PlaybackContentKind.LIVE
                    )
                )
                val expected = when (mode) {
                    PlaybackBufferMode.MEDIUM -> PlaybackBufferPolicy(
                        label = "medium-live",
                        minBufferMs = 43_000,
                        maxBufferMs = 45_000,
                        playbackBufferMs = 3_000,
                        rebufferMs = 10_000,
                        targetBufferBytes = 32 * 1024 * 1024,
                        prioritizeTimeOverSizeThresholds = false,
                        qualityReason = "user-medium"
                    )
                    PlaybackBufferMode.LARGE -> PlaybackBufferPolicy(
                        label = "large-live",
                        minBufferMs = 88_000,
                        maxBufferMs = 90_000,
                        playbackBufferMs = 5_000,
                        rebufferMs = 15_000,
                        targetBufferBytes = 64 * 1024 * 1024,
                        prioritizeTimeOverSizeThresholds = false,
                        qualityReason = "user-large"
                    )
                    else -> error("Only manual modes belong in this assertion")
                }

                assertEquals("$mode / lowMemory=$lowMemory", expected, actual)
            }
        }
    }

    @Test
    fun `manual modes preserve live ceilings and override non-live raw TS policy`() {
        val liveFormats = listOf(
            ResolvedStreamType.HLS to StreamType.HLS,
            ResolvedStreamType.DASH to StreamType.DASH,
            ResolvedStreamType.SMOOTH_STREAMING to StreamType.SMOOTH_STREAMING,
            ResolvedStreamType.PROGRESSIVE to StreamType.PROGRESSIVE,
            ResolvedStreamType.RTSP to StreamType.RTSP
        )
        for ((resolvedType, declaredType) in liveFormats) {
            for (lowMemory in listOf(false, true)) {
                for (mode in listOf(PlaybackBufferMode.MEDIUM, PlaybackBufferMode.LARGE)) {
                    val actual = PlaybackBufferPolicies.forPlayback(
                        resolvedStreamType = resolvedType,
                        compatibilityMode = false,
                        lowMemoryDevice = lowMemory,
                        bufferMode = mode,
                        streamInfo = StreamInfo(
                            url = "https://example.invalid/live/content",
                            streamType = declaredType,
                            playbackContentKind = PlaybackContentKind.LIVE
                        )
                    )

                    assertEquals(
                        "$resolvedType / $mode / lowMemory=$lowMemory",
                        expectedPolicy(PlaybackContentKind.LIVE, resolvedType, lowMemory, mode),
                        actual
                    )
                    assertThat(actual.maxBufferMs).isEqualTo(
                        if (mode == PlaybackBufferMode.MEDIUM) 45_000 else 90_000
                    )
                }
            }
        }

        for (kind in listOf(PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP)) {
            for (lowMemory in listOf(false, true)) {
                for (mode in listOf(PlaybackBufferMode.MEDIUM, PlaybackBufferMode.LARGE)) {
                    val info = StreamInfo(
                        url = "http://fixture.invalid/archive.ts",
                        streamType = StreamType.MPEG_TS,
                        playbackContentKind = kind
                    )
                    val actual = PlaybackBufferPolicies.forPlayback(
                        resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
                        compatibilityMode = false,
                        lowMemoryDevice = lowMemory,
                        bufferMode = mode,
                        streamInfo = info
                    )
                    val automatic = PlaybackBufferPolicies.forPlayback(
                        resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
                        compatibilityMode = false,
                        lowMemoryDevice = lowMemory,
                        bufferMode = PlaybackBufferMode.AUTO,
                        streamInfo = info
                    )

                    assertEquals(
                        "$kind / lowMemory=$lowMemory / $mode",
                        expectedPolicy(kind, ResolvedStreamType.MPEG_TS_LIVE, lowMemory, mode),
                        actual
                    )
                    assertThat(actual).isNotEqualTo(automatic)
                }
            }
        }
    }

    @Test
    fun `low-memory VOD honors explicit medium and large buffer preferences`() {
        val info = StreamInfo(
            url = "https://example.invalid/movie.mp4",
            streamType = StreamType.PROGRESSIVE,
            playbackContentKind = PlaybackContentKind.ON_DEMAND
        )
        val medium = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.MEDIUM,
            streamInfo = info
        )
        val large = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.LARGE,
            streamInfo = info
        )
        val automatic = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = info
        )

        assertThat(medium.label).isEqualTo("medium-vod")
        assertThat(medium.minBufferMs).isEqualTo(45_000)
        assertThat(medium.maxBufferMs).isEqualTo(90_000)
        assertThat(medium.playbackBufferMs).isEqualTo(30_000)
        assertThat(medium.rebufferMs).isEqualTo(6_000)
        assertThat(medium.qualityReason).isEqualTo("user-medium")

        assertThat(large.label).isEqualTo("large-vod")
        assertThat(large.minBufferMs).isEqualTo(90_000)
        assertThat(large.maxBufferMs).isEqualTo(240_000)
        assertThat(large.playbackBufferMs).isEqualTo(8_000)
        assertThat(large.rebufferMs).isEqualTo(18_000)
        assertThat(large.qualityReason).isEqualTo("user-large")

        assertThat(automatic.label).isEqualTo("lowmem-vod")
        assertThat(automatic.minBufferMs).isEqualTo(15_000)
        assertThat(automatic.maxBufferMs).isEqualTo(45_000)
    }

    private fun expectedPolicy(
        kind: PlaybackContentKind,
        resolvedType: ResolvedStreamType,
        lowMemory: Boolean,
        mode: PlaybackBufferMode
    ): PlaybackBufferPolicy {
        val live = when (kind) {
            PlaybackContentKind.LIVE -> true
            PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP, PlaybackContentKind.TIMESHIFT_LOCAL -> false
            PlaybackContentKind.UNKNOWN -> resolvedType in setOf(
                ResolvedStreamType.HLS,
                ResolvedStreamType.SMOOTH_STREAMING,
                ResolvedStreamType.MPEG_TS_LIVE,
                ResolvedStreamType.RTSP
            )
        }

        if (live && mode == PlaybackBufferMode.MEDIUM) {
            val policy = PlaybackBufferPolicy(
                label = "medium-live",
                minBufferMs = 15_000,
                maxBufferMs = 45_000,
                playbackBufferMs = 3_000,
                rebufferMs = 10_000,
                targetBufferBytes = 32 * 1024 * 1024,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-medium"
            )
            return if (live && resolvedType == ResolvedStreamType.MPEG_TS_LIVE) {
                policy.copy(minBufferMs = 43_000)
            } else {
                policy
            }
        }
        if (live && mode == PlaybackBufferMode.LARGE) {
            val policy = PlaybackBufferPolicy(
                label = "large-live",
                minBufferMs = 30_000,
                maxBufferMs = 90_000,
                playbackBufferMs = 5_000,
                rebufferMs = 15_000,
                targetBufferBytes = 64 * 1024 * 1024,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-large"
            )
            return if (live && resolvedType == ResolvedStreamType.MPEG_TS_LIVE) {
                policy.copy(minBufferMs = 88_000)
            } else {
                policy
            }
        }

        if (!live && mode == PlaybackBufferMode.MEDIUM) {
            return PlaybackBufferPolicy(
                label = "medium-vod",
                minBufferMs = 45_000,
                maxBufferMs = 90_000,
                playbackBufferMs = 30_000,
                rebufferMs = 6_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-medium",
                backBufferMs = vodBackBuffer(kind, resolvedType, 20_000)
            )
        }
        if (!live && mode == PlaybackBufferMode.LARGE) {
            return PlaybackBufferPolicy(
                label = "large-vod",
                minBufferMs = 90_000,
                maxBufferMs = 240_000,
                playbackBufferMs = 8_000,
                rebufferMs = 18_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "user-large",
                backBufferMs = vodBackBuffer(kind, resolvedType, 30_000)
            )
        }

        if (!live && resolvedType == ResolvedStreamType.HLS) {
            return PlaybackBufferPolicy(
                label = "vod-hls-initial",
                minBufferMs = if (lowMemory) 4_000 else 8_000,
                maxBufferMs = if (lowMemory) 12_000 else 30_000,
                playbackBufferMs = if (lowMemory) 1_000 else 1_500,
                rebufferMs = if (lowMemory) 3_000 else 5_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false,
                qualityReason = "finite-content",
                backBufferMs = vodBackBuffer(kind, resolvedType, if (lowMemory) 10_000 else 30_000)
            )
        }

        if (resolvedType == ResolvedStreamType.MPEG_TS_LIVE) {
            return PlaybackBufferPolicy(
                label = if (lowMemory) "lowmem-mpeg-ts-live" else "mpeg-ts-live",
                minBufferMs = if (lowMemory) 4_000 else 5_000,
                maxBufferMs = if (lowMemory) 12_000 else 10_000,
                playbackBufferMs = if (lowMemory) 1_000 else 1_500,
                rebufferMs = if (lowMemory) 3_000 else 5_000,
                targetBufferBytes = 16 * 1024 * 1024,
                prioritizeTimeOverSizeThresholds = false
            )
        }

        if (lowMemory && live) {
            return PlaybackBufferPolicy(
                label = "lowmem-live",
                minBufferMs = 4_000,
                maxBufferMs = 12_000,
                playbackBufferMs = 1_000,
                rebufferMs = 3_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false
            )
        }

        if (lowMemory) {
            return PlaybackBufferPolicy(
                label = if (live) "lowmem-live" else "lowmem-vod",
                minBufferMs = if (live) 4_000 else 15_000,
                maxBufferMs = if (live) 12_000 else 45_000,
                playbackBufferMs = 1_000,
                rebufferMs = 3_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false,
                backBufferMs = if (live) 0 else vodBackBuffer(kind, resolvedType, 10_000)
            )
        }

        return if (live) {
            PlaybackBufferPolicy(
                label = "stable-live",
                minBufferMs = 8_000,
                maxBufferMs = 30_000,
                playbackBufferMs = 1_500,
                rebufferMs = 5_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false
            )
        } else {
            PlaybackBufferPolicy(
                label = "stable-vod",
                minBufferMs = 90_000,
                maxBufferMs = 240_000,
                playbackBufferMs = 8_000,
                rebufferMs = 18_000,
                targetBufferBytes = -1,
                prioritizeTimeOverSizeThresholds = false,
                backBufferMs = vodBackBuffer(kind, resolvedType, 30_000)
            )
        }
    }

    /** Raw TS and local timeshift never keep played media; other on-demand routes do. */
    private fun vodBackBuffer(kind: PlaybackContentKind, resolvedType: ResolvedStreamType, ms: Int): Int =
        if (kind == PlaybackContentKind.TIMESHIFT_LOCAL || resolvedType == ResolvedStreamType.MPEG_TS_LIVE) 0 else ms

    @Test
    fun `normal live uses production live buffer baseline`() {
        val policy = PlaybackBufferPolicies.forPlayback(isLive = true, compatibilityMode = false)

        assertThat(policy.label).isEqualTo("stable-live")
        assertThat(policy.minBufferMs).isEqualTo(8_000)
        assertThat(policy.maxBufferMs).isEqualTo(30_000)
        assertThat(policy.playbackBufferMs).isEqualTo(1_500)
        assertThat(policy.rebufferMs).isEqualTo(5_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `medium live hls uses deeper buffer and byte target`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.MEDIUM
        )

        assertThat(policy.label).isEqualTo("medium-live")
        assertThat(policy.minBufferMs).isEqualTo(15_000)
        assertThat(policy.maxBufferMs).isEqualTo(45_000)
        assertThat(policy.playbackBufferMs).isEqualTo(3_000)
        assertThat(policy.rebufferMs).isEqualTo(10_000)
        assertThat(policy.targetBufferBytes).isEqualTo(32 * 1024 * 1024)
        assertThat(policy.qualityReason).isEqualTo("user-medium")
    }

    @Test
    fun `large live hls uses deepest buffer and byte target`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.LARGE
        )

        assertThat(policy.label).isEqualTo("large-live")
        assertThat(policy.minBufferMs).isEqualTo(30_000)
        assertThat(policy.maxBufferMs).isEqualTo(90_000)
        assertThat(policy.playbackBufferMs).isEqualTo(5_000)
        assertThat(policy.rebufferMs).isEqualTo(15_000)
        assertThat(policy.targetBufferBytes).isEqualTo(64 * 1024 * 1024)
        assertThat(policy.qualityReason).isEqualTo("user-large")
    }

    @Test
    fun `explicit live hls still honors user selected medium and large buffers`() {
        val streamInfo = StreamInfo(
            url = "https://example.com/live/channel.m3u8",
            playbackContentKind = PlaybackContentKind.LIVE
        )
        val medium = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.MEDIUM,
            streamInfo = streamInfo
        )
        val large = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.LARGE,
            streamInfo = streamInfo
        )

        assertThat(medium.label).isEqualTo("medium-live")
        assertThat(medium.targetBufferBytes).isEqualTo(32 * 1024 * 1024)
        assertThat(large.label).isEqualTo("large-live")
        assertThat(large.targetBufferBytes).isEqualTo(64 * 1024 * 1024)
    }

    @Test
    fun `auto live hls promotes to large when the channel is learned heavy`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.com/live/sports/index.m3u8",
                title = "Sports",
                containerExtension = "m3u8"
            ),
            learnedHeavyLive = true
        )

        assertThat(policy.label).isEqualTo("auto-heavy-live-hls")
        assertThat(policy.minBufferMs).isEqualTo(30_000)
        assertThat(policy.maxBufferMs).isEqualTo(90_000)
        assertThat(policy.playbackBufferMs).isEqualTo(5_000)
        assertThat(policy.rebufferMs).isEqualTo(15_000)
        assertThat(policy.targetBufferBytes).isEqualTo(64 * 1024 * 1024)
        assertThat(policy.qualityReason).isEqualTo("learned")
    }

    @Test
    fun `auto live hls ignores 4k and uhd names when the channel is not learned heavy`() {
        for (lowMemory in listOf(false, true)) {
            val policy = PlaybackBufferPolicies.forPlayback(
                resolvedStreamType = ResolvedStreamType.HLS,
                compatibilityMode = false,
                lowMemoryDevice = lowMemory,
                bufferMode = PlaybackBufferMode.AUTO,
                streamInfo = StreamInfo(
                    url = "https://example.com/live/sports_2160p/index.m3u8",
                    title = "Sports 4K UHD HDR",
                    playbackContentKind = PlaybackContentKind.LIVE
                )
            )

            assertThat(policy.label).isEqualTo(if (lowMemory) "lowmem-live" else "stable-live")
            assertThat(policy.qualityReason).isEqualTo("baseline")
        }
    }

    @Test
    fun `learned heavy flag does not change explicit modes or non hls`() {
        val info = StreamInfo(
            url = "https://example.com/live/index",
            playbackContentKind = PlaybackContentKind.LIVE
        )
        fun label(type: ResolvedStreamType, mode: PlaybackBufferMode, heavy: Boolean) =
            PlaybackBufferPolicies.forPlayback(type, false, false, mode, info, learnedHeavyLive = heavy).label

        assertThat(label(ResolvedStreamType.HLS, PlaybackBufferMode.MEDIUM, true)).isEqualTo("medium-live")
        assertThat(label(ResolvedStreamType.HLS, PlaybackBufferMode.LARGE, true)).isEqualTo("large-live")
        assertThat(label(ResolvedStreamType.MPEG_TS_LIVE, PlaybackBufferMode.AUTO, true)).isEqualTo("mpeg-ts-live")
        assertThat(label(ResolvedStreamType.DASH, PlaybackBufferMode.AUTO, true)).isEqualTo("stable-live")
    }

    @Test
    fun `explicit hls vod keeps baseline buffer sizes and skips quality promotion`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.com/live/movie_2160p/index.m3u8",
                title = "Movie UHD HDR",
                playbackContentKind = PlaybackContentKind.ON_DEMAND
            )
        )

        assertThat(policy.label).isEqualTo("vod-hls-initial")
        assertThat(policy.minBufferMs).isEqualTo(8_000)
        assertThat(policy.maxBufferMs).isEqualTo(30_000)
        assertThat(policy.playbackBufferMs).isEqualTo(1_500)
        assertThat(policy.rebufferMs).isEqualTo(5_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.qualityReason).isEqualTo("finite-content")
    }

    @Test
    fun `explicit hls vod keeps low memory hls buffer limits`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.com/movie_uhd.m3u8",
                playbackContentKind = PlaybackContentKind.ON_DEMAND
            )
        )

        assertThat(policy.label).isEqualTo("vod-hls-initial")
        assertThat(policy.minBufferMs).isEqualTo(4_000)
        assertThat(policy.maxBufferMs).isEqualTo(12_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `low-memory compatibility live policy enforces its byte budget`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = true,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.invalid/live/index.m3u8",
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE
            )
        )

        assertThat(policy.label).isEqualTo("lowmem-compat-live")
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `explicit live dash gets live baseline buffer`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.DASH,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.com/channel.mpd",
                streamType = StreamType.DASH,
                playbackContentKind = PlaybackContentKind.LIVE
            )
        )

        assertThat(policy.label).isEqualTo("stable-live")
        assertThat(policy.minBufferMs).isEqualTo(8_000)
        assertThat(policy.maxBufferMs).isEqualTo(30_000)
        assertThat(policy.playbackBufferMs).isEqualTo(1_500)
        assertThat(policy.rebufferMs).isEqualTo(5_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
    }

    @Test
    fun `auto live hls caps learned heavy promotion to medium on low memory devices`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = false,
            lowMemoryDevice = true,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(
                url = "https://example.com/live/nature/index.m3u8",
                title = "Nature"
            ),
            learnedHeavyLive = true
        )

        assertThat(policy.label).isEqualTo("auto-heavy-live-hls-capped")
        assertThat(policy.minBufferMs).isEqualTo(15_000)
        assertThat(policy.maxBufferMs).isEqualTo(45_000)
        assertThat(policy.playbackBufferMs).isEqualTo(3_000)
        assertThat(policy.rebufferMs).isEqualTo(10_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.lowMemoryCapped).isTrue()
        assertThat(policy.qualityReason).isEqualTo("learned")
    }

    @Test
    fun `compatibility live uses larger live buffer`() {
        val policy = PlaybackBufferPolicies.forPlayback(isLive = true, compatibilityMode = true)

        assertThat(policy.label).isEqualTo("compat-live")
        assertThat(policy.minBufferMs).isEqualTo(15_000)
        assertThat(policy.maxBufferMs).isEqualTo(45_000)
        assertThat(policy.playbackBufferMs).isEqualTo(1_500)
        assertThat(policy.rebufferMs).isEqualTo(5_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `compatibility live hls in auto can still promote when learned heavy`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.HLS,
            compatibilityMode = true,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(url = "https://example.com/live/ch/index.m3u8"),
            learnedHeavyLive = true
        )

        assertThat(policy.label).isEqualTo("auto-heavy-live-hls")
        assertThat(policy.minBufferMs).isEqualTo(30_000)
        assertThat(policy.targetBufferBytes).isEqualTo(64 * 1024 * 1024)
    }

    @Test
    fun `mpeg ts live lets the device budget bound loading`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
            compatibilityMode = false
        )

        assertThat(policy.label).isEqualTo("mpeg-ts-live")
        assertThat(policy.minBufferMs).isEqualTo(5_000)
        assertThat(policy.maxBufferMs).isEqualTo(10_000)
        assertThat(policy.playbackBufferMs).isEqualTo(1_500)
        assertThat(policy.rebufferMs).isEqualTo(5_000)
        assertThat(policy.targetBufferBytes).isEqualTo(16 * 1024 * 1024)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }

    @Test
    fun `mpeg ts live remains unchanged in auto even when learned heavy`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.AUTO,
            streamInfo = StreamInfo(url = "https://example.com/live/4k/channel.ts"),
            learnedHeavyLive = true
        )

        assertThat(policy.label).isEqualTo("mpeg-ts-live")
        assertThat(policy.minBufferMs).isEqualTo(5_000)
        assertThat(policy.maxBufferMs).isEqualTo(10_000)
        assertThat(policy.targetBufferBytes).isEqualTo(16 * 1024 * 1024)
    }

    @Test
    fun `mpeg ts live uses medium only when user selects medium`() {
        val policy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
            compatibilityMode = false,
            lowMemoryDevice = false,
            bufferMode = PlaybackBufferMode.MEDIUM
        )

        assertThat(policy.label).isEqualTo("medium-live")
        assertThat(policy.minBufferMs).isEqualTo(43_000)
        assertThat(policy.maxBufferMs).isEqualTo(45_000)
        assertThat(policy.targetBufferBytes).isEqualTo(32 * 1024 * 1024)
    }

    @Test
    fun `on-demand playback keeps a back buffer sized for its route`() {
        fun backMs(
            kind: PlaybackContentKind,
            type: ResolvedStreamType,
            lowMemory: Boolean = false,
            mode: PlaybackBufferMode = PlaybackBufferMode.AUTO
        ) = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = type,
            compatibilityMode = false,
            lowMemoryDevice = lowMemory,
            bufferMode = mode,
            streamInfo = StreamInfo(url = "https://example.invalid/content", playbackContentKind = kind)
        ).backBufferMs

        val vod = PlaybackContentKind.ON_DEMAND
        assertThat(backMs(vod, ResolvedStreamType.PROGRESSIVE)).isEqualTo(30_000)
        assertThat(backMs(vod, ResolvedStreamType.HLS)).isEqualTo(30_000)
        assertThat(backMs(vod, ResolvedStreamType.PROGRESSIVE, lowMemory = true)).isEqualTo(10_000)
        assertThat(backMs(vod, ResolvedStreamType.HLS, lowMemory = true)).isEqualTo(10_000)
        assertThat(backMs(vod, ResolvedStreamType.PROGRESSIVE, mode = PlaybackBufferMode.MEDIUM)).isEqualTo(20_000)
        assertThat(backMs(vod, ResolvedStreamType.PROGRESSIVE, mode = PlaybackBufferMode.LARGE)).isEqualTo(30_000)
        assertThat(backMs(PlaybackContentKind.CATCH_UP, ResolvedStreamType.HLS)).isEqualTo(30_000)
    }

    @Test
    fun `live, raw TS and local timeshift never keep a back buffer`() {
        for (mode in PlaybackBufferMode.entries) {
            for (lowMemory in listOf(false, true)) {
                for (type in ResolvedStreamType.entries) {
                    for (kind in listOf(PlaybackContentKind.LIVE, PlaybackContentKind.TIMESHIFT_LOCAL)) {
                        val policy = PlaybackBufferPolicies.forPlayback(
                            resolvedStreamType = type,
                            compatibilityMode = false,
                            lowMemoryDevice = lowMemory,
                            bufferMode = mode,
                            streamInfo = StreamInfo(url = "https://example.invalid/content", playbackContentKind = kind)
                        )
                        assertEquals("$kind / $type / $mode / lowMemory=$lowMemory", 0, policy.backBufferMs)
                    }
                    if (type == ResolvedStreamType.MPEG_TS_LIVE) {
                        val archive = PlaybackBufferPolicies.forPlayback(
                            resolvedStreamType = type,
                            compatibilityMode = false,
                            lowMemoryDevice = lowMemory,
                            bufferMode = mode,
                            streamInfo = StreamInfo(
                                url = "http://fixture.invalid/archive.ts",
                                playbackContentKind = PlaybackContentKind.ON_DEMAND
                            )
                        )
                        assertEquals("raw TS archive / $mode / lowMemory=$lowMemory", 0, archive.backBufferMs)
                    }
                }
            }
        }
    }

    @Test
    fun `vod uses deeper movie buffer`() {
        val policy = PlaybackBufferPolicies.forPlayback(isLive = false, compatibilityMode = false)

        assertThat(policy.label).isEqualTo("stable-vod")
        assertThat(policy.minBufferMs).isEqualTo(90_000)
        assertThat(policy.maxBufferMs).isEqualTo(240_000)
        assertThat(policy.playbackBufferMs).isEqualTo(8_000)
        assertThat(policy.rebufferMs).isEqualTo(18_000)
        assertThat(policy.targetBufferBytes).isEqualTo(-1)
        assertThat(policy.prioritizeTimeOverSizeThresholds).isFalse()
    }
}
