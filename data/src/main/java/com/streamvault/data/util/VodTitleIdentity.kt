package com.streamvault.data.util

import android.util.Log
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantMetadata
import java.text.Normalizer
import java.util.Locale

private val providerPrefix = Regex("""^([A-Z0-9+-]{1,18})(?:\s+-\s+|\s*[|:]\s*)""")
private val providerTags = setOf(
    "4K", "8K", "UHD", "FHD", "HD", "SD", "NF", "AMZN", "APTV", "DSNP", "HBO",
    "MAX", "TOP", "DO", "SUB", "SUBS", "DUB", "DUBBED", "MULTI", "CAM", "TS", "SCR"
)
private val lowQualityTags = setOf("CAM", "TS", "SCR")
private val sourceTags = setOf("NF", "AMZN", "APTV", "DSNP", "HBO", "MAX", "TOP", "DO")
private val subtitleTags = setOf("SUB", "SUBS")
private val languages = Locale.getISOLanguages().mapTo(mutableSetOf()) { it.uppercase(Locale.ROOT) }
private val countries = Locale.getISOCountries().toSet() + "UK"
private val countrySuffix = Regex("""\s*\(([A-Z]{2})\)\s*$""")
private val titleYearSuffix = Regex("""\s*\(((?:19|20)\d{2})\)\s*$""")
private val releaseYear = Regex("""^((?:19|20)\d{2})(?:$|-\d{2}-\d{2}(?:$|[ T]))""")
// Use the script property syntax shared by Android ICU and the JVM.
private val latinMarks = Regex("""(\p{sc=Latin})\p{M}+""")
private val titleSeparators = Regex("""[^\p{L}\p{N}\p{M}]+""")
private val titleLetterOrNumber = Regex("""[\p{L}\p{N}]""")
internal const val MAX_VOD_GROUP_MEMBERS = 12

internal fun vodProviderTags(name: String): List<String> {
    val prefix = providerPrefix.find(name.trimStart()) ?: return emptyList()
    val tags = prefix.groupValues[1].split('-', '+')
    return tags.takeIf { it.all { tag -> tag in providerTags || tag in languages } }.orEmpty()
}

private val enclosedTag = Regex("""^(?:\|\s*([A-Z0-9+-]{1,18})\s*\||\[\s*([A-Z0-9+-]{1,18})\s*])\s*""")

/** [name] without the provider's leading tags, such as "EN - " or "|FR| ". */
internal fun withoutProviderPrefix(name: String): String {
    var rest = name.trim()
    while (true) {
        val enclosed = enclosedTag.find(rest)
        rest = when {
            enclosed != null &&
                vodProviderTags("${enclosed.groupValues[1]}${enclosed.groupValues[2]}: ").isNotEmpty() ->
                rest.substring(enclosed.range.last + 1)
            vodProviderTags(rest).isNotEmpty() -> providerPrefix.replaceFirst(rest, "")
            else -> return rest
        }
    }
}

private fun removeVodCountrySuffix(value: String): String {
    val suffix = countrySuffix.find(value) ?: return value
    return if (suffix.groupValues[1] in countries) value.substring(0, suffix.range.first) else value
}

internal fun normalizeVodTitle(value: String, qualityTokens: Regex): String {
    val trimmed = value.trim()
    val title = if (vodProviderTags(trimmed).isEmpty()) trimmed else providerPrefix.replaceFirst(trimmed, "")
    val withoutMetadata = removeVodCountrySuffix(qualityTokens.replace(title, " "))
    val withoutYear = titleYearSuffix.replace(withoutMetadata, "")
    val folded = if (withoutYear.all { it.code < 128 }) {
        withoutYear
    } else {
        val unaccented = latinMarks.replace(Normalizer.normalize(withoutYear, Normalizer.Form.NFD), "$1")
        Normalizer.normalize(unaccented, Normalizer.Form.NFC)
    }
    val key = titleSeparators.replace(folded.lowercase(Locale.ROOT), "")
    return key.takeIf(titleLetterOrNumber::containsMatchIn).orEmpty()
}

internal fun vodReleaseYear(name: String, date: String?, year: String? = null): Int? =
    sequenceOf(year, date).mapNotNull { value ->
        value?.trim()?.let { releaseYear.find(it)?.groupValues?.get(1)?.toIntOrNull() }
    }.firstOrNull()
        ?: titleYearSuffix.find(removeVodCountrySuffix(name))?.groupValues?.get(1)?.toIntOrNull()

internal fun <T> compatibleVodGroup(
    candidates: List<T>,
    groupId: String,
    title: (T) -> String,
    year: (T) -> Int?
): List<T> {
    if (candidates.size > MAX_VOD_GROUP_MEMBERS) {
        Log.w("VodGrouping", "Skipping oversized VOD group of " + candidates.size + " members")
        return emptyList()
    }
    if (":tmdb:" !in groupId) return candidates

    val firstTitle = title(candidates.first())
    if (firstTitle.isNotBlank() && candidates.all { title(it) == firstTitle }) {
        var firstKnownYear: Int? = null
        var hasMultipleKnownYears = false
        candidates.forEach { candidate ->
            val candidateYear = year(candidate) ?: return@forEach
            if (firstKnownYear == null) firstKnownYear = candidateYear
            else if (firstKnownYear != candidateYear) hasMultipleKnownYears = true
        }
        if (!hasMultipleKnownYears) return candidates

        val yearBuckets = linkedMapOf<Int, MutableList<T>>()
        candidates.forEach { candidate ->
            year(candidate)?.let { yearBuckets.getOrPut(it) { mutableListOf() }.add(candidate) }
        }
        return yearBuckets.entries.maxWithOrNull(compareBy<Map.Entry<Int, MutableList<T>>> { it.value.size }
            .thenByDescending { it.key })?.value.orEmpty()
    }

    // Keep a compatible subset when a provider has reused a TMDB ID.
    return candidates.groupBy(title).asSequence()
        .filter { (key, _) -> key.isNotBlank() }
        .flatMap { (key, matching) ->
            val knownYears = matching.mapNotNull(year).toSet()
            if (knownYears.size <= 1) sequenceOf(key to matching)
            else knownYears.asSequence().sorted().map { releaseYear ->
                key to matching.filter { year(it) == releaseYear }
            }
        }
        .sortedWith(compareByDescending<Pair<String, List<T>>> { it.second.size }.thenBy { it.first })
        .firstOrNull()?.second.orEmpty()
}

