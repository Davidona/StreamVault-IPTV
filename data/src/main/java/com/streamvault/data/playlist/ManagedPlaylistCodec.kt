package com.streamvault.data.playlist

import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.StreamDrm
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Reads and writes the M3U file behind a managed playlist.
 *
 * The format is the subset the app writes itself:
 * ```
 * #EXTM3U
 * #EXTINF:-1 tvg-name="Name",Name
 * #EXTVLCOPT:http-user-agent=...
 * #EXTVLCOPT:http-referrer=...
 * #EXTHTTP:{"Cookie":"...","Origin":"..."}
 * #KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey
 * #KODIPROP:inputstream.adaptive.license_key=KID:KEY
 * https://host/stream.m3u8
 * ```
 * The importer reads the same file through the normal M3U parser, so anything written here must
 * stay a valid single-line M3U entry: no newlines in any value, and no `"` in the tvg-name
 * attribute. After a rename the tvg-name keeps the first name, see
 * [ManagedPlaylistEntry.identityName]. [parse] tolerates hand edits and blank lines but only
 * understands this subset.
 */
object ManagedPlaylistCodec {
    private const val HEADER = "#EXTM3U"
    private val TVG_NAME = Regex("tvg-name=\"([^\"]*)\"")
    private const val EXTINF = "#EXTINF:"
    private const val USER_AGENT_OPT = "#EXTVLCOPT:http-user-agent="
    private const val REFERER_OPT = "#EXTVLCOPT:http-referrer="
    private const val REFERER_OPT_ALT = "#EXTVLCOPT:http-referer="
    private const val EXT_HTTP = "#EXTHTTP:"
    private const val LICENSE_TYPE_PROP = "#KODIPROP:inputstream.adaptive.license_type="
    private const val LICENSE_KEY_PROP = "#KODIPROP:inputstream.adaptive.license_key="

    fun encode(entries: List<ManagedPlaylistEntry>): String = buildString {
        append(HEADER).append('\n')
        entries.forEach { raw ->
            val entry = sanitize(raw)
            val attributeName = attributeValue(entry.identityName.ifEmpty { entry.name })
            append(EXTINF).append("-1 tvg-name=\"").append(attributeName).append("\",")
                .append(entry.name).append('\n')
            if (entry.userAgent.isNotEmpty()) append(USER_AGENT_OPT).append(entry.userAgent).append('\n')
            if (entry.referer.isNotEmpty()) append(REFERER_OPT).append(entry.referer).append('\n')
            if (entry.headers.isNotEmpty()) {
                // JSON escapes any quote or backslash, so the object stays on one line.
                val json = JsonObject(entry.headers.mapValues { (_, value) -> JsonPrimitive(value) })
                append(EXT_HTTP).append(json.toString()).append('\n')
            }
            entry.drmScheme?.let { scheme ->
                append(LICENSE_TYPE_PROP).append(StreamDrm.kodiKeySystem(scheme)).append('\n')
                // A blank key leaves the license server to the manifest.
                if (entry.drmLicense.isNotEmpty()) append(LICENSE_KEY_PROP).append(entry.drmLicense).append('\n')
            }
            append(entry.url).append('\n')
        }
    }

