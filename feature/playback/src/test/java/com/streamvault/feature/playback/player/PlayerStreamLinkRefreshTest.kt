package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.FailedPlaybackLinks
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** The new link the engine asks for before it retries a failed stream. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStreamLinkRefreshTest {

    private val failed = StreamInfo(url = "http://portal.test/used")
    private var resolved: StreamInfo? = StreamInfo(url = "http://portal.test/new")
    private var resolveCount = 0
    private var sessionVersion = 3L
    private var onResolve: () -> Unit = {}
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val engine: PlayerEngine = mock {
        on { isPlaying } doReturn MutableStateFlow(true)
    }

    private val viewModel: PlayerViewModel = Mockito.mock(PlayerViewModel::class.java) { call ->
        val name = call.method.name
        when {
            name.startsWith("playbackSessionScope") -> scope
            name.startsWith("isActivePlaybackSession") -> call.arguments[0] == sessionVersion
            name.startsWith("resolvePlaybackStreamInfo") -> {
                resolveCount++
                onResolve()
                resolved
            }
            else -> Mockito.RETURNS_DEFAULTS.answer(call)
        }
    }.also { viewModel ->
        whenever(viewModel.episodeSourceState).thenReturn(PlayerEpisodeSourceState())
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.prepareRequestVersion).thenAnswer { sessionVersion }
        whenever(viewModel.readySideEffectsRequestVersion).thenReturn(3L)
        whenever(viewModel.currentResolvedStreamInfo).thenReturn(failed)
        whenever(viewModel.currentContentType).thenReturn(ContentType.LIVE)
        whenever(viewModel.currentContentId).thenReturn(9L)
        whenever(viewModel.currentProviderId).thenReturn(1L)
        whenever(viewModel.currentTitle).thenReturn("Title")
        whenever(viewModel.isCatchUpPlayback).thenReturn(MutableStateFlow(false))
        whenever(viewModel.castConnectionState).thenReturn(MutableStateFlow(CastConnectionState.DISCONNECTED))
        val preparation: PlayerPreparationCoordinator = mock {
            onBlocking { prepareStreamForPreload(any()) }.thenAnswer { it.getArgument<StreamInfo>(0) }
        }
        whenever(viewModel.playerPreparationCoordinator).thenReturn(preparation)
        val contentResolver: PlayerContentResolver = mock {
            onBlocking { withReplayMetadata(any(), any()) }.thenAnswer { it.getArgument<StreamInfo>(1) }
        }
        whenever(viewModel.playerContentResolver).thenReturn(contentResolver)
    }

    private fun open(logicalUrl: String) = whenever(viewModel.currentStreamUrl).thenReturn(logicalUrl)

    @Test
    fun `a portal item gets a new link and reports the used one`() = runTest {
        open("stalker://1/live/9")

        assertThat(viewModel.refreshStreamLink(failed)).isEqualTo(resolved)

        verify(viewModel).currentResolvedPlaybackUrl = "http://portal.test/new"
        verify(viewModel).currentResolvedStreamInfo = resolved
        assertThat(FailedPlaybackLinks.consume(failed.url)).isTrue()
    }

    @Test
    fun `an ordinary link is not asked for`() = runTest {
        for (url in listOf("xtream://1/live/9", "http://example.test/live/9.ts")) {
            open(url)
            assertThat(viewModel.refreshStreamLink(failed)).isNull()
        }
        assertThat(resolveCount).isEqualTo(0)
    }

    @Test
    fun `a failed request keeps the old link`() = runTest {
        open("stalker://1/live/9")
        resolved = null

        assertThat(viewModel.refreshStreamLink(failed)).isNull()

        verify(viewModel, never()).currentResolvedStreamInfo = any()
    }

    @Test
    fun `a link for a channel left meanwhile is dropped`() = runTest {
        open("stalker://1/live/9")
        onResolve = { sessionVersion = 4L }

        assertThat(viewModel.refreshStreamLink(failed)).isNull()

        verify(viewModel, never()).currentResolvedStreamInfo = any()
    }

    @Test
    fun `a replay stays a replay`() = runTest {
        open("stalker://1/archive/9")
        whenever(viewModel.isCatchUpPlayback).thenReturn(MutableStateFlow(true))

        val fresh = viewModel.refreshStreamLink(failed)

        assertThat(fresh?.playbackContentKind).isEqualTo(PlaybackContentKind.CATCH_UP)
    }

    @Test
    fun `token renewal follows the expiry of the new link`() = runTest {
        open("stalker://1/live/9")
        resolved = StreamInfo(url = "http://portal.test/new", expirationTime = System.currentTimeMillis() + 3_600_000L)

        viewModel.refreshStreamLink(failed)
        scope.advanceTimeBy(60_000L)
        assertThat(resolveCount).isEqualTo(1)
        // Renewal is due a minute before the new link runs out.
        whenever(viewModel.currentResolvedStreamInfo).thenReturn(resolved)
        scope.advanceTimeBy(3_600_000L)

        assertThat(resolveCount).isAtLeast(2)
    }
}
