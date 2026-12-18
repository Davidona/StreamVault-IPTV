package com.streamvault.data.util

import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.util.BoundedExpiringCache
import java.text.Normalizer
import java.time.Year
import java.util.Locale
import kotlin.math.abs

private val QUALITY_TOKENS: List<Pair<String, Int>> = listOf(
    "8k" to 4320,
    "4320p" to 4320,
    "uhd" to 2160,
    "ultra hd" to 2160,
    "ultrahd" to 2160,
    "4k" to 2160,
    "2160p" to 2160,
    "2k" to 1440,
    "qhd" to 1440,
    "1440p" to 1440,
    "full hd" to 1080,
    "fullhd" to 1080,
    "fhd" to 1080,
    "1080p" to 1080,
    "1080i" to 1080,
    "hd" to 720,
    "720p" to 720,
    "576p" to 576,
    "540p" to 540,
    "hq" to 576,
    "sd" to 576,
    "480p" to 480,
    "360p" to 360,
    "240p" to 240
)

private val QUALITY_BONUS_TOKENS: List<Pair<String, Int>> = listOf(
    "dolby vision" to 120,
    "hdr10" to 80,
    "hdr" to 60,
    "remux" to 80,
    "blu ray" to 60,
    "bluray" to 60,
    "bdrip" to 40,
    "web dl" to 30,
    "web-dl" to 30,
    "webrip" to 24,
    "hevc" to 18,
    "h265" to 18,
    "x265" to 18,
    "av1" to 22
)

private val EDITION_TOKENS: List<String> = listOf(
    "director's cut",
    "directors cut",
    "extended",
    "theatrical",
    "remastered",
    "uncut"
)

private val QUALITY_CLEANUP_REGEX = Regex(
    """\b(8k|4320p|uhd|ultra\s*hd|4k|2160p|2k|qhd|1440p|full\s*hd|fullhd|fhd|1080p|1080i|hd|720p|576p|540p|hq|sd|480p|360p|240p|hdr10|hdr|dolby\s*vision|remux|blu\s*ray|bluray|bdrip|web\s*dl|web-dl|webrip|hevc|h[ ._-]*265|x265|hev1|hvc1|avc|h[ ._-]*264|x264|av1)\b""",
    RegexOption.IGNORE_CASE
)
private val NON_ASCII_REGEX = Regex("[^\\u0000-\\u007F]")
private val COMBINING_MARKS_REGEX = Regex("\\p{Mn}+")
private val TOKEN_SEPARATOR_REGEX = Regex("""[^a-z0-9]+""")
private val WHITESPACE_REGEX = Regex("""\s+""")
// Tokens come from the fixed lists above, so this stays small.
private val normalizedTokens = java.util.concurrent.ConcurrentHashMap<String, String>()

private data class MovieDisplayYearCacheKey(
    val name: String,
    val year: String?,
    val releaseDate: String?
)

private val displayYearCache = BoundedExpiringCache<MovieDisplayYearCacheKey, Int>(
    maxEntries = 512,
    ttlMillis = 6L * 60L * 60L * 1000L
)
private val normalizedTitleCache = BoundedExpiringCache<String, String>(
    maxEntries = 1_024,
    ttlMillis = 6L * 60L * 60L * 1000L
)

fun buildPresentedMovies(
    movies: List<Movie>,
    settings: VodPresentationSettings
): List<Movie> = presentVodGroups(movies, Movie::id, findMovieGroups(movies, settings.duplicateHandlingMode)) {
    buildGroupedMovie(it.members, it.confidence, settings)
}

internal fun findMovieGroups(
    movies: List<Movie>,
    mode: VodDuplicateHandlingMode
): List<VodGroup<Movie>> = findVodGroups(
    movies, mode, ::movieLogicalGroupId, { normalizedMovieTitle(it.name) }, ::movieDisplayYear,
    ::movieDuplicateConfidence
)

/** Presents a group read from the stored index, whose membership and confidence are already decided. */
internal fun presentMovieGroup(
    members: List<Movie>,
    confidence: VodDuplicateConfidence,
    settings: VodPresentationSettings
): Movie = buildGroupedMovie(members, confidence, settings)

