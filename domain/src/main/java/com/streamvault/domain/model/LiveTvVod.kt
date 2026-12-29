package com.streamvault.domain.model

import java.text.Normalizer
import java.util.Locale

enum class LiveTvVodKind {
    MOVIE,
    SERIES_EPISODE
}

/** One live channel airing a movie or series episode. */
data class LiveTvVodShowing(
    val channel: Channel,
    val program: Program,
    val startTime: Long = program.startTime,
    val endTime: Long = program.endTime,
) {
    fun isLiveAt(now: Long): Boolean = startTime <= now && now < endTime
}

/** A movie or series episode currently airing on one or more live channels. */
data class LiveTvVodAiring(
    val kind: LiveTvVodKind,
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val description: String = "",
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val posterUrl: String? = null,
    val imageUrl: String? = null,
    val matchedMovieId: Long? = null,
    val matchedSeriesId: Long? = null,
    val showings: List<LiveTvVodShowing>,
    val isAdult: Boolean = false,
    val isUserProtected: Boolean = false,
) {
    init {
        require(showings.isNotEmpty()) { "showings must not be empty" }
    }

    val primaryShowing: LiveTvVodShowing get() = showings.first()
    val extraChannelCount: Int get() = (showings.size - 1).coerceAtLeast(0)

    /** Artwork supplied by the guide or a matched on-demand title; channel logos are handled separately. */
    val artworkUrl: String?
        get() = imageUrl?.takeIf { it.isNotBlank() } ?: posterUrl?.takeIf { it.isNotBlank() }

    fun isLiveAt(now: Long): Boolean = primaryShowing.isLiveAt(now)

    fun progressAt(now: Long): Float = liveTvVodProgress(now, primaryShowing.startTime, primaryShowing.endTime)

    fun minutesRemainingAt(now: Long): Int? = liveTvVodMinutesRemaining(now, primaryShowing.endTime)
}

/** Fraction of the programme already aired, clamped to `0f..1f`; `0f` for invalid timestamps. */
fun liveTvVodProgress(now: Long, startTime: Long, endTime: Long): Float {
    if (endTime <= startTime) return 0f
    if (now <= startTime) return 0f
    if (now >= endTime) return 1f
    return ((now - startTime).toDouble() / (endTime - startTime).toDouble()).toFloat().coerceIn(0f, 1f)
}

/** Whole minutes left, rounded up so a nearly finished programme reads "1m left"; null once it ended. */
fun liveTvVodMinutesRemaining(now: Long, endTime: Long): Int? {
    val remainingMs = endTime - now
    if (remainingMs <= 0L) return null
    val minutes = (remainingMs + 59_999L) / 60_000L
    return minutes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
}

/** A single EPG programme classified as a movie or series episode. */
data class LiveTvVodClassification(
    val kind: LiveTvVodKind,
    val key: String,
    val title: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val matchedMovieId: Long? = null,
    val matchedSeriesId: Long? = null,
    val posterUrl: String? = null,
    val isAdult: Boolean = false,
    val isUserProtected: Boolean = false,
)

/** One classified programme on one channel, before duplicate airings are grouped. */
data class LiveTvVodCandidate(
    val classification: LiveTvVodClassification,
    val channel: Channel,
    val program: Program,
)

/** On-demand titles indexed by normalized name, used to enrich and identify live programmes. */
data class LiveTvVodCatalog(
    val moviesByTitle: Map<String, Movie> = emptyMap(),
    val seriesByTitle: Map<String, Series> = emptyMap(),
) {
    companion object {
        fun of(
            movies: List<Movie> = emptyList(),
            series: List<Series> = emptyList(),
        ): LiveTvVodCatalog {
            val movieMap = buildMap {
                movies.sortedBy { it.id }.forEach { movie ->
                    val key = LiveTvVodClassifier.normalizeLiveVodTitle(movie.name)
                    if (key.isNotEmpty()) putIfAbsent(key, movie)
                }
            }
            val seriesMap = buildMap {
                series.sortedBy { it.id }.forEach { item ->
                    val key = LiveTvVodClassifier.normalizeLiveVodTitle(item.name)
                    if (key.isNotEmpty()) putIfAbsent(key, item)
                }
            }
            return LiveTvVodCatalog(movieMap, seriesMap)
        }
    }
}

/**
 * Classifies EPG programmes using XMLTV categories, season/episode markers in the title or
 * description, and optional title matching against on-demand movies and series.
 */
object LiveTvVodClassifier {
    private data class EpisodeMarker(
        val seasonNumber: Int?,
        val episodeNumber: Int?,
        val range: IntRange? = null,
    )

