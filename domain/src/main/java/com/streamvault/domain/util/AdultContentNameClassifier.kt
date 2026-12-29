package com.streamvault.domain.util

import java.text.Normalizer
import java.util.Locale

/** Shared name-based adult-content classification for providers and external catalogs. */
object AdultContentNameClassifier {
    /** Raise this when more category names are recognised, so libraries that are already loaded are checked again. */
    const val VERSION = 1

    // A cartoon channel, not adult content. Only the name itself is ignored: "Adult Swim XXX" is still adult.
    private val ordinaryNamesRegex = Regex("(?<![\\p{L}\\p{N}])adult ?swim(?![\\p{L}\\p{N}])")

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
    // Words with no ordinary meaning. Safe on titles too, unlike "adult" or "sex" ("Young Adult", "Sex Education").
    private val explicitKeywords = listOf(
        "porn", "porno", "pornos", "pornhub", "pornstar", "pornstars", "pornography",
        "pornografia", "pornografie", "pornographie", "milf", "milfs", "hentai", "hanime", "nsfw",
        "onlyfans", "only fans", "brazzers", "bangbros", "naughty america", "reality kings", "dorcel",
        "xvideos", "xnxx", "xhamster", "youporn", "redtube", "x rated", "порно", "פורנו", "ポルノ"
    )
    private const val ADULTS_ONLY_SIGN = "\uD83D\uDD1E" // the "no one under eighteen" emoji

    private val adultGenres = setOf(
        "adult", "adults", "adults only", "adulte", "adultes", "adulto", "adultos", "adulti",
        "erotic", "erotica", "erotik", "erotique", "erotico"
    )
    private val genreSeparatorsRegex = Regex("[,/|;&]")

    private val boundaryKeywords = listOf(
        "adult", "adults", "gay", "lesbian", "sex", "sexy", "erotic", "erotica", "erotico", "erotici",
        "eroticos", "eroticas", "erotismo", "erotisme", "erotisch", "erotiek", "softcore",
        "adulti", "volwassen", "18 anos", "fsk 18", "fsk18", "r18",
        "hustler", "playboy", "live cam", "live cams", "redlight", "red light",
        "adulto", "adultos", "adulte", "adultes", "erotique", "erwachsene", "erotik",
        "vzroslye", "dlya vzroslykh", "lilkbar", "yetiskin", "for adults",
        "pour adultes", "para adultos"
    )

    // The categories adult sites sort their videos into, for providers that use them without the word "adult".
    // Names that also mean something else are left out ("Teens", "Ebony", "Vixen", "Taboo", "Uncensored").
    private val siteCategoryKeywords = listOf(
        "cumshot", "cumshots", "cum shot", "cum shots", "cum swap", "cum swapping", "cum swallow", "cum swallowing",
        "cum eating", "cum covered", "cum inside", "cum in mouth", "cum play", "cum kissing", "cum compilation",
        "cumming", "cumpilation", "creampie", "creampies", "bukkake", "snowballing", "facials", "jizz",
        "blowjob", "blowjobs", "blow job", "blow jobs", "handjob", "handjobs", "hand job", "hand jobs",
        "footjob", "footjobs", "rimjob", "rimjobs", "rimming", "deepthroat", "deep throat", "throat fuck",
        "fuck", "fucks", "fucked", "fucking", "titfuck", "titty fuck", "face fuck", "facesitting", "face sitting",
        "anal", "assfuck", "double penetration", "fisting", "pegging", "strapon", "strap on", "dildo", "dildos",
        "gangbang", "gangbangs", "gang bang", "gang bangs", "threesome", "threesomes", "foursome", "foursomes",
        "orgy", "orgies", "groupsex", "swinger", "swingers", "cuckold", "cuckolds", "hotwife", "hot wives",
        "squirting", "masturbation", "masturbating", "orgasm", "orgasms", "gloryhole", "glory hole",
        "golden shower", "golden showers", "pissing", "jerk off", "jerking off",
        "bdsm", "bondage", "femdom", "dominatrix", "fetish", "fetishes",
        "gilf", "gilfs", "bbw", "busty", "tits", "titties", "boobs",
        "big ass", "big asses", "big butt", "big butts", "bubble butt", "bubble butts", "big cock", "big cocks",
        "big dick", "big dicks", "huge cock", "huge cocks", "pussy", "pussies", "horny",
        "slut", "sluts", "whore", "whores", "nude", "nudes", "nudist", "nudists", "topless",
        "striptease", "stripper", "strippers", "upskirt", "voyeur", "casting couch", "lesbians",
        "shemale", "shemales", "ladyboy", "ladyboys", "transsexual", "transsexuals", "transexual", "transexuals",
        "bisexual", "camgirl", "camgirls", "cam girl", "cam girls", "webcam girls", "sexcam", "sexcams",
        "jav", "futanari", "rule 34", "incest",
        "sexo", "sexe", "sesso", "seks", "orgasmo", "orgasmos", "tetonas", "culonas", "tetas", "putas", "follando",
        "mamadas", "boquete", "boquetes", "bucetas", "gostosas", "novinhas", "punheta", "salopes", "partouze",
        "partouzes", "sodomie", "fellation", "fellations", "gros seins", "titten", "ficken", "arschfick",
        "pompini", "scopate", "tettone", "cipki", "ruchanie", "sikis",
        "mofos", "bang bros", "tushy", "evil angel", "digital playground", "chaturbate", "spankbang", "stripchat",
        "livejasmin", "youjizz", "tube8", "eporner", "nubile films", "teamskeet", "team skeet", "fakehub",
        "fake taxi", "faketaxi", "girlsway",
        "секс", "анал", "минет", "лесбиянки", "хентай", "инцест", "سكس", "סקס", "σεξ", "सेक्स", "야동", "에로"
    )