internal data class VodGroup<T>(val members: List<T>, val confidence: VodDuplicateConfidence)

internal fun <T> findVodGroups(
    rows: List<T>,
    mode: VodDuplicateHandlingMode,
    key: (T) -> String,
    title: (T) -> String,
    year: (T) -> Int?,
    confidence: (List<T>) -> VodDuplicateConfidence
): List<VodGroup<T>> {
    if (mode == VodDuplicateHandlingMode.SHOW_ALL || rows.size < 2) return emptyList()
    val firstByKey = HashMap<String, T>(rows.size)
    val duplicatesByKey = HashMap<String, MutableList<T>>()
    rows.forEach { row ->
        val groupId = key(row)
        val first = firstByKey.putIfAbsent(groupId, row)
        if (first != null) {
            duplicatesByKey.getOrPut(groupId) { mutableListOf(first) }.add(row)
        }
    }
    return duplicatesByKey.mapNotNull { (groupId, candidates) ->
        val members = compatibleVodGroup(candidates, groupId, title, year)
        val certainty = confidence(members)
        if (certainty == VodDuplicateConfidence.EXACT || certainty == VodDuplicateConfidence.STRONG ||
            mode == VodDuplicateHandlingMode.GROUPED && certainty == VodDuplicateConfidence.LIKELY
        ) VodGroup(members, certainty) else null
    }
}

internal fun <T> presentVodGroups(
    rows: List<T>,
    id: (T) -> Long,
    groups: List<VodGroup<T>>,
    present: (VodGroup<T>) -> T
): List<T> {
    if (groups.isEmpty()) return rows
    val representatives = groups.associate { id(it.members.first()) to present(it) }
    val groupedIds = groups.flatMapTo(mutableSetOf()) { it.members.map(id) }
    return rows.mapNotNull { representatives[id(it)] ?: it.takeUnless { id(it) in groupedIds } }
}

internal fun <T> pageVodGroups(
    orderedRows: List<T>,
    id: (T) -> Long,
    groups: List<VodGroup<T>>,
    offset: Int,
    limit: Int
): Pair<List<Long>, Int> {
    val suppressed = mutableSetOf<Long>()
    val groupIdsByAnchor = groups.associate { group ->
        val ids = group.members.map(id)
        suppressed.addAll(ids.drop(1))
        ids.first() to ids
    }
    val ids = orderedRows.asSequence().map(id).filterNot(suppressed::contains)
        .drop(offset).take(limit).flatMap { groupIdsByAnchor[it] ?: listOf(it) }.toList()
    return ids to orderedRows.size - suppressed.size
}

internal fun vodVariantMetadata(name: String, categoryName: String?): VodVariantMetadata {
    val titleTags = vodProviderTags(name)
    val categoryTags = categoryName?.let(::vodProviderTags).orEmpty()
    val languageTags = titleTags.takeIf { tags -> tags.any(::isVodLanguageTag) } ?: categoryTags
    val language = languageTags.firstOrNull(::isVodLanguageTag)?.let { tag ->
        Locale.forLanguageTag(tag.lowercase(Locale.ROOT)).language
    }
    val hasSubtitleTag = languageTags.any(subtitleTags::contains)
    val source = titleTags.firstOrNull(sourceTags::contains) ?: categoryTags.firstOrNull(sourceTags::contains)
    return VodVariantMetadata(
        audioLanguage = language.takeUnless { hasSubtitleTag },
        subtitleLanguage = language.takeIf { hasSubtitleTag },
        source = source,
        lowQualityTag = (titleTags + categoryTags).firstOrNull(lowQualityTags::contains)
    )
}

private fun isVodLanguageTag(tag: String): Boolean =
    tag in languages && tag !in providerTags

/**
 * Orders versions best first: clean copies before CAM, TS and SCR, then the viewer's audio language,
 * then copies with no known language, then other languages. [comparator] (best last) breaks ties.
 *
 * The first entry is the automatic pick. The rest is the fallback order: grouped series take each
 * episode from the first version in this order that has it.
 */
internal fun <T> rankVodCandidates(
    candidates: List<T>,
    preferredAudioLanguage: String?,
    metadata: (T) -> VodVariantMetadata,
    comparator: Comparator<T>
): List<T> {
    val preferred = preferredAudioLanguage?.takeIf(String::isNotBlank)?.let { Locale.forLanguageTag(it).language }
    fun tier(candidate: T): Int {
        val meta = metadata(candidate)
        val language = when {
            preferred == null || meta.audioLanguage == preferred -> 0
            meta.audioLanguage == null -> 1
            else -> 2
        }
        return (if (meta.lowQualityTag != null) 3 else 0) + language
    }
    return candidates.sortedWith(compareBy<T>(::tier).then(comparator.reversed()))
}
