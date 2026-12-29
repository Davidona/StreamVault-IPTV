package com.streamvault.data.parser

import java.text.Normalizer
import java.util.Locale

/** Canonical genre categories produced by [M3uLiveChannelClassifier]. */
enum class LiveChannelGenre(val categoryName: String) {
    SPORT("Sport"),
    NEWS("News"),
    MOVIES("Movies"),
    KIDS("Kids"),
    DOCUMENTARY("Documentary"),
    MUSIC("Music"),
    ENTERTAINMENT("Entertainment"),
    LIFESTYLE("Lifestyle"),
    SERIES("Series"),
    ANIME("Anime")
}

enum class LiveChannelClassificationSource(val confidence: Float) {
    CHANNEL_NAME(1.0f),
    EPG_CATEGORY(0.9f),
    GROUP_TITLE(0.85f),
    TVG_HINT(0.8f),
    NONE(0f)
}

data class LiveChannelClassification(
    val genres: List<LiveChannelGenre>,
    val source: LiveChannelClassificationSource
) {
    val confidence: Float get() = if (genres.isEmpty()) 0f else source.confidence
    val isEmpty: Boolean get() = genres.isEmpty()

    /** Deterministic primary genre, only above [M3uLiveChannelClassifier.PRIMARY_CONFIDENCE_THRESHOLD]. */
    val primaryGenre: LiveChannelGenre?
        get() = genres.firstOrNull()?.takeIf { confidence >= M3uLiveChannelClassifier.PRIMARY_CONFIDENCE_THRESHOLD }

    /** Additional genres after [primaryGenre], in deterministic order. */
    val secondaryGenres: List<LiveChannelGenre>
        get() = if (primaryGenre == null) emptyList() else genres.drop(1)
}

/**
 * Pure, deterministic classifier for live TV channels. It infers genre categories from the
 * channel name, EPG category/genre hints, `group-title` tokens and `tvg-id`/`tvg-name` brand hints,
 * in that order of confidence. It is intentionally conservative: an ambiguous channel (for example
 * "MBC 1" or "TF1") returns no genres so it stays only in its provider groups.
 *
 * Keywords cover English, French, Arabic and Spanish, and are matched on normalized word
 * boundaries so `"news"` never matches `"renews"` and brand names such as "Comedy Central"
 * resolve to Entertainment rather than Movies.
 */
object M3uLiveChannelClassifier {
    /** Minimum source confidence required before an auto genre can become a channel's primary category. */
    const val PRIMARY_CONFIDENCE_THRESHOLD = 0.75f

    private val diacriticsRegex = Regex("\\p{M}+")
    private val nonAlphanumericRegex = Regex("[^\\p{L}\\p{N}]+")
    private val whitespaceRegex = Regex("\\s+")

    // Groups that carry no usable genre/brand/language information ("Live", "TV", "Uncategorized",
    // quality-only buckets such as "FHD"). A playlist whose group-title only contains these buckets
    // is treated as category-less so the classifier can create the visible Live TV categories
    // itself. Language and country buckets ("English", "Arabe", "France", "Algérie") are meaningful
    // provider groups: they stay primary and only receive additive genre secondaries.
    private val genericGroupTitles: Set<String> = setOf(
        "uncategorized", "uncategorised", "no category", "no group", "none", "other", "others",
        "misc", "miscellaneous", "mixed", "general", "default", "all", "all channels", "channels",
        "channel", "tv", "live", "live tv", "live channels", "tv live", "iptv", "iptv live",
        "hd", "fhd", "uhd", "sd", "4k", "hd tv", "fhd tv", "uhd tv", "4k tv",
        "hd channels", "fhd channels", "uhd channels", "4k channels",
        "1080p", "720p", "1080i", "en direct", "direct", "sans categorie", "divers",
        "tous", "chaines", "generaliste", "generalistes", "sin categoria", "varios", "todos",
        "canales", "en vivo", "directo",
        "غير مصنف", "غير مصنفة", "متنوع", "عام", "قنوات", "باقة"
    ).map(::normalize).toSet()

