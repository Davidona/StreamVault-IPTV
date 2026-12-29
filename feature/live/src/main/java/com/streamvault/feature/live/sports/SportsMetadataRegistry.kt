package com.streamvault.feature.live.sports

import java.text.Normalizer
import java.util.Locale

internal object SportsTextNormalizer {
    private val combiningMarkPattern = Regex("\\p{Mn}+")
    private val nonLetterOrNumberPattern = Regex("[^\\p{L}\\p{N}]+")
    private val whitespacePattern = Regex("\\s+")

    fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(combiningMarkPattern, "")
        .lowercase(Locale.ROOT)
        .replace('&', ' ')
        .replace(nonLetterOrNumberPattern, " ")
        .replace(whitespacePattern, " ")
        .trim()
}

internal object SportsAliasRegistry {
    private val clubPrefixPattern = Regex("\\b(?:fc|cf|sc|ac|club)\\b")
    private val nonNameWordPattern = Regex("\\b(?:football|basketball|the)\\b")
    private val whitespacePattern = Regex("\\s+")
    private val aliases = mapOf(
        "barca" to "barcelona",
        "barca fc" to "barcelona",
        "man utd" to "manchester united",
        "man united" to "manchester united",
        "manchester utd" to "manchester united",
        "man u" to "manchester united",
        "mufc" to "manchester united",
        "manchester united" to "manchester united",
        "man city" to "manchester city",
        "manchester city" to "manchester city",
        "atleti" to "atletico madrid",
        "atletico de madrid" to "atletico madrid",
        "atletico madrid" to "atletico madrid",
        "psg" to "paris saint germain",
        "paris sg" to "paris saint germain",
        "paris saint germain" to "paris saint germain",
        "bayern" to "bayern munich",
        "bayern munchen" to "bayern munich",
        "bayern munich" to "bayern munich",
        "borussia dortmund" to "borussia dortmund",
        "bvb" to "borussia dortmund",
        "juve" to "juventus",
        "juventus" to "juventus",
        "inter milan" to "inter milan",
        "la lakers" to "los angeles lakers",
        "los angeles lakers" to "los angeles lakers",
        "gs warriors" to "golden state warriors",
        "golden state" to "golden state warriors",
        "golden state warriors" to "golden state warriors",
    )

    fun normalizeTeamName(value: String): String {
        val normalized = SportsTextNormalizer.normalize(value)
            .replace(clubPrefixPattern, " ")
            .replace(nonNameWordPattern, " ")
            .replace(whitespacePattern, " ")
            .trim()
        return aliases[normalized] ?: normalized
    }

    /**
     * True when [value] resolves to a team or nation the registry knows. Used to accept ambiguous
     * fixture separators ("at", "x") that are also ordinary words in programme titles.
     */
    fun isKnownTeam(value: String): Boolean {
        val canonical = normalizeTeamName(value)
        return canonical.isNotEmpty() && (canonical in knownTeams || aliases.containsValue(canonical))
    }

