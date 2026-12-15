package com.streamvault.data.provider

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.model.JellyfinConfig
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ProviderConfiguration
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.normalizeLegacyEpgSkip

internal fun encodeProviderConfiguration(
    gson: Gson,
    credentialCrypto: CredentialCrypto,
    configuration: ProviderConfiguration
): String {
    val encrypted = when (configuration) {
        is XtreamConfig -> configuration.copy(password = credentialCrypto.encryptIfNeeded(configuration.password))
        is M3uConfig -> configuration
        is StalkerConfig -> configuration.copy(password = credentialCrypto.encryptIfNeeded(configuration.password))
        is JellyfinConfig -> configuration.copy(credential = credentialCrypto.encryptIfNeeded(configuration.credential))
    }
    return gson.toJson(encrypted)
}

internal fun decodeProviderConfigurationCompat(
    gson: Gson,
    credentialCrypto: CredentialCrypto,
    type: ProviderType,
    payload: String,
    decryptCredentials: Boolean = true,
    onCredentialReencrypted: (() -> Unit)? = null
): ProviderConfiguration {
    val payloadHasType = gson.fromJson(payload, Map::class.java)?.containsKey("type") == true
    // Convert the retired SKIP mode (Xtream and Stalker only; M3U keeps it) in the JSON itself: a
    // partial payload leaves Gson-created objects with null fields, which a data class copy() would reject.
    val json = if (type == ProviderType.XTREAM_CODES || type == ProviderType.STALKER_PORTAL) {
        convertLegacyEpgSkipJson(gson, payload)
    } else {
        payload
    }
    val decoded = when (type) {
        ProviderType.XTREAM_CODES -> gson.fromJson(json, XtreamConfig::class.java)
        ProviderType.M3U -> gson.fromJson(json, M3uConfig::class.java)
        ProviderType.STALKER_PORTAL -> gson.fromJson(json, StalkerConfig::class.java)
        ProviderType.JELLYFIN -> gson.fromJson(json, JellyfinConfig::class.java)
    } ?: throw IllegalArgumentException("Provider configuration payload is empty")

    // The 1.0.17 typed-provider backfill stored provider_configs.type separately but omitted
    // the matching JSON field. Gson may instantiate these Kotlin classes without running
    // body-property initializers, leaving decoded.type unset. Reconstruct only those legacy
    // payloads; an explicit mismatching JSON type must still fail below.
    val normalized = if (payloadHasType) decoded else when (decoded) {
        is XtreamConfig -> decoded.copy()
        is M3uConfig -> decoded.copy()
        is StalkerConfig -> decoded.copy()
        is JellyfinConfig -> decoded.copy()
    }

    require(normalized.type == type) { "Configuration payload does not match stored provider type" }

    // The retired SKIP mode can still arrive for Xtream and Stalker from pending revisions, old backups and plugins.
    if (!decryptCredentials) return normalized.normalizeLegacyEpgSkip()

    fun decryptCredential(encryptedValue: String): String {
        if (onCredentialReencrypted == null) {
            return credentialCrypto.decryptIfNeeded(encryptedValue)
        }
        val result = credentialCrypto.decryptWithKeyMigration(encryptedValue)
        if (result.requiresReencryption) onCredentialReencrypted()
        return result.cleartext
    }

    return when (normalized) {
        is XtreamConfig -> normalized.copy(password = decryptCredential(normalized.password))
        is M3uConfig -> normalized
        is StalkerConfig -> normalized.copy(password = decryptCredential(normalized.password))
        is JellyfinConfig -> normalized.copy(credential = decryptCredential(normalized.credential))
    }.normalizeLegacyEpgSkip()
}

/** Same mapping as [normalizeLegacyEpgSkip], applied to a stored Xtream or Stalker JSON payload; other payloads are returned as is. */
private fun convertLegacyEpgSkipJson(gson: Gson, payload: String): String {
    val tree = runCatching { gson.fromJson(payload, JsonObject::class.java) }.getOrNull() ?: return payload
    if (tree.get("epgSyncMode")?.takeIf { it.isJsonPrimitive }?.asString != "SKIP") return payload
    val policy = when (tree.get("guideSourcePolicy")?.takeIf { it.isJsonPrimitive }?.asString) {
        "PROVIDER_ONLY", "DISABLED" -> "DISABLED"
        else -> "EXTERNAL_ONLY"
    }
    tree.addProperty("epgSyncMode", "BACKGROUND")
    tree.addProperty("guideSourcePolicy", policy)
    return tree.toString()
}
