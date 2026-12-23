package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStreamChoiceBackgroundTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a format chosen just before leaving the app does not start in the background`() {
        val engine: PlayerEngine = mock()
        val scope = TestScope(UnconfinedTestDispatcher())
        var resumeOnReturn = false
        val viewModel: PlayerViewModel = Mockito.mock(PlayerViewModel::class.java) { call ->
            val name = call.method.name
            when {
                name.startsWith("playbackSessionScope") -> scope
                name.startsWith("resolvePlaybackStreamInfo") -> StreamInfo(url = "http://example.test/live.m3u8")
                name.startsWith("preparePlayer") -> true
                else -> Mockito.RETURNS_DEFAULTS.answer(call)
            }
        }
        whenever(viewModel.playerEngine).thenReturn(engine)
        // Read as a field for the default arguments of preparePlayer, so a stub does not reach it.
        PlayerViewModel::class.java.getDeclaredField("episodeSourceState").apply { isAccessible = true }
            .set(viewModel, PlayerEpisodeSourceState())
        whenever(viewModel.currentChannelFlow)
            .thenReturn(MutableStateFlow<Channel?>(Channel(id = 7L, name = "News", providerId = 3L)))
        whenever(viewModel.currentStreamUrl).thenReturn("http://example.test/live.ts")
        whenever(viewModel.currentTitle).thenReturn("News")
        whenever(viewModel.castConnectionState).thenReturn(MutableStateFlow(CastConnectionState.DISCONNECTED))
        whenever(viewModel.playerRecoveryCoordinator).thenReturn(mock())
        whenever(viewModel.isAppInForeground).thenReturn(false)
        whenever(viewModel.backgroundPlaybackActive).thenReturn(MutableStateFlow(false))
        doAnswer { resumeOnReturn = it.getArgument(0) }.whenever(viewModel).shouldResumeAfterForeground = any()

        viewModel.selectStreamFormat("http://example.test/live.m3u8")
        scope.testScheduler.advanceUntilIdle()

        verify(engine, never()).play()
        assertThat(resumeOnReturn).isTrue()
    }
}
