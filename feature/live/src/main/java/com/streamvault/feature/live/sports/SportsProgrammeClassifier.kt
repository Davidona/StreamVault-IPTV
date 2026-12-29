package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program

internal object SportsProgrammeClassifier {
    private val eventActionPattern = Regex(
        """\b(?:qualifying|practice|race(?!\s+to\s+the\b)|championship|tournament|round|fight\s+night|main\s+card|""" +
            """stage|playoffs?|grand\s+prix|world\s+series|finals?|semi[ -]?finals?|quarter[ -]?finals?|""" +
            """matchday|md\s*\d+|week\s+\d+|day\s+\d+|qf\s*\d+|open|asian\s+games|""" +
            """friday\s+fights|pro\s+portugal|""" +
            """etapa|treino|corrida|quartas\s+de\s+final|oitavas\s+de\s+final)\b|""" +
            """\bpremier\s+padel\b.*\bp[1-4]\b""",
        RegexOption.IGNORE_CASE,
    )
    private val tennisTourIdPattern = Regex("\\batp\\s*\\d{3,4}\\b", RegexOption.IGNORE_CASE)
    private val genericCategoryNames = setOf("sport", "sports", "live tv", "tv")
    private val archiveChannelPattern = Regex(
        """\b(?:classics?|archive|vault|retro|throwback|replays?)\b|\bcricket\s+gold\b""",
        RegexOption.IGNORE_CASE,
    )
    private val strongMotorsportTitlePattern = Regex(
        """\b(?:formula\s*(?:1|one)|f1|nascar|motogp|rally|stock\s+car|motorsport|automobilismo|""" +
            """sim[ -]?racing|gran\s+turismo|iracing|sprint|qualifying|practice|race)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val sportsTerms = mapOf(
        SportType.AMERICAN_FOOTBALL to listOf(
            "american football", "gridiron", "nfl", "national football league", "futebol americano",
        ),
        SportType.FOOTBALL to listOf(
            "football", "soccer", "futbol", "fútbol", "futebol", "fußball", "fussball", "fudbal",
            "رياضة كرة القدم", "كرة القدم", "uefa champions league", "premier league", "la liga",
            "laliga", "serie a", "bundesliga", "ligue 1", "mls", "fa cup", "europa league",
            "eredivisie", "primeira liga", "copa del rey", "copa libertadores", "copa america",
            "uefa nations league", "carabao cup", "efl cup", "saudi pro league",
            "roshn saudi league", "liga mx", "scottish premiership", "spfl premiership",
            "brasileirao", "copa do brasil", "libertadores", "sul americana", "sulamericana", "sudamericana",
        ),
        SportType.BASKETBALL to listOf(
            "basketball", "basket-ball", "nba", "wnba", "euroleague", "basquete", "basquetebol",
        ),
        SportType.BASEBALL to listOf("baseball", "mlb"),
        SportType.HOCKEY to listOf("ice hockey", "hockey", "nhl", "hoquei"),
        SportType.TENNIS to listOf("tennis", "tenis", "atp", "wta", "grand slam"),
        SportType.MOTORSPORT to listOf(
            "motorsport", "formula 1", "formula one", "f1", "grand prix", "nascar", "motogp", "rally",
            "automobilismo", "stock car", "sim racing", "sim-racing", "gran turismo", "iracing",
            "esport", "e-sport",
        ),
        SportType.MMA to listOf("mma", "ufc", "mixed martial arts", "one friday fights", "kickboxing"),
        SportType.BOXING to listOf(
            "boxing", "boxeo", "boxe", "bare knuckle", "bare-knuckle", "bkfc", "fightbox", "fight box",
            "mixfight",
        ),
        SportType.CRICKET to listOf("cricket", "ipl", "t20", "twenty20"),
        SportType.RUGBY to listOf("rugby"),
        SportType.GOLF to listOf("golf", "pga tour", "lpga"),
        SportType.VOLLEYBALL to listOf("volleyball", "volleball", "volei", "voleibol"),
        SportType.HANDBALL to listOf("handball", "handebol", "ehf", "ehf champions league"),
        SportType.SNOOKER to listOf("snooker"),
        SportType.DARTS to listOf("darts"),
        SportType.CYCLING to listOf("cycling", "cyclisme", "ciclismo", "tour de france"),
        SportType.OTHER to listOf(
            "gymnastics", "padel", "surfing", "world surf league", "wsl", "weightlifting", "softball",
        ),
    )

    private val sportsChannelTerms = listOf(
        "espn", "bein sports", "sky sports", "supersport", "sportsnet", "fox sports",
        "tnt sports", "dazn", "arena sport", "canal+ sport", "eurosport", "tennis channel",
        "golf channel", "nfl network", "nba tv", "mlb network", "nhl network", "flohockey",
        "sportv", "bandsports", "premiere clubes",
    )
    private val normalizedSportsTerms = sportsTerms.mapValues { (_, terms) ->
        terms.map { " " + normalizeText(it) + " " }
    }
    private val normalizedSportsChannelTerms = sportsChannelTerms.map { " " + normalizeText(it) + " " }
    private val sportsTalkRadioTerms = listOf(
        "talk sport", "talksport", "sports radio", "sport radio", "radio sport", "sport talk radio",
        "sports talk", "talk radio",
    ).map { " " + normalizeText(it) + " " }
    private val normalizedGenericSportsTerms = listOf(
        "sport", "sports", "رياضة", "спорт", "deportes", "desporto",
    ).map { " " + normalizeText(it) + " " }
    private val nonSportsCategoryTerms = listOf(
        "movie", "movies", "film", "films", "cinema", "drama", "dramas", "comedy", "comedies",
        "science fiction", "sci fi", "scifi", "fantasy", "reality", "entertainment",
        "game show", "game shows", "quiz show", "talk show", "talk shows", "variety show", "soap",
        "animation", "anime", "children", "kids", "documentary", "documentaries", "docu series",
        "docuseries", "music", "radio", "series",
    ).map { " " + normalizeText(it) + " " }

    class ChannelContext internal constructor(
        val channel: Channel,
        val detectedSport: SportType,
        val isSportsChannel: Boolean,
        val isSportsTalkRadioChannel: Boolean,
        val isArchiveChannel: Boolean,
    )

    fun prepareChannel(channel: Channel): ChannelContext {
        val channelNameText = normalizeText(channel.name)
        val normalizedText = normalizeText(listOfNotNull(channel.name, channel.groupTitle).joinToString(" "))
        val paddedChannelName = " $channelNameText "
        val paddedChannelText = " $normalizedText "
        val detectedSportFromName = detectNormalizedSport(channelNameText)
        val isSportsTalkRadioChannel = sportsTalkRadioTerms.any { term ->
            containsNormalizedTerm(paddedChannelText, term)
        }
        val isSportsChannel = normalizedSportsChannelTerms.any { term ->
            containsNormalizedTerm(paddedChannelName, term)
        } || containsNormalizedTerm(paddedChannelName, " sport ") ||
            containsNormalizedTerm(paddedChannelName, " sports ") ||
            detectedSportFromName != SportType.UNKNOWN ||
            isSportsTalkRadioChannel
        return ChannelContext(
            channel = channel,
            detectedSport = detectNormalizedSport(normalizedText),
            isSportsChannel = isSportsChannel,
            isSportsTalkRadioChannel = isSportsTalkRadioChannel,
            isArchiveChannel = archiveChannelPattern.containsMatchIn(channelNameText),
        )
    }

    fun classify(program: Program, channel: Channel): SportsClassification =
        classify(program, prepareChannel(channel))

    fun classify(program: Program, channelContext: ChannelContext): SportsClassification {
        val channel = channelContext.channel
        val title = program.title.trim()
        val titleText = normalizeText(title)
        val metadataText = normalizeText(
            listOfNotNull(program.genre, program.category).joinToString(" "),
        )
        val descriptionText = normalizeText(program.description)
        val programText = normalizeText(
            listOfNotNull(program.title, program.description, program.genre, program.category)
                .joinToString(" "),
        )
        val titleLeague = SportsLeagueRegistry.detectNormalized(titleText)
        val metaLeague = SportsLeagueRegistry.detectNormalized(metadataText)
        val descriptionLeague = SportsLeagueRegistry.detectNormalized(descriptionText)
        val league = titleLeague
            ?: metaLeague
            ?: descriptionLeague
            ?: SportsLeagueRegistry.detectNormalized(programText)
        val titleSport = detectNormalizedSport(titleText).let {
            if (it == SportType.UNKNOWN && tennisTourIdPattern.containsMatchIn(titleText)) {
                SportType.TENNIS
            } else {
                it
            }
        }
        val metaSport = detectNormalizedSport(metadataText)
        val descriptionSport = detectNormalizedSport(descriptionText)
        var sport = when {
            // A combat channel's show called "Grand Prix" is not a motorsport event; bare
            // "Grand Prix" is too weak to override explicit combat identity.
            channelContext.detectedSport in setOf(SportType.MMA, SportType.BOXING) &&
                titleSport == SportType.MOTORSPORT &&
                !strongMotorsportTitlePattern.containsMatchIn(titleText) ->
                channelContext.detectedSport
            titleSport != SportType.UNKNOWN -> titleSport
            metaSport != SportType.UNKNOWN -> metaSport
            // Explicit channel/sport identity (e.g. Pluto TV Handball) wins over an
            // ambiguous league alias such as bare "Champions League".
            channelContext.detectedSport != SportType.UNKNOWN -> channelContext.detectedSport
            titleLeague != null -> titleLeague.sport
            descriptionSport != SportType.UNKNOWN -> descriptionSport
            league != null -> league.sport
            else -> SportType.UNKNOWN
        }
        val hasSportsCategory = listOfNotNull(program.genre, program.category)
            .any { isSportsCategory(it) || detectSport(it) != SportType.UNKNOWN }
        val hasSportsChannel = channelContext.isSportsChannel
        val matchup = SportsEventParser.extractMatchup(
            title,
            hasSportsSignal = titleLeague != null || metaLeague != null ||
                titleSport != SportType.UNKNOWN || metaSport != SportType.UNKNOWN ||
                hasSportsCategory || hasSportsChannel,
        )
        val isEpisodeStyleTitle = SportsEventParser.isEpisodeStyleTitle(title)
        val negativeCategory = isNonSportsCategory(program.category) || isNonSportsCategory(program.genre)
        val hasTitleOrMetadataSportsEvidence = hasSportsCategory || titleLeague != null ||
            metaLeague != null || titleSport != SportType.UNKNOWN || metaSport != SportType.UNKNOWN ||
            tennisTourIdPattern.containsMatchIn(titleText) || matchup != null
        val negativeCategoryVeto = negativeCategory && !hasTitleOrMetadataSportsEvidence
        if (negativeCategoryVeto) sport = SportType.UNKNOWN
        val hasSportTerm = sport != SportType.UNKNOWN || containsNormalizedGenericSportsTerm(programText)
        val isSports = !negativeCategoryVeto && (hasSportsCategory || hasSportsChannel || hasSportTerm)
        val isGenericTitle = SportsEventParser.isGenericEventTitle(titleText)
        val hasCompetitionSignal = !isGenericTitle && (
            SportsEventParser.hasCompetitionTerm(titleText) ||
                matchup != null || titleText.contains("grand prix")
            )
        val hasCompetitiveEventSignal = !isGenericTitle && !negativeCategoryVeto && !isEpisodeStyleTitle &&
            isSports && (matchup != null || eventActionPattern.containsMatchIn(titleText))
        val rawEventType = SportsEventParser.classifyEventType(
            program = program,
            hasCompetitiveSignal = hasCompetitiveEventSignal,
            includeDescriptionSignals = !hasSportsChannel,
        )
        // Sports talk/radio channels (e.g. talkSPORT) air studio/commentary shows, not live
        // match broadcasts; a fixture-shaped show title must not become a live game event.
        // Archive-branded channels (e.g. Top Rank Classics) replay historical events.
        val eventType = when {
            channelContext.isSportsTalkRadioChannel && rawEventType in setOf(
                SportsEventType.LIVE_EVENT,
                SportsEventType.SCHEDULED_EVENT,
                SportsEventType.UNKNOWN,
            ) -> SportsEventType.SPORTS_SHOW
            channelContext.isArchiveChannel && rawEventType in setOf(
                SportsEventType.LIVE_EVENT,
                SportsEventType.SCHEDULED_EVENT,
                SportsEventType.UNKNOWN,
            ) -> SportsEventType.REPLAY
            else -> rawEventType
        }
        val isProgrammeShow = eventType in setOf(
            SportsEventType.REPLAY,
            SportsEventType.HIGHLIGHTS,
            SportsEventType.PREVIEW,
            SportsEventType.PRE_GAME,
            SportsEventType.POST_GAME,
            SportsEventType.SPORTS_NEWS,
            SportsEventType.SPORTS_SHOW,
        )
        val isCompetitiveEvent = isSports && !isProgrammeShow && hasCompetitiveEventSignal &&
            (matchup != null || hasSportTerm || hasSportsCategory || hasSportsChannel)
        val reasons = buildSet {
            if (hasSportsCategory) add(SportsClassificationReason.SPORTS_CATEGORY)
            if (hasSportTerm) add(SportsClassificationReason.SPORT_TERM)
            if (hasSportsChannel) add(SportsClassificationReason.SPORTS_CHANNEL)
            if (matchup != null) add(SportsClassificationReason.MATCHUP)
            if (league != null) add(SportsClassificationReason.LEAGUE)
            if (hasCompetitionSignal) add(SportsClassificationReason.COMPETITION_TERM)
            if (isProgrammeShow) add(SportsClassificationReason.PROGRAMME_SHOW)
        }
        val categoryLabel = sequenceOf(program.category, program.genre, channel.groupTitle)
            .filterNotNull()
            .map(String::trim)
            .firstOrNull { it.isNotBlank() && normalizeText(it) !in genericCategoryNames }

        return SportsClassification(
            isSports = isSports,
            isCompetitiveEvent = isCompetitiveEvent,
            sport = sport,
            displayTitle = matchup?.let { "${it.first} vs ${it.second}" } ?: SportsEventParser.displayTitle(title),
            competitors = matchup?.toList().orEmpty(),
            league = league?.displayName,
            categoryLabel = categoryLabel,
            confidence = when {
                matchup != null && league != null -> 1.0f
                matchup != null && hasSportsCategory -> 0.98f
                matchup != null -> 0.88f
                league != null && hasCompetitiveEventSignal -> 0.82f
                hasSportsCategory && hasSportTerm -> 0.84f
                hasSportsCategory -> 0.70f
                hasSportsChannel && hasCompetitiveEventSignal -> 0.66f
                hasSportTerm && hasCompetitiveEventSignal -> 0.62f
                else -> 0.45f
            },
            reasons = reasons,
            eventType = eventType,
            session = SportsEventParser.extractSession(title, sport),
            leagueInfo = league,
        )
    }

    private fun containsNormalizedTerm(searchText: String, paddedTerm: String): Boolean =
        paddedTerm.isNotBlank() && searchText.contains(paddedTerm)

    fun eventIdentity(classification: SportsClassification, sourceKey: String): String =
        SportsEventParser.eventIdentity(classification, sourceKey)

    /** Uses Plan 2's sport aliases for provider names; unknown values remain unknown. */
    fun sportForProvider(value: String?, league: String? = null): SportType {
        // Some APIs route American football under "football". League identity
        // disambiguates the sport without changing the provider's route variables.
        if (SportsTextNormalizer.normalize(value.orEmpty()) == "football") {
            val normalizedLeague = SportsTextNormalizer.normalize(league.orEmpty())
            if ("nfl" in normalizedLeague.split(' ') ||
                normalizedLeague.contains("national football league") ||
                normalizedLeague.contains("college football") ||
                normalizedLeague.contains("ncaa football")
            ) return SportType.AMERICAN_FOOTBALL
        }
        return value?.let(::detectSport) ?: SportType.UNKNOWN
    }

    fun canonicalEventTitle(value: String): String = SportsEventParser.canonicalEventTitle(value)

    fun isGenericEventTitle(value: String): Boolean =
        SportsEventParser.isGenericEventTitle(SportsEventParser.canonicalEventTitle(value))

    private fun isSportsCategory(value: String): Boolean {
        val normalized = normalizeText(value)
        return normalized.contains("sport") || normalized in setOf(
            "رياضة", "رياضة عامة", "deportes", "desporto", "sporto", "спорт", "спортивные",
            "urheilu", "sports", "athletics",
        )
    }

    private fun isNonSportsCategory(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val padded = " " + normalizeText(value) + " "
        return nonSportsCategoryTerms.any { term -> containsNormalizedTerm(padded, term) }
    }

    private fun detectSport(text: String): SportType =
        detectNormalizedSport(normalizeText(text))

    private fun detectNormalizedSport(normalizedText: String): SportType {
        val normalized = " " + normalizedText + " "
        return normalizedSportsTerms.entries.firstOrNull { (_, terms) ->
            terms.any { term -> containsNormalizedTerm(normalized, term) }
        }?.key ?: SportType.UNKNOWN
    }

    private fun containsNormalizedGenericSportsTerm(normalizedText: String): Boolean {
        val normalized = " " + normalizedText + " "
        return normalizedGenericSportsTerms.any { term -> containsNormalizedTerm(normalized, term) }
    }

    private fun normalizeText(value: String): String = SportsTextNormalizer.normalize(value)
}
