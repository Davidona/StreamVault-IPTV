package com.streamvault.data.parser

import com.streamvault.domain.repository.M3uSeriesAssignment
import java.net.URI
import java.util.Locale

/**
 * Shared series detection and title parsing for M3U VOD entries.
 *
 * The importer uses [isAutoSeriesCandidate] to route plain M3U series groups / episode names into
 * the existing series classification pipeline, while [inferSeriesAssignment] is also used by the
 * classification repository so automatic import and later user classification group episodes
 * under the exact same series names and episode numbers.
 */
internal object M3uSeriesDetector {
    private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}]+")

    private val SERIES_GROUP_NAMES = setOf(
        // English
        "series", "tv series", "tv show", "tv shows", "show", "shows",
        "tv programmes", "tv programs", "television series",
        // French
        "séries", "séries tv", "series télévisées", "series televisees", "séries télévisées",
        // Spanish / Portuguese / Italian
        "series de tv", "serie de tv", "series de television", "serie", "serie tv",
        "séries de tv", "seriados", "serie de television",
        // German / Polish / Russian
        "serien", "tv serien", "seriale", "сериалы", "сериал",
        // Turkish / Arabic / Hebrew
        "dizi", "diziler", "مسلسلات", "مسلسل", "סדרות", "סדרה",
        // Vietnamese / Chinese / Japanese / Korean
        "phim bộ", "phim bo", "phim truyền hình", "phim truyen hinh",
        "电视剧", "電視劇", "剧集", "劇集", "连续剧", "連續劇", "ドラマ", "드라마"
    ).map(::normalize).toSet()

    private val EPISODE_PATTERNS = listOf(
        Regex("(?i)\\bs\\d{1,2}[\\s._-]*e\\d{1,3}\\b"),
        Regex("(?i)\\b\\d{1,2}x\\d{1,3}\\b"),
        Regex("(?i)\\bseason\\s+\\d{1,2}\\s+episode\\s+\\d{1,3}\\b"),
        Regex("(?i)\\bphần\\s+\\d{1,2}\\s*-\\s*tập\\s+\\d{1,3}\\b"),
        Regex("(?i)\\b(?:episode|ep|tập)\\s+\\d{1,3}\\b")
    )

    private val ASSIGNMENT_PATTERNS = listOf(
        Regex("(?i)^(.*?)[\\s._-]*s(\\d{1,2})[\\s._-]*e(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)[\\s._-]*(\\d{1,2})x(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)\\s+season\\s+(\\d{1,2})\\s+episode\\s+(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)\\s+phần\\s+(\\d{1,2})\\s*-\\s*tập\\s+(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)[\\s._-]*(?:episode|ep|tập)\\s+(\\d{1,3}).*$")
    )

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(NON_WORD_REGEX, " ")
        .trim()

    fun isSeriesGroup(groupTitle: String?): Boolean =
        M3uGroupTitles.split(groupTitle).any { normalize(it) in SERIES_GROUP_NAMES }

    fun hasEpisodePattern(name: String): Boolean =
        EPISODE_PATTERNS.any { it.containsMatchIn(name) }

    /** True for a non-live `.m3u8`/`.ts` URL (live extensions are never auto-classified as series). */
    fun isLiveStreamUrl(url: String): Boolean {
        val path = runCatching { URI(url).path }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?')
        val segment = path.substringAfterLast('/')
        val extension = segment.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        return extension in M3uVodRules.DEFAULT_LIVE_EXTENSIONS
    }

    /**
     * Auto-series candidates must be VOD entries (not live extensions) whose group is a common
     * series group or whose display name carries an explicit episode marker.
     */
    fun isAutoSeriesCandidate(entry: M3uParser.M3uEntry, isVod: Boolean): Boolean {
        if (!isVod || isLiveStreamUrl(entry.url)) return false
        return isSeriesGroup(entry.groupTitle) || hasEpisodePattern(entry.name)
    }

    fun cleanSeriesName(title: String): String = title
        .replace(Regex("(?i)\\b(?:s\\d+e\\d+|\\d+x\\d+|season\\s+\\d+\\s+episode\\s+\\d+|phần\\s+\\d+\\s*-\\s*tập\\s+\\d+)\\b"), "")
        .replace(Regex("(?i)\\b(?:episode|ep|tập)\\s+(?:cuối|\\d+)\\b"), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
        .ifBlank { title.trim() }

    fun inferSeriesAssignment(title: String): M3uSeriesAssignment {
        ASSIGNMENT_PATTERNS.forEach { pattern ->
            val match = pattern.matchEntire(title.trim()) ?: return@forEach
            val groups = match.groupValues
            val hasSeason = groups.size >= 4 && groups[2].toIntOrNull() != null && groups[3].toIntOrNull() != null
            val season = if (hasSeason) groups[2].toInt() else 1
            val episode = if (hasSeason) groups[3].toIntOrNull() else groups.getOrNull(2)?.toIntOrNull()
            if (episode != null) {
                return M3uSeriesAssignment(
                    seriesName = cleanSeriesName(groups[1]),
                    seasonNumber = season.coerceAtLeast(1),
                    episodeNumber = episode.coerceAtLeast(1),
                    episodeTitle = title.trim()
                )
            }
        }
        // Keep the item in the series projection, but mark its episode number as unresolved
        // rather than inventing E1. The original title is retained for manual correction.
        return M3uSeriesAssignment(
            seriesName = cleanSeriesName(title),
            episodeNumber = 0,
            episodeTitle = title.trim()
        )
    }
}
