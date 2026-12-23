package com.streamvault.data.parser

import java.net.URI
import java.util.Locale

internal enum class M3uMediaKind {
    LIVE,
    VOD
}

internal enum class M3uVodEvidence {
    EXPLICIT_OVERRIDE,
    XTREAM_SERIES_EPISODE,
    FILE_EXTENSION,
    PATH_SEGMENT,
    LIVE_STREAM_EXTENSION,
    XTREAM_LIVE_PATH,
    LIVE_TEXT_HINT,
    GROUP_KEYWORD,
    NAME_KEYWORD,
    DEFAULT_LIVE
}

internal data class M3uVodClassification(
    val kind: M3uMediaKind,
    val evidence: M3uVodEvidence,
    val confidence: Float
) {
    val isVod: Boolean get() = kind == M3uMediaKind.VOD

    /**
     * An Xtream `/series/<user>/<pass>/<id>.<ext>` episode URL. The M3U pipeline only supports
     * series through manual user assignment, so these must not be imported as movies.
     */
    val isXtreamSeriesEpisode: Boolean get() = evidence == M3uVodEvidence.XTREAM_SERIES_EPISODE
}

/**
 * Xtream accounts seen in one playlist import: `host[:port]` with the `<user>/<pass>` of its
 * `/live/` or `/movie/` entries (and of a `get.php?username=&password=` playlist source). A
 * `/series/<a>/<b>/<n>.ext` URL is an Xtream episode only when `<a>/<b>` is such an account, so a
 * plain file path like `http://nas/series/Friends/S01/01.mkv` is not mistaken for one. Not
 * thread-safe; create one per import attempt.
 */
internal class M3uXtreamAccounts(sourceUrl: String? = null) {
    private val accounts = HashSet<String>()

    init {
        sourceUrl?.let(::observeSource)
    }

    fun observe(url: String) {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return
        val segments = pathSegments(parsed)
        // Xtream's plain live form is /<user>/<pass>/<streamId>[.ts|.m3u8] with no "live" segment.
        if (segments.size == 3 && isBareLiveStream(segments[2])) {
            add(parsed, segments[0], segments[1])
            return
        }
        if (segments.size < 4) return
        val kindIndex = segments.size - 4
        if (segments[kindIndex] != "live" && segments[kindIndex] != "movie") return
        add(parsed, segments[kindIndex + 1], segments[kindIndex + 2])
    }

    /** An extensionless `/<user>/<pass>/<streamId>` link of an account seen in this playlist. */
    fun isKnownBareLiveStream(url: String): Boolean {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        val segments = pathSegments(parsed)
        if (segments.size != 3 || !segments[2].all(Char::isDigit)) return false
        return key(parsed, segments[0], segments[1]) in accounts
    }

    fun isKnownSeriesAccount(url: String): Boolean {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        val segments = pathSegments(parsed)
        if (segments.size < 4) return false
        return key(parsed, segments[segments.size - 3], segments[segments.size - 2]) in accounts
    }

    private fun observeSource(sourceUrl: String) {
        val parsed = runCatching { URI(sourceUrl.trim()) }.getOrNull() ?: return
        val query = parsed.rawQuery ?: return
        val params = query.split('&').associate {
            it.substringBefore('=').lowercase(Locale.ROOT) to it.substringAfter('=', "")
        }
        val user = params["username"]?.takeIf { it.isNotEmpty() } ?: return
        val pass = params["password"]?.takeIf { it.isNotEmpty() } ?: return
        add(parsed, decode(user), decode(pass))
    }

    private fun add(uri: URI, user: String, pass: String) {
        accounts += key(uri, user, pass)
    }

    private fun key(uri: URI, user: String, pass: String): String =
        "${uri.host?.lowercase(Locale.ROOT).orEmpty()}:${uri.port}|${user.lowercase(Locale.ROOT)}|${pass.lowercase(Locale.ROOT)}"

    private fun isBareLiveStream(lastSegment: String): Boolean {
        val base = lastSegment.substringBefore('.')
        val extension = lastSegment.substringAfter('.', "")
        return base.isNotEmpty() && base.all(Char::isDigit) && extension in BARE_LIVE_EXTENSIONS
    }

    private fun pathSegments(uri: URI): List<String> =
        uri.path.orEmpty().lowercase(Locale.ROOT).split('/').filter(String::isNotBlank)