    // Adult only when it is the whole name: "Interracial" is, "Interracial Romance" need not be.
    private val siteCategoryNames = listOf("cum", "interracial", "gonzo", "amateur", "amateurs", "facial", "squirt")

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
        "アダルト", "成人向け", "성인영화", "성인채널", "성인방송", "หนังผู้ใหญ่", "หนังโป๊", "18禁",
        "无码", "無碼", "無修正", "巨乳", "中出し", "口交", "肛交", "三级片", "三級片"
    )

    private val normalizedStrongKeywords = strongContainsKeywords.map(::normalize).distinct()
    private val normalizedExplicitKeywords = explicitKeywords.map(::normalizeUnicode).distinct()
    private val normalizedBoundaryKeywords = boundaryKeywords.map(::normalize).distinct()
    private val normalizedSiteKeywords = siteCategoryKeywords.map(::normalizeUnicode).distinct()
    private val normalizedSiteNames = siteCategoryNames.toSet()
    private val normalizedLocalBoundaryKeywords = localBoundaryKeywords.map(::normalizeUnicode).distinct()
    private val normalizedLocalContainsKeywords = localContainsKeywords.map(::normalizeUnicode).distinct()

    fun isAdultCategoryName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        // Two views: the Latin one treats other scripts as separators, so "成人sex" still has the word "sex".
        val latin = withoutOrdinaryNames(normalize(name))
        val unicode = withoutOrdinaryNames(normalizeUnicode(name))
        return isExplicit(name, latin, unicode) ||
            unicode in normalizedSiteNames ||
            normalizedSiteKeywords.any { " $latin ".contains(" $it ") || " $unicode ".contains(" $it ") } ||
            normalizedBoundaryKeywords.any { " $latin ".contains(" $it ") } ||
            normalizedLocalBoundaryKeywords.any { " $unicode ".contains(" $it ") } ||
            normalizedLocalContainsKeywords.any(unicode::contains)
    }

    /**
     * For a single title, where [isAdultCategoryName] would also catch ordinary films. Only words and marks that
     * are used for nothing but adult content count.
     */
    fun isAdultTitle(title: String?): Boolean =
        !title.isNullOrBlank() && isExplicit(title, normalize(title), normalizeUnicode(title))

    /** Whether one of the genres in a list such as "Drama, Erotic" is an adult one. "Young Adult" is not. */
    fun isAdultGenre(genres: String?): Boolean =
        !genres.isNullOrBlank() && genres.split(genreSeparatorsRegex).any { normalize(it) in adultGenres || isAdultTitle(it) }

    private fun isExplicit(raw: String, latin: String, unicode: String): Boolean =
        ADULTS_ONLY_SIGN in raw ||
            normalizedStrongKeywords.any(latin::contains) ||
            normalizedExplicitKeywords.any { " $latin ".contains(" $it ") || " $unicode ".contains(" $it ") }

    private fun withoutOrdinaryNames(normalized: String): String =
        if ("adult" in normalized) normalized.replace(ordinaryNamesRegex, " ") else normalized

    private fun normalize(value: String): String = fold(value).replace(separatorsRegex, " ").trim()

    private fun normalizeUnicode(value: String): String = fold(value).replace(unicodeSeparatorsRegex, " ").trim()

    private fun fold(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(diacriticsRegex, "")
            .lowercase(Locale.ROOT)
}
