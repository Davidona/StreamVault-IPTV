package com.streamvault.data.util

import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.util.StreamEntryUrlPolicy
import java.net.URI
import java.util.Locale

object UrlSecurityPolicy {
    private val secureRemoteSchemes = setOf("https")
    private val playlistSourceSchemes = setOf("http", "https")
    private val xtreamServerSchemes = setOf("http", "https")
    private val localSchemes = setOf("file", "content")
    // Playlist storage only ever writes file:// paths via the internal copy flow;
    // content:// URIs are not openable by SyncManagerM3uImporter (OkHttp + java.io.File only).
    private val playlistLocalSchemes = setOf("file")
    // IPTV stream/asset URLs may legitimately use plain HTTP or RTSP
    private val streamEntrySchemes = setOf("http", "https", "rtsp", "rtsps", "rtmp", "udp", "rtp", "file", "content")

    fun isSecureRemoteUrl(url: String): Boolean = !containsNewlines(url) && hasAllowedScheme(url, secureRemoteSchemes)

    fun isAllowedImportedUrl(url: String): Boolean =
        !containsNewlines(url) && hasAllowedScheme(url, secureRemoteSchemes + localSchemes)

    /** Validates individual stream/asset entries inside an imported playlist. HTTP is allowed here
     *  because the majority of IPTV providers serve streams over plain HTTP. */
    fun isAllowedStreamEntryUrl(url: String): Boolean =
        StreamEntryUrlPolicy.isAllowed(url)

    fun validateXtreamServerUrl(url: String): String? = xtreamServerUrlIssue(url)?.englishMessage

    fun xtreamServerUrlIssue(url: String): ProviderInputIssue? =
        checkRemoteUrl(url, xtreamServerSchemes, allowQuery = false)?.let {
            when (it) {
                UrlProblem.SCHEME -> ProviderInputIssue.XTREAM_URL_SCHEME
                UrlProblem.HOST -> ProviderInputIssue.XTREAM_URL_HOST
                UrlProblem.USER_INFO -> ProviderInputIssue.XTREAM_URL_CREDENTIALS
                UrlProblem.QUERY_OR_FRAGMENT -> ProviderInputIssue.XTREAM_URL_QUERY
            }
        }

    fun validateStalkerPortalUrl(url: String): String? = stalkerPortalUrlIssue(url)?.englishMessage

    fun stalkerPortalUrlIssue(url: String): ProviderInputIssue? =
        checkRemoteUrl(url, xtreamServerSchemes, allowQuery = false)?.let {
            when (it) {
                UrlProblem.SCHEME -> ProviderInputIssue.PORTAL_URL_SCHEME
                UrlProblem.HOST -> ProviderInputIssue.PORTAL_URL_HOST
                UrlProblem.USER_INFO -> ProviderInputIssue.PORTAL_URL_CREDENTIALS
                UrlProblem.QUERY_OR_FRAGMENT -> ProviderInputIssue.PORTAL_URL_QUERY
            }
        }

    fun validateXtreamEpgUrl(url: String): String? {
        return when (checkRemoteUrl(url, xtreamServerSchemes, allowQuery = true)) {
            null -> null
            UrlProblem.SCHEME -> "Xtream EPG URLs must use HTTP or HTTPS."
            UrlProblem.HOST -> "Xtream EPG URLs must include a host."
            UrlProblem.USER_INFO -> "Xtream EPG URLs must not include embedded credentials."
            UrlProblem.QUERY_OR_FRAGMENT -> "Xtream EPG URLs must not include URL fragments."
        }
    }

    fun validatePlaylistSourceUrl(url: String): String? = playlistSourceUrlIssue(url)?.englishMessage

