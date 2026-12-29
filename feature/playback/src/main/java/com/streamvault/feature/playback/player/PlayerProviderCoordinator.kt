package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.provider.PlaybackPlaylistRefreshCoordinator
import com.streamvault.domain.provider.PlaybackPlaylistRefreshOutcome
import com.streamvault.domain.provider.PlayerCredentialFailure
import com.streamvault.domain.repository.ProviderRepository
import javax.inject.Inject

/** Feature-owned provider access for playback, catch-up, and recovery decisions. */
class PlayerProviderCoordinator @Inject constructor(
    private val repository: ProviderRepository,
    private val playlistRefreshCoordinator: PlaybackPlaylistRefreshCoordinator
) {
    internal suspend fun getProvider(providerId: Long): LegacyProvider? =
        repository.getProvider(providerId)

    internal suspend fun isM3uProvider(providerId: Long): Boolean =
        providerId > 0L && repository.getProvider(providerId)?.type == ProviderType.M3U

    internal suspend fun refreshM3uPlaylistOnPlaybackFailure(
        providerId: Long,
        force: Boolean = false
    ): PlaybackPlaylistRefreshOutcome =
        playlistRefreshCoordinator.refreshM3uPlaylist(providerId, force)

    internal suspend fun buildCatchUpUrls(
        providerId: Long,
        streamId: Long,
        start: Long,
        end: Long
    ): Result<List<String>> = try {
        Result.success(repository.buildCatchUpUrls(providerId, streamId, start, end))
    } catch (error: PlayerCredentialFailure) {
        Result.error(error.message ?: "Stored provider credentials are unavailable.", error)
    }
}
