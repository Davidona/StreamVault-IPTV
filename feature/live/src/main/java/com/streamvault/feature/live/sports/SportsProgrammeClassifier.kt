package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program

internal object SportsProgrammeClassifier {
    private val eventActionPattern = Regex(
        """\b(?:qualifying|practice|race|championship|tournament|round|fight\s+night|main\s+card|""" +
            """stage|playoffs?|grand\s+prix|world\s+series|finals?|semi[ -]?finals?|quarter[ -]?finals?|""" +
            """matchday|md\s*\d+|week\s+\d+|day\s+\d+|qf\s*\d+|open|asian\s+games|""" +
            """friday\s+fights|pro\s+portugal|""" +
            """etapa|treino|corrida|quartas\s+de\s+final|oitavas\s+de\s+final)\b|""" +
            """\bpremier\s+padel\b.*\bp[1-4]\b""",
        RegexOption.IGNORE_CASE,
    )
    private val tennisTourIdPattern = Regex("\\batp\\s*\\d{3,4}\\b", RegexOption.IGNORE_CASE)
    private val genericCategoryNames = setOf("sport", "sports", "live tv", "tv")

    // Genuine sport terms only. Competition/league names belong to SportsLeagueRegistry and must
    // never classify a programme by themselves (a league is not a sport word).
    // Ordering is significant: American football before association football so "college
    // football" does not degrade to soccer; non-football terms precede football so an explicit
    // sport word overrides a generic football-league alias.
    private val sportsTerms = linkedMapOf(
        SportType.AMERICAN_FOOTBALL to listOf(
            "american football", "gridiron", "nfl", "national football league", "futebol americano",
            "college football", "ncaa football", "cfb", "cfl",
        ),
        SportType.BASKETBALL to listOf(
            "basketball", "basket-ball", "nba", "wnba", "euroleague", "lega basket",
            "basquete", "basquetebol",
        ),
        SportType.VOLLEYBALL to listOf(
            "volleyball", "volley-ball", "volley", "volei", "voleibol",
        ),
        SportType.HANDBALL to listOf(
            "handball", "hand-ball", "handebol", "håndbold", "handbold",
        ),
        SportType.CRICKET to listOf("cricket", "ipl"),
        SportType.DARTS to listOf("darts", "pdc darts"),
        SportType.SNOOKER to listOf("snooker"),
        SportType.RUGBY to listOf("rugby", "rugby union", "rugby league"),
        SportType.BASEBALL to listOf("baseball", "mlb"),
        SportType.HOCKEY to listOf("ice hockey", "hockey", "nhl", "hoquei"),
        SportType.TENNIS to listOf("tennis", "tenis", "atp", "wta", "grand slam"),
        SportType.MOTORSPORT to listOf(
            "motorsport", "formula 1", "formula one", "f1", "grand prix", "nascar", "motogp", "rally",
            "automobilismo", "stock car",
        ),
        SportType.MMA to listOf("mma", "ufc", "mixed martial arts", "one friday fights"),
        SportType.BOXING to listOf("boxing", "boxeo", "boxe"),
        SportType.GOLF to listOf("golf", "pga tour", "lpga"),
        SportType.CYCLING to listOf("cycling", "cyclisme", "ciclismo", "tour de france"),
        SportType.OTHER to listOf(
            "gymnastics", "padel", "surfing", "surf", "world surf league", "strongman",
        ),
        SportType.FOOTBALL to listOf(
            "association football", "football", "soccer", "futbol", "fútbol", "futebol",
            "fußball", "fussball", "fudbal", "رياضة كرة القدم", "كرة القدم",
        ),
    )

    private val sportsChannelTerms = listOf(
        "espn", "bein sports", "sky sports", "supersport", "sportsnet", "fox sports",
        "tnt sports", "dazn", "arena sport", "canal+ sport", "eurosport", "tennis channel",
        "golf channel", "nfl network", "nba tv", "mlb network", "nhl network",
        "sportv", "bandsports", "premiere clubes",
    )
    private val normalizedSportsTerms = sportsTerms.mapValues { (_, terms) ->
        terms.map { " " + normalizeText(it) + " " }
    }
    private val normalizedSportsChannelTerms = sportsChannelTerms.map { " " + normalizeText(it) + " " }
    private val normalizedGenericSportsTerms = listOf(
        "sport", "sports", "رياضة", "спорт", "deportes", "desporto",
    ).map { " " + normalizeText(it) + " " }

    class ChannelContext internal constructor(
        val channel: Channel,
        val detectedSport: SportType,
        val isSportsChannel: Boolean,
    )

