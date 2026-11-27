package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.feature.provider.R
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Test

class ProviderSetupErrorMessagesCoverageTest {
    private val context = fakeStringContext()

    private fun error(message: String = "boom", cause: Throwable? = null) =
        ValidateAndAddProviderResult.Error(message = message, exception = cause)

    private fun failure(kind: ProviderSetupFailureKind, status: Int? = null, message: String = "fixture") =
        Failure(kind, status, message)

    @Test
    fun `xtream login sync prefix maps to localized playlist message`() {
        val result = error("Provider login succeeded, but initial sync failed: 500")

        assertThat(ProviderSetupErrorMessages.xtream(context, result))
            .isEqualTo(fakeString(R.string.setup_error_login_sync_playlist))
    }

    @Test
    fun `xtream prefix match ignores case`() {
        val result = error("PROVIDER LOGIN SUCCEEDED, BUT INITIAL SYNC FAILED")

        assertThat(ProviderSetupErrorMessages.xtream(context, result))
            .isEqualTo(fakeString(R.string.setup_error_login_sync_playlist))
    }

    @Test
    fun `xtream tls failures map to untrusted certificate message`() {
        val result = error(cause = RuntimeException("wrap", SSLHandshakeException("bad cert")))

        assertThat(ProviderSetupErrorMessages.xtream(context, result))
            .isEqualTo(fakeString(R.string.setup_error_tls_untrusted))
    }

    @Test
    fun `xtream busy status codes`() {
        for (status in listOf(403, 408, 429, 500, 502, 599)) {
            val result = error(cause = failure(ProviderSetupFailureKind.REQUEST, status))
            assertThat(ProviderSetupErrorMessages.xtream(context, result))
                .isEqualTo(fakeString(R.string.setup_error_server_busy))
        }
    }

    @Test
    fun `xtream 401 is a login failure`() {
        val result = error(cause = failure(ProviderSetupFailureKind.REQUEST, 401))

        assertThat(ProviderSetupErrorMessages.xtream(context, result))
            .isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `xtream unmapped request status falls back to raw message`() {
        val result = error(message = "HTTP 404", cause = failure(ProviderSetupFailureKind.REQUEST, 404))

        assertThat(ProviderSetupErrorMessages.xtream(context, result)).isEqualTo("HTTP 404")
    }

    @Test
    fun `xtream network causes map to cannot reach server`() {
        val causes = listOf(
            SocketTimeoutException("t"),
            UnknownHostException("h"),
            ConnectException("c"),
            RuntimeException("outer", ConnectException("inner"))
        )
        for (cause in causes) {
            assertThat(ProviderSetupErrorMessages.xtream(context, error(cause = cause)))
                .isEqualTo(fakeString(R.string.setup_error_cannot_reach_server))
        }
        assertThat(
            ProviderSetupErrorMessages.xtream(context, error(cause = failure(ProviderSetupFailureKind.NETWORK)))
        ).isEqualTo(fakeString(R.string.setup_error_cannot_reach_server))
    }

    @Test
    fun `xtream response too large and parsing have dedicated messages`() {
        assertThat(
            ProviderSetupErrorMessages.xtream(context, error(cause = failure(ProviderSetupFailureKind.RESPONSE_TOO_LARGE)))
        ).isEqualTo(fakeString(R.string.setup_error_response_too_large))
        assertThat(
            ProviderSetupErrorMessages.xtream(context, error(cause = failure(ProviderSetupFailureKind.PARSING)))
        ).isEqualTo(fakeString(R.string.setup_error_unreadable_data))
    }

    @Test
    fun `xtream failure found deep in the cause chain`() {
        val deep = RuntimeException("a", IllegalStateException("b", failure(ProviderSetupFailureKind.AUTHENTICATION)))

        assertThat(ProviderSetupErrorMessages.xtream(context, error(cause = deep)))
            .isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `xtream null exception returns the raw message`() {
        assertThat(ProviderSetupErrorMessages.xtream(context, error(message = "plain"))).isEqualTo("plain")
    }

    @Test
    fun `m3u sync failure prefix wins and other errors reuse xtream mapping`() {
        assertThat(
            ProviderSetupErrorMessages.m3u(context, error("Playlist saved, but initial sync failed: x"))
        ).isEqualTo(fakeString(R.string.setup_error_playlist_sync_content))
        assertThat(
            ProviderSetupErrorMessages.m3u(context, error(cause = failure(ProviderSetupFailureKind.AUTHENTICATION)))
        ).isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `stalker maps known portal diagnostics`() {
        val cases = mapOf(
            "Portal requires account credentials" to R.string.setup_error_stalker_credentials_required,
            "Portal partially accepted MAC identity" to R.string.setup_error_stalker_mac_partial,
            "needs stricter MAG emulation" to R.string.setup_error_stalker_strict_mag,
            "retry with legacy MAG recipe" to R.string.setup_error_stalker_legacy_retry,
            "Recipe failed, rediscovery attempted" to R.string.setup_error_stalker_recipe_failed,
            "unsupported portal profile" to R.string.setup_error_stalker_profile_unsupported,
            "no working recipe succeeded" to R.string.setup_error_stalker_no_recipe,
            "Provider login succeeded, but initial sync failed" to R.string.setup_error_login_sync_channels
        )
        for ((message, res) in cases) {
            assertThat(ProviderSetupErrorMessages.stalker(context, error(message)))
                .isEqualTo(fakeString(res))
        }
    }

    @Test
    fun `stalker network failure says portal not server`() {
        assertThat(ProviderSetupErrorMessages.stalker(context, error(cause = UnknownHostException("x"))))
            .isEqualTo(fakeString(R.string.setup_error_cannot_reach_portal))
    }

    @Test
    fun `stalker credential failure keeps its own message`() {
        val result = error(cause = failure(ProviderSetupFailureKind.CREDENTIALS_UNREADABLE, message = "Re-enter"))

        assertThat(ProviderSetupErrorMessages.stalker(context, result)).isEqualTo("Re-enter")
    }

    @Test
    fun `jellyfin login sync tls and network mappings`() {
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error("Provider login succeeded, but initial sync failed"))
        ).isEqualTo(fakeString(R.string.setup_error_login_sync_jellyfin))
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = SSLHandshakeException("x")))
        ).isEqualTo(fakeString(R.string.setup_error_tls_untrusted))
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = SocketTimeoutException("x")))
        ).isEqualTo(fakeString(R.string.setup_error_cannot_reach_server))
        assertThat(ProviderSetupErrorMessages.jellyfin(context, error("other"))).isEqualTo("other")
    }

    private class Failure(
        override val kind: ProviderSetupFailureKind,
        override val statusCode: Int?,
        message: String
    ) : Exception(message), ProviderSetupFailure
}
