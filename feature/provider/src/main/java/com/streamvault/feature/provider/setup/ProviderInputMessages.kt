package com.streamvault.feature.provider.setup

import android.content.Context
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputField
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.ProviderSetupStep
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.feature.provider.R

/** Maps typed validation failures to localized text. English diagnostic messages are never shown. */
internal object ProviderInputMessages {
    private const val MAX_CUSTOM_HEADERS = 12

    fun format(context: Context, result: ValidateAndAddProviderResult.ValidationError): String =
        result.error?.let { format(context, it) } ?: context.getString(R.string.setup_error_generic)

    fun format(context: Context, error: ProviderInputError): String {
        val a = error.args
        fun arg(i: Int) = a.getOrElse(i) { "" }
        fun label(): String = context.getString(
            when (error.identityField) {
                ProviderInputField.SERIAL_NUMBER -> R.string.setup_input_field_serial
                ProviderInputField.DEVICE_ID -> R.string.setup_input_field_device_id
                ProviderInputField.DEVICE_ID2 -> R.string.setup_input_field_device_id2
                ProviderInputField.SIGNATURE, null -> R.string.setup_input_field_signature
            }
        )
        return when (error.issue) {
            ProviderInputIssue.SERVER_URL_REQUIRED,
            ProviderInputIssue.JELLYFIN_SERVER_URL_REQUIRED -> context.getString(R.string.setup_input_server_url_required)
            ProviderInputIssue.XTREAM_ACCOUNT_EXPIRED -> context.getString(R.string.setup_input_account_expired)
            ProviderInputIssue.XTREAM_ACCOUNT_DISABLED -> context.getString(R.string.setup_input_account_disabled)
            ProviderInputIssue.M3U_URL_REQUIRED -> context.getString(R.string.setup_error_enter_m3u_url)
            ProviderInputIssue.PORTAL_URL_REQUIRED -> context.getString(R.string.setup_input_portal_url_required)
            ProviderInputIssue.URL_WHITESPACE -> context.getString(R.string.setup_input_url_whitespace)
            ProviderInputIssue.XTREAM_URL_SCHEME,
            ProviderInputIssue.PORTAL_URL_SCHEME -> context.getString(R.string.setup_input_url_scheme_http)
            ProviderInputIssue.PLAYLIST_URL_SCHEME -> context.getString(R.string.setup_input_playlist_scheme)
            ProviderInputIssue.XTREAM_URL_HOST,
            ProviderInputIssue.PORTAL_URL_HOST,
            ProviderInputIssue.PLAYLIST_URL_HOST,
            ProviderInputIssue.STALKER_URL_HOST -> context.getString(R.string.setup_input_url_host)
            ProviderInputIssue.XTREAM_URL_CREDENTIALS,
            ProviderInputIssue.PORTAL_URL_CREDENTIALS,
            ProviderInputIssue.PLAYLIST_URL_CREDENTIALS -> context.getString(R.string.setup_input_url_credentials)
            ProviderInputIssue.XTREAM_URL_QUERY,
            ProviderInputIssue.PORTAL_URL_QUERY -> context.getString(R.string.setup_input_url_query)
            ProviderInputIssue.PLAYLIST_URL_FRAGMENT -> context.getString(R.string.setup_input_url_fragment)
            ProviderInputIssue.PLAYLIST_USERNAME_TOO_LONG -> context.getString(R.string.setup_input_playlist_username_too_long)
            ProviderInputIssue.PLAYLIST_PASSWORD_TOO_LONG -> context.getString(R.string.setup_input_playlist_password_too_long)
            ProviderInputIssue.STALKER_URL_MAC_INVALID -> context.getString(R.string.setup_input_stalker_url_mac)
            ProviderInputIssue.USERNAME_REQUIRED,
            ProviderInputIssue.JELLYFIN_USERNAME_REQUIRED -> context.getString(R.string.setup_input_username_required)
            ProviderInputIssue.PASSWORD_REQUIRED,
            ProviderInputIssue.JELLYFIN_PASSWORD_REQUIRED,
            ProviderInputIssue.JELLYFIN_PASSWORD_ENTRY_REQUIRED -> context.getString(R.string.setup_input_password_required)
            ProviderInputIssue.JELLYFIN_ACCOUNT_CHANGED ->
                context.getString(R.string.setup_input_jellyfin_password_again)
            ProviderInputIssue.PASSWORD_TOO_LONG -> context.getString(R.string.setup_input_password_too_long)
            ProviderInputIssue.PASSWORD_CONTROL_CHARACTERS -> context.getString(R.string.setup_input_password_control)
            ProviderInputIssue.MAC_REQUIRED -> context.getString(R.string.setup_input_mac_required)
            ProviderInputIssue.MAC_INVALID -> context.getString(R.string.setup_input_mac_invalid)
            ProviderInputIssue.MAC_OR_USERNAME_REQUIRED -> context.getString(R.string.setup_input_mac_or_username)
            ProviderInputIssue.USER_AGENT_MULTILINE -> context.getString(R.string.setup_input_user_agent_multiline)
            ProviderInputIssue.HEADERS_TOO_MANY -> context.getString(R.string.setup_input_headers_too_many, MAX_CUSTOM_HEADERS)
            ProviderInputIssue.HEADERS_FORMAT -> context.getString(R.string.setup_input_headers_format)
            ProviderInputIssue.HEADERS_NAME_AND_VALUE -> context.getString(R.string.setup_input_headers_name_value)
            ProviderInputIssue.HEADERS_USER_AGENT_FIELD -> context.getString(R.string.setup_input_headers_user_agent)
            ProviderInputIssue.HEADERS_NOT_OVERRIDABLE -> context.getString(R.string.setup_input_headers_not_overridable, arg(0))
            ProviderInputIssue.HEADERS_INVALID -> context.getString(R.string.setup_input_headers_invalid, arg(0))
            ProviderInputIssue.HEADERS_DUPLICATE -> context.getString(R.string.setup_input_headers_duplicate, arg(0))
            ProviderInputIssue.DEVICE_PROFILE_INVALID -> context.getString(R.string.setup_input_device_profile)
            ProviderInputIssue.TIMEZONE_CHARACTERS -> context.getString(R.string.setup_input_timezone_characters)
            ProviderInputIssue.TIMEZONE_UNKNOWN -> context.getString(R.string.setup_input_timezone_unknown)
            ProviderInputIssue.LOCALE_INVALID -> context.getString(R.string.setup_input_locale)
            ProviderInputIssue.IDENTITY_CHARACTERS -> context.getString(R.string.setup_input_identity_characters, label())
            ProviderInputIssue.IDENTITY_UNSUPPORTED -> context.getString(R.string.setup_input_identity_unsupported, label())
            ProviderInputIssue.STALKER_OPTIONS_UNREADABLE -> context.getString(R.string.setup_input_stalker_options_unreadable)
            ProviderInputIssue.PROXY_HOST_REQUIRED -> context.getString(R.string.setup_input_proxy_host_required)
            ProviderInputIssue.PROXY_HOST_WHITESPACE -> context.getString(R.string.setup_input_proxy_host_whitespace)
            ProviderInputIssue.PROXY_PORT_RANGE -> context.getString(R.string.setup_input_proxy_port_range)
            ProviderInputIssue.PLAYER_HEADERS_PREFIX -> context.getString(
                R.string.setup_input_player_headers,
                error.nested?.let { format(context, it) }.orEmpty()
            )
            ProviderInputIssue.RULE_ACTION_REQUIRED -> context.getString(R.string.setup_input_rule_action_required)
            ProviderInputIssue.RULE_ACTION_INVALID -> context.getString(R.string.setup_input_rule_action_invalid, arg(0))
            ProviderInputIssue.RULE_ACTION_DUPLICATE -> context.getString(R.string.setup_input_rule_action_duplicate, arg(0))
            ProviderInputIssue.RULE_PARAM_BLANK -> context.getString(R.string.setup_input_rule_param_blank, arg(0))
            ProviderInputIssue.RULE_PARAM_INVALID -> context.getString(R.string.setup_input_rule_param_invalid, arg(0))
            ProviderInputIssue.RULE_PARAM_DUPLICATE -> context.getString(R.string.setup_input_rule_param_duplicate, arg(0), arg(1))
            ProviderInputIssue.DUPLICATE_XTREAM_PROVIDER,
            ProviderInputIssue.DUPLICATE_JELLYFIN_PROVIDER -> context.getString(R.string.setup_input_duplicate_account)
            ProviderInputIssue.DUPLICATE_M3U_PROVIDER -> context.getString(R.string.setup_input_duplicate_playlist)
            ProviderInputIssue.DUPLICATE_STALKER_PROVIDER -> context.getString(R.string.setup_input_duplicate_portal)
            ProviderInputIssue.MINISTRA_API_V3_UNSUPPORTED -> context.getString(R.string.setup_input_ministra_unsupported)
            ProviderInputIssue.NO_CONTENT_SECTION_ENABLED -> context.getString(R.string.setup_input_no_content_section)
            ProviderInputIssue.STALKER_PROFILE_NEEDS_IDENTITY ->
                context.getString(R.string.setup_input_stalker_profile_needs_identity, arg(0))
        }
    }
}

