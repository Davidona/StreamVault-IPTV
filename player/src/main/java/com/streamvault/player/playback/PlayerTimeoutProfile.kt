package com.streamvault.player.playback

import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType

enum class PlayerTimeoutProfile(
    val connectTimeoutMs: Long,
    val readTimeoutMs: Long,
    val writeTimeoutMs: Long
) {
    LIVE(
        connectTimeoutMs = 12_000L,
        readTimeoutMs = 20_000L,
        writeTimeoutMs = 20_000L
    ),
    VOD(
        connectTimeoutMs = 15_000L,
        readTimeoutMs = 45_000L,
        writeTimeoutMs = 30_000L
    ),
    PROGRESSIVE(
        connectTimeoutMs = 5_000L,
        readTimeoutMs = 10_000L,
        writeTimeoutMs = 30_000L
    ),
    PRELOAD(
        connectTimeoutMs = 10_000L,
        readTimeoutMs = 15_000L,
        writeTimeoutMs = 15_000L
    ),

    /**
     * The built-in torrent engine on loopback. It stays silent while it waits for metadata (up to
     * 180 s) or pieces, so giving up sooner only restarts the same wait.
     */
    LOCAL_TORRENT(
        connectTimeoutMs = 5_000L,
        readTimeoutMs = 200_000L,
        writeTimeoutMs = 30_000L
    );

    companion object {
        private val LOCAL_TORRENT_URL = Regex("""http://127\.0\.0\.1:\d+/stream/[A-Za-z0-9]{32}""")

        fun resolve(
            streamInfo: StreamInfo,
            resolvedStreamType: ResolvedStreamType,
            preload: Boolean
        ): PlayerTimeoutProfile {
            if (preload) return PRELOAD
            if (LOCAL_TORRENT_URL.matches(streamInfo.url)) return LOCAL_TORRENT
            val isLive = isLivePlayback(streamInfo.playbackContentKind, resolvedStreamType)
            if (
                isLive ||
                (streamInfo.playbackContentKind == PlaybackContentKind.UNKNOWN &&
                    streamInfo.streamType == StreamType.RTSP)
            ) return LIVE
            return when {
                resolvedStreamType == ResolvedStreamType.PROGRESSIVE -> PROGRESSIVE
                streamInfo.streamType == StreamType.PROGRESSIVE -> PROGRESSIVE
                else -> VOD
            }
        }
    }
}