    private val knownTeams: Set<String> = listOf(
        // National teams
        "brazil", "brasil", "argentina", "uruguay", "chile", "colombia", "peru", "ecuador", "paraguay",
        "venezuela", "bolivia", "mexico", "usa", "united states", "canada", "england", "scotland", "wales",
        "ireland", "france", "franca", "germany", "alemanha", "spain", "espanha", "portugal", "italy",
        "netherlands", "holanda", "belgium", "croatia", "switzerland", "austria", "denmark", "sweden",
        "norway", "poland", "serbia", "turkey", "greece", "japan", "south korea", "australia", "new zealand",
        "south africa", "morocco", "senegal", "nigeria", "egypt", "ghana", "cameroon", "algeria", "tunisia",
        "ivory coast", "saudi arabia", "iran", "qatar", "inglaterra",
        // Clubs
        "real madrid", "barcelona", "sevilla", "valencia", "villarreal", "real sociedad", "athletic bilbao",
        "atletico madrid", "liverpool", "chelsea", "arsenal", "tottenham", "tottenham hotspur", "manchester united",
        "manchester city", "newcastle united", "aston villa", "west ham united", "everton", "leeds united",
        "celtic", "rangers", "benfica", "sl benfica", "porto", "sporting cp", "ajax", "psv eindhoven", "feyenoord",
        "paris saint germain", "marseille", "lyon", "monaco", "bayern munich", "borussia dortmund",
        "bayer leverkusen", "rb leipzig", "juventus", "inter milan", "inter", "ac milan", "milan", "napoli",
        "roma", "lazio", "atalanta", "fiorentina", "galatasaray", "fenerbahce", "besiktas",
        "flamengo", "palmeiras", "corinthians", "sao paulo", "santos", "vasco", "vasco da gama", "botafogo",
        "fluminense", "gremio", "internacional", "cruzeiro", "atletico mineiro", "bahia", "fortaleza",
        "athletico paranaense", "coritiba", "sao bernardo", "vila nova", "olimpia", "sesi bauru", "mackenzie",
        "boca juniors", "river plate", "racing club", "independiente", "san lorenzo", "penarol", "nacional",
        "club america", "chivas", "inter miami", "la galaxy",
        // NBA / WNBA / NFL / MLB / NHL
        "los angeles lakers", "golden state warriors", "boston celtics", "miami heat", "chicago bulls",
        "new york knicks", "brooklyn nets", "denver nuggets", "dallas mavericks", "phoenix suns",
        "milwaukee bucks", "philadelphia 76ers", "oklahoma city thunder", "atlanta dream", "las vegas aces",
        "new york liberty", "golden state valkyries", "kansas city chiefs", "dallas cowboys", "new england patriots",
        "green bay packers", "san francisco 49ers", "philadelphia eagles", "buffalo bills", "baltimore ravens",
        "new york yankees", "los angeles dodgers", "boston red sox", "new york mets", "chicago cubs",
        "toronto maple leafs", "montreal canadiens", "boston bruins", "new york rangers", "edmonton oilers",
    ).toSet()

    fun aliasesForCanonical(value: String): Set<String> {
        val canonical = normalizeTeamName(value)
        return buildSet {
            add(canonical)
            aliases.forEach { (alias, target) -> if (target == canonical) add(alias) }
        }
    }
}

internal data class SportsLeague(
    val id: String,
    val displayName: String,
    val sport: SportType,
    val aliases: Set<String>,
)

internal object SportsLeagueRegistry {
    private data class Definition(
        val displayName: String,
        val sport: SportType,
        val aliases: List<String>,
    )

