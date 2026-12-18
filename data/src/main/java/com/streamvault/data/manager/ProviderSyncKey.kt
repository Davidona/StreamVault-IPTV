package com.streamvault.data.manager

import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import java.security.MessageDigest

private const val SEPARATOR = "\u0000"

/**
 * Hashed provider identity shared by every device that has the same provider, without exposing the
 * server URL or username. Built from exactly the fields [BackupManagerImpl] uses to match a backup
 * provider reference to a stored provider (type, normalized server URL, trimmed username, Stalker MAC),
 * so two providers that backup import treats as the same get the same key.
 */
internal fun providerSyncKey(provider: LegacyProvider): String {
    val canonical = listOf(
        provider.type.name,
        normalizeProviderIdentityUrl(provider.serverUrl),
        provider.username.trim().takeUnless { provider.type == ProviderType.M3U }.orEmpty(),
        provider.stalkerMacAddress.trim().lowercase()
    ).joinToString(SEPARATOR)
    val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
    return "v1:" + digest.joinToString("") { "%02x".format(it) }
}
