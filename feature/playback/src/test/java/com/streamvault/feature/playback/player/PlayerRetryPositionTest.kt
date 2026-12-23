package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** The Retry button and the retry after an outage both go through [retryStream]. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerRetryPositionTest {

    private val position = MutableStateFlow(0L)
    private val engine: PlayerEngine = mock {
        on { currentPosition } doReturn position
    }
    private var retryPosition: RetryPosition? = null
    private var pendingRestore: Pair<Long, Long>? = null
    private var readyVersion: Long? = 3L
    private val scope = TestScope(UnconfinedTestDispatcher())

    private val viewModel: PlayerViewModel = Mockito.mock(PlayerViewModel::class.java) { call ->
        val name = call.method.name
        when {
            name.startsWith("playbackSessionScope") -> scope
            name.startsWith("isActivePlaybackSession") -> true
            name.startsWith("resolvePlaybackStreamInfo") -> StreamInfo(url = "http://example.test/replay")
            name.startsWith("preparePlayer") -> true
            else -> Mockito.RETURNS_DEFAULTS.answer(call)
        }
    }.also { viewModel ->
        whenever(viewModel.playerEngine).thenReturn(engine)
        // Read as a field for the default arguments of preparePlayer, so a stub does not reach it.
        PlayerViewModel::class.java.getDeclaredField("episodeSourceState").apply { isAccessible = true }
            .set(viewModel, PlayerEpisodeSourceState())
        whenever(viewModel.isAppInForeground).thenReturn(true)
        whenever(viewModel.currentContentId).thenReturn(9L)
        whenever(viewModel.currentTitle).thenReturn("Title")
        whenever(viewModel.prepareRequestVersion).thenReturn(3L)
        whenever(viewModel.readySideEffectsRequestVersion).thenAnswer { readyVersion }
        whenever(viewModel.resumeChoiceGate).thenReturn(ResumeChoiceGate())
        whenever(viewModel.resumePrompt).thenReturn(MutableStateFlow(ResumePromptState()))
        whenever(viewModel.isSingleStreamFlow).thenReturn(MutableStateFlow(false))
        whenever(viewModel.castConnectionState).thenReturn(MutableStateFlow(CastConnectionState.DISCONNECTED))
        whenever(viewModel.playerPlaybackContextCoordinator).thenReturn(mock())
        val contentResolver: PlayerContentResolver = mock {
            onBlocking { withReplayMetadata(any(), any()) }.thenAnswer { it.getArgument<StreamInfo>(1) }
        }
        whenever(viewModel.playerContentResolver).thenReturn(contentResolver)
        whenever(viewModel.retryPosition).thenAnswer { retryPosition }
        doAnswer { retryPosition = it.getArgument(0) }.whenever(viewModel).retryPosition = any()
        doAnswer { pendingRestore = it.getArgument(0) }.whenever(viewModel).pendingProcessRestorePosition = any()
    }

    private fun startModes(): List<PlaybackStartMode> = Mockito.mockingDetails(viewModel).invocations
        .filter { it.method.name == "prepare" }
        .map { call -> call.arguments.filterIsInstance<PlaybackStartMode>().single() }

    private fun openItem(contentType: ContentType, catchUp: Boolean = false) {
        whenever(viewModel.currentContentType).thenReturn(contentType)
        whenever(viewModel.isCatchUpPlayback).thenReturn(MutableStateFlow(catchUp))
    }

    private fun retry() = viewModel.retryStream("http://example.test/item", null)

    @Test
    fun `a retried movie continues where it was without asking`() {
        openItem(ContentType.MOVIE)
        position.value = 2_700_000L

        retry()

        assertThat(pendingRestore).isEqualTo(9L to 2_700_000L)
        assertThat(startModes()).containsExactly(PlaybackStartMode.RESUME)
    }

    @Test
    fun `a second failed retry keeps the position of the first`() {
        openItem(ContentType.MOVIE)
        position.value = 2_700_000L
        retry()
        // The first try never got as far as preparing its stream.
        readyVersion = null
        position.value = 0L
        pendingRestore = null

        retry()

        assertThat(pendingRestore).isEqualTo(9L to 2_700_000L)
    }

    @Test
    fun `a movie that never played still offers its saved position`() {
        openItem(ContentType.MOVIE)
        readyVersion = null
        // Left over from what played before.
        position.value = 50_000L

        retry()

        assertThat(pendingRestore).isNull()
        assertThat(startModes()).containsExactly(PlaybackStartMode.PROMPT)
    }

    @Test
    fun `a live channel is retried as before`() {
        openItem(ContentType.LIVE)
        position.value = 2_700_000L

        retry()

        assertThat(pendingRestore).isNull()
        assertThat(startModes()).containsExactly(PlaybackStartMode.PROMPT)
    }

    @Test
    fun `a retried replay seeks to where it was`() {
        openItem(ContentType.LIVE, catchUp = true)
        position.value = 2_700_000L

        retry()
        scope.testScheduler.advanceUntilIdle()

        verify(engine).seekTo(2_700_000L)
    }
}
