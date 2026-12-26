package com.streamvault.domain.provider

import java.io.IOException

/**
 * Typed outcome details raised while setting up a provider. The presentation layer maps these to
 * localized text; the exception message stays English diagnostic text only.
 */
enum class ProviderSetupDetail {
    /** The provider was saved, but its first sync failed. */
    INITIAL_SYNC_FAILED,
    /** The M3U link is a stream (HLS manifest), not a channel list. */
    M3U_LINK_IS_STREAM,
    STALKER_CREDENTIALS_REQUIRED,
    STALKER_MAC_PARTIAL,
    STALKER_STRICT_MAG,
    STALKER_LEGACY_RETRY,
    STALKER_RECIPE_REDISCOVERY,
    STALKER_PROFILE_UNSUPPORTED,
    STALKER_NO_RECIPE,
}

/** Implemented by exceptions that carry a [ProviderSetupDetail]. */
interface ProviderSetupDetailCarrier {
    val detail: ProviderSetupDetail
}

class ProviderSetupDetailException(
    override val detail: ProviderSetupDetail,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause), ProviderSetupDetailCarrier

fun Throwable?.findProviderSetupDetail(): ProviderSetupDetail? =
    generateSequence(this) { it.cause }
        .filterIsInstance<ProviderSetupDetailCarrier>()
        .firstOrNull()
        ?.detail
