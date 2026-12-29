package com.streamvault.data.epg

import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes channel display names for EPG matching.
 * Designed for comparing channel names across different EPG sources.
 *
 * This is intentionally simpler than [ChannelNormalizer.getLogicalGroupId]
 * — it does not strip quality tags or country prefixes because those may be
 * meaningful when matching EPG channels to provider channels.
 */
object EpgNameNormalizer {

    /**
     * Quality/codec tags and "+1" style time shifts, which say nothing about which channel a name
     * refers to.
     */
    private val genericTokenRegex = Regex("fhd|uhd|hd|sd|hq|4k|8k|hevc|plus(?=\\d)")

    /** A "+" written directly after a quality tag ("RTL HD+") marks the tag, not another channel. */
    private val qualityPlusRegex = Regex("\\b(fhd|uhd|hd|sd|4k|8k)\\+(?!\\d)")

    // One letter keeps short real names such as "M6" or "W9" matchable.
    private const val MIN_DISTINCTIVE_LETTERS = 1

    /**
     * Produces a normalized key from a channel display name.
     * - lowercase (locale-independent)
     * - strip accents from Latin letters only (other scripts keep their marks,
     *   e.g. Cyrillic "й" stays distinct from "и")
     * - keep Unicode letters and digits of every script, drop everything else
     * - except "+", which reads as "plus": "Canal+" is "Canal Plus", and "ITV +1" is not "ITV1"
     *
     * Example: "BBC One HD" → "bbconehd", "НТВ HD" → "нтвhd"
     */
    fun normalize(name: String): String {
        if (name.isBlank()) return ""
        val spelled = name.lowercase(Locale.ROOT)
            .replace(qualityPlusRegex, "$1")
            .replace("+", "plus")
        val decomposed = Normalizer.normalize(spelled, Normalizer.Form.NFD)
        val builder = StringBuilder(decomposed.length)
        var previousBaseIsLatin = false
        var index = 0
        while (index < decomposed.length) {
            val codePoint = decomposed.codePointAt(index)
            index += Character.charCount(codePoint)
            if (isCombiningMark(codePoint)) {
                // Latin diacritics are dropped ("é" → "e"); marks on other scripts are kept
                // so the key still distinguishes, e.g., Devanagari vowel signs.
                if (!previousBaseIsLatin && builder.isNotEmpty()) builder.appendCodePoint(codePoint)
                continue
            }
            previousBaseIsLatin = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
            if (Character.isLetterOrDigit(codePoint)) builder.appendCodePoint(codePoint)
        }
        return Normalizer.normalize(builder, Normalizer.Form.NFC)
    }

    /**
     * The value of `epg_channels.normalized_name`: the key of the name shown, then the keys of the
     * guide channel's other display names, one per line.
     */
    fun storedKeys(displayName: String, otherNames: List<String> = emptyList()): String {
        val primary = normalize(displayName)
        val others = otherNames.map(::normalize).filter { it != primary && isMatchableKey(it) }.distinct()
        return (listOf(primary) + others).joinToString("\n")
    }

    /** The keys of the other display names held by a value of [storedKeys]. */
    fun otherKeys(stored: String): List<String> = stored.split('\n').drop(1)

    /**
     * Whether a normalized key is distinctive enough for a fuzzy name match. Empty keys and
     * keys that are only digits and quality tags ("hd", "4k", "1", "hd1") would match
     * unrelated channels, so they need at least one letter outside those tags.
     */
    fun isMatchableKey(normalizedKey: String): Boolean {
        if (normalizedKey.isEmpty()) return false
        val residue = normalizedKey.replace(genericTokenRegex, "")
        var letters = 0
        var index = 0
        while (index < residue.length) {
            val codePoint = residue.codePointAt(index)
            index += Character.charCount(codePoint)
            if (Character.isLetter(codePoint)) letters++
            if (letters >= MIN_DISTINCTIVE_LETTERS) return true
        }
        return false
    }

    private fun isCombiningMark(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }
}
