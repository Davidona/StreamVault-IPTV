package com.streamvault.data.matching

import com.streamvault.data.parser.M3uSourceIdentity
import java.text.Normalizer
import java.util.Locale

/**
 * Hint-based matching of a lost catalog item against candidate rows, shared by backup restore
 * ([com.streamvault.data.manager.PendingBackupRestoreCoordinator]) and the binder's fallback
 * rebind (docs/review/PLAN-stable-content-identity.md section 3 step 4).
 *
 * The rule is always "a single unambiguous candidate or nothing": a tier that finds two or more
 * candidates never picks one.
 */
internal object CatalogContentMatcher {
    private val WHITESPACE = Regex("\\s+")
    private val COMBINING_MARKS = Regex("\\p{Mn}+")

    /**
     * Normalised URL key (volatile query tokens stripped); null for a blank URL. A short `key`,
     * `ts`, `st`, `e` or `user` value stays: many panels pick the stream with it, and matching
     * without it could hand a favourite to another stream.
     */
    fun urlKey(url: String?): String? = M3uSourceIdentity.urlKey(url, keepSelectors = true)

    /** Case-, diacritics- and whitespace-insensitive title key; null for a blank title. */
    fun titleKey(title: String?): String? {
        val trimmed = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Normalizer.normalize(trimmed, Normalizer.Form.NFKD)
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    /** Restore's historical title comparison: trimmed and lowercased only. */
    fun basicTitleKey(title: String?): String? =
        title?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

    /**
     * Unique candidate whose URL key equals [expectedUrl]'s, else the unique candidate whose
     * title key equals [expectedName]'s; null when neither tier has exactly one match.
     */
    fun <T> resolveUnique(
        candidates: List<T>,
        expectedUrl: String?,
        expectedName: String?,
        name: (T) -> String?,
        url: (T) -> String?,
        nameKey: (String?) -> String? = ::titleKey
    ): T? {
        urlKey(expectedUrl)?.let { expected ->
            candidates.singleOrNullUnique { urlKey(url(it)) == expected }?.let { return it }
        }
        val expectedKey = nameKey(expectedName) ?: return null
        return candidates.singleOrNullUnique { nameKey(name(it)) == expectedKey }
    }

    /**
     * Narrows [candidates] (all sharing one title) by the optional tie-breaks in order; returns
     * the single survivor, or null when the title stays ambiguous.
     */
    fun <T> resolveTitleTieBreak(
        candidates: List<T>,
        tieBreaks: List<Pair<String?, (T) -> String?>>
    ): T? {
        if (candidates.size == 1) return candidates.single()
        var remaining = candidates
        for ((expected, value) in tieBreaks) {
            val expectedKey = titleKey(expected) ?: continue
            val narrowed = remaining.filter { titleKey(value(it)) == expectedKey }
            if (narrowed.isEmpty()) continue
            remaining = narrowed
            if (remaining.size == 1) return remaining.single()
        }
        return null
    }

    private inline fun <T> List<T>.singleOrNullUnique(predicate: (T) -> Boolean): T? {
        var found: T? = null
        var matched = false
        for (item in this) {
            if (!predicate(item)) continue
            if (matched) return null
            found = item
            matched = true
        }
        return found
    }
}
