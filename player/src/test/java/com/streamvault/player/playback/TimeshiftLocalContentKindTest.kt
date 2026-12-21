package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import org.junit.Test

class TimeshiftLocalContentKindTest {

    @Test
    fun `timeshift local is never live regardless of resolved type`() {
        for (type in ResolvedStreamType.entries) {
            assertThat(isLivePlayback(PlaybackContentKind.TIMESHIFT_LOCAL, type)).isFalse()
        }
    }

    @Test
    fun `timeshift snapshot gets a vod buffer policy and non live timeout profile`() {
        val snapshot = StreamInfo(
            url = "file:///cache/timeshift/snap.m3u8",
            streamType = StreamType.HLS,
            playbackContentKind = PlaybackContentKind.TIMESHIFT_LOCAL
        )
        val live = snapshot.copy(playbackContentKind = PlaybackContentKind.LIVE)
        val snapshotProfile = PlayerTimeoutProfile.resolve(snapshot, ResolvedStreamType.HLS, preload = false)
        val liveProfile = PlayerTimeoutProfile.resolve(live, ResolvedStreamType.HLS, preload = false)
        assertThat(liveProfile).isEqualTo(PlayerTimeoutProfile.LIVE)
        assertThat(snapshotProfile).isNotEqualTo(PlayerTimeoutProfile.LIVE)

        val snapshotPolicy = PlaybackBufferPolicies.forPlayback(
            ResolvedStreamType.HLS, false, false, PlaybackBufferMode.entries.first(), snapshot
        )
        val livePolicy = PlaybackBufferPolicies.forPlayback(
            ResolvedStreamType.HLS, false, false, PlaybackBufferMode.entries.first(), live
        )
        assertThat(snapshotPolicy.label).isNotEqualTo(livePolicy.label)
    }
}
