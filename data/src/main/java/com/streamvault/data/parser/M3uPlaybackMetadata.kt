package com.streamvault.data.parser

import com.streamvault.data.remote.http.isValidHttpHeader
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StaticClearKeyLicense
import com.streamvault.domain.model.StreamDrm
import com.streamvault.domain.model.StreamLinkOptions
import com.streamvault.domain.model.StreamType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.streamvault.domain.model.ManagedPlaylists
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

private const val METADATA_VERSION = 1
private const val MAX_HEADER_COUNT = 32
private const val MAX_HEADER_NAME_LENGTH = 128
private const val MAX_HEADER_VALUE_LENGTH = ManagedPlaylists.MAX_HEADER_VALUE_LENGTH
private const val MAX_METADATA_LENGTH = 32_768
private const val EXT_HTTP_TAG = "#EXTHTTP:"

data class M3uPlaybackMetadata(
    val version: Int = METADATA_VERSION,
    val manifestType: StreamType? = null,
    val drmScheme: DrmScheme? = null,
    val licenseUrl: String? = null,
    val licenseUrlFromManifest: Boolean = false,
    val staticClearKeyLicense: StaticClearKeyLicense? = null,
    val manifestHeaders: Map<String, String> = emptyMap(),
    val streamHeaders: Map<String, String> = emptyMap(),
    val commonHeaders: Map<String, String> = emptyMap(),
    val licenseHeaders: Map<String, String> = emptyMap(),
    val userAgent: String? = null,
    val referer: String? = null
)

class M3uPlaybackMetadataBuilder {
    /**
     * One way of declaring DRM. Kodi has three: the old `license_type` + `license_key` pair, the
     * one-line `drm_legacy` (Kodi 21) and the JSON `drm` (Kodi 22). A playlist meant for several
     * Kodi versions may carry more than one; the newest form wins, whatever the line order.
     */
    private class DrmSource {
        var scheme: DrmScheme? = null
        var licenseKey: String? = null
        var licenseUrlFromManifest: Boolean = false
        val headers = linkedMapOf<String, String>()
    }

    private var manifestType: StreamType? = null
    private var mimeManifestType: StreamType? = null
    private val kodiDrm = DrmSource()
    private var legacyDrm: DrmSource? = null
    private var jsonDrm: DrmSource? = null
    private val manifestHeaders = linkedMapOf<String, String>()
    private val streamHeaders = linkedMapOf<String, String>()
    private val commonHeaders = linkedMapOf<String, String>()
    private val licenseHeaders = linkedMapOf<String, String>()
    private var userAgent: String? = null
    private var referer: String? = null