    private val sxeRegex = Regex(
        pattern = """(?i)\b[st]\s*(\d{1,2})\s*[._/\- ]?\s*ep?\s*(\d{1,3})\b""",
    )
    private val nxmRegex = Regex(
        pattern = """(?i)(?<![\p{L}\p{N}])(\d{1,2})\s*[x]\s*(\d{1,3})(?![\p{L}\p{N}])""",
    )
    private val seasonEpisodeRegex = Regex(
        pattern = """(?i)\b(?:season|saison|temporada|stagione|staffel|sezon)\s*(\d{1,2})\s*[,:\-]?\s*(?:episode|episodio|épisode|folge|capitulo|capítulo|bölüm|ep|e)\s*(\d{1,3})\b""",
    )
    private val standaloneEpisodeRegex = Regex(
        pattern = """(?i)\b(?:episode|episodio|épisode|folge|capitulo|capítulo|bölüm)\s*(\d{1,3})\b""",
    )
    private val trailingTagRegex = Regex(
        pattern = """\s*[\(\[]\s*(?:\d{4}|[A-Za-z]{2,4})\s*[\)\]]\s*$""",
    )
    private val whitespaceRegex = Regex("""\s+""")
    private val nonWordRegex = Regex("""[^\p{L}\p{N}]+""")
    private val combinedSeparatorsRegex = Regex("""\s*[-–—:|]\s*[-–—:|]\s*""")
    private val markRegex = Regex("""\p{M}+""")

    private fun normalizeCategory(raw: String): String =
        stripDiacritics(raw.trim().lowercase(Locale.ROOT))
            .replace("&", " and ")
            .replace(nonWordRegex, " ")
            .trim()

    private val movieCategoryTokens = setOf(
        "movie", "movies", "film", "films", "cinema", "cine", "pelicula", "peliculas",
        "filme", "filmes", "telefilm", "telefilms", "kino", "tvmovie", "featurefilm",
        "فيلم", "افلام", "فلم", "فیلم", "фильм", "фильмы", "кино", "фільм", "фільми",
        "кіно", "ταινια", "ταινιες", "סרט", "סרטים",
    ).map(::normalizeCategory).filter(String::isNotEmpty).toSet()

    private val seriesCategoryTokens = setOf(
        "series", "serie", "series", "serien", "seriale", "serial", "serials", "soap",
        "soaps", "soapopera", "telenovela", "telenovelas", "miniseries", "sitcom",
        "sitcoms", "show", "shows", "tvshow", "tvshows", "tvseries", "dizi", "diziler",
        "مسلسل", "مسلسلات", "سریال", "сериал", "сериалы", "серіал", "серіали",
        "σειρα", "σειρες", "סדרה", "סדרות",
    ).map(::normalizeCategory).filter(String::isNotEmpty).toSet()

    private fun matchesCategorySet(raw: String?, tokens: Set<String>): Boolean {
        if (raw.isNullOrBlank()) return false
        val normalized = normalizeCategory(raw)
        if (normalized.isBlank()) return false
        if (normalized.replace(" ", "") in tokens) return true
        return normalized.split(' ').any { it in tokens }
    }

    internal fun isMovieCategory(raw: String?): Boolean = matchesCategorySet(raw, movieCategoryTokens)

    internal fun isSeriesCategory(raw: String?): Boolean = matchesCategorySet(raw, seriesCategoryTokens)

    internal fun normalizeLiveVodTitle(raw: String): String {
        val stripped = trailingTagRegex.replace(raw.trim(), "")
        val lowered = stripDiacritics(stripped.lowercase(Locale.ROOT))
        val withAmpersand = lowered.replace("&", " and ")
        val withoutApostrophes = withAmpersand.replace(Regex("""['’`]"""), "")
        return withoutApostrophes.replace(nonWordRegex, " ").trim()
    }

    private fun stripDiacritics(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD).replace(markRegex, "")

    private fun findMarker(text: String, includeStandaloneEpisode: Boolean): EpisodeMarker? {
        if (text.isBlank()) return null
        sxeRegex.find(text)?.let { match ->
            return EpisodeMarker(
                seasonNumber = match.groupValues[1].toIntOrNull(),
                episodeNumber = match.groupValues[2].toIntOrNull(),
                range = match.range,
            )
        }
        seasonEpisodeRegex.find(text)?.let { match ->
            return EpisodeMarker(
                seasonNumber = match.groupValues[1].toIntOrNull(),
                episodeNumber = match.groupValues[2].toIntOrNull(),
                range = match.range,
            )
        }
        nxmRegex.find(text)?.let { match ->
            return EpisodeMarker(
                seasonNumber = match.groupValues[1].toIntOrNull(),
                episodeNumber = match.groupValues[2].toIntOrNull(),
                range = match.range,
            )
        }
        if (includeStandaloneEpisode) {
            standaloneEpisodeRegex.find(text)?.let { match ->
                return EpisodeMarker(
                    seasonNumber = null,
                    episodeNumber = match.groupValues[1].toIntOrNull(),
                    range = match.range,
                )
            }
        }
        return null
    }

