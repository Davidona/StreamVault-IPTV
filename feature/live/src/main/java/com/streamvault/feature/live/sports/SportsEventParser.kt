package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Program
import java.util.Locale

/** Parses the event-shaped parts of an EPG programme without assuming team sports. */
internal object SportsEventParser {
    private val matchupPattern = Regex(
        """(?i)(.+?)\s+(vs\.?|versus|v\.?|@|at|x)\s+(.+)$""",
    )
    // "at" and "x" are also ordinary words ("Live at the Masters"), so without a sports signal
    // they only separate competitors when both sides are teams the alias registry knows. With a
    // sports signal (league, sports category or sports channel) they are the normal US/Brazilian
    // fixture separators and the team list is only used to reject non-fixture titles.
    private val weakSeparators = setOf("at", "x")
    private val hyphenMatchupPattern = Regex("\\s+[–—-]\\s+")
    private val compactHyphenMatchupPattern = Regex("(?<=\\S)-(?=\\S)")
    private val etapaSuffixPattern = Regex("\\s+etapa\\s*\\d+\\s*$", RegexOption.IGNORE_CASE)
    private val competitorHeaderSeparatorPattern = Regex("\\s+[-–—|]\\s+")
    private val broadcastTimePattern = Regex(
        """\b(?:[01]?\d|2[0-3]):[0-5]\d\s*(?:[ap](?:\.?m\.?)?)?\b|\b(?:1[0-2]|[1-9])\s*[ap]\.?(?:m\.?)?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val competitionPattern = Regex(
        """\b(?:live|match|game|finals?|semi[ -]?finals?|quarter[ -]?finals?|grand\s+prix|""" +
            """qualifying|practice|race|championship|tournament|round|fight\s+night|main\s+card|""" +
            """stage|playoffs?|world\s+series|premier\s+league|champions\s+league|la\s+liga|""" +
            """serie\s+a|bundesliga|ligue\s+1|fa\s+cup|europa\s+league|eredivisie|""" +
            """primeira\s+liga|copa\s+del\s+rey|copa\s+libertadores|copa\s+america|""" +
            """nations\s+league|carabao\s+cup|efl\s+cup|saudi\s+pro\s+league|""" +
            """liga\s+mx|scottish\s+premiership|spfl\s+premiership|""" +
            """brasileirao|copa\s+do\s+brasil|libertadores|sul\s+americana|sulamericana|sudamericana|""" +
            """rodada|quartas\s+de\s+final|oitavas\s+de\s+final)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val qualitySuffixPattern = Regex(
        """\b(?:hd|fhd|uhd|4k|8k|hevc|h\.?265|backup|vip|raw|live)\b.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val competitorPrefixPattern = Regex(
        "(?i)^\\s*(?:football|soccer|basketball|nba|nfl|laliga|premier league)\\s*[:–—-]\\s*",
    )
    private val competitorDecorationPattern = Regex("\\s*[\\[(].*?[\\])](?=\\s*$)")
    private val displayQualitySuffixPattern = Regex(
        "(?i)\\s+\\b(?:hd|fhd|uhd|4k|8k|hevc|h\\.?265|backup|vip|raw)\\b.*$",
    )
    private val eventNoisePattern = Regex(
        "\\b(?:live|hd|fhd|uhd|4k|8k|football|soccer|basketball|match|game)\\b",
    )
    private val whitespacePattern = Regex("\\s+")

    // Brazilian guides decorate fixtures with airing notes rather than competitor names:
    // "VT - A x B", "Dia 24/10 - A x B", "Hoje a partir das 18:30 - A x B", "A x B - Ao Vivo".
    private val replayTitlePrefixPattern = Regex("""^\s*vt\s*[-–—:]\s*""", RegexOption.IGNORE_CASE)
    private val announcementDatePattern = Regex("""\d{1,2}/\d{1,2}(?:/\d{2,4})?""")
    private val announcementTimePattern = Regex("""\d{1,2}(?:[:h]\d{2})?h?""")
    private val todayAnnouncementPhrases = listOf("a partir das", "a partir dos", "às", "as", "à", "a")
    private val airingNoteSuffixes = setOf("ao vivo", "narracao", "reprise", "compacto", "vt")
    private val hyphenatedYearPattern = Regex("\\b(?:19|20)\\d{2}(?:\\s*[-/]\\s*(?:\\d{2}|20\\d{2}))?\\b")
    private val numericOnlyPattern = Regex("^\\d+$")
    private val explicitHeaderPrefixes = setOf(
        "football", "soccer", "basketball", "tennis", "golf", "motorsport", "f1", "nba", "nfl", "laliga",
    )

    private val replayPattern = Regex(
        """\b(?:replay|re-run|rerun|repeat|encore|classics|classic\s+(?:match|game|fixture))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val highlightsPattern = Regex(
        """\b(?:highlights?|best\s+of)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val previewPattern = Regex("\\bpreview\\b", RegexOption.IGNORE_CASE)
    private val preGamePattern = Regex("\\bpre[ -]?(?:game|match)\\b|\\bpregame\\b", RegexOption.IGNORE_CASE)
    private val postGamePattern = Regex("\\bpost[ -]?(?:game|match)\\b", RegexOption.IGNORE_CASE)
    private val sportsNewsPattern = Regex("\\b(?:sports?\\s*news|sportscenter|newscast|weather|traffic)\\b", RegexOption.IGNORE_CASE)
    private val sportsShowPattern = Regex(
        """\b(?:match\s+of\s+the\s+day|analysis|review|magazine|weekly|inside|coverage|exclusive|""" +
            """home\s+of|studio|roundup|wrap\s*up|intermission|break|prestavka|morning\s+edition|""" +
            """evening\s+edition|sur\s+canal|talk\s*show|documentary|""" +
            """watch\s*[-–—]?\s*(?:party|along)|reaction|press\s+conference|presser|fan\s+debate|debate|""" +
            """podcast|matchday\s+live|build[ -]?up|discussion|phone[ -]?in|call[ -]?in|fan\s+forum|""" +
            """music\s*&\s*radio|music\s+and\s+radio|radio\s+show|radio\s+commentary|talk\s*sport|talksport)\b""",
        RegexOption.IGNORE_CASE,
    )
    // Unambiguous talk/reaction phrases that can identify a programme show from its description
    // on non-sports channels without picking up ordinary match-description wording.
    private val programmeDescriptionPattern = Regex(
        """\b(?:watch\s*[-–—]?\s*(?:party|along)|reaction|press\s+conference|presser|fan\s+debate|debate|""" +
            """podcast|matchday\s+live|build[ -]?up|discussion|talk\s*show|phone[ -]?in|call[ -]?in|fan\s+forum)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val explicitLivePattern = Regex("\\blive\\b", RegexOption.IGNORE_CASE)

    private val sprintQualifyingPattern = Regex("\\bsprint\\s+qualifying\\b", RegexOption.IGNORE_CASE)
    private val practiceNumberPattern = Regex("\\b(?:fp|practice\\s*)([1-3])\\b", RegexOption.IGNORE_CASE)
    private val golfRoundPattern = Regex("\\bround\\s*([1-4])\\b", RegexOption.IGNORE_CASE)
    private val golfDayPattern = Regex("\\bday\\s*([1-4])\\b", RegexOption.IGNORE_CASE)
    private val tennisRoundOfPattern = Regex("\\bround\\s+of\\s+(16|32|64|128)\\b", RegexOption.IGNORE_CASE)
    private val tennisQuarterfinalRoundPattern = Regex("\\bqf\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
    private val tennisQuarterfinalPattern = Regex("\\bquarter[ -]?finals?\\b", RegexOption.IGNORE_CASE)
    private val tennisSemifinalPattern = Regex("\\bsemi[ -]?finals?\\b", RegexOption.IGNORE_CASE)
    private val numberedStagePattern = Regex("\\bstage\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
    private val numberedRoundPattern = Regex("\\bround\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
    private val numberedDayPattern = Regex("\\bday\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
    private val etapaSessionPattern = Regex("\\betapa\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)

    fun extractMatchup(rawTitle: String, hasSportsSignal: Boolean = false): Pair<String, String>? {
        val title = stripAiringDecorations(rawTitle)
        val explicitMatch = matchupPattern.find(title)
        if (explicitMatch != null) {
            val first = cleanCompetitorName(explicitMatch.groupValues[1].substringAfterLast(':').trim())
            val second = cleanCompetitorName(explicitMatch.groupValues[3])
            val isWeakSeparator = explicitMatch.groupValues[2].lowercase(Locale.ROOT) in weakSeparators
            val separatorAccepted = !isWeakSeparator ||
                (SportsAliasRegistry.isKnownTeam(first) && SportsAliasRegistry.isKnownTeam(second)) ||
                (hasSportsSignal && isPlausibleWeakFixture(first, second))
            if (separatorAccepted) {
                if (broadcastTimePattern.containsMatchIn(first) || broadcastTimePattern.containsMatchIn(second)) {
                    return null
                }
                return first.takeIf(String::isNotBlank)?.let { cleanedFirst ->
                    second.takeIf(String::isNotBlank)?.let { cleanedSecond -> cleanedFirst to cleanedSecond }
                }
            }
        }

        val colonBody = title.substringAfterLast(':').trim().takeIf { ':' in title }
        val titleBodies = buildList {
            add(stripCompetitionTitleHeader(title) to false)
            colonBody?.let { add(it to true) }
        }.distinct()
        val matchingBody = titleBodies.firstNotNullOfOrNull { (body, isColonBody) ->
            val withoutRoundSuffix = etapaSuffixPattern.replace(body, "").trim()
            when {
                hyphenMatchupPattern.findAll(withoutRoundSuffix).count() == 1 ->
                    withoutRoundSuffix to false
                isColonBody && compactHyphenMatchupPattern.findAll(withoutRoundSuffix).count() == 1 ->
                    withoutRoundSuffix to true
                else -> null
            }
        } ?: return null
        val titleBody = matchingBody.first
        val sides = if (matchingBody.second) {
            compactHyphenMatchupPattern.split(titleBody, limit = 2)
        } else {
            hyphenMatchupPattern.split(titleBody, limit = 2)
        }
        if (sides.size != 2) return null
        val first = cleanCompetitorName(sides[0])
        val second = cleanCompetitorName(sides[1])
        if (first.length < 2 || second.length < 2) return null
        val normalizedFirst = normalizeText(first)
        val normalizedSecond = normalizeText(second)
        if (listOf(normalizedFirst, normalizedSecond).any { side ->
                competitionPattern.containsMatchIn(side) ||
                    hyphenatedYearPattern.containsMatchIn(side) ||
                    numericOnlyPattern.matches(side)
            }) return null
        if (normalizeTeamName(first) == normalizeTeamName(second)) return null
        return first to second
    }

    private fun isPlausibleWeakFixture(first: String, second: String): Boolean {
        if (first.isBlank() || second.isBlank()) return false
        return listOf(first, second).none { side ->
            val normalized = normalizeText(side)
            normalized.isBlank() || normalized in genericEventTitles || normalized in nonCompetitorSides ||
                normalized.split(' ').size > 5
        }
    }

    fun classifyEventType(
        program: Program,
        hasCompetitiveSignal: Boolean,
        includeDescriptionSignals: Boolean = false,
    ): SportsEventType {
        val title = program.title.trim()
        val signals = listOf(title, program.category.orEmpty(), program.genre.orEmpty())
        val playbackSignals = if (includeDescriptionSignals && program.description.isNotBlank()) {
            signals + program.description
        } else {
            signals
        }
        val descriptionIndicatesShow = includeDescriptionSignals && hasCompetitiveSignal &&
            programmeDescriptionPattern.containsMatchIn(program.description)
        return when {
            playbackSignals.any(replayPattern::containsMatchIn) ||
                playbackSignals.any { hasNormalizedPhrase(it, "reprise", "reapresentacao") } ||
                replayTitlePrefixPattern.containsMatchIn(title) || hasAiringNote(title, "vt") -> SportsEventType.REPLAY
            playbackSignals.any(highlightsPattern::containsMatchIn) ||
                playbackSignals.any { hasNormalizedPhrase(it, "melhores momentos", "compacto") } -> SportsEventType.HIGHLIGHTS
            signals.any(preGamePattern::containsMatchIn) -> SportsEventType.PRE_GAME
            signals.any(postGamePattern::containsMatchIn) -> SportsEventType.POST_GAME
            signals.any(previewPattern::containsMatchIn) ||
                announcementTitlePrefixLength(title) != null -> SportsEventType.PREVIEW
            signals.any(sportsNewsPattern::containsMatchIn) -> SportsEventType.SPORTS_NEWS
            signals.any(sportsShowPattern::containsMatchIn) || descriptionIndicatesShow -> SportsEventType.SPORTS_SHOW
            hasCompetitiveSignal && (explicitLivePattern.containsMatchIn(title) ||
                hasNormalizedPhrase(title, "ao vivo")) -> SportsEventType.LIVE_EVENT
            hasCompetitiveSignal -> SportsEventType.SCHEDULED_EVENT
            else -> SportsEventType.UNKNOWN
        }
    }

    fun isGenericEventTitle(title: String): Boolean = normalizeText(title) in genericEventTitles

    fun hasCompetitionTerm(title: String): Boolean = competitionPattern.containsMatchIn(normalizeText(title))

    fun extractSession(title: String, sport: SportType): SportsSession? {
        val normalized = normalizeText(title)
        return when (sport) {
            SportType.MOTORSPORT -> motorsportSession(normalized)
            SportType.GOLF -> golfSession(normalized)
            SportType.TENNIS -> tennisSession(normalized)
            SportType.MMA, SportType.BOXING -> combatSession(normalized)
            else -> genericSession(normalized)
        }
    }

    fun displayTitle(title: String): String = title
        .replace(displayQualitySuffixPattern, "")
        .trim()
        .ifBlank { title.trim() }

    fun eventIdentity(classification: SportsClassification, sourceKey: String): String {
        val normalizedCompetitors = classification.competitors
            .map(::normalizeTeamName)
            .filter(String::isNotBlank)
        val hasCompetitorIdentity = normalizedCompetitors.size >= 2
        val eventName = if (hasCompetitorIdentity) {
            normalizedCompetitors.sorted().joinToString("|")
        } else {
            normalizeEventTitle(classification.displayTitle)
                .ifBlank { normalizeText(classification.categoryLabel.orEmpty()) }
        }
        val typeIdentity = classification.eventType.identityFamily
        val sessionIdentity = if (hasCompetitorIdentity) "" else {
            classification.session
                ?.identityCode
                ?.takeIf(String::isNotBlank)
                .orEmpty()
        }
        val sourceDisambiguator = if (
            !hasCompetitorIdentity && (eventName.length < 4 || eventName in genericEventTitles)
        ) "|source:$sourceKey" else ""
        return "${classification.sport.name.lowercase(Locale.ROOT)}|$typeIdentity|$eventName|session:$sessionIdentity$sourceDisambiguator"
    }

    fun canonicalEventTitle(value: String): String = normalizeEventTitle(value)

    fun canonicalCompetitor(value: String): String = normalizeTeamName(value)

    private fun motorsportSession(normalized: String): SportsSession? = when {
        sprintQualifyingPattern.containsMatchIn(normalized) -> session(SportsSessionKind.SPRINT_QUALIFYING)
        practiceNumberPattern.find(normalized) != null ->
            numbered(SportsSessionKind.PRACTICE, practiceNumberPattern, normalized)
        containsWord(normalized, "sprint") -> session(SportsSessionKind.SPRINT)
        containsWord(normalized, "qualifying") -> session(SportsSessionKind.QUALIFYING)
        containsWord(normalized, "race") -> session(SportsSessionKind.RACE)
        containsWord(normalized, "practice") -> session(SportsSessionKind.PRACTICE)
        else -> genericSession(normalized)
    }

    private fun golfSession(normalized: String): SportsSession? = when {
        containsPhrase(normalized, "final round") -> session(SportsSessionKind.FINAL_ROUND)
        golfRoundPattern.find(normalized) != null -> numbered(SportsSessionKind.ROUND, golfRoundPattern, normalized)
        golfDayPattern.find(normalized) != null -> numbered(SportsSessionKind.DAY, golfDayPattern, normalized)
        containsPhrase(normalized, "final day") -> session(SportsSessionKind.FINAL_DAY)
        else -> genericSession(normalized)
    }

    private fun tennisSession(normalized: String): SportsSession? = when {
        tennisRoundOfPattern.find(normalized) != null ->
            numbered(SportsSessionKind.ROUND_OF, tennisRoundOfPattern, normalized)
        tennisQuarterfinalRoundPattern.find(normalized) != null ->
            numbered(SportsSessionKind.QUARTERFINAL_NUMBERED, tennisQuarterfinalRoundPattern, normalized)
        tennisQuarterfinalPattern.containsMatchIn(normalized) -> session(SportsSessionKind.QUARTERFINALS)
        tennisSemifinalPattern.containsMatchIn(normalized) -> session(SportsSessionKind.SEMIFINALS)
        containsWord(normalized, "final") || containsWord(normalized, "finals") -> session(SportsSessionKind.FINAL)
        numberedRoundPattern.find(normalized) != null -> numbered(SportsSessionKind.ROUND, numberedRoundPattern, normalized)
        else -> genericSession(normalized)
    }

    private fun combatSession(normalized: String): SportsSession? = when {
        containsPhrase(normalized, "early prelims") -> session(SportsSessionKind.EARLY_PRELIMS)
        containsPhrase(normalized, "main card") -> session(SportsSessionKind.MAIN_CARD)
        containsPhrase(normalized, "preliminary card") || containsWord(normalized, "prelims") ->
            session(SportsSessionKind.PRELIMS)
        else -> genericSession(normalized)
    }

    private fun genericSession(normalized: String): SportsSession? = when {
        etapaSessionPattern.find(normalized) != null -> numbered(SportsSessionKind.ETAPA, etapaSessionPattern, normalized)
        numberedStagePattern.find(normalized) != null -> numbered(SportsSessionKind.STAGE, numberedStagePattern, normalized)
        numberedRoundPattern.find(normalized) != null -> numbered(SportsSessionKind.ROUND, numberedRoundPattern, normalized)
        numberedDayPattern.find(normalized) != null -> numbered(SportsSessionKind.DAY, numberedDayPattern, normalized)
        containsPhrase(normalized, "group stage") -> session(SportsSessionKind.GROUP_STAGE)
        containsWord(normalized, "race") -> session(SportsSessionKind.RACE)
        containsWord(normalized, "qualifying") -> session(SportsSessionKind.QUALIFYING)
        containsPhrase(normalized, "main card") -> session(SportsSessionKind.MAIN_CARD)
        else -> null
    }

    private fun session(kind: SportsSessionKind): SportsSession = SportsSession.Parsed(kind)

    /** A number too long for an Int is not a real session number; treat the title as having none. */
    private fun numbered(kind: SportsSessionKind, pattern: Regex, normalized: String): SportsSession? =
        pattern.find(normalized)?.groupValues?.get(1)?.toIntOrNull()?.let { SportsSession.Parsed(kind, it) }

    private fun containsWord(value: String, word: String): Boolean = " $value ".contains(" $word ")

    private fun containsPhrase(value: String, phrase: String): Boolean = " $value ".contains(" $phrase ")

    private fun stripAiringDecorations(title: String): String {
        val stripped = (announcementTitlePrefixLength(title)?.let(title::substring) ?: title)
            .replace(replayTitlePrefixPattern, "")
            .let(::stripAiringNoteSuffixes)
            .trim()
        return stripped.ifBlank { title }
    }

    private fun hasNormalizedPhrase(value: String, vararg phrases: String): Boolean {
        val normalized = normalizeText(value)
        return phrases.any { containsPhrase(normalized, it) }
    }

    private fun trailingAiringNote(title: String): Pair<Int, String>? {
        val separator = title.indexOfLast { it == '-' || it == '–' || it == '—' }
        if (separator <= 0 || !title[separator - 1].isWhitespace() ||
            title.getOrNull(separator + 1)?.isWhitespace() != true
        ) return null
        val note = normalizeText(title.substring(separator + 1))
        return if (note in airingNoteSuffixes) separator to note else null
    }

    private fun hasAiringNote(title: String, note: String): Boolean {
        var remaining = title.trimEnd()
        while (true) {
            val (separator, found) = trailingAiringNote(remaining) ?: return false
            if (found == note) return true
            remaining = remaining.substring(0, separator).trimEnd()
        }
    }

    private fun stripAiringNoteSuffixes(title: String): String {
        var remaining = title.trimEnd()
        while (true) {
            val (separator) = trailingAiringNote(remaining) ?: return remaining
            remaining = remaining.substring(0, separator).trimEnd()
        }
    }

    private fun announcementTitlePrefixLength(title: String): Int? {
        val start = skipWhitespace(title, 0)
        val isDated = title.regionMatches(start, "dia", 0, 3, ignoreCase = true) &&
            title.getOrNull(start + 3)?.isWhitespace() == true
        val tokenStart = if (isDated) {
            skipWhitespace(title, start + 3)
        } else {
            if (!title.regionMatches(start, "hoje", 0, 4, ignoreCase = true) ||
                title.getOrNull(start + 4)?.isWhitespace() != true
            ) return null
            val phraseStart = skipWhitespace(title, start + 4)
            val phrase = todayAnnouncementPhrases.firstOrNull { candidate ->
                title.regionMatches(phraseStart, candidate, 0, candidate.length, ignoreCase = true) &&
                    title.getOrNull(phraseStart + candidate.length)?.isWhitespace() == true
            } ?: return null
            skipWhitespace(title, phraseStart + phrase.length)
        }
        val tokenPattern = if (isDated) announcementDatePattern else announcementTimePattern
        val token = tokenPattern.find(title, tokenStart)?.takeIf { it.range.first == tokenStart } ?: return null
        val separator = skipWhitespace(title, token.range.last + 1)
        if (title.getOrNull(separator) !in listOf('-', '–', '—', ':')) return null
        return skipWhitespace(title, separator + 1)
    }

    private fun skipWhitespace(value: String, fromIndex: Int): Int {
        var index = fromIndex
        while (index < value.length && value[index].isWhitespace()) index++
        return index
    }

    private fun cleanCompetitorName(value: String): String = value
        .let(::stripCompetitionHeader)
        .replace(competitorPrefixPattern, "")
        .replace(competitorDecorationPattern, "")
        .replace(qualitySuffixPattern, "")
        .trim()

    private fun stripCompetitionHeader(value: String): String {
        val separators = competitorHeaderSeparatorPattern.findAll(value).toList()
        val trailingHeaderCompetitor = separators.firstNotNullOfOrNull { separator ->
            val competitor = value.substring(0, separator.range.first).trim()
            val header = value.substring(separator.range.last + 1).trim()
            competitor.takeIf {
                it.isNotBlank() && SportsLeagueRegistry.detectNormalized(normalizeText(header)) != null
            }
        }
        if (trailingHeaderCompetitor != null) return trailingHeaderCompetitor

        return separators.lastOrNull { separator ->
            SportsLeagueRegistry.detectNormalized(normalizeText(value.substring(0, separator.range.first))) != null
        }?.let { separator ->
            value.substring(separator.range.last + 1).trim().ifBlank { value }
        } ?: value
    }

    private fun stripCompetitionTitleHeader(value: String): String {
        val prefix = value.substringBefore(':').trim()
        val normalizedPrefix = normalizeText(prefix)
        if (normalizedPrefix in explicitHeaderPrefixes || SportsLeagueRegistry.detectNormalized(normalizedPrefix) != null) {
            return value.substringAfter(':').trim()
        }
        return value.trim()
    }

    private fun normalizeTeamName(value: String): String = SportsAliasRegistry.normalizeTeamName(value)

    private fun normalizeEventTitle(value: String): String {
        val normalizedTitle = normalizeText(stripCompetitionTitleHeader(value))
            .replace(eventNoisePattern, " ")
            .replace(whitespacePattern, " ")
            .trim()
        return normalizedTitle.ifBlank { normalizeText(value) }
    }

    private fun normalizeText(value: String): String = SportsTextNormalizer.normalize(value)

    private val nonCompetitorSides = setOf(
        "the", "home", "night", "work", "large", "once", "peace", "war", "play", "ease",
    )

    private val genericEventTitles = setOf(
        "sports", "live sports", "sports live", "live", "match", "the match", "live match", "game", "the game", "the final", "live game",
        "final", "race", "qualifying", "practice", "football", "live football", "football live",
        "soccer", "live soccer", "soccer live", "basketball", "live basketball", "basketball live",
        "baseball", "hockey", "tennis", "cricket", "rugby", "golf", "motorsport",
    )
}

private val SportsEventType.identityFamily: String
    get() = when (this) {
        SportsEventType.REPLAY -> "replay"
        SportsEventType.HIGHLIGHTS -> "highlights"
        SportsEventType.PREVIEW -> "preview"
        SportsEventType.PRE_GAME -> "pre-game"
        SportsEventType.POST_GAME -> "post-game"
        SportsEventType.SPORTS_NEWS -> "sports-news"
        SportsEventType.SPORTS_SHOW -> "sports-show"
        SportsEventType.LIVE_EVENT,
        SportsEventType.SCHEDULED_EVENT,
        SportsEventType.UNKNOWN,
        -> "competition"
    }