    fun applyDirective(line: String) {
        val trimmed = line.trim()
        when {
            trimmed.startsWith("#KODIPROP:", ignoreCase = true) -> {
                val property = trimmed.substringAfter(':', missingDelimiterValue = "")
                val separator = property.indexOf('=')
                if (separator <= 0) return
                applyProperty(
                    key = property.substring(0, separator).trim(),
                    value = property.substring(separator + 1).trim()
                )
            }

            trimmed.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                val property = trimmed.substringAfter(':', missingDelimiterValue = "")
                val separator = property.indexOf('=')
                if (separator <= 0) return
                val key = property.substring(0, separator).trim().lowercase(Locale.ROOT)
                val value = property.substring(separator + 1).trim()
                when (key) {
                    "http-user-agent" ->
                        if (canSendHeader("User-Agent", value)) userAgent = value.takeIf(String::isNotBlank)
                    "http-referrer", "http-referer" ->
                        if (canSendHeader("Referer", value)) referer = value.takeIf(String::isNotBlank)
                    "http-origin" -> applyHeader("Origin", value)
                }
            }

            trimmed.startsWith(EXT_HTTP_TAG, ignoreCase = true) ->
                applyExtHttpHeaders(trimmed.substring(EXT_HTTP_TAG.length))
        }
    }

    /**
     * `#EXTHTTP:{"Cookie":"...","Referer":"...","User-Agent":"..."}` (Kodi/TiviMate style): a JSON
     * object of request headers for the entry. Non-string values are ignored; a malformed object
     * is skipped without affecting the entry.
     */
    private fun applyExtHttpHeaders(rawJson: String) {
        val json = rawJson.trim()
        if (json.isEmpty() || json.length > MAX_METADATA_LENGTH) return
        val headers = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject }
            .getOrNull() ?: return
        headers.forEach { (name, value) ->
            val primitive = value as? kotlinx.serialization.json.JsonPrimitive ?: return@forEach
            if (!primitive.isString) return@forEach
            applyHeader(name, primitive.content)
        }
    }

    fun putHeaderMap(target: String, headers: Map<String, String>) {
        headers.forEach { (name, value) ->
            putHeader(target, name, value)
        }
    }

    /**
     * One `name=value` option from a `URL|options` stream line. `drmScheme` and `drmLicense` (and
     * their Kodi names) declare DRM like `license_type` and `license_key`; anything else is a header.
     * The license is used as is: a license URL, or ClearKey `KID:KEY` pairs, never sent as a header.
     */
    fun applyLinkOption(name: String, value: String) {
        when {
            StreamLinkOptions.isDrmScheme(name) -> kodiDrm.scheme = parseDrmScheme(value)
            StreamLinkOptions.isDrmLicense(name) -> {
                kodiDrm.licenseKey = value.trim().takeIf(String::isNotBlank)
                kodiDrm.licenseUrlFromManifest = kodiDrm.licenseKey == null
                // Keys alone, with no scheme named, can only be ClearKey.
                if (kodiDrm.scheme == null && StreamDrm.parseClearKeyPairs(value) != null) {
                    kodiDrm.scheme = DrmScheme.CLEARKEY
                }
            }
            else -> applyHeader(name, value)
        }
    }

    fun applyHeader(name: String, value: String) {
        val normalizedName = name.trim()
        val normalizedValue = value.trim()
        if (normalizedName.isEmpty() || normalizedValue.isEmpty()) return
        if (normalizedName.length > MAX_HEADER_NAME_LENGTH || normalizedValue.length > MAX_HEADER_VALUE_LENGTH) return
        if (normalizedName.any(Char::isISOControl) ||
            normalizedValue.any { it == '\r' || it == '\n' || it == '\t' }
        ) return
        if (!canSendHeader(normalizedName, normalizedValue)) return
        when {
            normalizedName.equals("User-Agent", ignoreCase = true) ||
                normalizedName.equals("http-user-agent", ignoreCase = true) ->
                userAgent = normalizedValue.takeIf(String::isNotBlank)

            normalizedName.equals("Referer", ignoreCase = true) ||
                normalizedName.equals("Referrer", ignoreCase = true) ||
                normalizedName.equals("http-referrer", ignoreCase = true) ||
                normalizedName.equals("http-referer", ignoreCase = true) ->
                referer = normalizedValue.takeIf(String::isNotBlank)

            else -> putHeader("common", normalizedName, normalizedValue)
        }
    }

    fun build(): M3uPlaybackMetadata? {
        val manifestType = manifestType ?: mimeManifestType
        val drm = jsonDrm ?: legacyDrm ?: kodiDrm
        val drmScheme = drm.scheme
        val licenseKey = drm.licenseKey
        val licenseUrlFromManifest = drm.licenseUrlFromManifest
        putHeaderMap("license", drm.headers)
        val remoteLicenseUrl = licenseKey
            ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            ?.takeIf { it.length <= MAX_METADATA_LENGTH }
        val staticLicense = if (drmScheme == DrmScheme.CLEARKEY && remoteLicenseUrl == null) {
            licenseKey?.let(::parseStaticClearKeyLicense)
        } else {
            null
        }
        val hasContent = manifestType != null || drmScheme != null || remoteLicenseUrl != null ||
            licenseUrlFromManifest || staticLicense != null || manifestHeaders.isNotEmpty() || streamHeaders.isNotEmpty() ||
            commonHeaders.isNotEmpty() || licenseHeaders.isNotEmpty() ||
            !userAgent.isNullOrBlank() || !referer.isNullOrBlank()
        if (!hasContent) return null
        return M3uPlaybackMetadata(
            manifestType = manifestType,
            drmScheme = drmScheme,
            licenseUrl = remoteLicenseUrl,
            licenseUrlFromManifest = licenseUrlFromManifest,
            staticClearKeyLicense = staticLicense,
            manifestHeaders = manifestHeaders.toMap(),
            streamHeaders = streamHeaders.toMap(),
            commonHeaders = commonHeaders.toMap(),
            licenseHeaders = licenseHeaders.toMap(),
            userAgent = userAgent,
            referer = referer
        )
    }

    private fun applyProperty(key: String, value: String) {
        val normalizedKey = key.lowercase(Locale.ROOT)
        when (normalizedKey) {
            "inputstream.adaptive.manifest_type" -> manifestType = parseManifestType(value)
            // Kodi's list-item MIME type; replaces manifest_type (deprecated in Kodi 21, removed in
            // 22). An explicit manifest_type still wins, whatever the line order.
            "mimetype" -> mimeManifestType = parseMimeManifestType(value)
            "inputstream.adaptive.license_type" -> kodiDrm.scheme = parseDrmScheme(value)
            "inputstream.adaptive.license_key" -> applyLicenseKey(value)
            "inputstream.adaptive.drm_legacy" -> applyLegacyDrm(value)
            "inputstream.adaptive.drm" -> applyJsonDrm(value)
            "inputstream.adaptive.manifest_headers" -> parseHeaders(value)?.let { putHeaderMap("manifest", it) }
            "inputstream.adaptive.stream_headers" -> parseHeaders(value)?.let { putHeaderMap("stream", it) }
            "inputstream.adaptive.common_headers" -> parseHeaders(value)?.let { putHeaderMap("common", it) }
            "inputstream.adaptive.license_headers" -> parseHeaders(value)?.let { putHeaderMap("license", it) }
        }
    }

    /**
     * Kodi 21 `drm_legacy`: `keysystem[|license URL, ClearKey kid:key pairs or data: URI[|headers]]`.
     * Only the key system is required; without a license the manifest supplies it. Header values
     * are URL-encoded by the playlist author, so `+` means a space.
     */
    private fun applyLegacyDrm(raw: String) {
        val fields = raw.split('|', limit = 3)
        val scheme = parseDrmScheme(fields[0]) ?: return
        val source = DrmSource()
        source.scheme = scheme
        source.licenseKey = fields.getOrNull(1)?.trim()?.takeIf(String::isNotBlank)
        source.licenseUrlFromManifest = source.licenseKey == null
        fields.getOrNull(2)
            ?.let { parseHeaders(it, plusIsSpace = true) }
            ?.let(source.headers::putAll)
        legacyDrm = source
    }

    /**
     * Kodi 22 `drm`: a JSON object keyed by key system, for example
     * `{"com.widevine.alpha":{"license":{"server_url":"https://...","req_headers":"A=b&C=d"}}}` or
     * `{"org.w3.clearkey":{"license":{"keyids":{"<kid hex>":"<key hex>"}}}}`. With several supported
     * key systems the lowest `priority` wins, then the first listed. Key systems the player can't
     * use (`none`, WisePlay) and options it has no equivalent for (certificates, request wrappers)
     * are ignored.
     */
    private fun applyJsonDrm(raw: String) {
        if (raw.length > MAX_METADATA_LENGTH) return
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject }
            .getOrNull() ?: return
        var chosen: Pair<DrmScheme, JsonObject>? = null
        var chosenPriority = Int.MAX_VALUE
        for ((keySystem, value) in root) {
            val scheme = parseDrmScheme(keySystem) ?: continue
            val config = value as? JsonObject ?: continue
            val priority = (config["priority"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: Int.MAX_VALUE
            if (chosen == null || priority < chosenPriority) {
                chosen = scheme to config
                chosenPriority = priority
            }
        }
        val (scheme, config) = chosen ?: return
        val license = config["license"] as? JsonObject
        val keyPairs = (license?.get("keyids") as? JsonObject)
            ?.mapNotNull { (kid, key) -> (key as? JsonPrimitive)?.takeIf { it.isString }?.let { "$kid:${it.content}" } }
            .orEmpty()
        val serverUrl = license?.jsonString("server_url")
        val source = DrmSource()
        source.scheme = scheme
        source.licenseKey = when {
            scheme == DrmScheme.CLEARKEY && keyPairs.isNotEmpty() -> keyPairs.joinToString(",")
            else -> serverUrl
        }
        source.licenseUrlFromManifest = source.licenseKey == null
        license?.jsonString("req_headers")
            ?.let { parseHeaders(it, plusIsSpace = true) }
            ?.let(source.headers::putAll)
        jsonDrm = source
    }

    private fun applyLicenseKey(raw: String) {
        val parts = raw.split('|', limit = 3)
        kodiDrm.licenseKey = parts.firstOrNull()?.trim()?.takeIf(String::isNotBlank)
        kodiDrm.licenseUrlFromManifest = kodiDrm.licenseKey == null
        parts.getOrNull(1)
            ?.let(::parseHeaders)
            ?.let(kodiDrm.headers::putAll)
    }

    /**
     * False for a header the HTTP client refuses, such as a value with a curly quote or an accented
     * letter. Sending it would fail every request of the channel, so only that header is skipped.
     */
    private fun canSendHeader(name: String, value: String): Boolean = isValidHttpHeader(name, value)

    private fun putHeader(target: String, rawName: String, rawValue: String) {
        val name = rawName.trim()
        val value = rawValue.trim()
        if (name.isBlank() || name.length > MAX_HEADER_NAME_LENGTH || value.length > MAX_HEADER_VALUE_LENGTH) return
        if (name.any(Char::isISOControl) || value.any { it == '\r' || it == '\n' }) return
        if (!canSendHeader(name, value)) return
        if (name.equals("Host", ignoreCase = true) ||
            name.equals("Content-Length", ignoreCase = true) ||
            name.equals("Transfer-Encoding", ignoreCase = true) ||
            name.equals("Connection", ignoreCase = true)
        ) return
        val map = when (target) {
            "manifest" -> manifestHeaders
            "stream" -> streamHeaders
            "license" -> licenseHeaders
            else -> commonHeaders
        }
        map.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let(map::remove)
        if (manifestHeaders.size + streamHeaders.size + commonHeaders.size + licenseHeaders.size >= MAX_HEADER_COUNT) return
        map[name] = value
    }

    /**
     * `name=value&name=value`. The old Kodi properties take raw values (Kodi encodes them), so a
     * literal `+` is kept for base64 tokens; `drm_legacy` and `drm` take URL-encoded values, where
     * `+` is a space ([plusIsSpace]).
     */
    private fun parseHeaders(raw: String, plusIsSpace: Boolean = false): Map<String, String>? {
        if (raw.length > MAX_METADATA_LENGTH) return null
        val result = linkedMapOf<String, String>()
        raw.split('&').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val name = decode(part.substring(0, separator), plusIsSpace)
            val value = decode(part.substring(separator + 1), plusIsSpace)
            if (name.isNotBlank() && value.isNotBlank()) result[name] = value
        }
        return result
    }

    private fun decode(value: String, plusIsSpace: Boolean): String = runCatching {
        val escaped = if (plusIsSpace) value else value.replace("+", "%2B")
        URLDecoder.decode(escaped, StandardCharsets.UTF_8.name())
    }.getOrDefault(value)
}

