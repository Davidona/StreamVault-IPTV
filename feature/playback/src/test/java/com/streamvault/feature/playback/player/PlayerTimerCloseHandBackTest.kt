package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** A live channel opened from a preview, then closed with or without a playback timer. */
class PlayerTimerCloseHandBackTest {

    private val engine: PlayerEngine = mock {
        on { playbackState } doReturn MutableStateFlow(PlaybackState.READY)
    }
    private val mainEngine: PlayerEngine = mock()
    private val preview: PlayerPreviewCoordinator = mock {
        on { consumeAdoptedHandoffSource() } doReturn
            com.streamvault.feature.playback.preview.PreviewHandoffSource.HOME
    }
    private var stopped = false
    private val viewModel: PlayerViewModel = mock<PlayerViewModel>().also { viewModel ->
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.playerPreviewCoordinator).thenReturn(preview)
        whenever(viewModel.currentContentType).thenReturn(ContentType.LIVE)
        whenever(viewModel.currentChannel).thenReturn(MutableStateFlow<Channel?>(mock()))
        whenever(viewModel.currentResolvedStreamInfo).thenReturn(StreamInfo(url = "http://example.test/live"))
        whenever(viewModel.isCatchUpPlayback).thenReturn(MutableStateFlow(false))
        whenever(viewModel.isLiveUsageScreenActive).thenReturn(true)
        whenever(viewModel.isAppInForeground).thenReturn(true)
        whenever(viewModel._sleepTimerUiState).thenReturn(MutableStateFlow(SleepTimerUiState()))
        whenever(viewModel._sleepTimerExitEvent).thenReturn(MutableStateFlow(0))
        whenever(viewModel._autoPlayCountdown).thenReturn(MutableStateFlow<AutoPlayCountdownUiState?>(null))
        whenever(viewModel.stoppedByViewer).thenAnswer { stopped }
        doAnswer { stopped = it.getArgument(0) }.whenever(viewModel).stoppedByViewer = any()
    }

    @Test
    fun `leaving the player hands the channel back to the preview`() {
        assertThat(viewModel.releaseOrHandBackEngine(mainEngine)).isTrue()
    }

    @Test
    fun `a player closed by a playback timer does not hand the channel back`() {
        viewModel.expirePlaybackTimer(isStopTimer = true)

        assertThat(viewModel.releaseOrHandBackEngine(mainEngine)).isFalse()
        verify(preview, never()).beginReverseHandoff(any(), any(), any(), any())
        verify(engine).release()
    }
}