    fun prepareChannel(channel: Channel): ChannelContext {
        val normalizedText = normalizeText(listOfNotNull(channel.name, channel.groupTitle).joinToString(" "))
        val paddedChannelText = " $normalizedText "
        val detectedSport = detectNormalizedSport(normalizedText)
        val isSportsChannel = normalizedSportsChannelTerms.any { term ->
            containsNormalizedTerm(paddedChannelText, term)
        } || containsNormalizedTerm(paddedChannelText, " sport ") ||
            containsNormalizedTerm(paddedChannelText, " sports ") ||
            detectedSport != SportType.UNKNOWN
        return ChannelContext(
            channel = channel,
            detectedSport = detectedSport,
            isSportsChannel = isSportsChannel,
        )
    }

    fun classify(program: Program, channel: Channel): SportsClassification =
        classify(program, prepareChannel(channel))

    fun classify(program: Program, channelContext: ChannelContext): SportsClassification {
        val channel = channelContext.channel
        val title = program.title.trim()
        val titleText = normalizeText(title)
        val categoryText = normalizeText(
            listOfNotNull(program.genre, program.category).joinToString(" "),
        )
        val descriptionText = normalizeText(program.description.orEmpty())
        val programText = normalizeText(
            listOfNotNull(program.title, program.description, program.genre, program.category)
                .joinToString(" "),
        )

        val channelSport = channelContext.detectedSport
        val hasSportsChannel = channelContext.isSportsChannel || channelSport != SportType.UNKNOWN
        val titleSport = detectNormalizedSportWithTourId(titleText)
        val categorySport = detectNormalizedSport(categoryText)
        val hasSportsCategory = listOfNotNull(program.genre, program.category)
            .any { isSportsCategory(it) || detectSport(it) != SportType.UNKNOWN }
        val hasNonSportsCategory = !hasSportsCategory && listOfNotNull(program.genre, program.category)
            .any { it.isNotBlank() && normalizeText(it) !in genericCategoryNames }

        // A title can establish a sports event even on a general-entertainment channel (e.g. a
        // known-team fixture "Vasco x Corinthians" or "Japanese Grand Prix Qualifying"). Bare
        // keyword mentions in a description cannot: "UFC Star ... joins us for Snack Wars" is not
        // a UFC event.
        val titleMatchupProbe = SportsEventParser.extractMatchup(title, hasSportsSignal = false)
        val hasTitleGenericSportsTerm = containsNormalizedGenericSportsTerm(titleText)
        val titleLeague = SportsLeagueRegistry.detectNormalized(
            titleText,
            sportHint = titleSport.takeUnless { it == SportType.UNKNOWN } ?: channelSport,
            allowAmbiguous = allowAmbiguousLeague(
                hasNonSportsCategory = hasNonSportsCategory,
                hasSportsCategory = hasSportsCategory,
                hasSportsChannel = hasSportsChannel,
                hasTitleSport = titleSport != SportType.UNKNOWN,
                hasTitleMatchup = titleMatchupProbe != null,
                hasTitleGenericSignal = hasTitleGenericSportsTerm,
            ),
        )
        val hasTitleSportsSignal = titleSport != SportType.UNKNOWN ||
            titleLeague != null ||
            titleMatchupProbe != null ||
            hasTitleGenericSportsTerm
        val hasEpisodeTitle = SportsEventParser.hasEpisodeCode(title)
        val descriptionAllowed = !hasNonSportsCategory && !hasEpisodeTitle &&
            (hasSportsCategory || hasSportsChannel || hasTitleSportsSignal)

        val descriptionSport = detectNormalizedSport(descriptionText)
        val explicitSport = when {
            titleSport != SportType.UNKNOWN -> titleSport
            categorySport != SportType.UNKNOWN -> categorySport
            descriptionAllowed && descriptionSport != SportType.UNKNOWN -> descriptionSport
            descriptionAllowed && tennisTourIdPattern.containsMatchIn(descriptionText) -> SportType.TENNIS
            else -> SportType.UNKNOWN
        }
        val sportHint = explicitSport.takeUnless { it == SportType.UNKNOWN } ?: channelSport
        val allowAmbiguous = allowAmbiguousLeague(
            hasNonSportsCategory = hasNonSportsCategory,
            hasSportsCategory = hasSportsCategory,
            hasSportsChannel = hasSportsChannel,
            hasTitleSport = hasTitleSportsSignal,
            hasTitleMatchup = false,
            hasTitleGenericSignal = false,
        )
        val league = titleLeague?.takeIf { it.matchesHint(sportHint) }
            ?: SportsLeagueRegistry.detectNormalized(titleText, sportHint, allowAmbiguous)
            ?: if (categoryText.isNotBlank()) {
                SportsLeagueRegistry.detectNormalized(categoryText, sportHint, allowAmbiguous)
            } else {
                null
            }
            ?: if (descriptionAllowed && descriptionText.isNotBlank()) {
                SportsLeagueRegistry.detectNormalized(descriptionText, sportHint, allowAmbiguous)
            } else {
                null
            }
            ?: if (descriptionAllowed) {
                SportsLeagueRegistry.detectNormalized(programText, sportHint, allowAmbiguous)
            } else {
                null
            }
        val sport = explicitSport.takeUnless { it == SportType.UNKNOWN }
            ?: league?.sport
            ?: channelSport

        val matchup = SportsEventParser.extractMatchup(
            title,
            hasSportsSignal = league != null || hasSportsCategory || hasSportsChannel ||
                explicitSport != SportType.UNKNOWN,
        )
        val hasGenericSportsMention = containsNormalizedGenericSportsTerm(programText)
        val hasSportTerm = sport != SportType.UNKNOWN || hasGenericSportsMention
        val isEpisodeEntertainment = hasEpisodeTitle && !hasSportsCategory && !hasTitleSportsSignal
        val isNonSportsCategoryLexical = hasNonSportsCategory && sport == SportType.UNKNOWN &&
            league == null && !hasGenericSportsMention
        val isSports = !isEpisodeEntertainment && !isNonSportsCategoryLexical &&
            (hasSportsCategory || hasSportsChannel || hasSportTerm)
        val isGenericTitle = SportsEventParser.isGenericEventTitle(titleText)
        val hasCompetitionSignal = !isGenericTitle && (
            SportsEventParser.hasCompetitionTerm(titleText) ||
                matchup != null || titleText.contains("grand prix")
            )
        val hasCompetitiveEventSignal = !isGenericTitle &&
            (matchup != null || eventActionPattern.containsMatchIn(titleText))
        val eventType = SportsEventParser.classifyEventType(program, hasCompetitiveEventSignal)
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

    private fun allowAmbiguousLeague(
        hasNonSportsCategory: Boolean,
        hasSportsCategory: Boolean,
        hasSportsChannel: Boolean,
        hasTitleSport: Boolean,
        hasTitleMatchup: Boolean,
        hasTitleGenericSignal: Boolean,
    ): Boolean = !hasNonSportsCategory && (
        hasSportsCategory || hasSportsChannel || hasTitleSport ||
            hasTitleMatchup || hasTitleGenericSignal
        )

    private fun SportsLeague.matchesHint(sportHint: SportType): Boolean =
        sportHint == SportType.UNKNOWN || sport == sportHint

    private fun containsNormalizedTerm(searchText: String, paddedTerm: String): Boolean =
        paddedTerm.isNotBlank() && searchText.contains(paddedTerm)

    fun eventIdentity(classification: SportsClassification, sourceKey: String): String =
        SportsEventParser.eventIdentity(classification, sourceKey)

    /** Uses Plan 2's sport aliases for provider names; unknown values remain unknown. */
    fun sportForProvider(value: String?, league: String? = null): SportType {
        val normalizedValue = SportsTextNormalizer.normalize(value.orEmpty())
        val normalizedLeague = SportsTextNormalizer.normalize(league.orEmpty())
        val leagueMatch = normalizedLeague.takeIf(String::isNotBlank)
            ?.let { SportsLeagueRegistry.detectNormalized(it) }
        // Some APIs route American football and indoor sports under "football". Resolve them
        // from the league identity before falling back to the provider's broad sport word.
        if (normalizedValue == "football" || normalizedValue == "soccer") {
            if (leagueMatch != null && leagueMatch.sport != SportType.FOOTBALL) {
                return leagueMatch.sport
            }
        }
        if (normalizedValue == "football") {
            val leagueTokens = normalizedLeague.split(' ')
            if ("nfl" in leagueTokens ||
                normalizedLeague.contains("national football league") ||
                normalizedLeague.contains("college football") ||
                normalizedLeague.contains("ncaa football") ||
                "cfb" in leagueTokens ||
                "cfl" in leagueTokens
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

    private fun detectSport(text: String): SportType =
        detectNormalizedSport(normalizeText(text))

    private fun detectNormalizedSportWithTourId(normalizedText: String): SportType =
        detectNormalizedSport(normalizedText).takeUnless { it == SportType.UNKNOWN }
            ?: if (tennisTourIdPattern.containsMatchIn(normalizedText)) SportType.TENNIS else SportType.UNKNOWN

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
