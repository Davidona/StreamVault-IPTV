package com.streamvault.data.sync

import java.text.Normalizer

/**
 * True when a panel clearly gave a stored id to another title, for example after a rebuild: the
 * names share no word and, when both have one, the TMDB ids differ. In doubt this is false.
 */
internal fun isReusedRemoteId(
    storedName: String,
    storedTmdbId: Long?,
    newName: String,
    newTmdbId: Long?
): Boolean {
    val stored = storedTmdbId?.takeIf { it > 0L }
    val incoming = newTmdbId?.takeIf { it > 0L }
    if (stored != null && stored == incoming) return false
    val storedWords = titleWords(storedName)
    val newWords = titleWords(newName)
    return storedWords.isNotEmpty() && newWords.isNotEmpty() && storedWords.none { it in newWords }
}

/** The words that name a title, without quality tags, years, articles and short prefixes. */
private fun titleWords(name: String): Set<String> =
    Normalizer.normalize(name, Normalizer.Form.NFKD)
        .replace(COMBINING_MARKS, "")
        .lowercase()
        .split(NOT_A_WORD)
        .filterTo(HashSet()) { word ->
            word.isNotEmpty() && word !in TITLE_NOISE && !YEAR.matches(word) && !SHORT_LATIN.matches(word)
        }

private val COMBINING_MARKS = Regex("\\p{M}+")
private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")
private val YEAR = Regex("(19|20)\\d{2}")
private val SHORT_LATIN = Regex("[a-z]{1,2}")
private val TITLE_NOISE = setOf(
    "fhd", "uhd", "4k", "720p", "1080p", "2160p", "hevc", "h264", "h265", "x264", "x265", "hdr",
    "vod", "multi", "sub", "subs", "dub", "vostfr", "the", "and", "les", "los", "las", "der", "die", "das"
)
