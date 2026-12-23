package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.feature.playback.api.PlaybackStreamPreparer
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerPreparationCoordinatorReleaseTest {

    @Test
    fun `moving to another torrent releases the previous one and a re-prepare does not`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val first = StreamInfo(url = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567")
        val second = StreamInfo(url = "magnet:?xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff")
        val firstLocal = StreamInfo(url = "http://127.0.0.1:4000/stream/first")
        val secondLocal = StreamInfo(url = "http://127.0.0.1:4000/stream/second")
        whenever(preparer.prepare(first)).thenReturn(Result.success(firstLocal))
        whenever(preparer.prepare(second)).thenReturn(Result.success(secondLocal))
        whenever(preparer.prepare(secondLocal)).thenReturn(Result.success(secondLocal))
        val coordinator = coordinator(preparer)

        coordinator.prepare(request(first)) { true }
        verify(preparer, never()).stop(any())

        coordinator.prepare(request(second)) { true }
        verify(preparer).stop(firstLocal)

        coordinator.prepare(request(secondLocal)) { true }
        verify(preparer, never()).stop(secondLocal)

        coordinator.stopPlayback(secondLocal)
        verify(preparer, times(1)).stop(secondLocal)
    }

    @Test
    fun `a stream taken over from a preview is released on the next channel`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val previewStream = StreamInfo(url = "http://127.0.0.1:4000/preview")
        val next = StreamInfo(url = "http://provider.example/next.ts")
        whenever(preparer.prepare(next)).thenReturn(Result.success(next))
        val coordinator = coordinator(preparer)

        coordinator.adoptStream(previewStream)
        coordinator.prepare(request(next)) { true }

        verify(preparer).stop(previewStream)
    }

    @Test
    fun `a stream the preview takes back is not stopped`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val previewStream = StreamInfo(url = "http://127.0.0.1:4000/preview")
        val coordinator = coordinator(preparer)

        coordinator.adoptStream(previewStream)
        coordinator.handBack(previewStream)
        coordinator.stopPlayback(null)

        verify(preparer, never()).stop(any())
    }

    private fun request(streamInfo: StreamInfo) = PlayerPreparationCoordinator.Request(
        streamInfo = streamInfo,
        contentType = ContentType.MOVIE,
        providerId = 0L,
        currentStreamUrl = null,
        probePassedPlaybackKeys = emptySet(),
        probeBeforePlayback = false,
        audioVideoOffsetMs = 0
    )

    private fun coordinator(preparer: PlaybackStreamPreparer): PlayerPreparationCoordinator {
        val preferences = mock<PlayerPreferences>().apply {
            whenever(playerMuted).thenReturn(flowOf(false))
            whenever(playerPlaybackSpeed).thenReturn(flowOf(1f))
            whenever(preferredAudioLanguage).thenReturn(flowOf(null))
            whenever(pinnedSubtitleLanguages).thenReturn(flowOf(emptyList()))
            whenever(appLanguage).thenReturn(flowOf("en"))
            whenever(playerWifiMaxVideoHeight).thenReturn(flowOf(null))
            whenever(playerEthernetMaxVideoHeight).thenReturn(flowOf(null))
            whenever(playerSurfaceMode).thenReturn(flowOf(PlayerSurfaceMode.AUTO))
            whenever(playerPlaybackBufferMode).thenReturn(flowOf(PlaybackBufferMode.AUTO))
            whenever(playerVodHttpProtocolMode).thenReturn(flowOf(VodHttpProtocolMode.COMPATIBILITY_HTTP1))
            whenever(playerFastRetryOnTransientFailures).thenReturn(flowOf(false))
            whenever(playerAudioVideoSyncEnabled).thenReturn(flowOf(false))
            whenever(playbackQualityPreferences).thenReturn(flowOf(PlaybackQualityPreferences()))
        }
        return PlayerPreparationCoordinator(
            streamPreparer = preparer,
            playerPreferencesCoordinator = PlayerPreferencesCoordinator(preferences),
            providerRepository = mock<ProviderRepository>(),
            okHttpClient = OkHttpClient(),
            playerEngineCoordinator = PlayerEngineCoordinator(mock<PlayerEngine>()),
            playerContentResolver = mock()
        )
    }
}
