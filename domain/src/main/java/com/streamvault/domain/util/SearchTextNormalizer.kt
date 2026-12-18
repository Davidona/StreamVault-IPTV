package com.streamvault.domain.util

import java.text.Normalizer
import java.util.Locale

/**
 * Folds text for diacritic/variant-insensitive searches; the original value remains unchanged for display.
 *
 * Folding rules (applied identically to query and candidate text):
 * - NFKC compatibility folding (full-width forms, ligatures), then NFD so marks can be inspected.
 * - Latin, Greek and Hebrew: combining marks are dropped (é, ά, niqqud).
 * - Arabic: harakat/tashkeel (U+064B-U+065F, which also covers the NFD hamza/madda marks of أ إ آ),
 *   superscript alef (U+0670) and tatweel (U+0640) are dropped; alef variants (أ إ آ ٱ) fold to ا,
 *   ى folds to ي and ة folds to ه.
 * - Cyrillic: only the diaeresis on е is dropped (ё -> е); й and other Cyrillic marks are kept because
 *   they change the letter.
 * - Marks of other scripts (Devanagari, Thai, ...) are kept: they carry vowels or tones, not accents.
 * - Lowercased with [Locale.ROOT]; Greek final sigma ς folds to σ afterwards (so uppercase ΟΔΟΣ matches).
 */
object SearchTextNormalizer {
    private const val TATWEEL = 0x0640
    private const val CYRILLIC_DIAERESIS = 0x0308

    fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(
            Normalizer.normalize(value, Normalizer.Form.NFKC),
            Normalizer.Form.NFD
        )
        val folded = StringBuilder(decomposed.length)
        var previousBase = 0
        var previousBaseScript: Character.UnicodeScript? = null
        var index = 0

        while (index < decomposed.length) {
            val codePoint = decomposed.codePointAt(index)
            index += Character.charCount(codePoint)

            val isCombiningMark = when (Character.getType(codePoint)) {
                Character.NON_SPACING_MARK.toInt(),
                Character.COMBINING_SPACING_MARK.toInt(),
                Character.ENCLOSING_MARK.toInt() -> true
                else -> false
            }

            if (isCombiningMark) {
                if (!shouldDropMark(codePoint, previousBase, previousBaseScript)) {
                    folded.appendCodePoint(codePoint)
                }
                continue
            }
            if (codePoint == TATWEEL) continue

            previousBase = codePoint
            previousBaseScript = Character.UnicodeScript.of(codePoint)
            folded.appendCodePoint(foldLetter(codePoint))
        }

        return Normalizer.normalize(folded.toString().lowercase(Locale.ROOT), Normalizer.Form.NFC)
            .replace('ς', 'σ')
    }

    private fun shouldDropMark(mark: Int, base: Int, script: Character.UnicodeScript?): Boolean =
        when (script) {
            Character.UnicodeScript.LATIN,
            Character.UnicodeScript.GREEK,
            Character.UnicodeScript.HEBREW -> true
            Character.UnicodeScript.ARABIC -> mark in 0x064B..0x065F || mark == 0x0670
            Character.UnicodeScript.CYRILLIC -> mark == CYRILLIC_DIAERESIS && (base == 0x0435 || base == 0x0415)
            else -> false
        }

    private fun foldLetter(codePoint: Int): Int = when (codePoint) {
        0x0622, 0x0623, 0x0625, 0x0671 -> 0x0627 // آ أ إ ٱ -> ا
        0x0649 -> 0x064A // ى -> ي
        0x0629 -> 0x0647 // ة -> ه
        else -> codePoint
    }
}
