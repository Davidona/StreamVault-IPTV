package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import org.junit.Test

class PlayerPlaybackRecoverySupportTest {

    @Test
    fun `509 source error shows provider limit message`() {
        val error = PlayerError.SourceError(
            "Provider rejected playback, likely max connections or bandwidth limit (HTTP 509)."
        )

        assertThat(classifyPlaybackError(error)).isEqualTo(PlayerRecoveryType.SOURCE)
        assertThat(resolvePlaybackErrorMessage(error)).isEqualTo(UiMessage.of(R.string.player_recovery_http_509))
    }

    @Test
    fun `404 source error is explained as an unavailable stream resource`() {
        val error = PlayerError.SourceError("Stream resource not found (HTTP 404).")

        assertThat(classifyPlaybackError(error)).isEqualTo(PlayerRecoveryType.SOURCE)
        assertThat(resolvePlaybackErrorMessage(error)).isEqualTo(UiMessage.of(R.string.player_recovery_http_404))
    }

    @Test
    fun `typed reason drives classification even when the message is localized`() {
        val notFound = PlayerError.SourceError("Flux introuvable (HTTP 404).", PlayerErrorReason.NOT_FOUND)
        val timeout = PlayerError.NetworkError("Le délai de connexion a expiré.", PlayerErrorReason.TIMEOUT)
        val denied = PlayerError.NetworkError("Accès refusé.", PlayerErrorReason.ACCESS_DENIED)

        assertThat(resolvePlaybackErrorMessage(notFound)).isEqualTo(UiMessage.of(R.string.player_recovery_http_404))
        assertThat(classifyPlaybackError(timeout)).isEqualTo(PlayerRecoveryType.BUFFER_TIMEOUT)
        assertThat(classifyPlaybackError(denied)).isEqualTo(PlayerRecoveryType.SOURCE)
        assertThat(resolvePlaybackErrorMessage(denied)).isEqualTo(UiMessage.of(R.string.player_recovery_provider_rejected))
    }

    @Test
    fun `unknown error without text falls back to the localized unknown message`() {
        assertThat(resolvePlaybackErrorMessage(PlayerError.UnknownError("")))
            .isEqualTo(UiMessage.of(R.string.player_error_unknown))
        assertThat(resolvePlaybackErrorMessage(PlayerError.UnknownError("Boom")))
            .isEqualTo(UiMessage.raw("Boom"))
    }

    @Test
    fun `live provider auth retry is limited to managed IPTV providers`() {
        assertThat(shouldAttemptProviderAuthRetry(ProviderType.XTREAM_CODES, ContentType.LIVE)).isTrue()
        assertThat(shouldAttemptProviderAuthRetry(ProviderType.STALKER_PORTAL, ContentType.LIVE)).isTrue()
        assertThat(shouldAttemptProviderAuthRetry(ProviderType.M3U, ContentType.LIVE)).isFalse()
    }

    @Test
    fun `provider auth retry does not run for non-live playback`() {
        assertThat(shouldAttemptProviderAuthRetry(ProviderType.XTREAM_CODES, ContentType.MOVIE)).isFalse()
        assertThat(shouldAttemptProviderAuthRetry(ProviderType.STALKER_PORTAL, ContentType.SERIES_EPISODE)).isFalse()
    }

    @Test
    fun `live preload cools down after provider connection errors`() {
        assertThat(shouldCooldownLivePreloadAfterError("HTTP 403 Forbidden")).isTrue()
        assertThat(shouldCooldownLivePreloadAfterError("Provider rejected playback, likely max connections or bandwidth limit (HTTP 509).")).isTrue()
        assertThat(shouldCooldownLivePreloadAfterError("Too many connections")).isTrue()
    }

    @Test
    fun `live preload does not cool down after generic decoder error`() {
        assertThat(shouldCooldownLivePreloadAfterError("Decoder initialization failed")).isFalse()
    }
}