fun movieDuplicateConfidence(movies: List<Movie>): VodDuplicateConfidence {
    if (movies.size < 2) return VodDuplicateConfidence.NONE
    val normalizedTitles = movies.mapTo(mutableSetOf()) { normalizedMovieTitle(it.name) }
    if (normalizedTitles.size != 1 || normalizedTitles.first().isBlank()) {
        return VodDuplicateConfidence.NONE
    }

    val tmdbIds = movies.map { it.tmdbId?.takeIf { id -> id > 0L } }.toSet()
    val years = movies.mapNotNull(::movieDisplayYear).toSet()
    val durations = movies.mapNotNull { it.durationSeconds.takeIf { seconds -> seconds > 0 } }
    if (tmdbIds.count { it != null } > 1 || years.size > 1 ||
        durations.size >= 2 && durations.maxOrNull().orZero() - durations.minOrNull().orZero() > 180
    ) {
        return VodDuplicateConfidence.WEAK
    }

    if (tmdbIds.size == 1 && tmdbIds.single() != null) return VodDuplicateConfidence.EXACT
    if (years.size == 1 && movies.all { movieDisplayYear(it) != null }) return VodDuplicateConfidence.STRONG

    return VodDuplicateConfidence.WEAK
}

fun selectPreferredMovieVariant(
    movies: List<Movie>,
    preferenceMode: VodVariantPreferenceMode,
    preferredMovieId: Long? = null,
    observations: Map<Long, VodVariantObservation> = emptyMap(),
    preferredAudioLanguage: String? = null
): Movie? {
    if (movies.isEmpty()) return null
    if (preferenceMode == VodVariantPreferenceMode.MANUAL_LAST_CHOICE) {
        preferredMovieId?.let { preferredId ->
            movies.firstOrNull { it.id == preferredId }?.let { return it }
        }
    }
    return rankMovieVariants(movies, preferenceMode, observations, preferredAudioLanguage).first()
}

private fun rankMovieVariants(
    movies: List<Movie>,
    preferenceMode: VodVariantPreferenceMode,
    observations: Map<Long, VodVariantObservation>,
    preferredAudioLanguage: String?
): List<Movie> = rankVodCandidates(
    movies, preferredAudioLanguage, { vodVariantMetadata(it.name, it.categoryName) },
    movieVariantComparator(preferenceMode, observations)
)

fun movieQualityScore(movie: Movie): Int = movieQualityScore(
    listOf(movie.name, movie.containerExtension, movie.streamUrl).filterNotNull().joinToString(" ")
)

fun movieRecencyScore(movie: Movie): Long =
    movie.releaseDate?.filter(Char::isDigit)?.take(8)?.toLongOrNull()
        ?: movieDisplayYear(movie)?.toLong()
        ?: movie.addedAt.takeIf { it > 0L }
        ?: 0L

fun movieLogicalGroupId(movie: Movie): String {
    val tmdbId = movie.tmdbId?.takeIf { it > 0L }
    if (tmdbId != null) return "movie:${movie.providerId}:tmdb:$tmdbId"
    return "movie:${movie.providerId}:${normalizedMovieTitle(movie.name)}:${movieDisplayYear(movie) ?: 0}"
}

private fun buildGroupedMovie(
    group: List<Movie>,
    confidence: VodDuplicateConfidence,
    settings: VodPresentationSettings
): Movie {
    val groupId = movieLogicalGroupId(group.first())
    val preferredMovieId = settings.preferredVariants["${group.first().providerId}|$groupId"]
        ?: settings.preferredVariants.entries.firstOrNull { (key, id) ->
            key.startsWith(group.first().providerId.toString() + "|movie:") && group.any { it.id == id }
        }?.value
    val selected = selectPreferredMovieVariant(
        movies = group,
        preferenceMode = settings.preferenceMode,
        preferredMovieId = preferredMovieId,
        observations = settings.observations,
        preferredAudioLanguage = settings.preferredAudioLanguage
    ) ?: group.first()
    val orderedVariants = rankMovieVariants(group, settings.preferenceMode, settings.observations, settings.preferredAudioLanguage)
        .let { ranked -> listOf(selected) + ranked.filterNot { it.id == selected.id } }
    val variants = orderedVariants.map(::toVodMovieVariant)
    val favorite = group.any(Movie::isFavorite)
    val watchProgress = group.maxOf(Movie::watchProgress)
    val lastWatchedAt = group.maxOf(Movie::lastWatchedAt)

    return selected.copy(
        isFavorite = favorite,
        watchProgress = maxOf(selected.watchProgress, watchProgress),
        lastWatchedAt = maxOf(selected.lastWatchedAt, lastWatchedAt),
        logicalGroupId = groupId,
        selectedVariantId = selected.id,
        variants = variants,
        duplicateConfidence = confidence,
        variantLabel = toVodMovieVariant(selected).label
    )
}

