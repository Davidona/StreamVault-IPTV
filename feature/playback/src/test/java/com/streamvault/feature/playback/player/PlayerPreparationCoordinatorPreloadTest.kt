package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.feature.playback.api.PlaybackStreamPreparer
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerPreparationCoordinatorPreloadTest {

    @Test
    fun `preload preparation preserves prepared stream without touching foreground engine`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val engine = mock<PlayerEngine>()
        val input = StreamInfo(
            url = "https://example.com/logical.m3u8",
            playbackContentKind = PlaybackContentKind.ON_DEMAND
        )
        val prepared = StreamInfo(
            url = "https://cdn.example.com/prepared.m3u8",
            headers = mapOf("Authorization" to "Bearer redacted")
        )
        whenever(preparer.prepare(input)).thenReturn(Result.success(prepared))
        val coordinator = PlayerPreparationCoordinator(
            streamPreparer = preparer,
            playerPreferencesCoordinator = mock(),
            providerRepository = mock<ProviderRepository>(),
            okHttpClient = OkHttpClient(),
            playerEngineCoordinator = PlayerEngineCoordinator(engine),
            playerContentResolver = mock()
        )

        val result = coordinator.prepareStreamForPreload(input)

        assertThat(result).isEqualTo(prepared.copy(playbackContentKind = PlaybackContentKind.ON_DEMAND))
        verify(engine, never()).prepare(any())
        verify(engine, never()).setMuted(any())
    }

    @Test
    fun `expired preload stream is rejected before provider preparation`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val input = StreamInfo(
            url = "https://example.com/expired.mp4",
            expirationTime = System.currentTimeMillis() - 1L
        )
        val coordinator = PlayerPreparationCoordinator(
            streamPreparer = preparer,
            playerPreferencesCoordinator = mock(),
            providerRepository = mock<ProviderRepository>(),
            okHttpClient = OkHttpClient(),
            playerEngineCoordinator = PlayerEngineCoordinator(mock()),
            playerContentResolver = mock()
        )

        assertThat(coordinator.prepareStreamForPreload(input)).isNull()
        verify(preparer, never()).prepare(any())
    }

    @Test
    fun `preload never starts a torrent`() = runTest {
        val preparer = mock<PlaybackStreamPreparer>()
        val coordinator = PlayerPreparationCoordinator(
            streamPreparer = preparer,
            playerPreferencesCoordinator = mock(),
            providerRepository = mock<ProviderRepository>(),
            okHttpClient = OkHttpClient(),
            playerEngineCoordinator = PlayerEngineCoordinator(mock()),
            playerContentResolver = mock()
        )
        val magnet = StreamInfo(url = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567")

        assertThat(coordinator.prepareStreamForPreload(magnet)).isNull()
        verify(preparer, never()).prepare(any())
    }

    @Test
    fun `held stream is released early only when the player moves to something unrelated`() {
        val pack = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        val local = "http://127.0.0.1:4000/stream/token"

        assertThat(releasesBeforePreparing(null, null, pack)).isFalse()
        // Retry or quality change on the same item.
        assertThat(releasesBeforePreparing("$pack&so=1", local, "$pack&so=1")).isFalse()
        assertThat(releasesBeforePreparing("$pack&so=1", local, local)).isFalse()
        // Another episode of the same season pack switches files inside the running torrent.
        assertThat(releasesBeforePreparing("$pack&so=1", local, "$pack&so=2")).isFalse()
        assertThat(releasesBeforePreparing(pack, local, "magnet:?xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff"))
            .isTrue()
        assertThat(releasesBeforePreparing(pack, local, "https://example.com/movie.mp4")).isTrue()
        // A stream that is not a torrent is released only once its successor is ready.
        assertThat(releasesBeforePreparing("https://example.com/a.ts", "https://example.com/a.ts", pack)).isFalse()
    }
}
