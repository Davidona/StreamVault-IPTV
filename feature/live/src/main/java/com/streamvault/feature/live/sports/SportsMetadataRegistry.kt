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
    val country: String? = null,
)

internal object SportsLeagueRegistry {
    private data class Definition(
        val displayName: String,
        val sport: SportType,
        val aliases: List<String>,
        val ambiguousAliases: List<String> = emptyList(),
        val country: String? = null,
        val defaultForAmbiguous: Boolean = false,
    )

    private data class Entry(
        val definition: Definition,
        val id: String,
        val safeAliases: List<String>,
        val ambiguousAliases: List<String>,
        val allAliases: Set<String>,
        val order: Int,
    )

    private data class Candidate(
        val entry: Entry,
        val matchedAlias: String,
        val ambiguous: Boolean,
        val position: Int,
    )

    private val entries: List<Entry> = listOf(
        Definition(
            "UEFA Champions League",
            SportType.FOOTBALL,
            listOf(
                 "UEFA Champions League", "UEFA Champions League Men's", "UCL",
            ),
            ambiguousAliases = listOf("Champions League"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "UEFA Europa League",
            SportType.FOOTBALL,
            listOf("UEFA Europa League", "UEL"),
            ambiguousAliases = listOf("Europa League"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "UEFA Conference League",
            SportType.FOOTBALL,
            listOf(
                 "UEFA Conference League", "UEFA Europa Conference League", "UECL",
            ),
            ambiguousAliases = listOf("Conference League"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "EFL Championship",
            SportType.FOOTBALL,
            listOf(
                 "EFL Championship", "English Football League Championship", "Sky Bet Championship",
                 "SkyBet Championship", "EFL English Football League SkyBet Championship",
            ),
        ),
        Definition(
            "Premier League",
            SportType.FOOTBALL,
            listOf("English Premier League", "EPL"),
            ambiguousAliases = listOf("Premier League"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "La Liga",
            SportType.FOOTBALL,
            listOf(
                 "LaLiga EA Sports", "LaLiga Santander", "La Liga EA Sports", "La Liga Santander",
                 "Spanish La Liga",
            ),
            ambiguousAliases = listOf("La Liga", "LaLiga"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "Serie A",
            SportType.FOOTBALL,
            listOf(
                 "Serie A Enilive", "Serie A TIM", "Serie A Made In Italy", "Italian Serie A",
            ),
            ambiguousAliases = listOf("Serie A"),
            defaultForAmbiguous = true,
        ),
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
        Definition(
            "Copa do Brasil",
            SportType.FOOTBALL,
            listOf("Copa do Brasil"),
        ),
        Definition(
            "Copa Libertadores",
            SportType.FOOTBALL,
            listOf(
                 "Copa Libertadores", "CONMEBOL Libertadores", "Libertadores",
            ),
        ),
        Definition(
            "Copa Sul-Americana",
            SportType.FOOTBALL,
            listOf(
                 "Copa Sul-Americana", "Sul-Americana", "Sulamericana", "Copa Sudamericana",
                 "CONMEBOL Sudamericana",
            ),
        ),
        Definition(
            "Bundesliga",
            SportType.FOOTBALL,
            listOf(
                 "1 Bundesliga", "German Bundesliga", "Fußball-Bundesliga",
            ),
            ambiguousAliases = listOf("Bundesliga"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "Ligue 1",
            SportType.FOOTBALL,
            listOf(
                 "Ligue 1 McDonald's", "Ligue 1 Uber Eats", "French Ligue 1", "Ligue 1 France",
            ),
            ambiguousAliases = listOf("Ligue 1"),
            defaultForAmbiguous = true,
        ),
        Definition(
            "FA Cup",
            SportType.FOOTBALL,
            listOf("FA Cup"),
        ),
        Definition(
            "Eredivisie",
            SportType.FOOTBALL,
            listOf("Eredivisie"),
        ),
        Definition(
            "Primeira Liga",
            SportType.FOOTBALL,
            listOf("Primeira Liga"),
        ),
        Definition(
            "Major League Soccer",
            SportType.FOOTBALL,
            listOf("Major League Soccer", "MLS"),
        ),
        Definition(
            "NBA",
            SportType.BASKETBALL,
            listOf("NBA"),
        ),
        Definition(
            "WNBA",
            SportType.BASKETBALL,
            listOf("WNBA"),
        ),
        Definition(
            "EuroLeague",
            SportType.BASKETBALL,
            listOf("EuroLeague", "Euro League"),
        ),
        Definition(
            "LNB Élite",
            SportType.BASKETBALL,
            listOf(
                 "LNB Pro A", "LNB Élite", "Betclic Élite", "Pro A France", "French Basketball League",
                 "Ligue Nationale de Basket Elite",
            ),
            ambiguousAliases = listOf("Pro A"),
            country = "France",
        ),
        Definition(
            "NFL",
            SportType.AMERICAN_FOOTBALL,
            listOf("NFL"),
        ),
        Definition(
            "MLB",
            SportType.BASEBALL,
            listOf("MLB"),
        ),
        Definition(
            "NHL",
            SportType.HOCKEY,
            listOf("NHL"),
        ),
        Definition(
            "ATP Tour",
            SportType.TENNIS,
            listOf("ATP Tour", "ATP Masters"),
        ),
        Definition(
            "WTA Tour",
            SportType.TENNIS,
            listOf("WTA Tour"),
        ),
        Definition(
            "Wimbledon",
            SportType.TENNIS,
            listOf("Wimbledon"),
        ),
        Definition(
            "Formula 1",
            SportType.MOTORSPORT,
            listOf(
                 "Formula 1", "Formula One", "F1",
            ),
        ),
        Definition(
            "NASCAR",
            SportType.MOTORSPORT,
            listOf("NASCAR"),
        ),
        Definition(
            "MotoGP",
            SportType.MOTORSPORT,
            listOf("MotoGP"),
        ),
        Definition(
            "UFC",
            SportType.MMA,
            listOf("UFC"),
        ),
        Definition(
            "PGA Tour",
            SportType.GOLF,
            listOf("PGA Tour"),
        ),
        Definition(
            "LPGA Tour",
            SportType.GOLF,
            listOf("LPGA Tour"),
        ),
        Definition(
            "Indian Premier League",
            SportType.CRICKET,
            listOf("Indian Premier League", "IPL"),
        ),
        Definition(
            "Six Nations",
            SportType.RUGBY,
            listOf("Six Nations", "Six Nations Championship"),
        ),
        Definition(
            "World Surf League",
            SportType.OTHER,
            listOf("World Surf League", "World Surf League Championship Tour"),
            ambiguousAliases = listOf("WSL"),
        ),
        Definition(
            "EHF Men's Champions League",
            SportType.HANDBALL,
            listOf(
                 "EHF Men's Champions League", "EHF Men's Champions League Men", "EHF Champions League Men",
                 "EHF Champions League Masculine", "Ligue des Champions EHF Masculine",
            ),
            ambiguousAliases = listOf("Champions League", "EHF Champions League"),
            country = "Europe",
        ),
        Definition(
            "CEV Champions League Volley",
            SportType.VOLLEYBALL,
            listOf(
                 "CEV Champions League Volley", "CEV Men's Champions League", "CEV Champions League Men",
                 "CEV Champions League Women", "CEV Champions League Masculine",
                 "CEV Champions League Féminine", "Ligue des Champions CEV",
            ),
            ambiguousAliases = listOf("Champions League", "CEV Champions League"),
            country = "Europe",
        ),
        Definition(
            "Strongman Champions League",
            SportType.OTHER,
            listOf("Strongman Champions League", "SCL Strongman Champions League"),
            ambiguousAliases = listOf("SCL", "Champions League"),
        ),
        Definition(
            "Handball-Bundesliga",
            SportType.HANDBALL,
            listOf(
                 "Handball-Bundesliga", "Bundesliga Handball", "Liqui Moly Handball-Bundesliga",
                 "DKB Handball-Bundesliga", "HBL", "Opel Handball-Bundesliga", "Toyota Handball-Bundesliga",
                 "German Handball Bundesliga",
            ),
            ambiguousAliases = listOf("Bundesliga"),
            country = "Germany",
        ),
        Definition(
            "Liqui Moly StarLigue",
            SportType.HANDBALL,
            listOf(
                 "Liqui Moly StarLigue", "Ligue 1 Handball", "Lidl Starligue", "Starligue Handball",
                 "French Handball League", "Championnat de France Handball",
            ),
            ambiguousAliases = listOf("StarLigue"),
            country = "France",
        ),
        Definition(
            "Premier League Darts",
            SportType.DARTS,
            listOf(
                 "Premier League Darts", "BetMGM Premier League Darts", "PDC Premier League Darts",
            ),
            ambiguousAliases = listOf("Premier League"),
            country = "United Kingdom",
        ),
        Definition(
            "Premier League Snooker",
            SportType.SNOOKER,
            listOf("Premier League Snooker"),
        ),
        Definition(
            "Indian Street Premier League",
            SportType.CRICKET,
            listOf(
                 "Indian Street Premier League", "Indian Street Premier League T10", "ISPL",
            ),
        ),
        Definition(
            "Egyptian Premier League",
            SportType.FOOTBALL,
            listOf(
                 "Egyptian Premier League", "Egypt Premier League", "Egyptian PL", "الدوري المصري الممتاز",
                 "الدوري المصري",
            ),
            country = "Egypt",
        ),
        Definition(
            "Scottish Premiership",
            SportType.FOOTBALL,
            listOf(
                 "Scottish Premiership", "Scottish Premier League", "SPFL Premiership", "SPFL Premier League",
                 "cinch Premiership", "Scottish Premiership Football",
            ),
            ambiguousAliases = listOf("SPFL"),
            country = "Scotland",
        ),
        Definition(
            "Women's Super League",
            SportType.FOOTBALL,
            listOf(
                 "Women's Super League", "Barclays Women's Super League", "Barclays WSL",
                 "FA Women's Super League", "Women's Super League England", "FA WSL", "WSL Football",
            ),
            ambiguousAliases = listOf("WSL"),
            country = "England",
        ),
        Definition(
            "College Football",
            SportType.AMERICAN_FOOTBALL,
            listOf(
                 "College Football", "NCAA College Football", "NCAA Football", "CFB",
                 "NCAA Division I FBS Football", "College Football Playoff", "CFP College Football",
            ),
            country = "United States",
        ),
        Definition(
            "Serie A Women",
            SportType.FOOTBALL,
            listOf(
                 "Serie A Women", "Serie A Femminile", "Women's Serie A", "Serie A Women Italy",
                 "Serie A Femminile Italiana", "Serie A Women’s Cup",
            ),
            ambiguousAliases = listOf("Serie A"),
            country = "Italy",
        ),
        Definition(
            "Ligue Professionnelle 1",
            SportType.FOOTBALL,
            listOf(
                 "Ligue Professionnelle 1", "Ligue Professionnelle 1 Algérie", "Ligue 1 Algérie",
                 "Ligue 1 Algeria", "Ligue 1 Mobilis", "Ligue 1 Mobilis Algérie", "Ligue 1 Mobilis Algeria",
                 "Algerian Ligue 1", "Algerian Ligue 1 Mobilis", "الرابطة المحترفة الأولى", "الدوري الجزائري",
                 "Algerian Ligue Professionnelle 1", "Championnat National de Première Division",
                 "الرابطة الجزائرية المحترفة الأولى",
            ),
            ambiguousAliases = listOf("Ligue 1"),
            country = "Algeria",
        ),
        Definition(
            "Tunisian Ligue Professionnelle 1",
            SportType.FOOTBALL,
            listOf(
                 "Ligue 1 Tunisie", "Tunisian Ligue 1", "Ligue Professionnelle 1 Tunisie",
                 "Ligue 1 Tunisienne", "Tunisian Ligue Professionnelle 1", "Ligue 1 Tunisia",
                 "Tunisian Ligue 1 Professionnelle", "الرابطة المحترفة الأولى التونسية",
                 "الرابطة التونسية المحترفة الأولى",
            ),
            ambiguousAliases = listOf("Ligue 1"),
            country = "Tunisia",
        ),
        Definition(
            "Botola Pro",
            SportType.FOOTBALL,
            listOf(
                 "Botola Pro", "Botola Pro 1", "Botola D1", "Botola Maroc Telecom", "Botola Pro D1",
                 "Moroccan Botola", "Championnat du Maroc", "البطولة المغربية", "البطولة الاحترافية",
            ),
            ambiguousAliases = listOf("Botola"),
            country = "Morocco",
            defaultForAmbiguous = true,
        ),
        Definition(
            "Africa Cup of Nations",
            SportType.FOOTBALL,
            listOf(
                 "Africa Cup of Nations", "African Cup of Nations", "TotalEnergies AFCON", "AFCON",
                 "Coupe d'Afrique des Nations", "كأس أمم أفريقيا", "كأس الأمم الأفريقية",
                 "TotalEnergies Africa Cup of Nations",
            ),
            ambiguousAliases = listOf("CAN"),
            country = "Africa",
        ),
        Definition(
            "AFCON Qualifying",
            SportType.FOOTBALL,
            listOf(
                 "AFCON Qualifying", "AFCON Qualifiers", "TotalEnergies AFCON Qualifying",
                 "Africa Cup of Nations Qualifying", "Africa Cup of Nations Qualification",
                 "African Cup of Nations Qualifying", "Coupe d’Afrique des Nations Qualification",
                 "تصفيات كأس أمم أفريقيا",
            ),
            ambiguousAliases = listOf("CAN Qualifying", "CAN Qualifiers"),
            country = "Africa",
        ),
        Definition(
            "CAF Champions League",
            SportType.FOOTBALL,
            listOf(
                 "CAF Champions League", "African Champions League", "CAF Champions Cup",
                 "Ligue des Champions de la CAF", "Ligue des Champions CAF", "دوري أبطال أفريقيا",
                 "TotalEnergies CAF Champions League",
            ),
            ambiguousAliases = listOf("Champions League"),
            country = "Africa",
        ),
        Definition(
            "2. Bundesliga",
            SportType.FOOTBALL,
            listOf(
                 "2. Bundesliga", "Zweite Bundesliga", "2. Fußball-Bundesliga", "German 2. Bundesliga",
                 "2nd Bundesliga",
            ),
            country = "Germany",
        ),
        Definition(
            "UEFA Women's Champions League",
            SportType.FOOTBALL,
            listOf(
                 "UEFA Women's Champions League", "UEFA Women Champions League", "UWCL",
                 "Ligue des Champions Féminine UEFA",
            ),
            ambiguousAliases = listOf("Women’s Champions League"),
            country = "Europe",
        ),
        Definition(
            "Lega Basket Serie A",
            SportType.BASKETBALL,
            listOf(
                 "Lega Basket Serie A", "Lega Basket", "LBA Serie A", "Serie A Basket", "Serie A Basketball",
                 "Basket Serie A", "LBA Italy Basketball",
            ),
            ambiguousAliases = listOf("Serie A"),
            country = "Italy",
        ),
        Definition(
            "Russian Premier League",
            SportType.FOOTBALL,
            listOf(
                 "Russian Premier League", "Premier League Russia", "Premier Liga Russia",
                 "Tinkoff Russian Premier League", "Mir Russian Premier Liga",
            ),
            ambiguousAliases = listOf("Premier League"),
            country = "Russia",
        ),
        Definition(
            "NCAA Men's Basketball",
            SportType.BASKETBALL,
            listOf(
                 "NCAA Men’s Basketball", "NCAA Basketball", "College Basketball", "March Madness",
                 "NCAA March Madness",
            ),
            country = "United States",
        ),
        Definition(
            "Algeria National Team",
            SportType.FOOTBALL,
            listOf(
                 "Algeria National Team", "Algerian National Team", "Équipe d’Algérie",
                 "Équipe Nationale d’Algérie", "المنتخب الجزائري", "منتخب الجزائر",
            ),
            ambiguousAliases = listOf(
                 "Algeria", "Algérie", "Les Verts",
            ),
            country = "Algeria",
        ),
        Definition(
            "CAF Confederation Cup",
            SportType.FOOTBALL,
            listOf(
                 "CAF Confederation Cup", "TotalEnergies CAF Confederation Cup", "CAF Confederations Cup",
                 "African Confederation Cup", "Coupe de la Confédération", "Coupe de la Confédération CAF",
                 "كأس الكونفدرالية الأفريقية",
            ),
            country = "Africa",
        ),
        Definition(
            "Copa América",
            SportType.FOOTBALL,
            listOf(
                 "Copa América", "CONMEBOL Copa América", "Copa América de Fútbol", "كوبا أمريكا",
            ),
            country = "South America",
        ),
        Definition(
            "Coupe d'Algérie",
            SportType.FOOTBALL,
            listOf(
                 "Coupe d'Algérie", "Coupe d'Algérie de Football", "Algerian Cup", "Algeria Cup",
                 "كأس الجزائر",
            ),
            country = "Algeria",
        ),
        Definition(
            "FIFA World Cup",
            SportType.FOOTBALL,
            listOf(
                 "FIFA World Cup", "Coupe du Monde FIFA", "Copa Mundial de la FIFA", "كأس العالم",
                 "كأس العالم لكرة القدم",
            ),
            ambiguousAliases = listOf(
                 "World Cup", "Coupe du Monde", "Copa Mundial",
            ),
            country = "World",
        ),
        Definition(
            "Liga MX",
            SportType.FOOTBALL,
            listOf(
                 "Liga MX", "Liga BBVA MX", "Mexican Liga MX", "Liga MX Mexico",
            ),
            country = "Mexico",
        ),
        Definition(
            "Ligue 2",
            SportType.FOOTBALL,
            listOf(
                 "Ligue 2 BKT", "Domino’s Ligue 2", "Ligue 2 McDonald's", "French Ligue 2", "Ligue 2 France",
            ),
            ambiguousAliases = listOf("Ligue 2"),
            country = "France",
            defaultForAmbiguous = true,
        ),
        Definition(
            "Ligue 2 Algérie",
            SportType.FOOTBALL,
            listOf(
                 "Ligue 2 Algérie", "Ligue 2 Algeria", "Ligue 2 Mobilis", "Ligue 2 Mobilis Algérie",
                 "Ligue Professionnelle 2", "Ligue Professionnelle 2 Algérie", "Algerian Ligue 2",
                 "Algerian League 2", "League 2 LNFA", "الرابطة المحترفة الثانية",
                 "الرابطة الجزائرية الثانية لكرة القدم", "القسم الثاني الجزائري",
            ),
            ambiguousAliases = listOf("Ligue 2"),
            country = "Algeria",
        ),
        Definition(
            "Saudi Pro League",
            SportType.FOOTBALL,
            listOf(
                 "Saudi Pro League", "Roshn Saudi League", "Saudi Professional League", "SPL Saudi",
                 "دوري روشن السعودي", "الدوري السعودي للمحترفين",
            ),
            ambiguousAliases = listOf("SPL"),
            country = "Saudi Arabia",
        ),
        Definition(
            "UEFA European Championship",
            SportType.FOOTBALL,
            listOf(
                 "UEFA European Championship", "UEFA Euro", "Euro 2024", "Euro 2028",
                 "Coupe d’Europe des Nations", "Eurocopa", "كأس أمم أوروبا", "يورو",
            ),
            ambiguousAliases = listOf("Euro", "European Championship"),
            country = "Europe",
        ),
        Definition(
            "UEFA Nations League",
            SportType.FOOTBALL,
            listOf(
                 "UEFA Nations League", "Ligue des Nations", "Liga de Naciones", "دوري الأمم الأوروبية",
            ),
            ambiguousAliases = listOf("Nations League"),
            country = "Europe",
            defaultForAmbiguous = true,
        ),
        Definition(
            "French Open (Roland-Garros)",
            SportType.TENNIS,
            listOf(
                 "Roland-Garros", "Internationaux de France", "French Open Tennis", "Roland-Garros Tennis",
            ),
            ambiguousAliases = listOf("French Open"),
            country = "France",
        ),
        Definition(
            "Canadian Football League",
            SportType.AMERICAN_FOOTBALL,
            listOf(
                 "Canadian Football League", "CFL Football", "Grey Cup",
            ),
            ambiguousAliases = listOf("CFL"),
            country = "Canada",
        ),
        Definition(
            "World Baseball Classic",
            SportType.BASEBALL,
            listOf(
                 "World Baseball Classic", "WBC Baseball", "Clásico Mundial de Béisbol",
            ),
            ambiguousAliases = listOf("WBC"),
            country = "World",
        ),
        Definition(
            "Basketball Bundesliga",
            SportType.BASKETBALL,
            listOf(
                 "Basketball Bundesliga", "BBL Germany", "easyCredit BBL", "German Basketball Bundesliga",
            ),
            ambiguousAliases = listOf("Bundesliga"),
            country = "Germany",
        ),
        Definition(
            "Basketball Champions League",
            SportType.BASKETBALL,
            listOf(
                 "Basketball Champions League", "FIBA Champions League", "BCL Basketball", "FIBA BCL",
            ),
            ambiguousAliases = listOf("Champions League"),
            country = "Europe",
        ),
        Definition(
            "EuroBasket",
            SportType.BASKETBALL,
            listOf(
                 "EuroBasket", "EuroBasket Men", "FIBA EuroBasket", "European Basketball Championship",
            ),
            country = "Europe",
        ),
        Definition(
            "EuroCup Basketball",
            SportType.BASKETBALL,
            listOf(
                 "EuroCup Basketball", "BKT EuroCup", "ULEB EuroCup",
            ),
            ambiguousAliases = listOf("EuroCup"),
            country = "Europe",
        ),
        Definition(
            "FIBA Basketball World Cup",
            SportType.BASKETBALL,
            listOf(
                 "FIBA Basketball World Cup", "FIBA World Cup Basketball", "Basketball World Cup",
                 "FIBA World Cup", "Coupe du Monde de Basket", "كأس العالم لكرة السلة",
            ),
            ambiguousAliases = listOf("World Cup"),
            country = "World",
        ),
        Definition(
            "Liga ACB",
            SportType.BASKETBALL,
            listOf(
                 "Liga ACB", "ACB Liga", "Spanish Liga ACB", "Liga ACB Endesa",
            ),
            ambiguousAliases = listOf("ACB", "Liga Endesa"),
            country = "Spain",
        ),
        Definition(
            "Big Bash League",
            SportType.CRICKET,
            listOf(
                 "Big Bash League", "BBL Cricket", "KFC Big Bash League", "Big Bash",
            ),
            ambiguousAliases = listOf("BBL"),
            country = "Australia",
        ),
        Definition(
            "Caribbean Premier League",
            SportType.CRICKET,
            listOf(
                 "Caribbean Premier League", "CPL Cricket", "CPL T20", "Republic Bank CPL",
            ),
            ambiguousAliases = listOf("CPL"),
            country = "Caribbean",
        ),
        Definition(
            "ICC Cricket World Cup",
            SportType.CRICKET,
            listOf(
                 "ICC Cricket World Cup", "Cricket World Cup", "ICC Men’s Cricket World Cup",
                 "Cricket World Cup ODI",
            ),
            ambiguousAliases = listOf("World Cup"),
            country = "World",
        ),
        Definition(
            "ICC Men's T20 World Cup",
            SportType.CRICKET,
            listOf(
                 "ICC Men's T20 World Cup", "ICC T20 World Cup", "T20 World Cup", "T20 World Cup Cricket",
            ),
            country = "World",
        ),
        Definition(
            "Pakistan Super League",
            SportType.CRICKET,
            listOf(
                 "Pakistan Super League", "PSL Cricket", "HBL PSL", "PSL Pakistan",
            ),
            ambiguousAliases = listOf("PSL"),
            country = "Pakistan",
        ),
        Definition(
            "The Ashes",
            SportType.CRICKET,
            listOf(
                 "The Ashes", "Ashes Series", "Ashes Cricket", "The Ashes Test Series",
            ),
            ambiguousAliases = listOf("Ashes"),
            country = "England/Australia",
        ),
        Definition(
            "Giro d'Italia",
            SportType.CYCLING,
            listOf(
                 "Giro d’Italia", "Giro d’Italia Cycling", "Giro Rosa",
            ),
            ambiguousAliases = listOf("Giro"),
            country = "Italy",
        ),
        Definition(
            "Tour de France",
            SportType.CYCLING,
            listOf(
                 "Tour de France", "Tour de France Hommes", "Tour de France Cycling",
            ),
            ambiguousAliases = listOf("Le Tour"),
            country = "France",
        ),
        Definition(
            "UCI World Tour",
            SportType.CYCLING,
            listOf(
                 "UCI World Tour", "UCI WorldTour", "World Tour Cycling", "UCI ProTour",
            ),
            ambiguousAliases = listOf("World Tour"),
            country = "World",
        ),
        Definition(
            "Vuelta a España",
            SportType.CYCLING,
            listOf("Vuelta a España", "Vuelta Cycling"),
            ambiguousAliases = listOf("La Vuelta"),
            country = "Spain",
        ),
        Definition(
            "PDC World Darts Championship",
            SportType.DARTS,
            listOf(
                 "PDC World Darts Championship", "PDC World Championship Darts",
                 "William Hill World Darts Championship",
            ),
            ambiguousAliases = listOf("World Darts Championship"),
            country = "World",
        ),
        Definition(
            "3. Liga",
            SportType.FOOTBALL,
            listOf(
                 "3. Liga", "Dritte Liga", "German 3. Liga",
            ),
            country = "Germany",
        ),
        Definition(
            "A-League Men",
            SportType.FOOTBALL,
            listOf(
                 "A-League Men", "A-League", "Hyundai A-League", "Australian A-League",
            ),
            country = "Australia",
        ),
        Definition(
            "AFC Asian Cup",
            SportType.FOOTBALL,
            listOf(
                 "AFC Asian Cup", "Asian Cup", "Coupe d’Asie des Nations", "Copa Asiática", "كأس آسيا",
            ),
            country = "Asia",
        ),
        Definition(
            "AFC Champions League Elite",
            SportType.FOOTBALL,
            listOf(
                 "AFC Champions League Elite", "Asian Champions League", "Ligue des Champions AFC",
                 "دوري أبطال آسيا", "دوري أبطال آسيا للنخبة",
            ),
            ambiguousAliases = listOf("AFC Champions League"),
            country = "Asia",
        ),
        Definition(
            "Allsvenskan",
            SportType.FOOTBALL,
            listOf(
                 "Allsvenskan", "Allsvenskan Sweden", "Swedish Allsvenskan",
            ),
            country = "Sweden",
        ),
        Definition(
            "Arab Club Champions Cup",
            SportType.FOOTBALL,
            listOf(
                 "Arab Club Champions Cup", "Arab Champions League", "Arab Club Championship",
                 "UAFA Champions League", "King Salman Club Cup", "دوري أبطال العرب",
                 "كأس الملك سلمان للأندية العربية",
            ),
            country = "Arab world",
        ),
        Definition(
            "Argentine Liga Profesional",
            SportType.FOOTBALL,
            listOf(
                 "Liga Profesional de Fútbol", "Liga Profesional Argentina", "Argentine Primera División",
                 "Torneo Betano", "Primera División Argentina",
            ),
            ambiguousAliases = listOf("Primera División", "Liga Profesional"),
            country = "Argentina",
        ),
        Definition(
            "Austrian Bundesliga",
            SportType.FOOTBALL,
            listOf(
                 "Austrian Bundesliga", "Österreichische Bundesliga", "Austrian Bundesliga Football",
                 "Admiral Bundesliga",
            ),
            ambiguousAliases = listOf("Bundesliga"),
            country = "Austria",
        ),
        Definition(
            "Belgian Pro League",
            SportType.FOOTBALL,
            listOf(
                 "Belgian Pro League", "Jupiler Pro League", "Pro League Belgium", "Belgian First Division A",
                 "Jupiler Pro League Belgique",
            ),
            country = "Belgium",
        ),
        Definition(
            "CAF Super Cup",
            SportType.FOOTBALL,
            listOf(
                 "CAF Super Cup", "TotalEnergies CAF Super Cup", "Supercoupe de la CAF",
            ),
            country = "Africa",
        ),
        Definition(
            "CAF Women's Champions League",
            SportType.FOOTBALL,
            listOf(
                 "CAF Women's Champions League", "CAF Womens Champions League",
                 "Ligue des Champions Féminine de la CAF", "دوري أبطال إفريقيا للسيدات",
            ),
            country = "Africa",
        ),
        Definition(
            "CONCACAF Champions Cup",
            SportType.FOOTBALL,
            listOf(
                 "CONCACAF Champions Cup", "CONCACAF Champions Cup MLS",
                 "ScotiaBank CONCACAF Champions League", "Copa de Campeones CONCACAF",
            ),
            ambiguousAliases = listOf("CONCACAF Champions League"),
            country = "North America",
        ),
        Definition(
            "CONCACAF Gold Cup",
            SportType.FOOTBALL,
            listOf("CONCACAF Gold Cup", "Copa Oro CONCACAF"),
            ambiguousAliases = listOf("Gold Cup"),
            country = "North America",
        ),
        Definition(
            "Campeonato Brasileiro Feminino",
            SportType.FOOTBALL,
            listOf(
                 "Campeonato Brasileiro Feminino", "Brasileirão Feminino", "Brazil Brasileiro Women",
                 "Série A1 Feminino",
            ),
            ambiguousAliases = listOf("Série A1"),
            country = "Brazil",
        ),
        Definition(
            "Chinese Super League",
            SportType.FOOTBALL,
            listOf(
                 "Chinese Super League", "China Super League", "CSL China",
            ),
            country = "China PR",
        ),
        Definition(
            "Copa del Rey",
            SportType.FOOTBALL,
            listOf(
                 "Copa del Rey", "Copa del Rey de Fútbol", "Spanish Cup", "King’s Cup", "Coupe du Roi",
            ),
            country = "Spain",
        ),
        Definition(
            "Coppa Italia",
            SportType.FOOTBALL,
            listOf(
                 "Coppa Italia", "Coppa Italia Frecciarossa", "Italian Cup", "Coupe d’Italie",
            ),
            country = "Italy",
        ),
        Definition(
            "Coupe de France",
            SportType.FOOTBALL,
            listOf(
                 "Coupe de France", "French Cup", "Coupe de France de Football",
            ),
            country = "France",
        ),
        Definition(
            "Croatian First Football League",
            SportType.FOOTBALL,
            listOf(
                 "Croatian First Football League", "HNL", "SuperSport HNL", "Prva HNL", "1. HNL",
            ),
            country = "Croatia",
        ),
        Definition(
            "Czech First League",
            SportType.FOOTBALL,
            listOf(
                 "Czech First League", "Chance Liga", "Fortuna Liga Czech", "Czech Liga",
            ),
            country = "Czech Republic",
        ),
        Definition(
            "DFB-Pokal",
            SportType.FOOTBALL,
            listOf(
                 "DFB-Pokal", "German Cup", "DFB Cup", "Coupe d’Allemagne",
            ),
            country = "Germany",
        ),
        Definition(
            "Danish Superliga",
            SportType.FOOTBALL,
            listOf(
                 "Danish Superliga", "3F Superliga", "Superliga Denmark", "Danish Superligaen",
            ),
            country = "Denmark",
        ),
        Definition(
            "EFL Cup",
            SportType.FOOTBALL,
            listOf(
                 "EFL Cup", "Carabao Cup", "English League Cup", "Football League Cup", "League Cup England",
            ),
            ambiguousAliases = listOf("League Cup"),
            country = "England",
            defaultForAmbiguous = true,
        ),
        Definition(
            "EFL League One",
            SportType.FOOTBALL,
            listOf(
                 "EFL League One", "English League One", "Sky Bet League One",
            ),
            ambiguousAliases = listOf("League One"),
            country = "England",
        ),
        Definition(
            "EFL League Two",
            SportType.FOOTBALL,
            listOf(
                 "EFL League Two", "English League Two", "Sky Bet League Two",
            ),
            ambiguousAliases = listOf("League Two"),
            country = "England",
        ),
        Definition(
            "Ekstraklasa",
            SportType.FOOTBALL,
            listOf(
                 "Ekstraklasa", "PKO BP Ekstraklasa", "Polish Ekstraklasa", "Exstraklasa",
            ),
            country = "Poland",
        ),
        Definition(
            "Eliteserien",
            SportType.FOOTBALL,
            listOf(
                 "Eliteserien", "Eliteserien Norway", "Tippeligaen", "Norwegian Eliteserien",
            ),
            country = "Norway",
        ),
        Definition(
            "FIFA Club World Cup",
            SportType.FOOTBALL,
            listOf(
                 "FIFA Club World Cup", "FIFA Club World Cup Qatar", "Coupe du Monde des Clubs",
                 "Mundial de Clubes", "كأس العالم للأندية",
            ),
            ambiguousAliases = listOf("Club World Cup"),
            country = "World",
        ),
        Definition(
            "FIFA Women's World Cup",
            SportType.FOOTBALL,
            listOf(
                 "FIFA Women's World Cup", "Women’s World Cup", "Coupe du Monde Féminine",
                 "Copa Mundial Femenina", "كأس العالم للسيدات",
            ),
            country = "World",
        ),
        Definition(
            "Frauen-Bundesliga",
            SportType.FOOTBALL,
            listOf(
                 "Frauen-Bundesliga", "Women’s Bundesliga", "Google Pixel Frauen-Bundesliga",
                 "German Women’s Bundesliga",
            ),
            ambiguousAliases = listOf("Bundesliga"),
            country = "Germany",
        ),
        Definition(
            "Indian Super League",
            SportType.FOOTBALL,
            listOf(
                 "Indian Super League", "ISL India", "Hero Indian Super League",
            ),
            ambiguousAliases = listOf("ISL"),
            country = "India",
        ),
        Definition(
            "Iran Persian Gulf Pro League",
            SportType.FOOTBALL,
            listOf(
                 "Iran Persian Gulf Pro League", "Persian Gulf Pro League", "Iran Pro League", "PGPL",
                 "لیگ برتر خلیج فارس", "لیگ برتر ایران",
            ),
            country = "Iran",
        ),
        Definition(
            "J1 League",
            SportType.FOOTBALL,
            listOf(
                 "J1 League", "J1 League Japan", "J.League Division 1", "Jリーグ",
            ),
            ambiguousAliases = listOf("J.League"),
            country = "Japan",
        ),
        Definition(
            "K League 1",
            SportType.FOOTBALL,
            listOf(
                 "K League 1", "K League", "K League Classic", "K리그1",
            ),
            country = "South Korea",
        ),
        Definition(
            "NWSL",
            SportType.FOOTBALL,
            listOf(
                 "NWSL", "National Women’s Soccer League", "National Womens Soccer League", "NWSL Women",
            ),
            country = "United States",
        ),
        Definition(
            "Qatar Stars League",
            SportType.FOOTBALL,
            listOf(
                 "Qatar Stars League", "Qatar Super League", "Qatar League", "دوري نجوم قطر",
                 "دوري نجوم إكسبو",
            ),
            country = "Qatar",
        ),
        Definition(
            "Romanian Liga I",
            SportType.FOOTBALL,
            listOf(
                 "Romanian Liga I", "Liga I Romania", "SuperLiga Romania", "Liga 1 Romania",
            ),
            ambiguousAliases = listOf("Liga I", "SuperLiga"),
            country = "Romania",
        ),
        Definition(
            "Segunda División",
            SportType.FOOTBALL,
            listOf(
                 "LaLiga Hypermotion", "LaLiga 2", "Spanish Segunda División", "Segunda División de España",
            ),
            ambiguousAliases = listOf("Segunda División"),
            country = "Spain",
        ),
        Definition(
            "Serbian SuperLiga",
            SportType.FOOTBALL,
            listOf(
                 "Serbian SuperLiga", "SuperLiga Serbia", "Mozzart Bet SuperLiga", "Serbian Super Liga",
            ),
            ambiguousAliases = listOf("SuperLiga"),
            country = "Serbia",
        ),
        Definition(
            "Serie B",
            SportType.FOOTBALL,
            listOf(
                 "Serie BKT", "Italian Serie B", "Serie B Italy", "Serie B Italiana",
            ),
            ambiguousAliases = listOf("Serie B"),
            country = "Italy",
        ),
        Definition(
            "South African Premier Division",
            SportType.FOOTBALL,
            listOf(
                 "South African Premier Division", "Premier Division South Africa", "Betway Premiership",
                 "ABSA Premiership", "South African Premiership", "Premier Soccer League South Africa",
            ),
            ambiguousAliases = listOf("Premiership", "Premier Division"),
            country = "South Africa",
        ),
        Definition(
            "Super League Greece",
            SportType.FOOTBALL,
            listOf(
                 "Super League Greece", "Greek Super League", "Super League 1 Greece", "Super League Ellada",
                 "Stoiximan Super League",
            ),
            ambiguousAliases = listOf("Super League"),
            country = "Greece",
        ),
        Definition(
            "Swiss Super League",
            SportType.FOOTBALL,
            listOf(
                 "Swiss Super League", "Swiss Super League Football", "Raiffeisen Super League",
                 "Credit Suisse Super League",
            ),
            ambiguousAliases = listOf("Super League"),
            country = "Switzerland",
        ),
        Definition(
            "Süper Lig",
            SportType.FOOTBALL,
            listOf(
                 "Süper Lig", "Süper Lig Turkey", "Trendyol Süper Lig", "Turkish Süper Lig",
            ),
            country = "Turkey",
        ),
        Definition(
            "Taça de Portugal",
            SportType.FOOTBALL,
            listOf(
                 "Taça de Portugal", "Portuguese Cup", "Taça de Portugal Placard",
            ),
            country = "Portugal",
        ),
        Definition(
            "UAE Pro League",
            SportType.FOOTBALL,
            listOf(
                 "UAE Pro League", "UAE Pro League 1", "UAE Arabian Gulf League", "Arabian Gulf League",
                 "Adnoc Pro League", "دوري أدنوك للمحترفين", "دوري الخليج العربي",
            ),
            country = "United Arab Emirates",
        ),
        Definition(
            "UEFA Super Cup",
            SportType.FOOTBALL,
            listOf(
                 "UEFA Super Cup", "European Super Cup", "Supercoupe de l’UEFA", "Supercopa de Europa",
            ),
            country = "Europe",
        ),
        Definition(
            "Ukrainian Premier League",
            SportType.FOOTBALL,
            listOf(
                 "Ukrainian Premier League", "Premier Liha", "Vbet Liha", "Ukrainian Premier Liha",
            ),
            ambiguousAliases = listOf("Premier League"),
            country = "Ukraine",
        ),
        Definition(
            "DP World Tour",
            SportType.GOLF,
            listOf(
                 "DP World Tour", "European Tour Golf", "Race to Dubai",
            ),
            ambiguousAliases = listOf("European Tour"),
            country = "World",
        ),
        Definition(
            "PGA Championship",
            SportType.GOLF,
            listOf(
                 "PGA Championship", "PGA Championship Golf", "US PGA Championship",
            ),
            country = "United States",
        ),
        Definition(
            "Ryder Cup",
            SportType.GOLF,
            listOf(
                 "Ryder Cup", "Ryder Cup Golf", "Team Europe vs Team USA Golf",
            ),
            country = "World",
        ),
        Definition(
            "The Masters",
            SportType.GOLF,
            listOf(
                 "The Masters", "Masters Tournament", "Masters Golf", "Augusta Masters",
            ),
            ambiguousAliases = listOf("Masters"),
            country = "United States",
        ),
        Definition(
            "The Open Championship",
            SportType.GOLF,
            listOf(
                 "The Open Championship", "The Open Golf", "Open Championship Golf", "British Open",
            ),
            ambiguousAliases = listOf("The Open", "Open Championship"),
            country = "United Kingdom",
        ),
        Definition(
            "US Open (Golf)",
            SportType.GOLF,
            listOf("US Open Golf", "United States Open Golf"),
            ambiguousAliases = listOf("US Open"),
            country = "United States",
        ),
        Definition(
            "EHF European League",
            SportType.HANDBALL,
            listOf(
                 "EHF European League", "EHF Cup", "EHF Men’s European League", "EHF European League Men",
            ),
            ambiguousAliases = listOf("European League"),
            country = "Europe",
        ),
        Definition(
            "EHF Men's European Championship",
            SportType.HANDBALL,
            listOf(
                 "EHF Men's European Championship", "EHF European Championship Men",
                 "European Handball Championship", "Championnat d’Europe de Handball",
            ),
            ambiguousAliases = listOf("EHF Euro"),
            country = "Europe",
        ),
        Definition(
            "EHF Women's Champions League",
            SportType.HANDBALL,
            listOf(
                 "EHF Women's Champions League", "EHF Champions League Women",
                 "EHF Champions League Féminine", "Ligue des Champions EHF Féminine",
            ),
            country = "Europe",
        ),
        Definition(
            "IHF Men's World Championship",
            SportType.HANDBALL,
            listOf(
                 "IHF Men's World Championship", "IHF World Championship", "Handball World Championship",
                 "World Handball Championship", "Championnat du Monde de Handball",
            ),
            ambiguousAliases = listOf("World Championship"),
            country = "World",
        ),
        Definition(
            "Ligue Butagaz Énergie",
            SportType.HANDBALL,
            listOf(
                 "Ligue Butagaz Énergie", "Ligue Butagaz", "French Women’s Handball League",
                 "Championnat de France Handball Féminin",
            ),
            country = "France",
        ),
        Definition(
            "IIHF World Championship",
            SportType.HOCKEY,
            listOf(
                 "IIHF World Championship", "IIHF Men’s World Championship", "Ice Hockey World Championship",
                 "World Hockey Championship",
            ),
            ambiguousAliases = listOf("World Championship"),
            country = "World",
        ),
        Definition(
            "Kontinental Hockey League",
            SportType.HOCKEY,
            listOf("Kontinental Hockey League", "Kontinental Hockey League KHL"),
            ambiguousAliases = listOf("KHL"),
            country = "Eurasia",
        ),
        Definition(
            "ONE Championship",
            SportType.MMA,
            listOf(
                 "ONE Championship", "ONE Fight Night", "ONE Friday Fights", "ONE FC",
            ),
            ambiguousAliases = listOf("ONE"),
            country = "Asia",
        ),
        Definition(
            "PFL",
            SportType.MMA,
            listOf("Professional Fighters League", "PFL MMA"),
            ambiguousAliases = listOf("PFL"),
            country = "United States",
        ),
        Definition(
            "Formula 2",
            SportType.MOTORSPORT,
            listOf(
                 "Formula 2", "Formula Two", "FIA Formula 2 Championship",
            ),
            ambiguousAliases = listOf("F2"),
            country = "World",
        ),
        Definition(
            "Formula E",
            SportType.MOTORSPORT,
            listOf(
                 "Formula E", "ABB FIA Formula E", "FIA Formula E World Championship",
            ),
            country = "World",
        ),
        Definition(
            "IndyCar",
            SportType.MOTORSPORT,
            listOf(
                 "IndyCar", "IndyCar Series", "NTT IndyCar Series",
            ),
            country = "United States",
        ),
        Definition(
            "World Endurance Championship",
            SportType.MOTORSPORT,
            listOf(
                 "World Endurance Championship", "FIA WEC", "24 Hours of Le Mans", "Le Mans 24 Hours",
            ),
            ambiguousAliases = listOf("WEC"),
            country = "World",
        ),
        Definition(
            "World Rally Championship",
            SportType.MOTORSPORT,
            listOf(
                 "World Rally Championship", "FIA World Rally Championship", "Rallye Mondial",
            ),
            ambiguousAliases = listOf("WRC"),
            country = "World",
        ),
        Definition(
            "Premier Padel",
            SportType.OTHER,
            listOf(
                 "Premier Padel Tour", "Premier Padel P1", "Premier Padel Major",
            ),
            ambiguousAliases = listOf("Premier Padel"),
            country = "World",
        ),
        Definition(
            "Gallagher Premiership",
            SportType.RUGBY,
            listOf(
                 "Gallagher Premiership", "Premiership Rugby", "English Premiership Rugby",
                 "Gallagher Premiership Rugby",
            ),
            ambiguousAliases = listOf("Premiership"),
            country = "England",
        ),
        Definition(
            "Rugby World Cup",
            SportType.RUGBY,
            listOf(
                 "Rugby World Cup", "Rugby World Cup France", "Coupe du Monde de Rugby",
                 "Copa del Mundo de Rugby",
            ),
            ambiguousAliases = listOf("World Cup"),
            country = "World",
        ),
        Definition(
            "Super Rugby Pacific",
            SportType.RUGBY,
            listOf("Super Rugby Pacific", "Super Rugby Trans-Tasman"),
            ambiguousAliases = listOf("Super Rugby"),
            country = "Oceania",
        ),
        Definition(
            "Top 14",
            SportType.RUGBY,
            listOf(
                 "Top 14 Rugby", "Top 14 Orange", "Championnat de France de Rugby",
            ),
            ambiguousAliases = listOf("Top 14"),
            country = "France",
        ),
        Definition(
            "United Rugby Championship",
            SportType.RUGBY,
            listOf(
                 "United Rugby Championship", "URC Rugby", "BKT United Rugby Championship", "Pro14", "Pro 12",
            ),
            ambiguousAliases = listOf("URC"),
            country = "Europe/South Africa",
        ),
        Definition(
            "World Snooker Championship",
            SportType.SNOOKER,
            listOf(
                 "World Snooker Championship", "Crucible World Championship",
                 "World Snooker Championship Sheffield",
            ),
            ambiguousAliases = listOf("World Championship"),
            country = "World",
        ),
        Definition(
            "ATP Finals",
            SportType.TENNIS,
            listOf(
                 "ATP Finals", "Nitto ATP Finals", "ATP Tour Finals", "ATP World Tour Finals",
            ),
            country = "World",
        ),
        Definition(
            "Australian Open (Tennis)",
            SportType.TENNIS,
            listOf(
                 "Australian Open Tennis", "Australian Open Melbourne", "Australian Open Tennis Grand Slam",
            ),
            ambiguousAliases = listOf("Australian Open"),
            country = "Australia",
        ),
        Definition(
            "Davis Cup",
            SportType.TENNIS,
            listOf(
                 "Davis Cup", "Davis Cup Tennis", "Coupe Davis", "Copa Davis",
            ),
            country = "World",
        ),
        Definition(
            "US Open (Tennis)",
            SportType.TENNIS,
            listOf(
                 "US Open Tennis", "US Open Flushing Meadows", "US Open Tennis Grand Slam",
            ),
            ambiguousAliases = listOf("US Open"),
            country = "United States",
        ),
        Definition(
            "WTA Finals",
            SportType.TENNIS,
            listOf(
                 "WTA Finals", "WTA Tour Finals", "WTA Year-End Championships",
            ),
            country = "World",
        ),
        Definition(
            "FIVB Men's Volleyball Nations League",
            SportType.VOLLEYBALL,
            listOf(
                 "FIVB Men's Volleyball Nations League", "FIVB Volleyball Nations League",
                 "Volleyball Nations League", "VNL Volleyball",
            ),
            ambiguousAliases = listOf("Nations League", "VNL"),
            country = "World",
        ),
        Definition(
            "FIVB Men's Volleyball World Championship",
            SportType.VOLLEYBALL,
            listOf(
                 "FIVB Men's Volleyball World Championship", "FIVB Volleyball World Championship",
                 "Volleyball World Championship", "World Volleyball Championship",
            ),
            ambiguousAliases = listOf("World Championship"),
            country = "World",
        ),
        Definition(
            "Ligue A Volleyball",
            SportType.VOLLEYBALL,
            listOf(
                 "Ligue A Volleyball", "Ligue A Masculine Volleyball", "Marmara SpikeLigue",
                 "French Volleyball League", "Championnat de France Volleyball",
            ),
            ambiguousAliases = listOf("Ligue A"),
            country = "France",
        ),
        Definition(
            "PlusLiga",
            SportType.VOLLEYBALL,
            listOf("Polish PlusLiga", "PlusLiga Volleyball Poland"),
            ambiguousAliases = listOf("PlusLiga"),
            country = "Poland",
        ),
        Definition(
            "Serie A1 Women Volleyball",
            SportType.VOLLEYBALL,
            listOf(
                 "Serie A1 Women Volleyball", "Serie A1 Femminile Volleyball",
                 "Italian Women’s Volleyball Serie A1", "Serie A1 Volley Femminile",
            ),
            ambiguousAliases = listOf("Serie A1", "Serie A"),
            country = "Italy",
        ),
        Definition(
            "SuperLega",
            SportType.VOLLEYBALL,
            listOf(
                 "Italian SuperLega", "SuperLega Italian Volleyball", "SuperLega Credem Banca",
            ),
            ambiguousAliases = listOf("SuperLega"),
            country = "Italy",
        ),
        Definition(
            "AFC Champions League Two",
            SportType.FOOTBALL,
            listOf(
                 "AFC Champions League Two", "AFC Champions League 2", "AFC Cup",
                 "Asian Champions League Two",
            ),
            country = "Asia",
        ),
        Definition(
            "FA Community Shield",
            SportType.FOOTBALL,
            listOf(
                 "FA Community Shield", "Community Shield", "English Community Shield",
            ),
            country = "England",
        ),
        Definition(
            "OFC Champions League",
            SportType.FOOTBALL,
            listOf(
                 "OFC Champions League", "Oceania Champions League", "OFC Champions League Men",
            ),
            country = "Oceania",
        ),
        Definition(
            "Scottish Cup",
            SportType.FOOTBALL,
            listOf(
                 "Scottish Cup", "Scottish FA Cup", "Scottish Cup Football",
            ),
            country = "Scotland",
        ),
        Definition(
            "NRL",
            SportType.RUGBY,
            listOf(
                 "National Rugby League", "NRL Rugby League", "Telstra Premiership NRL",
            ),
            ambiguousAliases = listOf("NRL"),
            country = "Australia/New Zealand",
        ),
        Definition(
            "Rugby Championship",
            SportType.RUGBY,
            listOf("The Rugby Championship", "Castle Lager Rugby Championship"),
            ambiguousAliases = listOf("Rugby Championship"),
            country = "Southern Hemisphere",
        ),
        Definition(
            "Arab Clubs Volleyball Championship",
            SportType.VOLLEYBALL,
            listOf(
                 "Arab Clubs Volleyball Championship", "Arab Volleyball Championship",
                 "Arab Clubs Volleyball Cup",
            ),
            country = "Arab world",
        ),
    ).mapIndexed { index, definition ->
        val safeAliases = definition.aliases.map(SportsTextNormalizer::normalize)
            .filter(String::isNotEmpty).distinct()
        val ambiguousAliases = definition.ambiguousAliases.map(SportsTextNormalizer::normalize)
            .filter(String::isNotEmpty).distinct()
        Entry(
            definition = definition,
            id = SportsTextNormalizer.normalize(definition.displayName).replace(' ', '-'),
            safeAliases = safeAliases,
            ambiguousAliases = ambiguousAliases,
            allAliases = (safeAliases + ambiguousAliases).toSet(),
            order = index,
        )
    }

    fun detect(text: String): SportsLeague? = detectNormalized(SportsTextNormalizer.normalize(text))

    fun detect(
        text: String,
        sportHint: SportType,
        allowAmbiguous: Boolean,
    ): SportsLeague? = detectNormalized(SportsTextNormalizer.normalize(text), sportHint, allowAmbiguous)

    fun detectNormalized(normalizedText: String): SportsLeague? = detectNormalizedInternal(
        normalizedText = normalizedText,
        sportHint = SportType.UNKNOWN,
        allowAmbiguous = true,
        rejectConflictingAmbiguous = true,
    )?.toLeague()

    fun detectNormalized(
        normalizedText: String,
        sportHint: SportType,
        allowAmbiguous: Boolean,
    ): SportsLeague? = detectNormalizedInternal(
        normalizedText = normalizedText,
        sportHint = sportHint,
        allowAmbiguous = allowAmbiguous,
        rejectConflictingAmbiguous = true,
    )?.toLeague()

    private fun detectNormalizedInternal(
        normalizedText: String,
        sportHint: SportType,
        allowAmbiguous: Boolean,
        rejectConflictingAmbiguous: Boolean,
    ): Candidate? {
        val candidates = candidatesIn(normalizedText, allowAmbiguous).ordered()
        if (candidates.isEmpty()) return null
        val compatible = if (sportHint == SportType.UNKNOWN) {
            candidates
        } else {
            candidates.filter { it.entry.definition.sport == sportHint }
        }
        val best = compatible.firstOrNull() ?: return null
        if (rejectConflictingAmbiguous && best.ambiguous) {
            val ambiguousSports = compatible
                .filter { it.ambiguous }
                .map { it.entry.definition.sport }
                .distinct()
            if (ambiguousSports.size > 1) {
                // Without a sport hint, only definitions explicitly marked as the default
                // canonical competition may resolve a cross-sport ambiguous alias
                // (e.g. "Bundesliga" -> German football, but "US Open" stays unresolved).
                return compatible.firstOrNull { candidate ->
                    candidate.ambiguous && candidate.entry.definition.defaultForAmbiguous
                }
            }
        }
        return best
    }

    private fun candidatesIn(normalizedText: String, allowAmbiguous: Boolean): List<Candidate> {
        if (normalizedText.isBlank()) return emptyList()
        val searchableText = " " + normalizedText + " "
        val matches = mutableListOf<Candidate>()
        entries.forEach { entry ->
            entry.safeAliases.forEach { alias ->
                val index = searchableText.indexOf(" $alias ")
                if (index >= 0) matches += Candidate(entry, alias, ambiguous = false, position = index)
            }
            if (allowAmbiguous) {
                entry.ambiguousAliases.forEach { alias ->
                    val index = searchableText.indexOf(" $alias ")
                    if (index >= 0) matches += Candidate(entry, alias, ambiguous = true, position = index)
                }
            }
        }
        return matches
    }

    private fun List<Candidate>.ordered(): List<Candidate> = sortedWith(
        compareBy<Candidate> { it.ambiguous }
            // Qualified aliases win by longest actual match; ambiguous aliases appearing in the
            // same text resolve by earliest mention (keeps promotion blurbs deterministic).
            .thenByDescending { candidate -> if (candidate.ambiguous) 0 else candidate.matchedAlias.length }
            .thenBy { it.position }
            .thenByDescending { it.matchedAlias.length }
            .thenBy { it.entry.order },
    )

    fun aliasesFor(displayName: String?): Set<String> {
        val normalized = displayName?.let(SportsTextNormalizer::normalize).orEmpty()
        if (normalized.isBlank()) return emptySet()
        return entries.firstOrNull { entry ->
            SportsTextNormalizer.normalize(entry.definition.displayName) == normalized ||
                normalized in entry.allAliases
        }?.allAliases.orEmpty()
    }

    private fun Candidate.toLeague(): SportsLeague = SportsLeague(
        id = entry.id,
        displayName = entry.definition.displayName,
        sport = entry.definition.sport,
        aliases = entry.allAliases,
        country = entry.definition.country,
    )
}
