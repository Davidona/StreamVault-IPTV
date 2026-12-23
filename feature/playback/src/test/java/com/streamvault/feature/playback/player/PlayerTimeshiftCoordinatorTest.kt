package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.PlayerEngine
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.LiveTimeshiftStatus
import com.streamvault.player.timeshift.TimeshiftConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.mockito.kotlin.never
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class PlayerTimeshiftCoordinatorTest {

    @Test
    fun `losing the buffer is reported only when the player was behind live`() {
        fun state(status: LiveTimeshiftStatus, released: Boolean = false) =
            LiveTimeshiftState(status = status, bufferReleased = released)
        val lost = state(LiveTimeshiftStatus.FAILED, released = true)

        assertThat(isRewindLostBehindLive(state(LiveTimeshiftStatus.PAUSED_BEHIND_LIVE), lost)).isTrue()
        assertThat(isRewindLostBehindLive(state(LiveTimeshiftStatus.LIVE), lost)).isFalse()
        // Told once.
        assertThat(isRewindLostBehindLive(lost, lost)).isFalse()
        assertThat(
            isRewindLostBehindLive(state(LiveTimeshiftStatus.PAUSED_BEHIND_LIVE), state(LiveTimeshiftStatus.LIVE))
        ).isFalse()
    }

    @Test
    fun `live stream starts rewind with resolved channel key`() {
        val engine = engine()
        val coordinator = PlayerTimeshiftCoordinator(PlayerEngineCoordinator(engine))
        val streamInfo = StreamInfo(url = "https://provider.example/live.m3u8")
        var preparing = false

        coordinator.startOrStop(
            request = PlayerTimeshiftCoordinator.Request(
                contentType = ContentType.LIVE,
                enabled = true,
                streamClassLabel = "Live",
                config = TimeshiftConfig(enabled = true),
                streamInfoOverride = streamInfo,
                currentResolvedStreamInfo = null,
                currentResolvedPlaybackUrl = "",
                currentStreamUrl = null,
                playbackTitle = "Channel",
                currentTitle = "Channel",
                channelKey = "channel-42"
            ),
            onUnavailable = {},
            onPreparing = { preparing = true }
        )

        assertThat(preparing).isTrue()
        verify(engine).startLiveTimeshift(
            streamInfo.copy(title = "Channel"),
            "channel-42",
            TimeshiftConfig(enabled = true)
        )
        verify(engine, never()).stopLiveTimeshift()
    }

    @Test
    fun `catch up stream is detached without starting rewind`() {
        val engine = engine()
        val coordinator = PlayerTimeshiftCoordinator(PlayerEngineCoordinator(engine))

        coordinator.startOrStop(
            request = PlayerTimeshiftCoordinator.Request(
                contentType = ContentType.LIVE,
                enabled = true,
                streamClassLabel = "Catch-up",
                config = TimeshiftConfig(enabled = true),
                streamInfoOverride = StreamInfo(url = "https://provider.example/live.m3u8"),
                currentResolvedStreamInfo = null,
                currentResolvedPlaybackUrl = "",
                currentStreamUrl = null,
                playbackTitle = "Channel",
                currentTitle = "Channel",
                channelKey = "channel-42"
            ),
            onUnavailable = {},
            onPreparing = {}
        )

        verify(engine).stopLiveTimeshift()
        verify(engine, never()).startLiveTimeshift(
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any()
        )
    }

    @Test
    fun `live stream starts rewind on the engine adopted after coordinator creation`() {
        val mainEngine = mock<PlayerEngine>()
        val adoptedEngine = mock<PlayerEngine>()
        val engineCoordinator = PlayerEngineCoordinator(mainEngine)
        val coordinator = PlayerTimeshiftCoordinator(engineCoordinator)
        val streamInfo = StreamInfo(url = "https://provider.example/live.m3u8")

        engineCoordinator.switchTo(adoptedEngine)

        coordinator.startOrStop(
            request = PlayerTimeshiftCoordinator.Request(
                contentType = ContentType.LIVE,
                enabled = true,
                streamClassLabel = "Live",
                config = TimeshiftConfig(enabled = true),
                streamInfoOverride = streamInfo,
                currentResolvedStreamInfo = null,
                currentResolvedPlaybackUrl = "",
                currentStreamUrl = null,
                playbackTitle = "Channel",
                currentTitle = "Channel",
                channelKey = "channel-42"
            ),
            onUnavailable = {},
            onPreparing = {}
        )

        verify(adoptedEngine).startLiveTimeshift(
            streamInfo.copy(title = "Channel"),
            "channel-42",
            TimeshiftConfig(enabled = true)
        )
        verify(mainEngine, never()).startLiveTimeshift(
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any()
        )
    }

    @Test
    fun `rewind does not start before a stream is ready`() {
        val engine = engine()
        val coordinator = PlayerTimeshiftCoordinator(PlayerEngineCoordinator(engine))

        coordinator.startOrStop(
            request = disabledLiveRequest().copy(
                enabled = true,
                config = TimeshiftConfig(enabled = true),
                streamInfoOverride = null,
                currentStreamUrl = "https://provider.example/live.ts"
            ),
            onUnavailable = {},
            onPreparing = {}
        )

        verify(engine, never()).startLiveTimeshift(
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any(),
            org.mockito.kotlin.any()
        )
    }

    @Test
    fun `switching rewind off while behind live returns to live before detaching`() {
        val engine = engine(LiveTimeshiftState(supported = true, currentOffsetFromLiveMs = 30_000L))
        val coordinator = PlayerTimeshiftCoordinator(PlayerEngineCoordinator(engine))

        coordinator.startOrStop(
            request = disabledLiveRequest(),
            onUnavailable = {},
            onPreparing = {}
        )

        inOrder(engine) {
            verify(engine).seekToLiveEdge()
            verify(engine).stopLiveTimeshift()
        }
    }

    @Test
    fun `switching rewind off at the live edge does not re-prepare live`() {
        val engine = engine(LiveTimeshiftState(supported = true, currentOffsetFromLiveMs = 0L))
        val coordinator = PlayerTimeshiftCoordinator(PlayerEngineCoordinator(engine))

        coordinator.startOrStop(
            request = disabledLiveRequest(),
            onUnavailable = {},
            onPreparing = {}
        )

        verify(engine, never()).seekToLiveEdge()
        verify(engine).stopLiveTimeshift()
    }

    private fun engine(state: LiveTimeshiftState = LiveTimeshiftState()): PlayerEngine = mock {
        on { timeshiftState } doReturn MutableStateFlow(state)
    }

    private fun disabledLiveRequest() = PlayerTimeshiftCoordinator.Request(
        contentType = ContentType.LIVE,
        enabled = false,
        streamClassLabel = "Live",
        config = TimeshiftConfig(enabled = false),
        streamInfoOverride = StreamInfo(url = "https://provider.example/live.m3u8"),
        currentResolvedStreamInfo = null,
        currentResolvedPlaybackUrl = "",
        currentStreamUrl = null,
        playbackTitle = "Channel",
        currentTitle = "Channel",
        channelKey = "channel-42"
    )
}