private fun movieVariantComparator(
    mode: VodVariantPreferenceMode,
    observations: Map<Long, VodVariantObservation>
): Comparator<Movie> = when (mode) {
    VodVariantPreferenceMode.FORCE_LATEST -> compareBy<Movie> { movieRecencyScore(it) }
        .thenBy { movieQualityScore(it) }
        .thenBy { reliabilityScore(it, observations) }
        .thenBy { metadataScore(it) }
        .thenBy { it.rating }
        .thenBy { -it.id }
    VodVariantPreferenceMode.BEST_QUALITY -> compareBy<Movie> { movieQualityScore(it) }
        .thenBy { reliabilityScore(it, observations) }
        .thenBy { movieRecencyScore(it) }
        .thenBy { metadataScore(it) }
        .thenBy { it.rating }
        .thenBy { -it.id }
    VodVariantPreferenceMode.LATEST_BEST_QUALITY -> compareBy<Movie> {
        movieRecencyScore(it) + (movieQualityScore(it).toLong() * 10L)
    }.thenBy { reliabilityScore(it, observations) }
        .thenBy { metadataScore(it) }
        .thenBy { it.rating }
        .thenBy { -it.id }
    VodVariantPreferenceMode.MOST_RELIABLE -> compareBy<Movie> { reliabilityScore(it, observations) }
        .thenBy { movieQualityScore(it) }
        .thenBy { movieRecencyScore(it) }
        .thenBy { metadataScore(it) }
        .thenBy { it.rating }
        .thenBy { -it.id }
    VodVariantPreferenceMode.BALANCED,
    VodVariantPreferenceMode.MANUAL_LAST_CHOICE -> compareBy<Movie> {
        (movieQualityScore(it) * 3) +
            (recencyBucket(it) * 120) +
            reliabilityScore(it, observations) +
            (metadataScore(it) * 8) +
            (it.rating * 10).toInt()
    }.thenBy { movieRecencyScore(it) }
        .thenBy { -it.id }
}

private fun toVodMovieVariant(movie: Movie): VodMovieVariant = VodMovieVariant(
    rawMovieId = movie.id,
    name = movie.name,
    streamUrl = movie.streamUrl,
    streamId = movie.streamId,
    containerExtension = movie.containerExtension,
    releaseDate = movie.releaseDate,
    year = movie.year,
    durationSeconds = movie.durationSeconds,
    rating = movie.rating,
    addedAt = movie.addedAt,
    qualityScore = movieQualityScore(movie),
    recencyScore = movieRecencyScore(movie),
    reliabilityScore = 0,
    label = movieVariantLabel(movie),
    metadata = vodVariantMetadata(movie.name, movie.categoryName)
)

private fun movieQualityScore(value: String): Int {
    val normalized = normalizeTokenText(value)
    var score = 0
    QUALITY_TOKENS.forEach { (token, tokenScore) ->
        if (containsToken(normalized, token)) {
            score = maxOf(score, tokenScore)
        }
    }
    QUALITY_BONUS_TOKENS.forEach { (token, bonus) ->
        if (containsToken(normalized, token)) {
            score += bonus
        }
    }
    return score
}

