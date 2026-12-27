package com.streamvault.feature.live.sports

import java.text.Normalizer

/**
 * The words guides use for a repeat or a recording, in the app's languages. A term that is also an
 * everyday word counts only as a note of its own ("(Tekrar)", "- Repriza"), so it cannot hide a match.
 */
internal object SportsReplayTerms {
    /** Whole words or phrases, wherever they stand. */
    private val words = listOf(
        // German, French, Spanish, Italian, Dutch
        "wiederholung", "wdh", "aufzeichnung", "rediffusion", "redif", "en differe", "diferido",
        "repeticion", "redifusion", "differita", "herhaling",
        // Swedish, Danish, Finnish, Albanian
        "repris", "genudsendelse", "uusinta", "perseritje",
        // Polish, Czech, Slovak, Hungarian, Romanian, Turkish
        "powtorka", "ze záznamu", "zo záznamu", "ismétlés", "felvételről", "reluare", "banttan",
        "tekrar yayın",
        // Russian, Ukrainian, Bulgarian, Macedonian, Serbian, Greek
        "повтор", "повторение", "повторення", "повторување", "реприза", "в записи", "у записі", "επανάληψη",
        // Arabic, Hebrew, Persian, Hindi
        "إعادة", "الإعادة", "معادة", "مباراة مسجلة", "שידור חוזר", "שידור מוקלט", "بازپخش", "पुनः प्रसारण",
        // Indonesian, Malay
        "siaran ulang", "siaran ulangan", "tayangan ulang", "siaran semula", "siaran tunda",
    ).map { " " + SportsTextNormalizer.normalize(it) + " " }

    /** Everyday words in some language: a replay only when they are a whole note of the title. */
    private val noteWords = listOf(
        "tekrar", "replica", "repriza", "repríza", "záznam", "différé", "تکرار",
    ).map(SportsTextNormalizer::normalize).toSet()

    private val noteSeparatorPattern = Regex("[()\\[\\]|:,]|\\s[-–—]\\s")

    // Chinese, Japanese, Korean and Thai are written without spaces between words.
    private val unspacedTerms = listOf(
        "重播", "录播", "錄播", "再放送", "録画放送", "録画中継", "재방송", "녹화중계", "รีรัน", "ออกอากาศซ้ำ", "บันทึกเทป",
    )

    // Without its tone marks this Vietnamese phrase would also match other words.
    private val vietnamesePattern = Regex("(?<!\\p{L})phát lại(?!\\p{L})", RegexOption.IGNORE_CASE)

    fun matches(value: String): Boolean {
        val normalized = " " + SportsTextNormalizer.normalize(value) + " "
        return words.any(normalized::contains) ||
            unspacedTerms.any(value::contains) ||
            vietnamesePattern.containsMatchIn(Normalizer.normalize(value, Normalizer.Form.NFC)) ||
            value.split(noteSeparatorPattern).any { SportsTextNormalizer.normalize(it) in noteWords }
    }
}
