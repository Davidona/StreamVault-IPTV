package com.streamvault.data.manager

import java.net.URI
import java.util.Locale

/**
 * Single source of truth for provider URL identity used by backup export/import and the pending
 * restore ledger. Ledger keys written by [BackupManagerImpl] use this exact form (query kept,
 * host-less values lowercased), so the pending-restore coordinator must produce identical keys or
 * queued items never match.
 */
internal fun normalizeProviderIdentityUrl(value: String): String {
    val trimmed = value.trim()
    // A local playlist file is identified by its file name: the folder differs per install.
    LocalPlaylistBackup.stableIdentity(trimmed)?.let { return it }
    return runCatching {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        if (scheme.isNullOrBlank() || host.isNullOrBlank()) {
            return@runCatching trimmed.trimEnd('/').lowercase(Locale.ROOT)
        }
        val port = when {
            uri.port < 0 -> ""
            scheme == "http" && uri.port == 80 -> ""
            scheme == "https" && uri.port == 443 -> ""
            else -> ":${uri.port}"
        }
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        "$scheme://$host$port$path$query"
    }.getOrElse {
        trimmed.trimEnd('/').lowercase(Locale.ROOT)
    }
}

/** Ledger identity key shared by the backup writer and the pending-restore coordinator. */
internal fun providerIdentityKey(
    serverUrl: String,
    username: String,
    providerTypeName: String?,
    stalkerMacAddress: String?
): String = listOf(
    normalizeProviderIdentityUrl(serverUrl),
    username.trim(),
    providerTypeName.orEmpty(),
    stalkerMacAddress.orEmpty().trim().lowercase()
).joinToString("|")

/**
 * Guard for pre-v14 references that only carry the source database's row id. That id is
 * meaningless on another install, so a row found by it is trusted only when its URL or title
 * matches the backup item's hints. Items without hints are never bound by raw row id.
 */
internal fun legacyRowMatchesHints(
    expectedName: String?,
    expectedUrl: String?,
    rowName: String?,
    rowUrl: String?
): Boolean {
    val urlKey = com.streamvault.data.matching.CatalogContentMatcher.urlKey(expectedUrl)
    if (urlKey != null && urlKey == com.streamvault.data.matching.CatalogContentMatcher.urlKey(rowUrl)) return true
    val nameKey = com.streamvault.data.matching.CatalogContentMatcher.basicTitleKey(expectedName)
    return nameKey != null && nameKey == com.streamvault.data.matching.CatalogContentMatcher.basicTitleKey(rowName)
}
