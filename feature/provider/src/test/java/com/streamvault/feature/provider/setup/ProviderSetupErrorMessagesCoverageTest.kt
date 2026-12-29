package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputField
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.ProviderSetupDetail
import com.streamvault.domain.provider.ProviderSetupDetailException
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.ProviderSetupStep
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
        val result = error("sync failed", syncFailed())

        assertThat(ProviderSetupErrorMessages.xtream(context, result))
            .isEqualTo(fakeString(R.string.setup_error_login_sync_playlist))
    }

    @Test
    fun `an M3U link that is a stream is named even behind the saved provider wrapper`() {
        val cause = ProviderSetupDetailException(
            ProviderSetupDetail.INITIAL_SYNC_FAILED,
            "sync failed",
            ProviderSetupDetailException(ProviderSetupDetail.M3U_LINK_IS_STREAM, "stream")
        )

        assertThat(ProviderSetupErrorMessages.m3u(context, error("sync failed", cause)))
            .isEqualTo(fakeString(R.string.setup_error_m3u_link_is_stream))
        assertThat(ProviderSetupErrorMessages.syncFailure(context, cause, ProviderType.M3U))
            .isEqualTo(fakeString(R.string.setup_error_m3u_link_is_stream))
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
    fun `xtream unmapped request status falls back to the generic localized message`() {
        val result = error(message = "HTTP 404", cause = failure(ProviderSetupFailureKind.REQUEST, 404))

        assertThat(ProviderSetupErrorMessages.xtream(context, result)).isEqualTo(fakeString(R.string.setup_error_generic))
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
    fun `xtream unknown error maps to the generic localized message not raw text`() {
        assertThat(ProviderSetupErrorMessages.xtream(context, error(message = "plain")))
            .isEqualTo(fakeString(R.string.setup_error_generic))
    }

    @Test
    fun `m3u sync failure prefix wins and other errors reuse xtream mapping`() {
        assertThat(
            ProviderSetupErrorMessages.m3u(context, error("x", syncFailed()))
        ).isEqualTo(fakeString(R.string.setup_error_playlist_sync_content))
        assertThat(
            ProviderSetupErrorMessages.m3u(context, error(cause = failure(ProviderSetupFailureKind.AUTHENTICATION)))
        ).isEqualTo(fakeString(R.string.setup_error_login_failed))
    }

    @Test
    fun `stalker maps known portal diagnostics`() {
        val cases = mapOf(
            ProviderSetupDetail.STALKER_CREDENTIALS_REQUIRED to R.string.setup_error_stalker_credentials_required,
            ProviderSetupDetail.STALKER_MAC_PARTIAL to R.string.setup_error_stalker_mac_partial,
            ProviderSetupDetail.STALKER_STRICT_MAG to R.string.setup_error_stalker_strict_mag,
            ProviderSetupDetail.STALKER_LEGACY_RETRY to R.string.setup_error_stalker_legacy_retry,
            ProviderSetupDetail.STALKER_RECIPE_REDISCOVERY to R.string.setup_error_stalker_recipe_failed,
            ProviderSetupDetail.STALKER_PROFILE_UNSUPPORTED to R.string.setup_error_stalker_profile_unsupported,
            ProviderSetupDetail.STALKER_NO_RECIPE to R.string.setup_error_stalker_no_recipe,
            ProviderSetupDetail.INITIAL_SYNC_FAILED to R.string.setup_error_login_sync_channels
        )
        for ((detail, res) in cases) {
            // Message text is deliberately unrelated: control flow must key on the typed detail.
            val result = error("unrelated english text", ProviderSetupDetailException(detail, "x"))
            assertThat(ProviderSetupErrorMessages.stalker(context, result)).isEqualTo(fakeString(res))
        }
        assertThat(ProviderSetupErrorMessages.stalker(context, error("Portal requires account credentials")))
            .isEqualTo(fakeString(R.string.setup_error_generic))
    }

    @Test
    fun `stalker network failure says portal not server`() {
        assertThat(ProviderSetupErrorMessages.stalker(context, error(cause = UnknownHostException("x"))))
            .isEqualTo(fakeString(R.string.setup_error_cannot_reach_portal))
    }

    @Test
    fun `stalker credential failure maps to the localized message`() {
        val result = error(cause = failure(ProviderSetupFailureKind.CREDENTIALS_UNREADABLE, message = "Re-enter"))

        assertThat(ProviderSetupErrorMessages.stalker(context, result))
            .isEqualTo(fakeString(R.string.setup_error_credentials_unreadable))
    }

    @Test
    fun `jellyfin login sync tls and network mappings`() {
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error("x", syncFailed()))
        ).isEqualTo(fakeString(R.string.setup_error_login_sync_jellyfin))
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = SSLHandshakeException("x")))
        ).isEqualTo(fakeString(R.string.setup_error_tls_untrusted))
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = SocketTimeoutException("x")))
        ).isEqualTo(fakeString(R.string.setup_error_cannot_reach_server))
        assertThat(ProviderSetupErrorMessages.jellyfin(context, error("other")))
            .isEqualTo(fakeString(R.string.setup_error_generic))
    }

    @Test
    fun `typed input errors are localized for every provider type`() {
        val input = ProviderInputError(ProviderInputIssue.DUPLICATE_M3U_PROVIDER)
        val result = error("A playlist provider with this URL already exists.", input.toException())
        val expected = fakeString(R.string.setup_input_duplicate_playlist)

        assertThat(ProviderSetupErrorMessages.xtream(context, result)).isEqualTo(expected)
        assertThat(ProviderSetupErrorMessages.m3u(context, result)).isEqualTo(expected)
        assertThat(ProviderSetupErrorMessages.stalker(context, result)).isEqualTo(expected)
        assertThat(ProviderSetupErrorMessages.jellyfin(context, result)).isEqualTo(expected)
    }

    @Test
    fun `every input issue maps to a string without throwing`() {
        ProviderInputIssue.values().forEach { issue ->
            val message = ProviderInputMessages.format(
                context,
                ProviderInputError(issue, listOf("a", "b"), ProviderInputField.DEVICE_ID, ProviderInputError(ProviderInputIssue.HEADERS_FORMAT))
            )
            assertThat(message).startsWith("res:")
        }
    }

    @Test
    fun `validation error without a typed issue falls back to the generic message`() {
        assertThat(ProviderInputMessages.format(context, ValidateAndAddProviderResult.ValidationError("english")))
            .isEqualTo(fakeString(R.string.setup_error_generic))
    }

    @Test
    fun `progress steps map to localized strings and sync text passes through`() {
        ProviderSetupStep.values().forEach { step ->
            assertThat(ProviderSetupProgressMessages.format(context, ProviderSetupProgress.Step(step, "arg")))
                .startsWith("res:")
        }
        assertThat(ProviderSetupProgressMessages.format(context, ProviderSetupProgress.Step(ProviderSetupStep.TRYING_PROFILE, "MAG250")))
            .isEqualTo(fakeString(R.string.setup_progress_trying_profile, "MAG250"))
        assertThat(ProviderSetupProgressMessages.format(context, ProviderSetupProgress.Sync("Syncing")))
            .isEqualTo("Syncing")
    }

    private fun syncFailed() = ProviderSetupDetailException(ProviderSetupDetail.INITIAL_SYNC_FAILED, "x")

    private class Failure(
        override val kind: ProviderSetupFailureKind,
        override val statusCode: Int?,
        message: String
    ) : Exception(message), ProviderSetupFailure

    @Test
    fun `jellyfin bad credentials and busy server map to specific messages`() {
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = failure(ProviderSetupFailureKind.AUTHENTICATION, 401)))
        ).isEqualTo(fakeString(R.string.setup_error_login_failed))
        for (status in listOf(403, 429, 503)) {
            assertThat(
                ProviderSetupErrorMessages.jellyfin(context, error(cause = failure(ProviderSetupFailureKind.REQUEST, status)))
            ).isEqualTo(fakeString(R.string.setup_error_server_busy))
        }
        assertThat(
            ProviderSetupErrorMessages.jellyfin(context, error(cause = failure(ProviderSetupFailureKind.REQUEST, 404)))
        ).isEqualTo(fakeString(R.string.setup_error_generic))
    }

    @Test
    fun `sync progress codes map to localized text and unknown text falls back`() {
        val raw = com.streamvault.domain.sync.SyncMessages.encode(
            com.streamvault.domain.sync.SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT,
            com.streamvault.domain.sync.SyncMessages.SECTION_LIVE, 2, 9,
        )
        val formatted = SyncMessageFormatter.format(context, raw)
        assertThat(formatted).isEqualTo(
            fakeString(
                R.string.setup_sync_downloading_by_category_count,
                fakeString(R.string.setup_sync_section_live), "2", "9",
            )
        )
        assertThat(SyncMessageFormatter.format(context, "plain old text")).isEqualTo("plain old text")
        // Warning codes are not progress lines; they fall back to English diagnostics.
        val warning = com.streamvault.domain.sync.SyncMessages.encode(
            com.streamvault.domain.sync.SyncMessageCode.WARN_EPG_ZERO_PROGRAMS
        )
        assertThat(SyncMessageFormatter.format(context, warning))
            .isEqualTo("EPG imported zero programs; live guide may require provider fallback.")
    }

    @Test
    fun `xtream live and index progress is localized`() {
        val count = com.streamvault.domain.sync.SyncMessages.encode(
            com.streamvault.domain.sync.SyncMessageCode.PROGRESS_LOADING_LIVE_TV_COUNT, 7,
        )
        assertThat(SyncMessageFormatter.format(context, count))
            .isEqualTo(fakeString(R.string.setup_sync_loading_live_tv_count, "7"))
        val indexing = com.streamvault.domain.sync.SyncMessages.encode(
            com.streamvault.domain.sync.SyncMessageCode.PROGRESS_INDEXING_CATEGORY,
            com.streamvault.domain.sync.SyncMessages.SECTION_MOVIES, "Drama",
        )
        assertThat(SyncMessageFormatter.format(context, indexing)).isEqualTo(
            fakeString(
                R.string.setup_sync_indexing_section_category,
                fakeString(R.string.setup_sync_section_movies), "Drama",
            )
        )
    }

    @Test
    fun `every progress code has a localized mapping`() {
        com.streamvault.domain.sync.SyncMessageCode.entries
            .filter { it.name.startsWith("PROGRESS_") }
            .forEach { code ->
                val raw = com.streamvault.domain.sync.SyncMessages.encode(code, "MOVIES", "1", "2")
                assertThat(SyncMessageFormatter.format(context, raw)).isNotEqualTo(
                    com.streamvault.domain.sync.SyncMessages.english(raw)
                )
            }
    }

    @Test
    fun `backup sections failures and issues are localized`() {
        com.streamvault.domain.manager.BackupSection.entries.forEach { section ->
            assertThat(BackupImportMessages.section(context, section.english)).isNotEqualTo(section.english)
        }
        val failure = com.streamvault.domain.manager.BackupSections.failure(
            com.streamvault.domain.manager.BackupSection.PREFERENCES,
            com.streamvault.domain.manager.BackupFailureReason.RESTORE_FAILED,
            "DataStore unavailable",
        )
        assertThat(BackupImportMessages.failure(context, failure)).doesNotContain("DataStore unavailable")
        assertThat(BackupImportMessages.failure(context, "Providers")).isNotEqualTo("Providers")
        com.streamvault.domain.manager.BackupImportIssue.entries.forEach { issue ->
            assertThat(BackupImportMessages.issue(context, issue)).isNotEqualTo(issue.englishMessage)
        }
        assertThat(BackupImportMessages.issue(context, null))
            .isEqualTo(fakeString(R.string.setup_backup_issue_failed))
    }
}