    private val rawKeywords: Map<LiveChannelGenre, Set<String>> = mapOf(
        LiveChannelGenre.NEWS to setOf(
            "news", "headlines", "newsmax", "euronews", "france info", "franceinfo", "france 24",
            "bfm", "lci", "lcp", "public senat", "cnn", "cnbc", "bloomberg", "msnbc", "fox business",
            "dw", "cgtn", "trt world", "trt arabi", "nhk world", "wion", "africanews", "telesur",
            "press tv", "i24 news", "al jazeera", "al arabiya", "al hadath", "alhurra", "newsnation",
            "gb news", "talktv", "sky news", "bbc news", "abc news", "cbs news", "nbc news",
            "channels tv", "tvc news", "sabc news", "rt news", "rt",
            "info", "infos", "journal", "actualites", "noticias", "noticiero", "informacion",
            "اخبار", "اخبارية", "انباء", "الجزيرة", "العربية", "الحدث", "الحرة", "الميادين", "المسيرة"
        ),
        LiveChannelGenre.SPORT to setOf(
            "sport", "sports", "sportv", "supersport", "sportdigital", "espn", "eurosport", "dazn",
            "bein sports", "sky sports", "fox sports", "canal sport", "canal plus sport", "rmc sport",
            "nba", "nba tv", "nfl", "nfl network", "mlb", "mlb network", "nhl", "nhl network", "ufc",
            "f1", "formula 1", "formula one", "motogp", "moto gp", "nascar", "indycar", "cycling",
            "cyclisme", "tour de france", "football", "soccer", "futbol", "futebol", "foot",
            "rugby", "tennis", "basket", "basketball", "handball", "volleyball", "volley", "golf",
            "boxing", "boxe", "mma", "cricket", "hockey", "baseball", "athletics", "athletisme",
            "padel", "squash", "badminton", "ski", "surf", "wrestling", "catch", "lutte",
            "motorsport", "racing", "equidia", "l equipe", "lequipe", "gol", "gol tv", "olympic",
            "olympics", "deporte", "deportes", "esporte", "esportes",
            "الرياضية", "رياضية", "رياضي", "رياضة", "رياضه"
        ),
        LiveChannelGenre.MOVIES to setOf(
            "movie", "movies", "film", "films", "cinema", "cine", "pelicula", "peliculas", "filme",
            "filmes", "kino", "tcm", "turner classic movies", "amc", "film4", "cinemax",
            "افلام", "فيلم", "سينما"
        ),
        LiveChannelGenre.KIDS to setOf(
            "kids", "kid", "children", "child", "cartoon", "cartoons", "animation", "animated",
            "jeunesse", "enfant", "enfants", "gulli", "piwi", "tiwi", "boomerang", "nickelodeon",
            "nick jr", "nicktoons", "nick", "disney", "disney junior", "baby tv", "babytv",
            "spacetoon", "baraem", "majid", "pogo", "chutti", "minika", "ducktv", "ninos",
            "infantil", "caricaturas", "dibujos",
            "اطفال", "الطفل", "كرتون", "طيور الجنة", "طيور", "براعم", "مجيد", "سبيستون"
        ),
        LiveChannelGenre.DOCUMENTARY to setOf(
            "documentary", "documentaries", "documentaire", "documentaires", "documental",
            "documentales", "documentario", "documentari", "discovery", "national geographic",
            "nat geo", "history", "histoire", "historia", "planete", "odyssee", "ushuaia",
            "rmc decouverte", "decouverte", "science", "nature", "animal planet", "animaux",
            "investigation", "crime district", "smithsonian", "descubrimiento",
            "وثائقي", "وثائقية", "وثاقية", "الوثائقية", "ديسكفري", "ناشيونال جيوغرافيك",
            "ناشونال جيوغرافيك"
        ),
        LiveChannelGenre.MUSIC to setOf(
            "music", "musique", "musica", "muzik", "mtv", "mtv hits", "mtv live", "mtv classic",
            "mtv 90s", "mtv 00s", "trace urban", "trace africa", "trace latina", "trace brasil",
            "trace vanilla", "trace gospel", "trace kitoko", "trace muzik", "clubbing tv",
            "clubbing", "mcm", "mcm pop", "mcm top", "nrj", "mezzo", "classica", "stingray",
            "stingray classica", "stingray djazz", "vevo", "mazzika", "jazz", "opera", "classical",
            "classique", "rap", "hip hop", "rnb", "soul", "rock tv",
            "اغاني", "موسيقي", "طرب", "مزيكا"
        ),
        LiveChannelGenre.ENTERTAINMENT to setOf(
            "entertainment", "divertissement", "comedy", "comedie", "comedia", "humour", "humor",
            "variety", "varietes", "rire",
            "منوعات", "ترفيه", "ترفيهية", "كوميدي", "كوميديا", "تسلية"
        ),
        LiveChannelGenre.LIFESTYLE to setOf(
            "lifestyle", "cuisine", "cooking", "food", "food network", "gastronomie", "gastronomy",
            "gastronomia", "home", "maison", "deco", "decoration", "mode", "fashion", "beauty",
            "beaute", "health", "sante", "travel", "voyage", "tourism", "tourisme", "jardin",
            "jardinage", "peche", "chasse", "hunting", "fishing", "auto", "automobile", "motor",
            "tuning", "estilo de vida", "cocina", "viajes", "moda", "hogar", "salud",
            "طبخ", "مطبخ", "سفر", "سياحة", "صحة", "ديكور", "موضة", "ازياء"
        ),
        LiveChannelGenre.SERIES to setOf(
            "series", "serie", "series tv", "tv series", "telenovela", "telenovelas", "novela",
            "novelas", "drama", "dramas", "fiction", "fictions",
            "مسلسلات", "مسلسل", "دراما"
        ),
        LiveChannelGenre.ANIME to setOf(
            "anime", "manga", "otaku", "crunchyroll", "toonami"
        )
    )

