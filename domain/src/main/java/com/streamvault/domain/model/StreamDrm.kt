package com.streamvault.domain.model

import com.streamvault.domain.util.StreamEntryUrlPolicy
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * DRM for a stream added by its link (the Single stream dialog and hand-made playlists).
 *
 * A license is either a license server URL, for any scheme, or for ClearKey only the keys
 * themselves as `KID:KEY` pairs (32 hex digits or base64 each) separated by commas. A blank
 * license means the stream's manifest names the license server.
 */
object StreamDrm {
    private const val MAX_LICENSE_LENGTH = 32_768
    private const val MAX_STATIC_KEYS = 16
    private val HEX_KEY = Regex("[0-9a-fA-F]{32}")

    /** The scheme for an enum name or a Kodi key system (`clearkey`, `com.widevine.alpha`, ...). */
    fun schemeFromName(raw: String?): DrmScheme? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "widevine", "com.widevine.alpha" -> DrmScheme.WIDEVINE
        "playready", "com.microsoft.playready" -> DrmScheme.PLAYREADY
        "clearkey", "org.w3.clearkey" -> DrmScheme.CLEARKEY
        else -> null
    }

    /** The Kodi key system name, as written to `#KODIPROP:inputstream.adaptive.license_type`. */
    fun kodiKeySystem(scheme: DrmScheme): String = when (scheme) {
        DrmScheme.WIDEVINE -> "com.widevine.alpha"
        DrmScheme.PLAYREADY -> "com.microsoft.playready"
        DrmScheme.CLEARKEY -> "org.w3.clearkey"
    }

    fun isLicenseUrl(license: String): Boolean {
        val value = license.trim()
        return (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) &&
            value.none(Char::isWhitespace) && StreamEntryUrlPolicy.isAllowed(value)
    }

    /** True when [license] can be used with [scheme]: blank, a license URL, or valid ClearKey keys. */
    fun isValidLicense(scheme: DrmScheme, license: String): Boolean {
        val value = license.trim()
        if (value.length > MAX_LICENSE_LENGTH || value.any { it == '\n' || it == '\r' }) return false
        return when {
            value.isEmpty() -> true
            isLicenseUrl(value) -> true
            scheme == DrmScheme.CLEARKEY -> parseClearKeyPairs(value) != null
            else -> false
        }
    }

    /** Player DRM settings for [scheme] and [license], or null when the license is not valid for it. */
    fun toDrmInfo(scheme: DrmScheme, license: String): DrmInfo? {
        if (!isValidLicense(scheme, license)) return null
        val value = license.trim()
        return runCatching {
            when {
                value.isEmpty() -> DrmInfo(scheme = scheme, useManifestLicenseUrl = true)
                isLicenseUrl(value) -> DrmInfo(scheme = scheme, licenseUrl = value)
                else -> DrmInfo(scheme = DrmScheme.CLEARKEY, staticClearKeyLicense = parseClearKeyPairs(value))
            }
        }.getOrNull()
    }

    /** ClearKey keys written as `KID:KEY[,KID:KEY]`, or null when none of the pairs is a valid key. */
    fun parseClearKeyPairs(raw: String): StaticClearKeyLicense? {
        if (raw.length > MAX_LICENSE_LENGTH) return null
        val pairs = raw.split(',').mapNotNull { token ->
            val separator = token.indexOf(':')
            if (separator <= 0) return@mapNotNull null
            token.substring(0, separator).trim() to token.substring(separator + 1).trim()
        }
        return clearKeyLicense(pairs)
    }

    /**
     * Normalizes key ID and key pairs (hex or base64, 16 bytes each) into a static ClearKey license.
     * Pairs that do not decode are skipped; null when none is left.
     */
    fun clearKeyLicense(pairs: List<Pair<String, String>>): StaticClearKeyLicense? {
        val normalized = linkedMapOf<String, String>()
        pairs.take(MAX_STATIC_KEYS).forEach { (rawKid, rawKey) ->
            val kid = decodeKeyBytes(rawKid) ?: return@forEach
            val key = decodeKeyBytes(rawKey) ?: return@forEach
            normalized[encodeBase64Url(kid)] = encodeBase64Url(key)
        }
        if (normalized.isEmpty()) return null
        val keys = normalized.toSortedMap().map { (kid, key) -> StaticClearKey(kid, key) }
        val fingerprintSource = keys.joinToString("|") { "${it.keyIdBase64Url}:${it.keyBase64Url}" }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(fingerprintSource.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
        return StaticClearKeyLicense(keys, fingerprint)
    }

    private fun decodeKeyBytes(raw: String): ByteArray? {
        val value = raw.trim()
        if (value.length == 32 && HEX_KEY.matches(value)) {
            return ByteArray(16) { index -> value.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        }
        return runCatching { Base64.getUrlDecoder().decode(value) }
            .recoverCatching { Base64.getDecoder().decode(value) }
            .getOrNull()
            ?.takeIf { it.size == 16 }
    }

    private fun encodeBase64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

/** DRM a user gave for one stream: [scheme] and its [license] (see [StreamDrm]). */
data class StreamDrmSettings(val scheme: DrmScheme, val license: String = "") {
    fun toDrmInfo(): DrmInfo? = StreamDrm.toDrmInfo(scheme, license)

    /** Never prints the license: for ClearKey it is the keys themselves. */
    override fun toString(): String = "StreamDrmSettings(scheme=$scheme, license=${if (license.isBlank()) "" else "<redacted>"})"
}

/**
 * Option names in `URL|Name=value&Name=value` stream links (IPTV lists, the Single stream dialog,
 * M3U playlist lines). Names are case-insensitive; any other name is an HTTP request header.
 */
object StreamLinkOptions {
    private val USER_AGENT = setOf("user-agent", "useragent", "http-user-agent")
    private val REFERER = setOf("referer", "referrer", "http-referer", "http-referrer")
    private val DRM_SCHEME = setOf("drmscheme", "drm_scheme", "drm", "license_type", "licensetype")
    private val DRM_LICENSE = setOf("drmlicense", "drm_license", "license_key", "licensekey", "license")

    fun isUserAgent(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in USER_AGENT
    fun isReferer(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in REFERER
    fun isDrmScheme(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in DRM_SCHEME
    fun isDrmLicense(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in DRM_LICENSE
}

/**
 * A stream link as people paste it from IPTV lists: `URL|Name=value&Name=value`. User-Agent,
 * Referer and DRM names fill their own fields; every other name is a request header (for example
 * Cookie or Origin), kept in [headers] with the name as written.
 */
data class PastedStreamLink(
    val url: String,
    val userAgent: String? = null,
    val referer: String? = null,
    val drmScheme: DrmScheme? = null,
    val drmLicense: String? = null,
    val headers: Map<String, String> = emptyMap()
) {
    val hasOptions: Boolean
        get() = userAgent != null || referer != null || drmScheme != null || drmLicense != null || headers.isNotEmpty()

    /** Never prints header values or the license: they can hold cookies and keys. */
    override fun toString(): String =
        "PastedStreamLink(url=$url, userAgent=$userAgent, referer=$referer, drmScheme=$drmScheme, " +
            "drmLicense=${if (drmLicense.isNullOrEmpty()) "" else "<redacted>"}, headers=${headers.keys})"

    companion object {
        /**
         * Splits [raw] at its first `|`. Returns null unless everything after it is `name=value`
         * options (as the M3U importer reads them), so a URL that merely contains `|` is left alone.
         * Also null when a header name or value could not be sent.
         */
        fun parse(raw: String): PastedStreamLink? {
            val value = raw.trim()
            val separator = value.indexOf('|')
            if (separator <= 0 || separator == value.lastIndex) return null
            val url = value.substring(0, separator).trim()
            if (url.isEmpty()) return null
            var userAgent: String? = null
            var referer: String? = null
            var scheme: DrmScheme? = null
            var license: String? = null
            val headers = linkedMapOf<String, String>()
            var options = 0
            value.substring(separator + 1).split('&', '|').forEach { part ->
                if (part.isBlank()) return@forEach
                val equals = part.indexOf('=')
                if (equals <= 0) return null
                val name = decode(part.substring(0, equals).trim())
                val option = decode(part.substring(equals + 1).trim())
                when {
                    StreamLinkOptions.isUserAgent(name) -> userAgent = option
                    StreamLinkOptions.isReferer(name) -> referer = option
                    StreamLinkOptions.isDrmScheme(name) -> scheme = StreamDrm.schemeFromName(option)
                    StreamLinkOptions.isDrmLicense(name) -> license = option
                    else -> {
                        if (!ManagedPlaylists.isValidHeaderName(name) || !ManagedPlaylists.isValidHeaderValue(option)) return null
                        headers.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let(headers::remove)
                        headers[name] = option
                    }
                }
                options++
            }
            if (options == 0) return null
            // Keys alone, with no scheme named, can only be ClearKey.
            if (scheme == null && license != null && StreamDrm.parseClearKeyPairs(license.orEmpty()) != null) {
                scheme = DrmScheme.CLEARKEY
            }
            return PastedStreamLink(url, userAgent, referer, scheme, license, headers)
        }

        /** Percent-decodes a value; a literal `+` stays (base64 keys and user agents use it). */
        private fun decode(value: String): String {
            if ('%' !in value) return value
            return runCatching {
                java.net.URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrDefault(value)
        }
    }
}
