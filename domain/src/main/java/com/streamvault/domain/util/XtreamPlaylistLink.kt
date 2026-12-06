package com.streamvault.domain.util

import java.io.ByteArrayOutputStream
import java.net.URI

/**
 * Shared parsing helpers for pasted Xtream `.../get.php?username=u&password=p&type=m3u` links,
 * used by both the setup validator and the add-provider use case.
 */
object XtreamPlaylistLink {
    private const val GET_PHP_SUFFIX = "/get.php"

    /** True when the URI path ends with `/get.php` (case-insensitive). */
    fun isGetPhpPath(uri: URI): Boolean = uri.rawPath.orEmpty().lowercase().endsWith(GET_PHP_SUFFIX)

    /**
     * Raw path prefix in front of `/get.php` (for example `/panel`), or an empty string when
     * `get.php` sits at the host root. Never ends with `/`.
     */
    fun pathPrefix(uri: URI): String {
        val rawPath = uri.rawPath.orEmpty()
        if (!rawPath.lowercase().endsWith(GET_PHP_SUFFIX)) return ""
        return rawPath.dropLast(GET_PHP_SUFFIX.length).trimEnd('/')
    }

    /** Parses a raw query string into decoded key/value pairs; `+` stays a literal plus sign. */
    fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&')
            .mapNotNull { part ->
                val key = part.substringBefore('=', "").takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                decodePercentEscapes(key) to decodePercentEscapes(part.substringAfter('=', ""))
            }
            .toMap()
    }

    /**
     * RFC 3986 percent decoding: only `%XX` escapes are decoded (as UTF-8). A literal `+` is kept
     * as `+`, unlike `URLDecoder`, which is for form encoding. Malformed escapes stay literal.
     */
    fun decodePercentEscapes(value: String): String {
        if (value.indexOf('%') < 0) return value
        val out = StringBuilder(value.length)
        val bytes = ByteArrayOutputStream()
        var i = 0
        fun flush() {
            if (bytes.size() > 0) {
                out.append(String(bytes.toByteArray(), Charsets.UTF_8))
                bytes.reset()
            }
        }
        while (i < value.length) {
            val c = value[i]
            val hi = if (c == '%' && i + 2 < value.length) Character.digit(value[i + 1], 16) else -1
            val lo = if (hi >= 0) Character.digit(value[i + 2], 16) else -1
            if (hi >= 0 && lo >= 0) {
                bytes.write(hi * 16 + lo)
                i += 3
            } else {
                flush()
                out.append(c)
                i++
            }
        }
        flush()
        return out.toString()
    }
}