    fun playlistSourceUrlIssue(url: String): ProviderInputIssue? {
        if (containsNewlines(url)) {
            return ProviderInputIssue.PLAYLIST_URL_SCHEME
        }
        val withScheme = ensureScheme(url.trim())
        val scheme = parseScheme(withScheme) ?: return ProviderInputIssue.PLAYLIST_URL_SCHEME
        if (scheme in playlistLocalSchemes) {
            return null
        }
        return checkRemoteUrl(withScheme, playlistSourceSchemes, allowQuery = true)?.let {
            when (it) {
                UrlProblem.SCHEME -> ProviderInputIssue.PLAYLIST_URL_SCHEME
                UrlProblem.HOST -> ProviderInputIssue.PLAYLIST_URL_HOST
                UrlProblem.USER_INFO -> ProviderInputIssue.PLAYLIST_URL_CREDENTIALS
                UrlProblem.QUERY_OR_FRAGMENT -> ProviderInputIssue.PLAYLIST_URL_FRAGMENT
            }
        }
    }

    fun validateOptionalEpgUrl(url: String): String? {
        return when {
            url.isBlank() -> null
            url.startsWith("content://") -> null  // SAF local file; validated by OS file picker
            // Allow http:// as well as https:// — many IPTV portals serve their XMLTV
            // EPG endpoint over plain HTTP on non-standard ports (same policy as playlists).
            // Bare hostnames are accepted here too and resolved before persistence.
            !containsNewlines(url) && hasAllowedScheme(ensureScheme(url.trim()), playlistSourceSchemes) -> null
            else -> "EPG URLs must use HTTP, HTTPS, or select a local file."
        }
    }

    fun sanitizeImportedAssetUrl(url: String?): String? {
        val value = url?.trim().orEmpty()
        return value.takeIf { it.isNotEmpty() && isAllowedStreamEntryUrl(it) }
    }

    private fun hasAllowedScheme(url: String, allowedSchemes: Set<String>): Boolean {
        val scheme = parseScheme(url) ?: return false
        return scheme in allowedSchemes
    }

    private fun containsNewlines(url: String): Boolean {
        // Decode up to two percent-encoding layers to catch double-encoded payloads
        // (e.g. %250A → %0A → \n). Also checks %09 (tab) which can split log lines.
        var decoded = url
        repeat(2) {
            decoded = decoded
                .replace("%0A", "\n", ignoreCase = true)
                .replace("%0D", "\r", ignoreCase = true)
                .replace("%09", "\t", ignoreCase = true)
        }
        return decoded.any { it == '\n' || it == '\r' || it == '\t' }
    }

    private fun parseScheme(url: String): String? {
        return runCatching { URI(url.trim()).scheme }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
    }

    // Matches an RFC-3986 scheme prefix (e.g. http://, https://, file://, content://)
    // so schemeless input can be detected reliably rather than via a loose "://" search.
    private val SCHEME_PREFIX_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    // Prepend https:// to schemeless input so it can be parsed and host-checked.
    // resolveUrlProtocol (applied before persistence) later downgrades to http://
    // when the server doesn't actually serve HTTPS.
    private fun ensureScheme(url: String): String =
        if (SCHEME_PREFIX_REGEX.containsMatchIn(url)) url else "https://$url"

    private enum class UrlProblem { SCHEME, HOST, USER_INFO, QUERY_OR_FRAGMENT }

    private fun checkRemoteUrl(
        url: String,
        allowedSchemes: Set<String>,
        allowQuery: Boolean
    ): UrlProblem? {
        if (containsNewlines(url)) return UrlProblem.SCHEME

        val withScheme = ensureScheme(url.trim())
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return UrlProblem.SCHEME
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return UrlProblem.SCHEME
        if (scheme !in allowedSchemes) return UrlProblem.SCHEME
        if (uri.host.isNullOrBlank()) return UrlProblem.HOST
        if (!uri.userInfo.isNullOrBlank()) return UrlProblem.USER_INFO
        if (!allowQuery && !uri.rawQuery.isNullOrBlank()) return UrlProblem.QUERY_OR_FRAGMENT
        if (!uri.rawFragment.isNullOrBlank()) return UrlProblem.QUERY_OR_FRAGMENT
        return null
    }
}
