package com.streamvault.domain.util

import java.net.URI
import java.util.Locale

object StreamEntryUrlPolicy {
    private val allowedSchemes = setOf("http", "https", "rtsp", "rtsps", "rtmp", "udp", "rtp", "file", "content")
    private val schemePattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private const val HEX_DIGITS = "0123456789ABCDEF"

    fun isAllowed(url: String): Boolean = !containsControlSeparators(url) && hasAllowedScheme(url)

    /** True when [url] names an HLS, DASH or M3U manifest, which lists a stream instead of holding the video. */
    fun isPlaylistManifestUrl(url: String): Boolean {
        val name = url.substringBefore('|').substringBefore('?').substringBefore('#').substringAfterLast('/')
        return name.substringAfterLast('.', "").trim().lowercase(Locale.ROOT) in setOf("m3u8", "mpd", "m3u")
    }

    /**
     * Returns the syntactic scheme of [url] (lower-cased), or null when the value does not
     * start with one. Unlike [URI], this does not fail on characters that need escaping.
     */
    fun schemeOf(url: String): String? =
        schemePattern.find(url.trim())?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)

    /** True when [scheme] is one of the stream schemes playlists may reference. */
    fun isAllowedScheme(scheme: String): Boolean = scheme.lowercase(Locale.ROOT) in allowedSchemes

    /**
     * Percent-encodes characters that [URI] rejects (space, `"`, `<`, `>`, `[`, `]`, `{`, `}`,
     * `|`, `\`, `^`, backtick, stray `%`, extra `#`, control and non-ASCII space characters) in
     * the path, query and fragment. The scheme and authority (host, port, IPv6 brackets) are
     * left untouched, and existing `%XX` escapes are preserved, so a URL that [URI] already
     * accepts is returned unchanged.
     */
    fun encodeIllegalCharacters(url: String): String {
        val trimmed = url.trim()
        val scheme = schemePattern.find(trimmed) ?: return trimmed
        var restStart = scheme.range.last + 1
        if (trimmed.startsWith("//", restStart)) {
            val authorityStart = restStart + 2
            var authorityEnd = authorityStart
            while (authorityEnd < trimmed.length && trimmed[authorityEnd] !in "/?#") authorityEnd++
            restStart = authorityEnd
        }
        if (restStart >= trimmed.length) return trimmed
        var needsEncoding = false
        var seenFragment = false
        for (index in restStart until trimmed.length) {
            if (needsEscape(trimmed, index, seenFragment)) {
                needsEncoding = true
                break
            }
            if (trimmed[index] == '#') seenFragment = true
        }
        if (!needsEncoding) return trimmed

        val builder = StringBuilder(trimmed.length + 16)
        builder.append(trimmed, 0, restStart)
        seenFragment = false
        for (index in restStart until trimmed.length) {
            val char = trimmed[index]
            if (needsEscape(trimmed, index, seenFragment)) {
                char.toString().toByteArray(Charsets.UTF_8).forEach { byte ->
                    val value = byte.toInt() and 0xFF
                    builder.append('%')
                        .append(HEX_DIGITS[value shr 4])
                        .append(HEX_DIGITS[value and 0x0F])
                }
            } else {
                builder.append(char)
                if (char == '#') seenFragment = true
            }
        }
        return builder.toString()
    }

    private fun needsEscape(value: String, index: Int, seenFragment: Boolean): Boolean {
        val char = value[index]
        return when {
            char == '%' -> !(index + 2 < value.length && value[index + 1].isHexDigit() && value[index + 2].isHexDigit())
            char == '#' -> seenFragment
            char in " \"<>[]{}|\\^`" -> true
            char.code < 0x20 || char.code == 0x7F -> true
            char.code > 0x7F -> Character.isISOControl(char) || Character.isSpaceChar(char) ||
                Character.isSurrogate(char) && !isValidSurrogate(value, index)
            else -> false
        }
    }

    private fun isValidSurrogate(value: String, index: Int): Boolean {
        val char = value[index]
        return if (Character.isHighSurrogate(char)) {
            index + 1 < value.length && Character.isLowSurrogate(value[index + 1])
        } else {
            index > 0 && Character.isHighSurrogate(value[index - 1])
        }
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun hasAllowedScheme(url: String): Boolean {
        val scheme = runCatching { URI(url.trim()).scheme }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            ?: return false
        return scheme in allowedSchemes
    }

    private fun containsControlSeparators(url: String): Boolean {
        var decoded = url
        repeat(2) {
            decoded = decoded
                .replace("%0A", "\n", ignoreCase = true)
                .replace("%0D", "\r", ignoreCase = true)
                .replace("%09", "\t", ignoreCase = true)
                .replace("%00", "\u0000", ignoreCase = true)
        }
        return decoded.any { it == '\n' || it == '\r' || it == '\t' || it == '\u0000' }
    }
}