    fun parse(content: String): List<ManagedPlaylistEntry> {
        val entries = mutableListOf<ManagedPlaylistEntry>()
        var name: String? = null
        var tvgName = ""
        var userAgent = ""
        var referer = ""
        var headers: Map<String, String> = emptyMap()
        var drmScheme: com.streamvault.domain.model.DrmScheme? = null
        var drmLicense = ""
        content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            when {
                line.startsWith(HEADER, ignoreCase = true) -> Unit
                line.startsWith(EXTINF, ignoreCase = true) -> {
                    name = extinfTitle(line)
                    tvgName = TVG_NAME.find(line)?.groupValues?.get(1).orEmpty()
                    userAgent = ""
                    referer = ""
                    headers = emptyMap()
                    drmScheme = null
                    drmLicense = ""
                }
                line.startsWith(EXT_HTTP, ignoreCase = true) ->
                    headers = parseHeaders(line.substring(EXT_HTTP.length))
                line.startsWith(LICENSE_TYPE_PROP, ignoreCase = true) ->
                    drmScheme = StreamDrm.schemeFromName(line.substring(LICENSE_TYPE_PROP.length))
                line.startsWith(LICENSE_KEY_PROP, ignoreCase = true) ->
                    drmLicense = line.substring(LICENSE_KEY_PROP.length).trim()
                line.startsWith(USER_AGENT_OPT, ignoreCase = true) ->
                    userAgent = line.substring(USER_AGENT_OPT.length).trim()
                line.startsWith(REFERER_OPT, ignoreCase = true) ->
                    referer = line.substring(REFERER_OPT.length).trim()
                line.startsWith(REFERER_OPT_ALT, ignoreCase = true) ->
                    referer = line.substring(REFERER_OPT_ALT.length).trim()
                line.startsWith("#") -> Unit
                else -> {
                    val entryName = name?.takeIf { it.isNotBlank() } ?: defaultName(line)
                    entries += ManagedPlaylistEntry(
                        name = entryName,
                        url = line,
                        userAgent = userAgent,
                        referer = referer,
                        headers = headers,
                        drmScheme = drmScheme,
                        drmLicense = if (drmScheme == null) "" else drmLicense,
                        identityName = identityNameFor(tvgName, entryName)
                    )
                    name = null
                    tvgName = ""
                    userAgent = ""
                    referer = ""
                    headers = emptyMap()
                    drmScheme = null
                    drmLicense = ""
                }
            }
        }
        return entries
    }

    /**
     * Returns [entry] trimmed and ready to store, or throws with INVALID_INPUT when it cannot be
     * written as a single M3U entry.
     */
    fun sanitize(entry: ManagedPlaylistEntry): ManagedPlaylistEntry {
        // The M3U parser reads `url|Header=value` as header options, so a literal pipe in a
        // stream URL is stored percent-encoded.
        val url = entry.url.trim().replace("|", "%7C")
        val userAgent = entry.userAgent.trim()
        val referer = entry.referer.trim()
        val name = entry.name.trim().ifEmpty { defaultName(url) }
        val drmScheme = entry.drmScheme
        val drmLicense = if (drmScheme == null) "" else entry.drmLicense.trim()
        val identityName = identityNameFor(entry.identityName.trim(), name)
        if (listOf(url, name, identityName).any(::containsLineBreak) ||
            !ManagedPlaylists.isValidHeaderValue(userAgent) || !ManagedPlaylists.isValidHeaderValue(referer)
        ) {
            throw invalid("Line breaks are not allowed")
        }
        if (!isSupportedStreamUrl(url)) throw invalid("Unsupported stream URL")
        if (drmScheme != null && !StreamDrm.isValidLicense(drmScheme, drmLicense)) throw invalid("Invalid DRM license")
        val headers = entry.headers.entries.associate { (name, value) -> name.trim() to value.trim() }
        if (!ManagedPlaylists.isValidHeaders(headers)) throw invalid("Invalid header")
        return ManagedPlaylistEntry(
            name = name,
            url = url,
            userAgent = userAgent,
            referer = referer,
            headers = headers,
            drmScheme = drmScheme,
            drmLicense = drmLicense,
            identityName = identityName
        )
    }

    /** [identityName] for an entry called [name]: blank when both write the same tvg-name. */
    fun identityNameFor(identityName: String, name: String): String =
        identityName.takeIf { attributeValue(it) != attributeValue(name) }.orEmpty()

    private fun attributeValue(value: String): String = value.replace('"', '\'')

    fun isSupportedStreamUrl(url: String): Boolean = ManagedPlaylists.isSupportedStreamUrl(url)

    /** Host of [url], used as the default name when the user gives none. */
    fun defaultName(url: String): String = ManagedPlaylists.hostOf(url)

    /** Same URL ignoring surrounding space and the case of scheme and host. */
    fun sameStream(a: String, b: String): Boolean =
        normalizeForComparison(a.replace("|", "%7C")) == normalizeForComparison(b.replace("|", "%7C"))

    private fun normalizeForComparison(url: String): String {
        val value = url.trim()
        val scheme = value.substringBefore("://", missingDelimiterValue = "")
        if (scheme.isEmpty()) return value
        val rest = value.substringAfter("://")
        val authority = rest.substringBefore('/')
        val path = rest.removePrefix(authority)
        return scheme.lowercase() + "://" + authority.lowercase() + path
    }

    private fun extinfTitle(line: String): String {
        // The title follows the first comma that is outside a quoted attribute value.
        var inQuotes = false
        line.forEachIndexed { index, char ->
            when (char) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return line.substring(index + 1).trim()
            }
        }
        return ""
    }

    private fun containsLineBreak(value: String) = value.any { it == '\n' || it == '\r' }

    private fun invalid(message: String) =
        com.streamvault.domain.model.ManagedPlaylistException(ManagedPlaylistIssue.INVALID_INPUT, message)

    /** `#EXTHTTP` JSON as headers; string values only. Anything this app would not store is dropped. */
    private fun parseHeaders(raw: String): Map<String, String> {
        val json = runCatching { Json.parseToJsonElement(raw.trim()).jsonObject }.getOrNull() ?: return emptyMap()
        val headers = linkedMapOf<String, String>()
        json.forEach { (name, value) ->
            val primitive = value as? JsonPrimitive ?: return@forEach
            if (!primitive.isString) return@forEach
            val headerName = name.trim()
            val headerValue = primitive.content.trim()
            if (ManagedPlaylists.isValidHeaderName(headerName) && headerValue.isNotEmpty() &&
                ManagedPlaylists.isValidHeaderValue(headerValue)
            ) headers[headerName] = headerValue
        }
        return headers.entries.take(ManagedPlaylists.MAX_HEADERS).associate { it.key to it.value }
    }
}