    private fun decode(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private companion object {
        val BARE_LIVE_EXTENSIONS = setOf("", "ts", "m3u8")
    }
}

/**
 * Configurable rules for providers whose naming differs from the defaults. Keywords are matched
 * as words for whitespace-delimited languages and as phrases for languages without spaces.
 */
internal data class M3uVodRules(
    val vodExtensions: Set<String> = DEFAULT_VOD_EXTENSIONS,
    val liveExtensions: Set<String> = DEFAULT_LIVE_EXTENSIONS,
    val vodPathSegments: Set<String> = DEFAULT_VOD_PATH_SEGMENTS,
    val vodKeywords: Set<String> = DEFAULT_VOD_KEYWORDS,
    val liveKeywords: Set<String> = DEFAULT_LIVE_KEYWORDS
) {
    companion object {
        val DEFAULT_VOD_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm", "wmv", "flv", "mpg", "mpeg")
        val DEFAULT_LIVE_EXTENSIONS = setOf("m3u8", "ts")
        val DEFAULT_VOD_PATH_SEGMENTS = setOf("movie", "movies", "vod", "film", "films")
        val DEFAULT_VOD_KEYWORDS = setOf(
            "movie", "movies", "vod", "film", "films", "cinema",
            "película", "películas", "pelicula", "peliculas",
            "filme", "filmes", "kino", "фильм", "фильмы",
            "电影", "電影", "映画", "영화", "أفلام", "סרטים"
        )
        val DEFAULT_LIVE_KEYWORDS = setOf(
            "live", "live tv", "channel", "channels", "canal", "chaîne",
            "direct", "en vivo", "ao vivo", "直播", "ライブ", "مباشر", "שידור חי"
        )
    }
}

/** Deterministic M3U media classifier that exposes why an entry was classified. */
internal class M3uVodClassifier(
    private val rules: M3uVodRules = M3uVodRules()
) {
    fun classify(
        entry: M3uParser.M3uEntry,
        override: M3uMediaKind? = null,
        xtreamAccounts: M3uXtreamAccounts? = null
    ): M3uVodClassification {
        override?.let {
            return M3uVodClassification(it, M3uVodEvidence.EXPLICIT_OVERRIDE, 1.0f)
        }

        val path = decodedPath(entry.url)
        val segments = path.split('/').filter(String::isNotBlank)
        val extension = segments.lastOrNull()?.substringAfterLast('.', missingDelimiterValue = "")

        if (isXtreamSeriesEpisodePath(segments) &&
            (xtreamAccounts == null || xtreamAccounts.isKnownSeriesAccount(entry.url))
        ) {
            return M3uVodClassification(M3uMediaKind.VOD, M3uVodEvidence.XTREAM_SERIES_EPISODE, 1.0f)
        }
        if (extension in rules.vodExtensions) {
            return M3uVodClassification(M3uMediaKind.VOD, M3uVodEvidence.FILE_EXTENSION, 1.0f)
        }
        if (segments.any { it in rules.vodPathSegments }) {
            return M3uVodClassification(M3uMediaKind.VOD, M3uVodEvidence.PATH_SEGMENT, 0.95f)
        }
        if (extension in rules.liveExtensions) {
            return M3uVodClassification(M3uMediaKind.LIVE, M3uVodEvidence.LIVE_STREAM_EXTENSION, 0.95f)
        }

        // Xtream's plain live link says more than a "cinema" or "kino" in its group or name.
        if (xtreamAccounts?.isKnownBareLiveStream(entry.url) == true) {
            return M3uVodClassification(M3uMediaKind.LIVE, M3uVodEvidence.XTREAM_LIVE_PATH, 0.9f)
        }

        val group = normalize(entry.groupTitle)
        val name = normalize(entry.name)
        if (matchesAny(group, rules.liveKeywords) || matchesAny(name, rules.liveKeywords)) {
            return M3uVodClassification(M3uMediaKind.LIVE, M3uVodEvidence.LIVE_TEXT_HINT, 0.8f)
        }
        if (matchesAny(group, rules.vodKeywords)) {
            return M3uVodClassification(M3uMediaKind.VOD, M3uVodEvidence.GROUP_KEYWORD, 0.7f)
        }
        if (matchesAny(name, rules.vodKeywords)) {
            return M3uVodClassification(M3uMediaKind.VOD, M3uVodEvidence.NAME_KEYWORD, 0.55f)
        }
        return M3uVodClassification(M3uMediaKind.LIVE, M3uVodEvidence.DEFAULT_LIVE, 1.0f)
    }

    /** `series/<user>/<pass>/<numeric id>[.ext]`, optionally behind a base path prefix. */
    private fun isXtreamSeriesEpisodePath(segments: List<String>): Boolean {
        if (segments.size < 4) return false
        val seriesIndex = segments.size - 4
        if (segments[seriesIndex] != "series") return false
        val id = segments.last().substringBeforeLast('.')
        return id.isNotEmpty() && id.all(Char::isDigit)
    }

    private fun decodedPath(url: String): String = runCatching { URI(url).path }
        .getOrNull()
        ?.lowercase(Locale.ROOT)
        ?: url.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(NON_WORD_REGEX, " ")
        .trim()

    private val normalizedVodKeywords: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        rules.vodKeywords.map(::normalize)
    }
    private val normalizedLiveKeywords: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        rules.liveKeywords.map(::normalize)
    }

    private fun matchesAny(value: String, keywords: Set<String>): Boolean {
        if (value.isEmpty()) return false
        val paddedValue = " $value "
        val normalizedKeywords = when {
            keywords === rules.vodKeywords -> normalizedVodKeywords
            keywords === rules.liveKeywords -> normalizedLiveKeywords
            else -> keywords.map(::normalize)
        }
        return normalizedKeywords.any { normalizedKeyword ->
            normalizedKeyword.isNotEmpty() && (
                paddedValue.contains(" $normalizedKeyword ") ||
                    (normalizedKeyword.none(Char::isWhitespace) &&
                        normalizedKeyword.any { it.code > 127 } &&
                        value.contains(normalizedKeyword))
                )
        }
    }

    private companion object {
        val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}]+")
    }
}
