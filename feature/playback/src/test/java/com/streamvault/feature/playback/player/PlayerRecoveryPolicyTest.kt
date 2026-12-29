package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import org.junit.Test

class PlayerRecoveryPolicyTest {

    @Test
    fun `recovery actions preserve retry alternate previous and guide order`() {
        assertThat(
            PlayerRecoveryPolicy.buildActions(
                hasAlternateStream = true,
                hasLastChannel = true,
                shouldOfferGuide = true
            )
        ).containsExactly(
            PlayerNoticeAction.RETRY,
            PlayerNoticeAction.ALTERNATE_STREAM,
            PlayerNoticeAction.LAST_CHANNEL,
            PlayerNoticeAction.OPEN_GUIDE
        ).inOrder()
    }

    @Test
    fun `provider auth retry only applies to live Xtream and Stalker sessions`() {
        assertThat(
            PlayerRecoveryPolicy.shouldAttemptProviderAuthRetry(
                ProviderType.XTREAM_CODES,
                ContentType.LIVE
            )
        ).isTrue()
        assertThat(
            PlayerRecoveryPolicy.shouldAttemptProviderAuthRetry(
                ProviderType.M3U,
                ContentType.LIVE
            )
        ).isFalse()
        assertThat(
            PlayerRecoveryPolicy.shouldAttemptProviderAuthRetry(
                ProviderType.XTREAM_CODES,
                ContentType.MOVIE
            )
        ).isFalse()
    }

    @Test
    fun `provider limit messages disable preload`() {
        assertThat(PlayerRecoveryPolicy.shouldCooldownLivePreloadAfterError("HTTP 429"))
            .isTrue()
        assertThat(PlayerRecoveryPolicy.shouldCooldownLivePreloadAfterError("decoder failed"))
            .isFalse()
    }

    @Test
    fun `M3U playlist refresh only handles auth and not-found playback errors`() {
        val forbidden = PlayerError.NetworkError("Access denied (HTTP 403).", PlayerErrorReason.ACCESS_DENIED)
        val notFound = PlayerError.SourceError("Stream resource not found (HTTP 404).", PlayerErrorReason.NOT_FOUND)
        val network = PlayerError.NetworkError("Network error.", PlayerErrorReason.NETWORK)

        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.M3U, forbidden)).isTrue()
        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.M3U, notFound)).isTrue()
        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.M3U, network)).isFalse()
        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.XTREAM_CODES, forbidden)).isFalse()
        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.STALKER_PORTAL, forbidden)).isFalse()
        assertThat(PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(ProviderType.JELLYFIN, notFound)).isFalse()
    }
}
