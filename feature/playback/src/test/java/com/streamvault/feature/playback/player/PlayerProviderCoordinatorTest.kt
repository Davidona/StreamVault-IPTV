package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.provider.PlaybackPlaylistRefreshCoordinator
import com.streamvault.domain.provider.PlaybackPlaylistRefreshGate
import com.streamvault.domain.provider.PlaybackPlaylistRefreshOutcome
import com.streamvault.domain.provider.PlayerCredentialFailure
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerProviderCoordinatorTest {

    @Test
    fun `catch-up credential failures become domain errors`() = runTest {
        val repository = mock<ProviderRepository>()
        whenever(repository.buildCatchUpUrls(any(), any(), any(), any()))
            .thenThrow(PlayerCredentialFailure("credentials unavailable"))

        val result = coordinator(repository).buildCatchUpUrls(1L, 2L, 3L, 4L)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo("credentials unavailable")
    }

    @Test
    fun `catch-up urls remain domain successes`() = runTest {
        val repository = mock<ProviderRepository>()
        whenever(repository.buildCatchUpUrls(any(), any(), any(), any()))
            .thenReturn(listOf("https://example.test/catchup"))

        val result = coordinator(repository).buildCatchUpUrls(1L, 2L, 3L, 4L)

        assertThat(result).isEqualTo(Result.Success(listOf("https://example.test/catchup")))
    }

    @Test
    fun `M3U playback failure refreshes the provider playlist once`() = runTest {
        val repository = mock<ProviderRepository>()
        whenever(repository.getProvider(7L)).thenReturn(provider(ProviderType.M3U))
        whenever(repository.refreshPlaylistForPlaybackFailure(7L)).thenReturn(Result.success(Unit))

        val outcome = coordinator(repository).refreshM3uPlaylistOnPlaybackFailure(7L)

        assertThat(outcome).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        verify(repository).refreshPlaylistForPlaybackFailure(7L)
    }

    @Test
    fun `non-M3U provider playback failures never refresh a playlist`() = runTest {
        val repository = mock<ProviderRepository>()
        whenever(repository.getProvider(7L)).thenReturn(provider(ProviderType.XTREAM_CODES))

        val outcome = coordinator(repository).refreshM3uPlaylistOnPlaybackFailure(7L)

        assertThat(outcome).isEqualTo(PlaybackPlaylistRefreshOutcome.NOT_APPLICABLE)
        verify(repository, never()).refreshPlaylistForPlaybackFailure(any())
    }

    private fun provider(type: ProviderType) = LegacyProvider(
        id = 7L,
        name = "Provider",
        type = type,
        serverUrl = "https://example.test"
    )

    private fun coordinator(repository: ProviderRepository) = PlayerProviderCoordinator(
        repository,
        PlaybackPlaylistRefreshCoordinator(repository, PlaybackPlaylistRefreshGate())
    )
}