    private val definitions = listOf(
        Definition("UEFA Champions League", SportType.FOOTBALL, listOf("UEFA Champions League", "Champions League", "UCL")),
        Definition("UEFA Europa League", SportType.FOOTBALL, listOf("UEFA Europa League", "Europa League", "UEL")),
        Definition(
            "UEFA Conference League",
            SportType.FOOTBALL,
            listOf("UEFA Conference League", "UEFA Europa Conference League", "Conference League", "UECL"),
        ),
        Definition(
            "EFL Championship",
            SportType.FOOTBALL,
            listOf(
                "EFL Championship", "English Football League Championship",
                "Sky Bet Championship", "SkyBet Championship",
                "EFL English Football League SkyBet Championship",
            ),
        ),
        Definition("Premier League", SportType.FOOTBALL, listOf("Premier League", "English Premier League", "EPL")),
        Definition("La Liga", SportType.FOOTBALL, listOf("La Liga", "LaLiga")),
        Definition("Serie A", SportType.FOOTBALL, listOf("Serie A")),
        // Série B precedes Série A: equal longest aliases keep list order, and Série A owns the bare "Brasileirão".
        Definition(
            "Brasileirão Série B",
            SportType.FOOTBALL,
            listOf(
                "Brasileirão Série B", "Campeonato Brasileiro Série B", "Série B do Brasileirão",
                "Série B do futebol masculino brasileiro",
            ),
        ),
        Definition(
            "Brasileirão Série A",
            SportType.FOOTBALL,
            listOf(
                "Brasileirão Série A", "Brasileirão", "Campeonato Brasileiro Série A",
                "Série A do Brasileirão", "Série A do futebol masculino brasileiro",
            ),
        ),
        Definition("Copa do Brasil", SportType.FOOTBALL, listOf("Copa do Brasil")),
        Definition(
            "Copa Libertadores",
            SportType.FOOTBALL,
            listOf("Copa Libertadores", "CONMEBOL Libertadores", "Libertadores"),
        ),
        Definition(
            "Copa Sul-Americana",
            SportType.FOOTBALL,
            listOf("Copa Sul-Americana", "Sul-Americana", "Sulamericana", "Copa Sudamericana", "CONMEBOL Sudamericana"),
        ),
        Definition("Bundesliga", SportType.FOOTBALL, listOf("Bundesliga", "1 Bundesliga")),
        Definition("Ligue 1", SportType.FOOTBALL, listOf("Ligue 1")),
        // African competitions must be declared with long aliases so they sort ahead of the
        // shorter European aliases they contain (e.g. "Champions League", "Algérie").
        Definition(
            "Ligue Professionnelle 1",
            SportType.FOOTBALL,
            listOf(
                "Ligue Professionnelle 1", "Ligue Professionnelle 1 Algérie",
                "Ligue 1 Algérie", "Ligue 1 Algeria", "Ligue 1 Mobilis", "Ligue 1 Mobilis Algérie",
                "Ligue 1 Mobilis Algeria", "Algerian Ligue 1", "Algerian Ligue 1 Mobilis",
                "الرابطة المحترفة الأولى", "الدوري الجزائري",
            ),
        ),
        Definition(
            "Ligue 2 Algérie",
            SportType.FOOTBALL,
            listOf(
                "Ligue 2 Algérie", "Ligue 2 Algeria", "Ligue 2 Mobilis", "Ligue 2 Mobilis Algérie",
                "Ligue Professionnelle 2", "Ligue Professionnelle 2 Algérie",
                "Algerian Ligue 2", "Algerian League 2", "Algerian Ligue 2 Mobilis",
                "الرابطة المحترفة الثانية", "القسم الثاني الجزائري",
            ),
        ),
        Definition(
            "Coupe d'Algérie",
            SportType.FOOTBALL,
            listOf(
                "Coupe d'Algérie", "Coupe d'Algérie de Football", "Coupe d'Algerie",
                "Algerian Cup", "Algeria Cup", "كأس الجزائر",
            ),
        ),
        Definition(
            "Algeria",
            SportType.FOOTBALL,
            listOf(
                "Algeria", "Algérie", "Algerian National Team", "Algeria National Team",
                "Les Verts", "Équipe d'Algérie", "Equipe d'Algérie",
                "المنتخب الجزائري", "منتخب الجزائر",
            ),
        ),
        Definition(
            "AFCON Qualifying",
            SportType.FOOTBALL,
            listOf(
                "AFCON Qualifying", "AFCON Qualifiers", "TotalEnergies AFCON Qualifying",
                "Africa Cup of Nations Qualifying", "Africa Cup of Nations Qualification",
                "African Cup of Nations Qualifying", "CAN Qualifying", "CAN Qualifiers",
                "Coupe d'Afrique des Nations Qualification", "Coupe d'Afrique des Nations Qualifying",
                "تصفيات كأس أمم أفريقيا",
            ),
        ),
        Definition(
            "Africa Cup of Nations",
            SportType.FOOTBALL,
            listOf(
                "Africa Cup of Nations", "TotalEnergies AFCON", "TotalEnergies Africa Cup of Nations",
                "AFCON", "CAN", "Coupe d'Afrique des Nations", "African Cup of Nations",
                "كأس أمم أفريقيا", "كأس الأمم الأفريقية",
            ),
        ),
        Definition(
            "CAF Champions League",
            SportType.FOOTBALL,
            listOf(
                "CAF Champions League", "African Champions League", "CAF Champions Cup",
                "Ligue des Champions de la CAF", "Ligue des Champions CAF",
                "دوري أبطال أفريقيا", "دوري أبطال إفريقيا",
            ),
        ),
        Definition(
            "CAF Confederation Cup",
            SportType.FOOTBALL,
            listOf(
                "CAF Confederation Cup", "CAF Confederations Cup", "African Confederation Cup",
                "Confederation Cup", "Coupe de la Confédération de la CAF", "Coupe de la Confédération CAF",
                "Coupe de la Confédération", "كأس الكونفدرالية الأفريقية", "كأس الكونفدرالية الإفريقية",
            ),
        ),
        Definition(
            "Arab Club Champions Cup",
            SportType.FOOTBALL,
            listOf(
                "Arab Club Champions Cup", "Arab Champions League", "Arab Club Championship",
                "UAFA Champions League", "King Salman Club Cup", "دوري أبطال العرب",
                "كأس الملك سلمان للأندية العربية",
            ),
        ),
        Definition("FA Cup", SportType.FOOTBALL, listOf("FA Cup")),
        Definition("Eredivisie", SportType.FOOTBALL, listOf("Eredivisie")),
        Definition("Primeira Liga", SportType.FOOTBALL, listOf("Primeira Liga")),
        Definition("Major League Soccer", SportType.FOOTBALL, listOf("Major League Soccer", "MLS")),
        Definition("NBA", SportType.BASKETBALL, listOf("NBA")),
        Definition("WNBA", SportType.BASKETBALL, listOf("WNBA")),
        Definition("EuroLeague", SportType.BASKETBALL, listOf("EuroLeague", "Euro League")),
        Definition("LNB Pro A", SportType.BASKETBALL, listOf("LNB Pro A")),
        Definition("NFL", SportType.AMERICAN_FOOTBALL, listOf("NFL")),
        Definition("MLB", SportType.BASEBALL, listOf("MLB")),
        Definition("NHL", SportType.HOCKEY, listOf("NHL")),
        Definition("ATP Tour", SportType.TENNIS, listOf("ATP Tour", "ATP Masters")),
        Definition("WTA Tour", SportType.TENNIS, listOf("WTA Tour")),
        Definition("Wimbledon", SportType.TENNIS, listOf("Wimbledon")),
        Definition("Formula 1", SportType.MOTORSPORT, listOf("Formula 1", "Formula One", "F1")),
        Definition("NASCAR", SportType.MOTORSPORT, listOf("NASCAR")),
        Definition("MotoGP", SportType.MOTORSPORT, listOf("MotoGP")),
        Definition("UFC", SportType.MMA, listOf("UFC")),
        Definition("PGA Tour", SportType.GOLF, listOf("PGA Tour")),
        Definition("LPGA Tour", SportType.GOLF, listOf("LPGA Tour")),
        Definition("Indian Premier League", SportType.CRICKET, listOf("Indian Premier League", "IPL")),
        Definition("Six Nations", SportType.RUGBY, listOf("Six Nations", "Six Nations Championship")),
        Definition("World Surf League", SportType.OTHER, listOf("World Surf League", "WSL")),
    ).map { definition ->
        definition to definition.aliases.map(SportsTextNormalizer::normalize)
    }.sortedByDescending { (_, aliases) -> aliases.maxOf(String::length) }