/** Maps typed setup progress to localized text. */
internal object ProviderSetupProgressMessages {
    fun format(context: Context, progress: ProviderSetupProgress): String = when (progress) {
        is ProviderSetupProgress.Sync -> SyncMessageFormatter.format(context, progress.message)
        is ProviderSetupProgress.Step -> {
            val arg = progress.argument.orEmpty()
            when (progress.step) {
                ProviderSetupStep.AUTHENTICATING -> context.getString(R.string.setup_progress_authenticating)
                ProviderSetupStep.PROFILE_ACCEPTED -> context.getString(R.string.setup_progress_profile_accepted)
                ProviderSetupStep.PROFILE_ACCEPTED_CHECKING_CATALOG -> context.getString(R.string.setup_progress_profile_accepted_checking)
                ProviderSetupStep.CATALOG_VALIDATED -> context.getString(R.string.setup_progress_catalog_validated)
                ProviderSetupStep.PORTAL_REPORTS_PROFILE -> context.getString(R.string.setup_progress_portal_reports, arg)
                ProviderSetupStep.CATALOG_REJECTED_TRYING_OTHER_PROFILE -> context.getString(R.string.setup_progress_catalog_rejected, arg)
                ProviderSetupStep.UPDATING_EXISTING_PROVIDER -> context.getString(R.string.setup_progress_updating_existing)
                ProviderSetupStep.VALIDATING_PLAYLIST_URL -> context.getString(R.string.setup_progress_validating_playlist)
                ProviderSetupStep.SIGNING_IN_JELLYFIN -> context.getString(R.string.setup_progress_signing_in_jellyfin)
                ProviderSetupStep.REQUESTING_QUICK_CONNECT_CODE -> context.getString(R.string.setup_progress_quick_connect_code)
                ProviderSetupStep.WAITING_FOR_QUICK_CONNECT_APPROVAL -> context.getString(R.string.setup_jellyfin_waiting_approval)
                ProviderSetupStep.TRYING_PROFILE -> context.getString(R.string.setup_progress_trying_profile, arg)
                ProviderSetupStep.AUTHENTICATION_CONFIRMED_VERIFICATION_PENDING -> context.getString(R.string.setup_progress_auth_confirmed_pending)
                ProviderSetupStep.HANDSHAKE_ACCEPTED -> context.getString(R.string.setup_progress_handshake_accepted)
                ProviderSetupStep.RETRYING_FRESH_SESSION -> context.getString(R.string.setup_progress_retrying_fresh_session)
                ProviderSetupStep.VALIDATING_LIVE_CATEGORIES -> context.getString(R.string.setup_progress_validating_categories)
                ProviderSetupStep.VALIDATING_LIVE_CHANNELS -> context.getString(R.string.setup_progress_validating_channels)
                ProviderSetupStep.VALIDATING_LIVE_PLAYBACK -> context.getString(R.string.setup_progress_validating_playback)
            }
        }
    }
}
