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
    private val clubPrefixPattern = Regex("\\b(?:fc|cf|sc|ac|afc|ssc|fk|club)\\b|^as ")
    private val nonNameWordPattern = Regex("\\b(?:football|basketball|the)\\b")
    private val whitespacePattern = Regex("\\s+")
    // A women's, youth or reserve side is another team than the senior one, however the guide or a
    // provider writes the marker: "(W)", "Women", "Femenino", "U-21", "Under 21".
    private const val WOMEN_WORDS = "w|f|women s|womens|women|ladies|femmes|feminin|feminines|femenino|femenina|" +
        "feminino|feminina|femminile|frauen|damen|سيدات"
    private const val SQUAD_WORDS = "$WOMEN_WORDS|u\\d{2}|youth|reserves|ii"
    private val ageWordsPattern = Regex("\\b(?:u|under) ?(\\d{2})\\b")
    private val squadMarkerPattern = Regex("(?:$SQUAD_WORDS)")
    private val squadSuffixPattern = Regex("(?: (?:$SQUAD_WORDS))+$")
    private val womenPattern = Regex("(?<= )(?:$WOMEN_WORDS)(?= |$)")
    private val followingSquadPattern = Regex("(?:$SQUAD_WORDS)(?= |$)")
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
        "internazionale" to "inter milan",
        "internazionale milano" to "inter milan",
        "inter milano" to "inter milan",
        "wolves" to "wolverhampton wanderers",
        "tottenham" to "tottenham hotspur",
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
            .replace(ageWordsPattern, "u$1")
        val squad = squadSuffixPattern.find(normalized)?.value.orEmpty()
        val name = normalized.removeSuffix(squad)
        return (aliases[name] ?: name) + squad.replace(womenPattern, "women")
    }

    /**
     * True when the normalized [text] names [team] itself. "arsenal" followed by "w" or "u21" names another side of
     * the club.
     */
    fun namesTeam(text: String, team: String): Boolean {
        if (team.isBlank()) return false
        val padded = " ${text.replace(ageWordsPattern, "u$1")} "
        val phrase = " $team "
        var found = false
        var start = padded.indexOf(phrase)
        while (start >= 0) {
            if (followingSquadPattern.matchesAt(padded, start + phrase.length)) return false
            found = true
            start = padded.indexOf(phrase, start + 1)
        }
        return found
    }

    /**
     * True when one name is the other with words left out ("Inter" and "Inter Milan") and both are the same side of
     * the club. On its own this is not proof: callers need another reason to think it is the same fixture.
     */
    fun isShortForm(first: String, second: String): Boolean {
        val firstSquad = squadSuffixPattern.find(first)?.value.orEmpty()
        val secondSquad = squadSuffixPattern.find(second)?.value.orEmpty()
        if (firstSquad != secondSquad) return false
        val firstWords = first.removeSuffix(firstSquad).split(' ').toSet()
        val secondWords = second.removeSuffix(secondSquad).split(' ').toSet()
        return firstWords != secondWords && (firstWords.containsAll(secondWords) || secondWords.containsAll(firstWords))
    }

    /** The item of a matched fixture that stands for [canonicalName]: the same name, or else the only short form. */
    fun <T> findTeam(items: List<T>, canonicalName: String, name: (T) -> String): T? =
        items.firstOrNull { normalizeTeamName(name(it)) == canonicalName }
            ?: items.singleOrNull { isShortForm(normalizeTeamName(name(it)), canonicalName) }

    /** True when bracketed text such as "W" or "U-21" says which side of a club plays. */
    fun isSquadMarker(value: String): Boolean = squadMarkerPattern.matches(
        SportsTextNormalizer.normalize(value).replace(ageWordsPattern, "u$1"),
    )

    /**
     * True when [value] resolves to a team or nation the registry knows. Used to accept ambiguous
     * fixture separators ("at", "x") that are also ordinary words in programme titles.
     */
    fun isKnownTeam(value: String): Boolean {
        val canonical = normalizeTeamName(value).replace(squadSuffixPattern, "")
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
        val squad = squadSuffixPattern.find(canonical)?.value.orEmpty()
        val name = canonical.removeSuffix(squad)
        val names = buildSet {
            add(name)
            aliases.forEach { (alias, target) -> if (target == name) add(alias) }
        }
        // Channel names usually shorten "Women" to "W".
        val squads = if (squad.endsWith(" women")) {
            listOf(squad, squad.removeSuffix("women") + "w", squad.removeSuffix("women") + "ladies")
        } else {
            listOf(squad)
        }
        return names.flatMapTo(mutableSetOf()) { alias -> squads.map { alias + it } }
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