private fun movieVariantLabel(movie: Movie): String {
    val normalized = normalizeTokenText(movie.name)
    val parts = mutableListOf<String>()
    QUALITY_TOKENS.firstOrNull { (token, _) -> containsToken(normalized, token) }?.let { (token, score) ->
        parts += when (score) {
            4320 -> "8K"
            2160 -> "4K"
            1440 -> "2K"
            1080 -> "1080p"
            720 -> "720p"
            else -> token.uppercase(Locale.ROOT)
        }
    }
    QUALITY_BONUS_TOKENS.forEach { (token, _) ->
        if (containsToken(normalized, token)) {
            parts += token.split(' ', '-').joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) }
        }
    }
    EDITION_TOKENS.firstOrNull { containsToken(normalized, it) }?.let { token ->
        parts += token.split(' ').joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) }
    }
    movieDisplayYear(movie)?.let { parts += it.toString() }
    movie.containerExtension?.takeIf { it.isNotBlank() }?.let { parts += it.uppercase(Locale.ROOT) }
    return parts.distinct().joinToString(" ")
}

private fun normalizedMovieTitle(value: String): String {
    normalizedTitleCache.get(value)?.let { return it }
    val result = normalizeVodTitle(value, QUALITY_CLEANUP_REGEX)
    normalizedTitleCache.put(value, result)
    return result
}

private fun movieDisplayYear(movie: Movie): Int? {
    val key = MovieDisplayYearCacheKey(movie.name, movie.year, movie.releaseDate)
    displayYearCache.get(key)?.let { return it }
    val result = vodReleaseYear(movie.name, movie.releaseDate, movie.year)
    if (result != null) displayYearCache.put(key, result)
    return result
}

private fun reliabilityScore(movie: Movie, observations: Map<Long, VodVariantObservation>): Int {
    val observation = observations[movie.id] ?: return 0
    val recentSuccessBonus = if (observation.lastSuccessfulAt >= observation.lastFailedAt) 40 else 0
    val recentFailurePenalty = if (observation.lastFailedAt > observation.lastSuccessfulAt) 120 else 0
    return (observation.successCount * 80) - (observation.failureCount * 120) + recentSuccessBonus - recentFailurePenalty
}

private fun metadataScore(movie: Movie): Int = listOfNotNull(
    movie.posterUrl,
    movie.backdropUrl,
    movie.plot,
    movie.cast,
    movie.director,
    movie.genre,
    movie.releaseDate,
    movie.duration,
    movie.year,
    movie.tmdbId?.toString()
).count { it.isNotBlank() }

private fun recencyBucket(movie: Movie): Int {
    val year = movieDisplayYear(movie) ?: return 0
    val currentYear = Year.now().value
    return when {
        year >= currentYear -> 5
        year == currentYear - 1 -> 4
        year >= currentYear - 3 -> 3
        year >= currentYear - 7 -> 2
        else -> 1
    }
}

private fun normalizeTokenText(value: String): String {
    val normalized = if (NON_ASCII_REGEX.containsMatchIn(value)) {
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS_REGEX, "")
    } else {
        value
    }
        .lowercase(Locale.ROOT)
        .replace(TOKEN_SEPARATOR_REGEX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    return " $normalized "
}

private fun containsToken(normalizedValue: String, token: String): Boolean {
    val normalizedToken = normalizedTokens.getOrPut(token) {
        token.lowercase(Locale.ROOT)
            .replace(TOKEN_SEPARATOR_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
    if (normalizedToken.isBlank()) return false
    return normalizedValue.contains(" $normalizedToken ")
}

private fun Int?.orZero(): Int = this ?: 0

/**
 * Like [findMovieGroups], but over several providers' movies (a combined source): the group key leaves out the
 * provider, so the same title from two providers lands in one group.
 */
internal fun findCrossProviderMovieGroups(
    movies: List<Movie>,
    mode: VodDuplicateHandlingMode
): List<VodGroup<Movie>> = findVodGroups(
    movies, mode, ::crossProviderMovieGroupKey, { normalizedMovieTitle(it.name) }, ::movieDisplayYear,
    ::movieDuplicateConfidence
)

internal fun crossProviderMovieGroupKey(movie: Movie): String {
    val tmdbId = movie.tmdbId?.takeIf { it > 0L }
    if (tmdbId != null) return "movie:tmdb:$tmdbId"
    return "movie:${normalizedMovieTitle(movie.name)}:${movieDisplayYear(movie) ?: 0}"
}