    private fun cleanTitleAfterMarker(rawTitle: String, marker: EpisodeMarker): String {
        val range = marker.range ?: return rawTitle.trim()
        if (range.first < 0 || range.last >= rawTitle.length) return rawTitle.trim()
        val removed = rawTitle.removeRange(range)
        val cleaned = combinedSeparatorsRegex
            .replace(whitespaceRegex.replace(removed, " "), " - ")
            .trim()
            .trim { it in " -–—:.,|/()[]" }
            .trim()
        return cleaned.ifEmpty { rawTitle.trim() }
    }

    private fun findSeries(
        catalog: LiveTvVodCatalog,
        candidates: List<String>,
        allowPrefix: Boolean,
    ): Series? {
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            catalog.seriesByTitle[candidate]?.let { return it }
        }
        if (!allowPrefix) return null
        val entries = catalog.seriesByTitle.entries.sortedByDescending { it.key.length }
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            for ((seriesKey, series) in entries) {
                if (seriesKey.length < 4) continue
                if (candidate == seriesKey || candidate.startsWith("$seriesKey ")) return series
            }
        }
        return null
    }

    fun classify(
        program: Program,
        catalog: LiveTvVodCatalog = LiveTvVodCatalog(),
    ): LiveTvVodClassification? {
        val title = program.title.trim()
        if (title.isEmpty()) return null

        val movieCategory = isMovieCategory(program.category) || isMovieCategory(program.genre)
        val seriesCategory = isSeriesCategory(program.category) || isSeriesCategory(program.genre)

        val titleMarker = findMarker(title, includeStandaloneEpisode = seriesCategory)
        val descriptionMarker = if (titleMarker == null) {
            findMarker(program.description, includeStandaloneEpisode = seriesCategory)
        } else {
            null
        }
        val marker = titleMarker ?: descriptionMarker
        val markerInTitle = titleMarker != null

        val initialKind = when {
            marker != null -> LiveTvVodKind.SERIES_EPISODE
            movieCategory -> LiveTvVodKind.MOVIE
            seriesCategory -> LiveTvVodKind.SERIES_EPISODE
            else -> null
        }

        val normalizedRaw = normalizeLiveVodTitle(title)
        val cleanedTitle = if (markerInTitle) cleanTitleAfterMarker(title, titleMarker!!) else title
        val normalizedCleaned = normalizeLiveVodTitle(cleanedTitle)

        val movieMatch = if (initialKind == null || initialKind == LiveTvVodKind.MOVIE) {
            catalog.moviesByTitle[normalizedRaw] ?: catalog.moviesByTitle[normalizedCleaned]
        } else {
            null
        }
        val seriesMatch = if (initialKind == null || initialKind == LiveTvVodKind.SERIES_EPISODE) {
            findSeries(
                catalog = catalog,
                candidates = listOf(normalizedRaw, normalizedCleaned),
                allowPrefix = marker != null || seriesCategory,
            )
        } else {
            null
        }

        val kind = initialKind ?: when {
            movieMatch != null -> LiveTvVodKind.MOVIE
            seriesMatch != null -> LiveTvVodKind.SERIES_EPISODE
            else -> return null
        }

        return when (kind) {
            LiveTvVodKind.MOVIE -> {
                val movie = movieMatch
                val displayTitle = movie?.name?.takeIf { it.isNotBlank() } ?: title
                val keyName = normalizeLiveVodTitle(displayTitle).ifEmpty { normalizedRaw }
                if (keyName.isEmpty()) return null
                LiveTvVodClassification(
                    kind = LiveTvVodKind.MOVIE,
                    key = "movie:$keyName",
                    title = displayTitle,
                    matchedMovieId = movie?.id,
                    posterUrl = movie?.posterUrl,
                    isAdult = movie?.isAdult == true,
                    isUserProtected = movie?.isUserProtected == true,
                )
            }

            LiveTvVodKind.SERIES_EPISODE -> {
                val series = seriesMatch
                val seriesNameNorm = series?.name?.let(::normalizeLiveVodTitle)
                val displayTitle = when {
                    series != null && markerInTitle &&
                        (normalizedCleaned == seriesNameNorm || normalizedCleaned == normalizedRaw) -> series.name
                    series != null && marker == null &&
                        (normalizedRaw == seriesNameNorm || normalizedCleaned == seriesNameNorm) -> series.name
                    markerInTitle && cleanedTitle.isNotBlank() && normalizedCleaned == seriesNameNorm -> series.name
                    markerInTitle && cleanedTitle.isNotBlank() -> cleanedTitle
                    else -> title
                }
                val baseForRule = if (markerInTitle) cleanedTitle else title
                val keyName = normalizeLiveVodTitle(series?.name ?: baseForRule).ifEmpty { normalizedRaw }
                if (keyName.isEmpty()) return null
                val key = buildString {
                    append("series:").append(keyName)
                    marker?.seasonNumber?.let { append(":s").append(it) }
                    marker?.episodeNumber?.let { append(":e").append(it) }
                }
                LiveTvVodClassification(
                    kind = LiveTvVodKind.SERIES_EPISODE,
                    key = key,
                    title = displayTitle,
                    seasonNumber = marker?.seasonNumber,
                    episodeNumber = marker?.episodeNumber,
                    matchedSeriesId = series?.id,
                    posterUrl = series?.posterUrl,
                    isAdult = series?.isAdult == true,
                    isUserProtected = series?.isUserProtected == true,
                )
            }
        }
    }
}

