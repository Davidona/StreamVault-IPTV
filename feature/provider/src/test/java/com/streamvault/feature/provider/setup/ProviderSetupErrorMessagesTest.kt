package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.feature.provider.R
import org.junit.Test

class ProviderSetupErrorMessagesTest {
    @Test
    fun `xtream authentication failures use the credential guidance`() {
        val result = ValidateAndAddProviderResult.Error(
            message = "transport detail",
            exception = TestProviderSetupFailure(ProviderSetupFailureKind.AUTHENTICATION),
        )

        assertThat(ProviderSetupErrorMessages.xtream(fakeStringContext(), result))
            .isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `a stalker portal rejecting the login uses the credential guidance`() {
        val result = ValidateAndAddProviderResult.Error(
            message = "login rejected",
            exception = TestProviderSetupFailure(ProviderSetupFailureKind.AUTHENTICATION),
        )

        assertThat(ProviderSetupErrorMessages.stalker(fakeStringContext(), result))
            .isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `xtream request status preserves temporary server guidance`() {
        val result = ValidateAndAddProviderResult.Error(
            message = "HTTP 503",
            exception = TestProviderSetupFailure(
                kind = ProviderSetupFailureKind.REQUEST,
                statusCode = 503,
            ),
        )

        assertThat(ProviderSetupErrorMessages.xtream(fakeStringContext(), result))
            .isEqualTo(fakeString(R.string.setup_error_server_busy))
    }

    @Test
    fun `credential failures map to the localized re-enter message`() {
        val result = ValidateAndAddProviderResult.Error(
            message = "provider setup failed",
            exception = TestProviderSetupFailure(
                kind = ProviderSetupFailureKind.CREDENTIALS_UNREADABLE,
                message = "Re-enter these credentials.",
            ),
        )

        assertThat(ProviderSetupErrorMessages.jellyfin(fakeStringContext(), result))
            .isEqualTo(fakeString(R.string.setup_error_credentials_unreadable))
    }

    @Test
    fun `a playlist the server refused reports the status`() {
        val failure = object : IllegalStateException("HTTP 404"), com.streamvault.domain.provider.HttpStatusFailure {
            override val statusCode = 404
        }

        assertThat(ProviderSetupErrorMessages.syncFailure(fakeStringContext(), failure, ProviderType.M3U))
            .isEqualTo(fakeString(R.string.setup_error_server_refused, 404))
    }

    @Test
    fun `a playlist without entries is reported as unreadable`() {
        val failure = IllegalStateException("Playlist is empty or contains no supported entries")

        assertThat(ProviderSetupErrorMessages.syncFailure(fakeStringContext(), failure, ProviderType.M3U))
            .isEqualTo(fakeString(R.string.setup_error_unreadable_data))
    }

    private class TestProviderSetupFailure(
        override val kind: ProviderSetupFailureKind,
        override val statusCode: Int? = null,
        message: String = "fixture",
    ) : Exception(message), ProviderSetupFailure
}
