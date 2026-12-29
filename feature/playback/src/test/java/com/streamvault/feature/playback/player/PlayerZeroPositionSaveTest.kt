package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerZeroPositionSaveTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a player that reports no position only flushes what is already pending`() {
        val engine: PlayerEngine = mock {
            on { currentPosition } doReturn MutableStateFlow(0L)
            on { duration } doReturn MutableStateFlow(5_400_000L)
        }
        // Any other call, such as a save at position 0, would fail the verification below.
        val history: PlayerHistoryCoordinator = mock()
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.playbackHistoryCoordinator).thenReturn(history)
        whenever(viewModel.currentContentType).thenReturn(ContentType.MOVIE)
        whenever(viewModel.readySideEffectsRequestVersion).thenReturn(3L)
        whenever(viewModel.prepareRequestVersion).thenReturn(3L)
        whenever(viewModel.resumeChoiceGate).thenReturn(ResumeChoiceGate())
        whenever(viewModel.resumePrompt).thenReturn(MutableStateFlow(ResumePromptState()))

        viewModel.queueForcedProgressFlush()

        verifyBlocking(history) { flushPendingProgress() }
        verifyBlocking(history) { requestImmediateProgressUpload() }
        org.mockito.kotlin.verifyNoMoreInteractions(history)
    }
}