/** Decides which live channels are allowed to contribute airings to the Movies / Series shelves. */
object LiveTvVodEligibility {
    fun eligibleChannels(
        channels: List<Channel>,
        categories: List<Category>,
        hiddenLiveCategoryIds: Set<Long>,
        parentalControlLevel: Int,
    ): List<Channel> {
        val protectedCategoryIds = categories
            .filter { it.isAdult || it.isUserProtected }
            .mapTo(mutableSetOf()) { it.id }
        return channels.filter { channel ->
            channel.streamUrl.isNotBlank() &&
                channel.categoryId?.let { it in hiddenLiveCategoryIds } != true &&
                channel.variants.none { variant ->
                    variant.categoryId?.let { it in hiddenLiveCategoryIds } == true
                } &&
                (parentalControlLevel <= 0 || !channel.isProtected(protectedCategoryIds))
        }
    }

    private fun Channel.isProtected(protectedCategoryIds: Set<Long>): Boolean =
        isAdult ||
            isUserProtected ||
            categoryId?.let { it in protectedCategoryIds } == true ||
            variants.any { variant ->
                variant.isAdult ||
                    variant.isUserProtected ||
                    variant.categoryId?.let { it in protectedCategoryIds } == true
            }
}

/** Groups airings of the same movie/episode from multiple channels into one shelf entry. */
object LiveTvVodAggregator {
    fun aggregate(
        candidates: List<LiveTvVodCandidate>,
        kind: LiveTvVodKind? = null,
    ): List<LiveTvVodAiring> {
        val filtered = if (kind == null) candidates else candidates.filter { it.classification.kind == kind }
        return filtered
            .groupBy { it.classification.key }
            .values
            .map { group ->
                val ordered = group.sortedWith(
                    compareBy<LiveTvVodCandidate> { it.channel.number.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }
                        .thenBy { it.channel.name.lowercase(Locale.ROOT) }
                        .thenBy { it.channel.id }
                        .thenBy { it.program.startTime }
                )
                val first = ordered.first()
                val classification = first.classification
                LiveTvVodAiring(
                    kind = classification.kind,
                    key = classification.key,
                    title = classification.title,
                    subtitle = null,
                    description = ordered.firstNotNullOfOrNull { it.program.description.takeIf(String::isNotBlank) }.orEmpty(),
                    seasonNumber = ordered.firstNotNullOfOrNull { it.classification.seasonNumber },
                    episodeNumber = ordered.firstNotNullOfOrNull { it.classification.episodeNumber },
                    posterUrl = ordered.firstNotNullOfOrNull { it.classification.posterUrl },
                    imageUrl = ordered.firstNotNullOfOrNull { it.program.imageUrl?.takeIf(String::isNotBlank) },
                    matchedMovieId = ordered.firstNotNullOfOrNull { it.classification.matchedMovieId },
                    matchedSeriesId = ordered.firstNotNullOfOrNull { it.classification.matchedSeriesId },
                    showings = ordered.map { candidate ->
                        LiveTvVodShowing(
                            channel = candidate.channel,
                            program = candidate.program,
                            startTime = candidate.program.startTime,
                            endTime = candidate.program.endTime,
                        )
                    },
                    isAdult = ordered.any { candidate ->
                        candidate.classification.isAdult ||
                            candidate.channel.isAdult ||
                            candidate.channel.variants.any { it.isAdult }
                    },
                    isUserProtected = ordered.any { candidate ->
                        candidate.classification.isUserProtected ||
                            candidate.channel.isUserProtected ||
                            candidate.channel.variants.any { it.isUserProtected }
                    },
                )
            }
            .sortedWith(
                compareBy<LiveTvVodAiring> { it.primaryShowing.channel.number.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.key }
            )
    }
}