    fun detect(text: String): SportsLeague? {
        val normalizedText = " ${SportsTextNormalizer.normalize(text)} "
        val definition = definitions.firstOrNull { (_, aliases) ->
            aliases.any { alias -> normalizedText.contains(" $alias ") }
        } ?: return null
        return definition.toLeague()
    }

    fun detectNormalized(normalizedText: String): SportsLeague? {
        val searchableText = " " + normalizedText + " "
        val definition = definitions.firstOrNull { (_, aliases) ->
            aliases.any { alias -> searchableText.contains(" $alias ") }
        } ?: return null
        return definition.toLeague()
    }

    fun aliasesFor(displayName: String?): Set<String> {
        val normalized = displayName?.let(SportsTextNormalizer::normalize).orEmpty()
        if (normalized.isBlank()) return emptySet()
        return definitions.firstOrNull { (definition, aliases) ->
            SportsTextNormalizer.normalize(definition.displayName) == normalized ||
                aliases.any { alias -> alias == normalized }
        }?.toLeague()?.aliases.orEmpty()
    }

    private fun Pair<Definition, List<String>>.toLeague(): SportsLeague {
        val definition = first
        return SportsLeague(
            id = SportsTextNormalizer.normalize(definition.displayName).replace(' ', '-'),
            displayName = definition.displayName,
            sport = definition.sport,
            aliases = second.toSet(),
        )
    }
}
