package com.streamvault.feature.playback.player

import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import com.streamvault.feature.playback.api.ExternalPlaybackReturn
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class PlayerExternalPlaybackSubjectTest {

    private val history: PlayerHistoryCoordinator = mock()

    @Before
    fun setUp() = runTest { whenever(history.isIncognito()).thenReturn(false) }

    private fun viewModel(
        type: ContentType = ContentType.MOVIE,
        positionMs: Long = 0L,
        startMode: PlaybackStartMode = PlaybackStartMode.PROMPT
    ): PlayerViewModel {
        val engine: PlayerEngine = mock { on { currentPosition } doReturn MutableStateFlow(positionMs) }
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.playbackHistoryCoordinator).thenReturn(history)
        whenever(viewModel.currentContentType).thenReturn(type)
        whenever(viewModel.currentContentId).thenReturn(1L)
        whenever(viewModel.currentProviderId).thenReturn(2L)
        whenever(viewModel.currentStartMode).thenReturn(startMode)
        whenever(viewModel.readySideEffectsRequestVersion).thenReturn(3L)
        whenever(viewModel.prepareRequestVersion).thenReturn(3L)
        whenever(viewModel.resumeChoiceGate).thenReturn(ResumeChoiceGate())
        whenever(viewModel.resumePrompt).thenReturn(MutableStateFlow(ResumePromptState()))
        return viewModel
    }

    private suspend fun givenStoredPosition(positionMs: Long) {
        whenever(history.getPlaybackHistory(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenReturn(
                PlaybackHistory(
                    contentId = 1L, contentType = ContentType.MOVIE, providerId = 2L, title = "Movie",
                    streamUrl = "", resumePositionMs = positionMs, totalDurationMs = 600_000L
                )
            )
    }

    @Test
    fun `an automatic handoff starts at the saved position, not at the idle engine's`() = runTest {
        givenStoredPosition(240_000L)

        val subject = viewModel(positionMs = 5_000L).externalPlaybackSubject(automaticHandoff = true)

        assertThat(subject?.startPositionMs).isEqualTo(240_000L)
        assertThat(subject?.contentId).isEqualTo(1L)
    }

    @Test
    fun `a handoff while playing continues from the engine position`() = runTest {
        givenStoredPosition(240_000L)

        val subject = viewModel(positionMs = 300_000L).externalPlaybackSubject(automaticHandoff = false)

        assertThat(subject?.startPositionMs).isEqualTo(300_000L)
    }

    @Test
    fun `start over is passed on`() = runTest {
        givenStoredPosition(240_000L)

        val subject = viewModel(startMode = PlaybackStartMode.START_OVER)
            .externalPlaybackSubject(automaticHandoff = true)

        assertThat(subject?.startPositionMs).isEqualTo(0L)
    }

    @Test
    fun `live tv and private mode want no position`() = runTest {
        assertThat(viewModel(type = ContentType.LIVE).externalPlaybackSubject(automaticHandoff = true)).isNull()

        whenever(history.isIncognito()).thenReturn(true)

        assertThat(viewModel().externalPlaybackSubject(automaticHandoff = true)).isNull()
    }

    @Test
    fun `an item finished in the other app is not started over`() {
        val player = viewModel()
        whenever(player.awaitingReturnFromExternalPlayer).thenReturn(true)
        val subject = ExternalPlaybackSubject(contentId = 1L, contentType = ContentType.MOVIE, providerId = 2L)

        assertThat(player.wasFinishedInExternalPlayer(ExternalPlaybackReturn(subject, 0L))).isTrue()
        assertThat(player.wasFinishedInExternalPlayer(ExternalPlaybackReturn(subject, 300_000L))).isFalse()
        assertThat(player.wasFinishedInExternalPlayer(ExternalPlaybackReturn(subject.copy(contentId = 5L), 0L))).isFalse()
        assertThat(player.wasFinishedInExternalPlayer(null)).isFalse()
    }
}
