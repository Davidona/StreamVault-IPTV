package com.streamvault.domain.model

/**
 * One stream in a playlist the user builds by hand ("Single stream" > "Add to playlist").
 *
 * [userAgent] and [referer] are optional per-stream HTTP headers. They are stored in the
 * playlist file as `#EXTVLCOPT` lines, which the M3U importer already reads into the channel's
 * playback metadata.
 *
 * [headers] holds any other request headers (for example Cookie or Origin), stored as one
 * `#EXTHTTP:{...}` line. User-Agent and Referer never go in it.
 *
 * [drmScheme] and [drmLicense] are optional DRM (see [StreamDrm] for the license forms). They are
 * stored as `#KODIPROP:inputstream.adaptive.license_type` / `license_key` lines, which the M3U
 * importer also reads.
 *
 * [identityName] is the name the stream was first saved under, or blank when that is still [name].
 * It stays in the `tvg-name` attribute, which is part of the channel's identity, so a rename keeps
 * the same channel.
 */
data class ManagedPlaylistEntry(
    val name: String,
    val url: String,
    val userAgent: String = "",
    val referer: String = "",
    val headers: Map<String, String> = emptyMap(),
    val drmScheme: DrmScheme? = null,
    val drmLicense: String = "",
    val identityName: String = ""
) {
    /** Never prints header values or the license: they can hold cookies and keys. */
    override fun toString(): String =
        "ManagedPlaylistEntry(name=$name, url=$url, userAgent=$userAgent, referer=$referer, headers=${headers.keys}, " +
            "drmScheme=$drmScheme, drmLicense=${if (drmLicense.isEmpty()) "" else "<redacted>"})"
}

/** A hand-made playlist: an M3U provider whose playlist file the app owns and rewrites. */
data class ManagedPlaylist(
    val providerId: Long,
    val name: String
)

/** Why a managed-playlist change was refused. The UI maps each value to a localized message. */
enum class ManagedPlaylistIssue {
    /** The playlist id does not name a managed playlist (deleted, or a normal provider). */
    NOT_FOUND,

    /** The URL is already in this playlist. */
    DUPLICATE_URL,

    /** Removing this entry would leave the playlist empty; delete the playlist instead. */
    LAST_ENTRY,

    /** Entry index out of range (the list changed underneath the caller). */
    INVALID_ENTRY,

    /** The URL or a header value cannot be stored safely (blank, newline, unsupported scheme). */
    INVALID_INPUT,

    /** Writing the playlist file or syncing the provider failed. */
    STORAGE_FAILED
}

class ManagedPlaylistException(
    val issue: ManagedPlaylistIssue,
    message: String = issue.name,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Marks which M3U providers are managed playlists. A managed playlist's playlist URL is a
 * `file://` path inside the app's own [DIRECTORY_NAME] folder; imported M3U files live elsewhere
 * (`files/m3u_*.m3u`), so the path alone tells them apart without a new config field.
 */
object ManagedPlaylists {
    const val DIRECTORY_NAME = "user_playlists"
    const val FILE_EXTENSION = "m3u"

    /** Schemes a single stream may use. Others are rejected before anything is stored. */
    val SUPPORTED_STREAM_SCHEMES: Set<String> = setOf("http", "https", "rtsp", "rtsps", "rtmp", "udp", "rtp")

    /**
     * True when [url] can be played and stored as a single stream: a supported scheme, a host,
     * and no whitespace or line breaks (which would break the M3U entry it is saved as).
     */
    fun isSupportedStreamUrl(url: String): Boolean {
        val value = url.trim()
        if (value.isEmpty() || value.any(Char::isWhitespace)) return false
        val scheme = value.substringBefore("://", missingDelimiterValue = "").lowercase()
        if (scheme !in SUPPORTED_STREAM_SCHEMES) return false
        val host = value.substringAfter("://").substringBefore('/').substringBefore('?')
            .substringAfterLast('@')
        return host.isNotBlank()
    }

    /**
     * A header value that can be stored and sent: at most [MAX_HEADER_VALUE_LENGTH] characters and
     * no line breaks or other control characters.
     */
    fun isValidHeaderValue(value: String): Boolean =
        value.length <= MAX_HEADER_VALUE_LENGTH && value.none { it == '\n' || it == '\r' || (it.code < 0x20 && it != '\t') }

    /**
     * A request header name that can be stored and sent: an HTTP token, and not one the player
     * manages itself (the same rules the player applies before sending).
     */
    fun isValidHeaderName(name: String): Boolean {
        val value = name.trim()
        return HEADER_NAME.matches(value) && value.lowercase() !in FORBIDDEN_HEADERS
    }

    /** Extra headers that can be stored and sent: valid names and values, at most [MAX_HEADERS]. */
    fun isValidHeaders(headers: Map<String, String>): Boolean =
        headers.size <= MAX_HEADERS &&
            headers.all { (name, value) -> isValidHeaderName(name) && value.isNotBlank() && isValidHeaderValue(value) }

    /**
     * Headers typed as `Name=value&Name=value` (the form stream links use). Null when a part is
     * not `Name=value` or a name or value cannot be sent; blank text gives no headers.
     */
    fun parseHeaderList(raw: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        raw.split('&').forEach { part ->
            if (part.isBlank()) return@forEach
            val equals = part.indexOf('=')
            if (equals <= 0) return null
            val name = part.substring(0, equals).trim()
            val value = part.substring(equals + 1).trim()
            if (value.isEmpty() || !isValidHeaderName(name) || !isValidHeaderValue(value)) return null
            result.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let(result::remove)
            result[name] = value
        }
        return result.takeIf { it.size <= MAX_HEADERS }
    }

    /** [headers] written as `Name=value&Name=value`, the form [parseHeaderList] reads. */
    fun formatHeaderList(headers: Map<String, String>): String =
        headers.entries.joinToString("&") { (name, value) -> "$name=$value" }

    const val MAX_HEADERS = 30
    /** Also the limit of the playlist importer and the player. */
    const val MAX_HEADER_VALUE_LENGTH = 8_192
    private val HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")
    private val FORBIDDEN_HEADERS = setOf(
        "connection", "content-length", "host", "keep-alive", "proxy-authenticate",
        "proxy-authorization", "te", "trailer", "transfer-encoding", "upgrade",
        "user-agent", "referer"
    )

    /** Host of [url] for display and as a default stream name, or [url] itself when it has none. */
    fun hostOf(url: String): String {
        val afterScheme = url.trim().substringAfter("://", missingDelimiterValue = url.trim())
        val host = afterScheme.substringBefore('/').substringBefore('?').substringAfterLast('@')
            .let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
        return host.ifBlank { url.trim() }
    }

    fun isManagedPlaylistUrl(url: String?): Boolean {
        val value = url?.trim().orEmpty()
        if (!value.startsWith("file:", ignoreCase = true)) return false
        val path = value.substringAfter(':').trimStart('/')
        val segments = path.split('/')
        if (segments.size < 2) return false
        val parent = segments[segments.size - 2]
        val fileName = segments.last()
        return parent == DIRECTORY_NAME && fileName.endsWith(".$FILE_EXTENSION", ignoreCase = true)
    }

    fun isManagedPlaylist(provider: LegacyProvider): Boolean =
        provider.type == ProviderType.M3U &&
            isManagedPlaylistUrl(provider.m3uUrl.ifBlank { provider.serverUrl })
}