object M3uPlaybackMetadataCodec {
    fun fingerprint(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    fun encode(metadata: M3uPlaybackMetadata): String {
        val root = buildJsonObject {
            put("version", metadata.version)
            metadata.manifestType?.let { put("manifestType", it.name) }
            metadata.drmScheme?.let { put("drmScheme", it.name) }
            metadata.licenseUrl?.let { put("licenseUrl", it) }
            if (metadata.licenseUrlFromManifest) put("licenseUrlFromManifest", true)
            put("manifestHeaders", metadata.manifestHeaders.toJsonObject())
            put("streamHeaders", metadata.streamHeaders.toJsonObject())
            put("commonHeaders", metadata.commonHeaders.toJsonObject())
            put("licenseHeaders", metadata.licenseHeaders.toJsonObject())
            metadata.userAgent?.let { put("userAgent", it) }
            metadata.referer?.let { put("referer", it) }
            put("staticClearKeyKeys", buildJsonArray {
                metadata.staticClearKeyLicense?.keys
                    ?.sortedBy { it.keyIdBase64Url }
                    ?.forEach { key ->
                        add(buildJsonObject {
                            put("kid", key.keyIdBase64Url)
                            put("key", key.keyBase64Url)
                        })
                    }
            })
        }
        return root.toString()
    }

    fun decode(raw: String?): M3uPlaybackMetadata? {
        if (raw.isNullOrBlank() || raw.length > MAX_METADATA_LENGTH) return null
        return runCatching {
            val root = kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
            if (root["version"]?.jsonPrimitive?.intOrNull != METADATA_VERSION) return null
            val builder = M3uPlaybackMetadataBuilder()
            root.stringValue("manifestType")
                .takeIf(String::isNotBlank)
                ?.let { builder.applyDirective("#KODIPROP:inputstream.adaptive.manifest_type=$it") }
            root.stringValue("drmScheme")
                .takeIf(String::isNotBlank)
                ?.let { builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=$it") }
            root.stringValue("licenseUrl")
                .takeIf(String::isNotBlank)
                ?.let { builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=$it") }
            if (root["licenseUrlFromManifest"]?.jsonPrimitive?.contentOrNull?.toBoolean() == true) {
                builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=|")
            }
            applyJsonHeaders(root["manifestHeaders"]?.jsonObject, "manifest", builder)
            applyJsonHeaders(root["streamHeaders"]?.jsonObject, "stream", builder)
            applyJsonHeaders(root["commonHeaders"]?.jsonObject, "common", builder)
            applyJsonHeaders(root["licenseHeaders"]?.jsonObject, "license", builder)
            root.stringValue("userAgent")
                .takeIf(String::isNotBlank)
                ?.let { builder.applyDirective("#EXTVLCOPT:http-user-agent=$it") }
            root.stringValue("referer")
                .takeIf(String::isNotBlank)
                ?.let { builder.applyDirective("#EXTVLCOPT:http-referer=$it") }
            val keys = root["staticClearKeyKeys"]?.jsonArray
            if (keys != null && keys.isNotEmpty()) {
                val rawKeys = buildString {
                    for (index in keys.indices) {
                        if (index > 0) append(',')
                        val key = keys[index].jsonObject
                        append(key.stringValue("kid"))
                        append(':')
                        append(key.stringValue("key"))
                    }
                }
                builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=$rawKeys")
            }
            builder.build()
        }.getOrNull()
    }

    private fun applyJsonHeaders(json: JsonObject?, target: String, builder: M3uPlaybackMetadataBuilder) {
        if (json == null) return
        builder.putHeaderMap(target, json.mapValues { it.value.jsonPrimitive.content })
    }
}

private fun Map<String, String>.toJsonObject(): JsonObject = buildJsonObject {
    forEach { (name, value) -> put(name, value) }
}

private fun JsonObject.stringValue(name: String): String =
    this[name]?.jsonPrimitive?.contentOrNull.orEmpty()

/** A non-blank JSON string field, or null when absent, blank or not a string. */
private fun JsonObject.jsonString(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf(String::isNotBlank)

// The enum names ("smooth_streaming", "mpeg_ts") are what M3uPlaybackMetadataCodec stores, so they
// must parse back for the persisted metadata to survive a round trip.
private fun parseManifestType(raw: String): StreamType? = when (raw.trim().lowercase(Locale.ROOT)) {
    "mpd", "dash" -> StreamType.DASH
    "m3u8", "hls" -> StreamType.HLS
    "ism", "isml", "smoothstreaming", "smooth_streaming" -> StreamType.SMOOTH_STREAMING
    "mpeg_ts" -> StreamType.MPEG_TS
    else -> null
}

/** Stream types a Kodi `#KODIPROP:mimetype=` can declare; other MIME types leave detection alone. */
private fun parseMimeManifestType(raw: String): StreamType? =
    when (raw.substringBefore(';').trim().lowercase(Locale.ROOT)) {
        "application/dash+xml" -> StreamType.DASH
        "application/x-mpegurl", "application/vnd.apple.mpegurl",
        "audio/mpegurl", "audio/x-mpegurl" -> StreamType.HLS
        "application/vnd.ms-sstr+xml" -> StreamType.SMOOTH_STREAMING
        "video/mp2t" -> StreamType.MPEG_TS
        else -> null
    }

private fun parseDrmScheme(raw: String): DrmScheme? = when (raw.trim().lowercase(Locale.ROOT)) {
    "widevine", "com.widevine.alpha" -> DrmScheme.WIDEVINE
    "playready", "com.microsoft.playready" -> DrmScheme.PLAYREADY
    "clearkey", "org.w3.clearkey" -> DrmScheme.CLEARKEY
    else -> null
}

private fun parseStaticClearKeyLicense(raw: String): StaticClearKeyLicense? {
    val clearKeyJson = decodeClearKeyDataUri(raw.trim())
    val normalizedRaw = clearKeyJson ?: raw
    if (normalizedRaw.length > MAX_METADATA_LENGTH) return null
    val pairs = when {
        normalizedRaw.trim().startsWith("{") -> parseJsonKeyPairs(normalizedRaw)
        else -> normalizedRaw.split(',').mapNotNull { token ->
            val separator = token.indexOf(':')
            if (separator <= 0) return@mapNotNull null
            token.substring(0, separator).trim() to token.substring(separator + 1).trim()
        }
    }
    // Shared with links added by hand (Single stream), so both decode keys the same way.
    return StreamDrm.clearKeyLicense(pairs)
}

private fun decodeClearKeyDataUri(raw: String): String? {
    val prefix = "data:application/json;base64,"
    if (!raw.startsWith(prefix, ignoreCase = true) || raw.length > MAX_METADATA_LENGTH) return null
    val encoded = raw.substring(prefix.length)
    return runCatching {
        String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8)
    }.getOrNull()
}

private fun parseJsonKeyPairs(raw: String): List<Pair<String, String>> = runCatching {
    val root = kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
    val keys = root["keys"]?.jsonArray
    if (keys != null) {
        keys.mapNotNull { element ->
            val item = element.jsonObject
            val kid = item.stringValue("kid")
            val key = item.stringValue("k")
            (kid to key).takeIf { kid.isNotBlank() && key.isNotBlank() }
        }
    } else {
        root.mapNotNull { (name, value) ->
            val key = value.jsonPrimitive.contentOrNull.orEmpty()
            (name to key).takeIf { name.isNotBlank() && key.isNotBlank() }
        }
    }
}.getOrDefault(emptyList())

