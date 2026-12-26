package com.streamvault.domain.util

import java.text.Normalizer
import java.util.Locale

/** Shared name-based adult-content classification for providers and external catalogs. */
object AdultContentNameClassifier {
    // Latin and Cyrillic accents after NFD, plus the optional vowel and hamza marks of Arabic and Hebrew.
    private val diacriticsRegex = Regex("[\\u0300-\\u036F\\u0591-\\u05BD\\u05BF\\u05C1\\u05C2\\u05C4\\u05C5\\u05C7\\u064B-\\u065F]+")
    private val separatorsRegex = Regex("[^a-z0-9+]+")
    private val unicodeSeparatorsRegex = Regex("[^\\p{L}\\p{M}\\p{N}+]+")
    private val strongContainsKeywords = listOf(
        "xxx",
        "18+",
        "+18",
        "+ 18",
        "18 +",
        "18 plus",
        "plus 18",
        "18plus"
    )
    private val boundaryKeywords = listOf(
        "adult", "adults", "porn", "porno", "milf", "gay", "lesbian", "sex", "erotic",
        "hustler", "playboy", "hanime", "live cam", "live cams", "redlight", "red light",
        "adulto", "adultos", "adulte", "adultes", "erotique", "erwachsene", "erotik",
        "vzroslye", "dlya vzroslykh", "lilkbar", "yetiskin", "hentai", "for adults",
        "pour adultes", "para adultos"
    )

    // Whole words or phrases only: the same check also runs on titles.
    private val localBoundaryKeywords = listOf(
        // Russian, Ukrainian, Bulgarian, Serbian, Macedonian
        "взрослые", "для взрослых", "порно", "эротика", "для дорослих", "дорослі", "еротика",
        "за възрастни", "за одрасле", "за возрасни",
        // Arabic, Persian, Hebrew
        "للكبار", "للبالغين", "إباحي", "إباحية", "بزرگسال", "بزرگسالان",
        "למבוגרים", "מבוגרים בלבד", "פורנו",
        // Greek, Hindi, Thai
        "ενηλίκων", "ενήλικες", "πορνό", "वयस्क", "ผู้ใหญ่", "สำหรับผู้ใหญ่", "หนังผู้ใหญ่", "หนังโป๊",
        // Chinese, Japanese, Korean
        "成人", "アダルト", "ポルノ", "성인", "19금",
        // Languages written in Latin letters
        "erotika", "erotyka", "pro dospělé", "pre dospelých", "za odrasle", "dla dorosłych",
        "felnőtt", "felnőtteknek", "pentru adulți", "per adulti", "volwassenen", "for voksne", "för vuxna",
        "porr", "aikuisviihde", "aikuisille", "dewasa", "người lớn", "pang matanda", "për të rritur",
        "yetişkinlere"
    )

    // Chinese, Japanese, Korean and Thai are written without spaces between words.
    private val localContainsKeywords = listOf(
        "情色", "色情", "成人电影", "成人電影", "成人影片", "成人频道", "成人頻道", "成人台",
        "アダルト", "成人向け", "성인영화", "성인채널", "성인방송", "หนังผู้ใหญ่", "หนังโป๊"
    )

    private val normalizedStrongKeywords = strongContainsKeywords.map(::normalize).distinct()
    private val normalizedBoundaryKeywords = boundaryKeywords.map(::normalize).distinct()
    private val normalizedLocalBoundaryKeywords = localBoundaryKeywords.map(::normalizeUnicode).distinct()
    private val normalizedLocalContainsKeywords = localContainsKeywords.map(::normalizeUnicode).distinct()

    fun isAdultCategoryName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        // Two views: the Latin one treats other scripts as separators, so "成人sex" still has the word "sex".
        val latin = normalize(name)
        val unicode = normalizeUnicode(name)
        return normalizedStrongKeywords.any(latin::contains) ||
            normalizedBoundaryKeywords.any { " $latin ".contains(" $it ") } ||
            normalizedLocalBoundaryKeywords.any { " $unicode ".contains(" $it ") } ||
            normalizedLocalContainsKeywords.any(unicode::contains)
    }

    private fun normalize(value: String): String = fold(value).replace(separatorsRegex, " ").trim()

    private fun normalizeUnicode(value: String): String = fold(value).replace(unicodeSeparatorsRegex, " ").trim()

    private fun fold(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(diacriticsRegex, "")
            .lowercase(Locale.ROOT)
}