    // Phrases are normalized exactly like the input text (accents stripped, lowercased).
    private val normalizedKeywords: Map<LiveChannelGenre, List<String>> = rawKeywords.mapValues { (_, words) ->
        words.map(::normalize).filter(String::isNotEmpty).distinct()
    }

    /** True when a group-title token is blank or a generic bucket rather than a real category. */
    fun isGenericGroupTitle(groupTitle: String?): Boolean {
        val normalized = normalize(groupTitle.orEmpty())
        return normalized.isEmpty() || normalized in genericGroupTitles
    }

    fun classify(
        channelName: String?,
        groupTitles: List<String> = emptyList(),
        tvgId: String? = null,
        tvgName: String? = null,
        epgCategories: List<String> = emptyList()
    ): LiveChannelClassification {
        matchTexts(listOfNotNull(channelName))?.let { genres ->
            return LiveChannelClassification(genres, LiveChannelClassificationSource.CHANNEL_NAME)
        }
        matchTexts(epgCategories.filter(String::isNotBlank))?.let { genres ->
            return LiveChannelClassification(genres, LiveChannelClassificationSource.EPG_CATEGORY)
        }
        matchTexts(groupTitles.filter(String::isNotBlank))?.let { genres ->
            return LiveChannelClassification(genres, LiveChannelClassificationSource.GROUP_TITLE)
        }
        matchTexts(listOfNotNull(tvgName, tvgId).filter(String::isNotBlank))?.let { genres ->
            return LiveChannelClassification(genres, LiveChannelClassificationSource.TVG_HINT)
        }
        return LiveChannelClassification(emptyList(), LiveChannelClassificationSource.NONE)
    }

    /** Returns null when no text has a keyword match, so callers can fall through to the next source. */
    private fun matchTexts(rawTexts: List<String>): List<LiveChannelGenre>? {
        if (rawTexts.isEmpty()) return null
        val found = LinkedHashSet<LiveChannelGenre>()
        rawTexts.forEach { raw ->
            val normalized = normalize(raw)
            if (normalized.isEmpty()) return@forEach
            val padded = " $normalized "
            normalizedKeywords.forEach { (genre, phrases) ->
                if (phrases.any { padded.contains(" $it ") }) found += genre
            }
        }
        if (found.isEmpty()) return null
        return resolve(found).takeIf { it.isNotEmpty() }
    }

    private fun resolve(found: MutableSet<LiveChannelGenre>): List<LiveChannelGenre> {
        // Brand names can carry a genre word plus a more specific modifier:
        // "Al Jazeera Documentary" is a documentary channel, "Discovery Kids" is a kids channel.
        if (LiveChannelGenre.KIDS in found) found.remove(LiveChannelGenre.DOCUMENTARY)
        if (LiveChannelGenre.DOCUMENTARY in found) found.remove(LiveChannelGenre.NEWS)
        // "Drama Movies" is movies; "Anime Series" is anime; a single channel gets at most two genres.
        if (LiveChannelGenre.MOVIES in found) found.remove(LiveChannelGenre.SERIES)
        if (LiveChannelGenre.ANIME in found) found.remove(LiveChannelGenre.SERIES)
        return LiveChannelGenre.entries.filter { it in found }.take(2)
    }

    /**
     * Lowercases, strips accents/diacritics and Arabic letter variants, splits camelCase and
     * letter/digit boundaries (so `BBCNews.uk` -> `bbc news uk`), and collapses punctuation.
     */
    internal fun normalize(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(diacriticsRegex, "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ٱ', 'ا')
            .replace('ؤ', 'و')
            .replace('ئ', 'ي')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
        val spaced = StringBuilder(decomposed.length + 8)
        for (index in decomposed.indices) {
            val current = decomposed[index]
            val previous = if (index > 0) decomposed[index - 1] else null
            val next = if (index + 1 < decomposed.length) decomposed[index + 1] else null
            val boundary = previous != null && (
                (previous.isLowerCase() && current.isUpperCase()) ||
                    (previous.isUpperCase() && current.isUpperCase() && next != null && next.isLowerCase()) ||
                    (previous.isLetter() && current.isDigit()) ||
                    (previous.isDigit() && current.isLetter())
                )
            if (boundary) spaced.append(' ')
            spaced.append(current)
        }
        return spaced.toString()
            .lowercase(Locale.ROOT)
            .replace(nonAlphanumericRegex, " ")
            .trim()
            .replace(whitespaceRegex, " ")
    }
}
