package com.streamvault.domain.provider

import com.streamvault.domain.sync.SyncMessages

/** Setup phases owned by the provider repository. The UI maps each step to a localized string. */
enum class ProviderSetupStep {
    AUTHENTICATING,
    PROFILE_ACCEPTED,
    PROFILE_ACCEPTED_CHECKING_CATALOG,
    CATALOG_VALIDATED,
    PORTAL_REPORTS_PROFILE,
    CATALOG_REJECTED_TRYING_OTHER_PROFILE,
    UPDATING_EXISTING_PROVIDER,
    VALIDATING_PLAYLIST_URL,
    SIGNING_IN_JELLYFIN,
    REQUESTING_QUICK_CONNECT_CODE,
    WAITING_FOR_QUICK_CONNECT_APPROVAL,
    TRYING_PROFILE,
    AUTHENTICATION_CONFIRMED_VERIFICATION_PENDING,
    HANDSHAKE_ACCEPTED,
    RETRYING_FRESH_SESSION,
    VALIDATING_LIVE_CATEGORIES,
    VALIDATING_LIVE_CHANNELS,
    VALIDATING_LIVE_PLAYBACK,
}

/** Progress reported while a provider is being set up. */
sealed interface ProviderSetupProgress {
    /** A setup phase owned by the provider repository. [argument] is a value such as a profile name. */
    data class Step(val step: ProviderSetupStep, val argument: String? = null) : ProviderSetupProgress

    /**
     * A line from the catalog sync pipeline, usually an encoded [SyncMessages] message that the UI
     * localizes. Text without a code is shown as-is.
     */
    data class Sync(val message: String) : ProviderSetupProgress

    /** English diagnostic rendering for callers that have no localized resources (plugins, logs). */
    val englishText: String
        get() = when (this) {
            is Sync -> SyncMessages.english(message)
            is Step -> when (step) {
                ProviderSetupStep.AUTHENTICATING -> "Authenticating..."
                ProviderSetupStep.PROFILE_ACCEPTED -> "Profile accepted"
                ProviderSetupStep.PROFILE_ACCEPTED_CHECKING_CATALOG -> "Profile accepted; checking catalog"
                ProviderSetupStep.CATALOG_VALIDATED -> "Profile accepted; catalog validated"
                ProviderSetupStep.PORTAL_REPORTS_PROFILE ->
                    "Portal reports ${argument.orEmpty()}; validating that profile"
                ProviderSetupStep.CATALOG_REJECTED_TRYING_OTHER_PROFILE ->
                    "Catalog rejected ${argument.orEmpty()}; trying another compatibility profile"
                ProviderSetupStep.UPDATING_EXISTING_PROVIDER -> "Updating existing provider..."
                ProviderSetupStep.VALIDATING_PLAYLIST_URL -> "Validating playlist URL..."
                ProviderSetupStep.SIGNING_IN_JELLYFIN -> "Signing in to Jellyfin..."
                ProviderSetupStep.REQUESTING_QUICK_CONNECT_CODE -> "Requesting Quick Connect code..."
                ProviderSetupStep.WAITING_FOR_QUICK_CONNECT_APPROVAL -> "Waiting for approval on your Jellyfin server..."
                ProviderSetupStep.TRYING_PROFILE -> "Trying ${argument.orEmpty()}"
                ProviderSetupStep.AUTHENTICATION_CONFIRMED_VERIFICATION_PENDING ->
                    "Authentication confirmed; saving with Live TV verification pending"
                ProviderSetupStep.HANDSHAKE_ACCEPTED -> "Handshake accepted"
                ProviderSetupStep.RETRYING_FRESH_SESSION -> "Catalog authorization rejected; retrying fresh session"
                ProviderSetupStep.VALIDATING_LIVE_CATEGORIES -> "Validating Live TV categories"
                ProviderSetupStep.VALIDATING_LIVE_CHANNELS -> "Validating Live TV channel list"
                ProviderSetupStep.VALIDATING_LIVE_PLAYBACK -> "Validating Live TV playback link"
            }
        }
}
