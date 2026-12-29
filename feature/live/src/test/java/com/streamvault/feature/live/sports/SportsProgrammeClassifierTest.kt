package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import org.junit.Test

class SportsProgrammeClassifierTest {
    @Test
    fun `provider football routes use league identity to distinguish NFL and soccer`() {
        assertThat(SportsProgrammeClassifier.sportForProvider("football", "NFL"))
            .isEqualTo(SportType.AMERICAN_FOOTBALL)
        assertThat(SportsProgrammeClassifier.sportForProvider("football", "College Football"))
            .isEqualTo(SportType.AMERICAN_FOOTBALL)
        assertThat(SportsProgrammeClassifier.sportForProvider("football", "Premier League"))
            .isEqualTo(SportType.FOOTBALL)
        assertThat(SportsProgrammeClassifier.sportForProvider("soccer", "Premier League"))
            .isEqualTo(SportType.FOOTBALL)
    }

    @Test
    fun classifiesTeamAndNonTeamCompetitionsFromTitles() {
        val matchup = classify(
            title = "FC Barcelona - Real Madrid CF",
            genre = "Football",
        )
        assertThat(matchup.isSports).isTrue()
        assertThat(matchup.isCompetitiveEvent).isTrue()
        assertThat(matchup.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(matchup.competitors).containsExactly("FC Barcelona", "Real Madrid CF").inOrder()

        val qualifying = classify("Formula 1 Japanese GP Qualifying")
        assertThat(qualifying.isSports).isTrue()
        assertThat(qualifying.isCompetitiveEvent).isTrue()
        assertThat(qualifying.sport).isEqualTo(SportType.MOTORSPORT)
        assertThat(qualifying.league).isEqualTo("Formula 1")
        assertThat(qualifying.leagueInfo?.id).isEqualTo("formula-1")
        assertThat(qualifying.competitors).isEmpty()

        val race = classify("Japanese Grand Prix - Race")
        assertThat(race.isCompetitiveEvent).isTrue()
        assertThat(race.sport).isEqualTo(SportType.MOTORSPORT)
        assertThat(race.competitors).isEmpty()

        val fight = classify("UFC 330 Main Card")
        assertThat(fight.isCompetitiveEvent).isTrue()
        assertThat(fight.sport).isEqualTo(SportType.MMA)
        assertThat(fight.league).isEqualTo("UFC")

        val tennis = classify("ATP Madrid: Alcaraz vs Sinner")
        assertThat(tennis.isCompetitiveEvent).isTrue()
        assertThat(tennis.sport).isEqualTo(SportType.TENNIS)
        assertThat(tennis.competitors).containsExactly("Alcaraz", "Sinner").inOrder()

        assertThat(classify("ATP Tour Madrid Finals").league).isEqualTo("ATP Tour")
    }

    @Test
    fun prefersTheLeagueNamedInTheProgrammeTitleOverAReferencedLeagueInDescription() {
        val classification = classify(
            title = "Burnley vs Wolverhampton Wanderers - EFL - English Football League SkyBet - Championship 2026/2027",
            description = "The English Football League Championship is the second-highest division after the Premier League.",
        )

        assertThat(classification.league).isEqualTo("EFL Championship")
        assertThat(classification.leagueInfo?.id).isEqualTo("efl-championship")
        assertThat(classification.leagueInfo?.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(classification.competitors)
            .containsExactly("Burnley", "Wolverhampton Wanderers")
            .inOrder()
    }

    @Test
    fun classifiesEventTypesAndExtractsSportSpecificSessions() {
        val liveRace = classify("Live: Formula 1 Japanese Grand Prix Sprint Qualifying")
        val golfRound = classify("Golf: Buick LPGA Shanghai: Day 2")
        val tennisRound = classify("ATP Madrid: Quarterfinals")
        val fightCard = classify("UFC 330: Main Card")

        assertThat(liveRace.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(liveRace.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.SPRINT_QUALIFYING))
        assertThat(golfRound.sport).isEqualTo(SportType.GOLF)
        assertThat(golfRound.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.DAY, 2))
        assertThat(golfRound.competitors).isEmpty()
        assertThat(tennisRound.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(tennisRound.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.QUARTERFINALS))
        assertThat(tennisRound.competitors).isEmpty()
        assertThat(fightCard.sport).isEqualTo(SportType.MMA)
        assertThat(fightCard.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.MAIN_CARD))
        assertThat(fightCard.competitors).isEmpty()
    }

    @Test
    fun distinguishesReplayHighlightAndStudioContentFromCompetition() {
        val replay = classify("Barcelona vs Real Madrid Replay", genre = "Football")
        val highlights = classify("Football Highlights", genre = "Sports")
        val preview = classify("Premier League Preview", genre = "Sports")
        val preGame = classify("Pregame Analysis", genre = "Football")
        val postGame = classify("Post Match Show", genre = "Football")
        val sportsNews = classify("Sports News Tonight", genre = "Sports")
        val catchUpAvailable = classify("Barcelona vs Real Madrid", genre = "Football", hasArchive = true)

        assertThat(replay.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(replay.isCompetitiveEvent).isFalse()
        assertThat(highlights.eventType).isEqualTo(SportsEventType.HIGHLIGHTS)
        assertThat(preview.eventType).isEqualTo(SportsEventType.PREVIEW)
        assertThat(preGame.eventType).isEqualTo(SportsEventType.PRE_GAME)
        assertThat(postGame.eventType).isEqualTo(SportsEventType.POST_GAME)
        assertThat(sportsNews.eventType).isEqualTo(SportsEventType.SPORTS_NEWS)
        assertThat(catchUpAvailable.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(catchUpAvailable.isCompetitiveEvent).isTrue()
    }

    @Test
    fun detectsSportsFromDescriptionWithoutCategory() {
        val classification = classify(
            title = "Japanese Grand Prix Qualifying",
            description = "Formula One cars compete for pole position.",
            genre = null,
            category = null,
            channel = channel("International 1"),
        )

        assertThat(classification.isSports).isTrue()
        assertThat(classification.isCompetitiveEvent).isTrue()
        assertThat(classification.sport).isEqualTo(SportType.MOTORSPORT)
    }

    @Test
    fun rejectsSportsChannelBrandingAndPromotionalScheduleTitlesAsEvents() {
        val channelBrand = classify(
            title = "beIN SPORTS MAX",
            channel = channel("beIN SPORTS MAX 1 HD"),
        )
        val longPromotion = classify(
            title = "This is TNT Sports Ultimate",
            description = "Premier League, Champions League and Europa League coverage all season.",
            channel = channel("TNT Sports Ultimate 4K"),
        )
        val tourBranding = classify(
            title = "HotelPlanner Tour Series",
            channel = channel("Sky Sports 1 HD"),
        )
        val weeklyStudioShow = classify(
            title = "Bundesliga Weekly",
            channel = channel("Sky Sports Football"),
        )
        val leagueLabel = classify(
            title = "Copa Libertadores",
            channel = channel("beIN Sports 1"),
        )

        assertThat(channelBrand.isSports).isTrue()
        assertThat(channelBrand.isCompetitiveEvent).isFalse()
        assertThat(longPromotion.isSports).isTrue()
        assertThat(longPromotion.league).isEqualTo("Premier League")
        assertThat(longPromotion.isCompetitiveEvent).isFalse()
        assertThat(tourBranding.isSports).isTrue()
        assertThat(tourBranding.isCompetitiveEvent).isFalse()
        assertThat(weeklyStudioShow.isSports).isTrue()
        assertThat(weeklyStudioShow.isCompetitiveEvent).isFalse()
        assertThat(leagueLabel.isSports).isTrue()
        assertThat(leagueLabel.isCompetitiveEvent).isFalse()
    }

    @Test
    fun extractsSpacedXMatchupsAndRemovesTheRecognizedCompetitionHeader() {
        val classification = classify(
            title = "UEFA Europa League 2026-27 - SL Benfica x Celtic",
            channel = channel("SPORT TV 1 4K"),
        )

        assertThat(classification.isCompetitiveEvent).isTrue()
        assertThat(classification.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(classification.league).isEqualTo("UEFA Europa League")
        assertThat(classification.competitors).containsExactly("SL Benfica", "Celtic").inOrder()
        assertThat(classification.displayTitle).isEqualTo("SL Benfica vs Celtic")
    }

    @Test
    fun preservesObservedNonTeamEventsWithoutInventingCompetitors() {
        val surfing = classify("World Surf League 2026 - Pro Portugal (Direto)")
        val fights = classify("One Friday Fights - 175")
        val padel = classify("Premier Padel - Milan P1 2026 - M3")
        val tennis = classify("Ténis - ATP Challenger Tour 2026 - ATP Ch 100 Maia Open (Direto)")

        listOf(surfing, fights, padel, tennis).forEach { classification ->
            assertThat(classification.isCompetitiveEvent).isTrue()
            assertThat(classification.competitors).isEmpty()
        }
        assertThat(surfing.sport).isEqualTo(SportType.OTHER)
        assertThat(surfing.league).isEqualTo("World Surf League")
        assertThat(fights.sport).isEqualTo(SportType.MMA)
        assertThat(tennis.sport).isEqualTo(SportType.TENNIS)
    }

    @Test
    fun recognizesInternationalMatchupSeparatorsAndCompactTennisSessions() {
        val spanishLeague = classify("Fudbal - Španska liga: Deportivo - Levante")
        val frenchLeague = classify("Fudbal - Francuska liga: Le Mans - Toulouse")
        val bundesligaRound = classify("Live Bundesliga: Eintracht Frankfurt-Koln Etapa 6")
        val tennisQuarterfinal = classify("ATP1000 '26: Shanghai Masters QF4", channel = channel("Events 4"))

        listOf(spanishLeague, frenchLeague, bundesligaRound, tennisQuarterfinal).forEach { classification ->
            check(classification.isCompetitiveEvent) {
                "Not classified as a competition: ${classification.displayTitle} (${classification.reasons})"
            }
        }
        assertThat(spanishLeague.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(spanishLeague.competitors).containsExactly("Deportivo", "Levante").inOrder()
        assertThat(frenchLeague.competitors).containsExactly("Le Mans", "Toulouse").inOrder()
        assertThat(bundesligaRound.league).isEqualTo("Bundesliga")
        assertThat(bundesligaRound.competitors)
            .containsExactly("Eintracht Frankfurt", "Koln")
            .inOrder()
        assertThat(bundesligaRound.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.ETAPA, 6))
        assertThat(tennisQuarterfinal.sport).isEqualTo(SportType.TENNIS)
        assertThat(tennisQuarterfinal.session).isEqualTo(SportsSession.Parsed(SportsSessionKind.QUARTERFINAL_NUMBERED, 4))
        assertThat(tennisQuarterfinal.competitors).isEmpty()
    }

    @Test
    fun excludesSportsNewsPreviewsReplaysAndStudioShows() {
        val titles = listOf(
            "SportsCenter",
            "Match of the Day",
            "Football Highlights",
            "Premier League Preview",
            "Postgame Analysis",
            "Sports Documentary",
            "Sports News Tonight",
        )

        titles.forEach { title ->
            val classification = classify(
                title = title,
                genre = "Sports",
                channel = channel("ESPN Sports"),
            )

            assertThat(classification.isSports).isTrue()
            assertThat(classification.isCompetitiveEvent).isFalse()
        }
    }

    @Test
    fun doesNotTreatNewsScheduleTimesAsMatchupCompetitors() {
        val classification = classify(
            title = "2 News Nevada vs 5:00p",
            description = "Local news, weather, traffic, and sports updates for Nevada.",
            category = "News",
            channel = channel("KTVN 2 News Nevada"),
        )

        assertThat(classification.isSports).isTrue()
        assertThat(classification.isCompetitiveEvent).isFalse()
        assertThat(classification.competitors).isEmpty()
    }

    @Test
    fun createsStableTeamEventIdentityAcrossAliasesAndOrdering() {
        val barcelonaFirst = classify("FC Barcelona vs Real Madrid CF", genre = "Football")
        val madridFirst = classify("Real Madrid vs Barça", genre = "Football")

        assertThat(
            SportsProgrammeClassifier.eventIdentity(barcelonaFirst, sourceKey = "provider:1"),
        ).isEqualTo(
            SportsProgrammeClassifier.eventIdentity(madridFirst, sourceKey = "provider:2"),
        )
    }

    @Test
    fun `brazilian guides use x matchups and portuguese sport descriptions`() {
        val brasileirao = classify(
            title = "Vasco x Corinthians - Ao Vivo",
            description = "Vasco e Corinthians jogam pela 32ª rodada do Segundo Turno do Brasileirão.",
            channel = channel("PREMIERE 2 [FHD]"),
        )
        assertThat(brasileirao.isSports).isTrue()
        assertThat(brasileirao.isCompetitiveEvent).isTrue()
        assertThat(brasileirao.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(brasileirao.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(brasileirao.league).isEqualTo("Brasileirão Série A")
        assertThat(brasileirao.competitors).containsExactly("Vasco", "Corinthians").inOrder()

        val volei = classify(
            title = "Sesi Bauru x Mackenzie",
            description = "Todas as emoções da principal competição de vôlei feminino entre equipes brasileiras.",
            channel = channel("SPORTV 2 [FHD]"),
        )
        assertThat(volei.isCompetitiveEvent).isTrue()
        assertThat(volei.sport).isEqualTo(SportType.VOLLEYBALL)

        val nba = classify(
            title = "Los Angeles Lakers x Golden State Warriors",
            description = "Trinta equipes se enfrentam na principal liga de basquete do mundo.",
            channel = channel("ESPN 2 [FHD]"),
        )
        assertThat(nba.sport).isEqualTo(SportType.BASKETBALL)

        val nfl = classify(
            title = "San Francisco 49ers x Washington Commanders",
            description = "Todas as emoções da National Football League, a liga profissional de futebol americano.",
            channel = channel("ESPN 2 [FHD]"),
        )
        assertThat(nfl.sport).isEqualTo(SportType.AMERICAN_FOOTBALL)
    }

    @Test
    fun `at and x fixtures between unlisted teams classify on a sports channel only`() {
        val nfl = classify(title = "Detroit Lions at Chicago Bears", channel = channel("NFL Network"))
        assertThat(nfl.competitors).containsExactly("Detroit Lions", "Chicago Bears").inOrder()
        val brazil = classify(title = "Ceará x Fortaleza", channel = channel("SPORTV [FHD]"))
        assertThat(brazil.competitors).containsExactly("Ceará", "Fortaleza").inOrder()
        val masters = classify(title = "Live at the Masters", channel = channel("SPORTV [FHD]"))
        assertThat(masters.competitors).isEmpty()
        val noSignal = classify(title = "Detroit Lions at Chicago Bears", channel = channel("Daily Drama"))
        assertThat(noSignal.competitors).isEmpty()
    }

    @Test
    fun `brazilian sports channel names are recognized without guide text`() {
        val event = classify(title = "Botafogo x Palmeiras", channel = channel("SPORTV [FHD]"))

        assertThat(event.isSports).isTrue()
        assertThat(event.isCompetitiveEvent).isTrue()
        assertThat(event.competitors).containsExactly("Botafogo", "Palmeiras").inOrder()
    }

    @Test
    fun `brazilian airing notes are stripped from competitors and classified`() {
        val replay = classify(
            title = "VT - Grêmio x Internacional",
            description = "Aqui no Brasileirão tem os melhores jogos!",
            channel = channel("PREMIERE CLUBES [FHD]"),
        )
        assertThat(replay.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(replay.isCompetitiveEvent).isFalse()
        assertThat(replay.competitors).containsExactly("Grêmio", "Internacional").inOrder()

        val replaySuffix = classify(
            title = "Grêmio x Internacional - VT",
            channel = channel("PREMIERE CLUBES [FHD]"),
        )
        assertThat(replaySuffix.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(replaySuffix.isCompetitiveEvent).isFalse()
        assertThat(replaySuffix.competitors).containsExactly("Grêmio", "Internacional").inOrder()

        val replayWithMultipleNotes = classify(
            title = "Grêmio x Internacional - VT - Ao Vivo",
            channel = channel("PREMIERE CLUBES [FHD]"),
        )
        assertThat(replayWithMultipleNotes.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(replayWithMultipleNotes.competitors).containsExactly("Grêmio", "Internacional").inOrder()

        val announcement = classify(
            title = "Hoje a partir das 18:30 - Vasco x Corinthians",
            description = "Vasco e Corinthians jogam pela 32ª rodada do Brasileirão.",
            channel = channel("PREMIERE 2 [FHD]"),
        )
        assertThat(announcement.eventType).isEqualTo(SportsEventType.PREVIEW)
        assertThat(announcement.isCompetitiveEvent).isFalse()
        assertThat(announcement.competitors).containsExactly("Vasco", "Corinthians").inOrder()

        val datedAnnouncement = classify(
            title = "Dia 24/10 - São Bernardo FC x Vila Nova",
            description = "Jogo pela 34ª rodada do Campeonato Brasileiro, Série B.",
            channel = channel("PREMIERE 7 [FHD]"),
        )
        assertThat(datedAnnouncement.eventType).isEqualTo(SportsEventType.PREVIEW)
        assertThat(datedAnnouncement.league).isEqualTo("Brasileirão Série B")
        assertThat(datedAnnouncement.competitors).containsExactly("São Bernardo FC", "Vila Nova").inOrder()

        val narrated = classify(
            title = "Libertadores Feminina - Olimpia x Cruzeiro - Narração - Ao Vivo",
            channel = channel("CANAL UOL [FHD]"),
        )
        assertThat(narrated.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(narrated.league).isEqualTo("Copa Libertadores")
        assertThat(narrated.competitors).containsExactly("Olimpia", "Cruzeiro").inOrder()
    }

    @Test
    fun `portuguese live talk shows are not hyphen matchups`() {
        val show = classify(title = "Posse de Bola - Ao Vivo", channel = channel("CANAL UOL [FHD]"))

        assertThat(show.competitors).isEmpty()
        assertThat(show.isCompetitiveEvent).isFalse()
    }

    @Test
    fun `watch party programme is a show instead of a live competitive event`() {
        val classification = classify(
            title = "Jamie Vardy's Having A Watch Party: Bayern Munich v Stuttgart LIVE - Jamie Vardy's Having a Party",
            description = "Jamie Vardy and Christian Fuchs watch Bayern v Stuttgart live, sharing Bundesliga insight, stories and reaction.",
            category = "Entertainment",
            channel = channel("Jamie Vardy's Having a Party"),
        )

        assertThat(classification.isSports).isTrue()
        assertThat(classification.isCompetitiveEvent).isFalse()
        assertThat(classification.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(classification.reasons).contains(SportsClassificationReason.PROGRAMME_SHOW)
    }

    @Test
    fun `talk and reaction programme titles are not competitive live events`() {
        val expectedTypes = mapOf(
            "Matchday Live | Everton v Man City | Premier League" to SportsEventType.SPORTS_SHOW,
            "Everton v Man City | Post-Match Reaction" to SportsEventType.POST_GAME,
            "Everton v Man City - Reaction" to SportsEventType.SPORTS_SHOW,
            "Everton v Man City - Press Conference" to SportsEventType.SPORTS_SHOW,
            "Arsenal vs Chelsea Watch-Along LIVE" to SportsEventType.SPORTS_SHOW,
            "Arsenal vs Chelsea - Fan Debate" to SportsEventType.SPORTS_SHOW,
            "Premier League Podcast: Liverpool v Man Utd" to SportsEventType.SPORTS_SHOW,
            "Liverpool v Man Utd Build-Up LIVE" to SportsEventType.SPORTS_SHOW,
            "Tactics Discussion: Chelsea v Tottenham" to SportsEventType.SPORTS_SHOW,
        )

        expectedTypes.forEach { (title, expectedType) ->
            val classification = classify(
                title = title,
                description = "Premier League football coverage and reaction.",
                genre = "Sports",
                channel = channel("Club Channel"),
            )

            assertThat(classification.isSports).isTrue()
            assertThat(classification.isCompetitiveEvent).isFalse()
            assertThat(classification.eventType).isEqualTo(expectedType)
        }
    }

    @Test
    fun `genuine live match on a sports channel remains a competitive live event`() {
        val live = classify(
            title = "Arsenal vs Chelsea LIVE",
            description = "Premier League live match from the Emirates with reaction and discussion after the final whistle.",
            genre = "Football",
            channel = channel("Sky Sports Football"),
        )
        val scheduled = classify(
            title = "Arsenal vs Chelsea",
            description = "Premier League match from the Emirates.",
            channel = channel("Sky Sports Football"),
        )

        assertThat(live.isCompetitiveEvent).isTrue()
        assertThat(live.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(live.competitors).containsExactly("Arsenal", "Chelsea").inOrder()
        assertThat(scheduled.isCompetitiveEvent).isTrue()
        assertThat(scheduled.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
    }

    @Test
    fun `replay highlights and classics signals in non-sports descriptions suppress events`() {
        val replay = classify(
            title = "Arsenal vs Chelsea",
            description = "Replay of the Premier League match at the Emirates.",
            category = "Entertainment",
            channel = channel("Entertainment One"),
        )
        val highlights = classify(
            title = "Arsenal vs Chelsea",
            description = "Highlights from the Premier League clash at the Emirates.",
            category = "Entertainment",
            channel = channel("Entertainment One"),
        )
        val classics = classify(
            title = "Arsenal vs Chelsea",
            description = "Classics from the Premier League at the Emirates.",
            category = "Entertainment",
            channel = channel("Entertainment One"),
        )
        val sportsClassics = classify(
            title = "Premier League Classics: Arsenal vs Chelsea",
            genre = "Sports",
            channel = channel("Sky Sports Football"),
        )

        assertThat(replay.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(replay.isCompetitiveEvent).isFalse()
        assertThat(highlights.eventType).isEqualTo(SportsEventType.HIGHLIGHTS)
        assertThat(highlights.isCompetitiveEvent).isFalse()
        assertThat(classics.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(classics.isCompetitiveEvent).isFalse()
        assertThat(sportsClassics.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(sportsClassics.isCompetitiveEvent).isFalse()
    }

    @Test
    fun `sports radio talk show with matchup is a programme show not a live event`() {
        val talksport = classify(
            title = "Kick Off - Tottenham v Brighton",
            description = "Adrian Durham presents live Premier League commentary.",
            genre = "Music & Radio / Analysis",
            category = "Music & Radio",
            channel = channel("talkSPORT (1080p)", groupTitle = "Sport"),
        )
        val plainRadio = classify(
            title = "Kick Off - Everton v Man City",
            description = "Adrian Durham presents live Premier League second-half commentary.",
            category = "Music & Radio",
            channel = channel("talkSPORT (1080p)", groupTitle = "Sport"),
        )
        val talkRadioChannel = classify(
            title = "Kick Off - Tottenham v Brighton",
            description = "Adrian Durham presents live Premier League commentary.",
            channel = channel("talkSPORT (1080p)", groupTitle = "Sport"),
        )

        assertThat(talksport.isSports).isTrue()
        assertThat(talksport.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(talksport.isCompetitiveEvent).isFalse()
        assertThat(plainRadio.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(plainRadio.isCompetitiveEvent).isFalse()
        assertThat(talkRadioChannel.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(talkRadioChannel.isCompetitiveEvent).isFalse()
    }

    @Test
    fun `audit non-sports movies sci-fi and docu-series are not competitive events`() {
        val movie = classify(
            title = "Golpe bajo: El juego final",
            description = "La historia de un mariscal de campo profesional, ex campeón universitario, y " +
                "entrenador, a quien se le pide reunir un equipo de fútbol americano de presos para " +
                "enfrentar a los guardias mientras se encuentran en prisión.",
            genre = "Movie / Comedy / Foreign Comedies",
            category = "Movie",
            channel = channel("Pluto TV Cine Comedia (United States)", groupTitle = "Cinema Live"),
        )
        val sciFi = classify(
            title = "Earth: Final Conflict: Heroes and Heartbreak",
            description = "Augur is recruited by a Taelon weapons project, but the others are worried " +
                "about his involvement. When the project is launched earlier than originally planned " +
                "to fight a Jiridian fleet, the Earth is in danger.",
            genre = "Drama / Science fiction / Series / Fantasy",
            category = "Drama",
            channel = channel("Earth: Final Conflict", groupTitle = "Sport"),
        )
        val robotWars = classify(
            title = "Series 1 - Heat D",
            description = "Lightweight special; the six contestants this week make up for what they " +
                "lack in size, with agility. Can they weave their way through the house robots in " +
                "the gauntlet? Or will they knock each other off-course in this week’s trial, stock " +
                "car racing?",
            channel = channel("Robot Wars by Mech+", groupTitle = "English"),
        )
        val survivorman = classify(
            title = "Survivorman S3 - \"Survivorman & Son Wabakimi\"",
            description = "Navigating the dense Canadian bush, Les and Logan must forage for wild " +
                "edibles and build a rainproof shelter after their hiking trip goes wrong.",
            genre = "Sports",
            category = "Sports",
            channel = channel("INFAST (1080p)", groupTitle = "Lifestyle"),
        )
        val inTrouble = classify(
            title = "King of the Hammers: The Ultra4 Saga S1 - \"It is what it is..\"",
            description = "Team Indiana, the underdogs of Ultra 4, take the fight to the enemy.",
            genre = "Sports",
            category = "Sports",
            channel = channel("InTrouble (1080p)", groupTitle = "Sport"),
        )

        assertThat(movie.isSports).isFalse()
        assertThat(movie.isCompetitiveEvent).isFalse()
        assertThat(movie.eventType).isEqualTo(SportsEventType.UNKNOWN)
        assertThat(movie.competitors).isEmpty()
        assertThat(sciFi.isSports).isFalse()
        assertThat(sciFi.isCompetitiveEvent).isFalse()
        assertThat(sciFi.eventType).isEqualTo(SportsEventType.UNKNOWN)
        assertThat(robotWars.isCompetitiveEvent).isFalse()
        assertThat(robotWars.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(robotWars.competitors).isEmpty()
        assertThat(survivorman.isCompetitiveEvent).isFalse()
        assertThat(survivorman.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(survivorman.competitors).isEmpty()
        assertThat(inTrouble.isCompetitiveEvent).isFalse()
        assertThat(inTrouble.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(inTrouble.competitors).isEmpty()
    }

    @Test
    fun `audit archive classics and past-date programmes are replays or highlights`() {
        val acc = classify(
            title = "2022 Softball Championship -- Clemson vs. Florida State",
            description = "The Tigers and Seminoles go down the wire for the 2022 ACC Softball " +
                "Championship. From May 14, 2022.",
            genre = "Special / Classic Sport Event / Softball",
            category = "Special",
            channel = channel("ACC Digital Network (1080p)", groupTitle = "Sport"),
        )
        val cricketGold = classify(
            title = "Australia v West Indies - 4th Test - 2000/01 Frank Worrell Trophy",
            channel = channel("Cricket Gold", groupTitle = "Sport"),
        )
        val tennisTv = classify(
            title = "Nadal v de Minaur - Madrid 2024 Round 2",
            description = "Five-time champion Rafael Nadal faced Australia's Alex de Minaur for " +
                "a place in the third round in Madrid.",
            channel = channel("Tennis TV", groupTitle = "Sport"),
        )
        val handball = classify(
            title = "EHF Men's Champions League: Barça vs SC Magdeburg (9 december 2026)",
            description = "EHF Men's Champions League: Barça vs SC Magdeburg (9 december 2026)",
            genre = "Sports / Series",
            category = "Sports",
            channel = channel("Pluto TV Handball", groupTitle = "Sport"),
        )
        val racingTv = classify(
            title = "Cheltenham Festival - Day 2 (2026)",
            description = "Champion Chase Day highlights as Il Et Temps capitalises on Majborough’s " +
                "mistakes to win in style.",
            genre = "Sports",
            category = "Sports",
            channel = channel("Racing TV Play", groupTitle = "Sport"),
        )
        val spfl = classify(
            title = "SPFL PREMIERSHIP - Scottish Premiership - St Johnstone v Celtic - 28 Sep 2024",
            description = "St Johnstone v Celtic in the 24/25 Scottish Premiership",
            genre = "Sports",
            category = "Sports",
            channel = channel("Scottish Professional Football League", groupTitle = "Sport"),
        )
        val topRank = classify(
            title = "George Foreman vs Gerry Cooney",
            description = "On January 15th, 1990 George Foreman and Gerry Cooney fought at the " +
                "Reno-Sparks Convention Center in Reno, Las Vegas ending in a majority decision " +
                "victory for Foreman.",
            genre = "Sports / Movie",
            category = "Sports",
            channel = channel("Top Rank Classics", groupTitle = "English"),
        )
        val starSports = classify(
            title = "Best of 2026: 1st T20: India vs. West Indies; Twenty20 Cricket",
            description = "Professional players from different cricketing teams play in the " +
                "Twenty20 format, competing against each other to win the match.",
            genre = "Cricket / Sports related",
            category = "Cricket",
            channel = channel("Star Sports Khel (1080p)", groupTitle = "Sport"),
        )
        val ddSports = classify(
            title = "Men's 60 KG Final; Commonwealth Weightlifting Championship",
            description = "Commonwealth Weightlifting Championships 2025. Professional athletes " +
                "compete against each other to emerge victorious to win the coveted title.",
            genre = "Sports related",
            category = "Sports related",
            channel = channel("DD Sports HD (1080p)", groupTitle = "Sport"),
        )

        assertThat(acc.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(acc.isCompetitiveEvent).isFalse()
        assertThat(acc.competitors).containsExactly("Clemson", "Florida State").inOrder()
        assertThat(cricketGold.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(cricketGold.isCompetitiveEvent).isFalse()
        assertThat(cricketGold.sport).isEqualTo(SportType.CRICKET)
        assertThat(cricketGold.competitors).containsExactly("Australia", "West Indies").inOrder()
        assertThat(tennisTv.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(tennisTv.isCompetitiveEvent).isFalse()
        assertThat(tennisTv.sport).isEqualTo(SportType.TENNIS)
        assertThat(tennisTv.competitors).containsExactly("Nadal", "de Minaur").inOrder()
        assertThat(handball.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(handball.isCompetitiveEvent).isFalse()
        assertThat(handball.sport).isEqualTo(SportType.HANDBALL)
        assertThat(handball.league).isNotEqualTo("UEFA Champions League")
        assertThat(handball.competitors).containsExactly("Barça", "SC Magdeburg").inOrder()
        assertThat(racingTv.eventType).isEqualTo(SportsEventType.HIGHLIGHTS)
        assertThat(racingTv.isCompetitiveEvent).isFalse()
        assertThat(racingTv.competitors).isEmpty()
        assertThat(spfl.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(spfl.isCompetitiveEvent).isFalse()
        assertThat(spfl.competitors).containsExactly("St Johnstone", "Celtic").inOrder()
        assertThat(topRank.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(topRank.isCompetitiveEvent).isFalse()
        assertThat(starSports.eventType).isEqualTo(SportsEventType.HIGHLIGHTS)
        assertThat(starSports.isCompetitiveEvent).isFalse()
        assertThat(starSports.sport).isEqualTo(SportType.CRICKET)
        assertThat(ddSports.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(ddSports.isCompetitiveEvent).isFalse()
        assertThat(ddSports.sport).isEqualTo(SportType.OTHER)
    }

    @Test
    fun `description playback cues apply on sports channels while protected live wording stays live`() {
        val highlights = classify(
            title = "Arsenal vs Chelsea",
            description = "Highlights from the Premier League clash at the Emirates.",
            genre = "Football",
            channel = channel("Sky Sports Football"),
        )
        val classics = classify(
            title = "Arsenal vs Chelsea",
            description = "Classics from the Premier League at the Emirates.",
            genre = "Football",
            channel = channel("Sky Sports Football"),
        )
        val preview = classify(
            title = "Arsenal vs Chelsea",
            description = "Match preview from the Emirates.",
            genre = "Football",
            channel = channel("Sky Sports Football"),
        )
        val liveWithFutureHighlights = classify(
            title = "Arsenal vs Chelsea LIVE",
            description = "Premier League live match from the Emirates with reaction and highlights " +
                "after the final whistle.",
            genre = "Football",
            channel = channel("Sky Sports Football"),
        )

        assertThat(highlights.eventType).isEqualTo(SportsEventType.HIGHLIGHTS)
        assertThat(highlights.isCompetitiveEvent).isFalse()
        assertThat(classics.eventType).isEqualTo(SportsEventType.REPLAY)
        assertThat(classics.isCompetitiveEvent).isFalse()
        assertThat(preview.eventType).isEqualTo(SportsEventType.PREVIEW)
        assertThat(preview.isCompetitiveEvent).isFalse()
        assertThat(liveWithFutureHighlights.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(liveWithFutureHighlights.isCompetitiveEvent).isTrue()
    }

    @Test
    fun `audit NFL race to the end zone is a studio feature show`() {
        val nflFeature = classify(
            title = "NFL Race to the End Zone",
            description = "NFL stars and top gaming creators unite for exclusive behind-the-scenes " +
                "access, high-energy livestreams, and head-to-head gaming challenges featuring " +
                "Kansas Cleveland Browns offensive tackle Spencer Fano.",
            genre = "Sports / Series",
            category = "Sports",
            channel = channel("NFL Channel", groupTitle = "Sport"),
        )

        assertThat(nflFeature.isSports).isTrue()
        assertThat(nflFeature.isCompetitiveEvent).isFalse()
        assertThat(nflFeature.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        assertThat(nflFeature.sport).isEqualTo(SportType.AMERICAN_FOOTBALL)
        assertThat(nflFeature.league).isEqualTo("NFL")
        assertThat(nflFeature.competitors).isEmpty()
    }

    @Test
    fun `audit audio talk radio programme category and channel are shows`() {
        val musicAndRadio = classify(
            title = "Kick Off - Everton v Man City",
            description = "Adrian Durham presents live Premier League second-half commentary.",
            category = "Music & Radio / Analysis",
            genre = "Music & Radio",
            channel = channel("Sports Radio One", groupTitle = "Sport"),
        )
        val talkSport = classify(
            title = "Kick Off - Tottenham v Brighton",
            description = "Adrian Durham presents live Premier League commentary. Everton v " +
                "Manchester City is on talkSPORT 2. Hull v Leeds is on Talk Radio.",
            genre = "Music & Radio",
            category = "Music & Radio",
            channel = channel("talkSPORT (1080p)", groupTitle = "Sport"),
        )

        listOf(musicAndRadio, talkSport).forEach { classification ->
            assertThat(classification.isSports).isTrue()
            assertThat(classification.isCompetitiveEvent).isFalse()
            assertThat(classification.eventType).isEqualTo(SportsEventType.SPORTS_SHOW)
        }
        assertThat(musicAndRadio.competitors).containsExactly("Everton", "Man City").inOrder()
        assertThat(talkSport.competitors).containsExactly("Tottenham", "Brighton").inOrder()
    }

    @Test
    fun `audit real live sports channels and events stay competitive events`() {
        val floHockey = classify(
            title = "USHL Hockey: Chicago Steel vs Omaha Lancers",
            description = "Watch the Chicago Steel and Omaha Lancers face off in live USHL action.",
            genre = "Sports / Series",
            category = "Sports",
            channel = channel("FloHockey (1080p)", groupTitle = "Sport"),
        )
        val golazo = classify(
            title = "EFL Championship",
            description = "Watch Live on Paramount Plus.",
            genre = "Sports / Series",
            category = "Sports",
            channel = channel("Golazo Network (720p)", groupTitle = "Sport"),
        )
        val cbsGolazo = classify(
            title = "Live: EFL Championship",
            description = "Watch Live on Paramount Plus.",
            genre = "Sports / Soccer",
            category = "Sports",
            channel = channel("CBS Sports Golazo Network (720p)", groupTitle = "Sport"),
        )
        val beIn1 = classify(
            title = "Everton vs Manchester City - English Premier League 2026/2027",
            channel = channel("beIN SPORTS 1", groupTitle = "beIN"),
        )
        val beInXtra = classify(
            title = "Fútbol Ligue 1 — Angers SCO vs. Olympique de Marsella",
            description = "Acción de la jornada 7 de la temporada regular 2026-27 de la Ligue 1. " +
                "Angers SCO se enfrenta a Olympique de Marseille. Desde el estadio Raymond Kopa, " +
                "en Angers, Bretaña.",
            channel = channel("beIN SPORTS XTRA Español", groupTitle = "beIN"),
        )
        val fightBox = classify(
            title = "Kralların Kralı Grand Prix",
            channel = channel("FightBox HD", groupTitle = "Sport"),
        )
        val swerveCombat = classify(
            title = "BKFC Fight Night Hershey: Pague vs. Richman (Prelims)",
            description = "BKFC action gets underway in Hershey, Pennsylvania, in an explosive " +
                "night of bare knuckle boxing!",
            genre = "Sports",
            category = "Sports",
            channel = channel("Swerve Combat", groupTitle = "Sport"),
        )
        val mgg = classify(
            title = "Sim-racing: Gran Turismo World Series",
            description = "Bouclez vos ceintures, les World Series de Gran Turismo reviennent pour " +
                "une nouvelle saison sur MGG TV ! Les meilleurs pilotes du monde se donnent " +
                "rendez-vous pour les 3 étapes de la saison à Milan, Tokyo et Singapour avant de " +
                "se retrouver une nouvelle fois à Tokyo pour la grande finale.",
            genre = "e-sport",
            category = "e-sport",
            channel = channel("MGG TV (720p)", groupTitle = "Sport"),
        )
        val moji = classify(
            title = "Belgium vs Germany : Men's Volleyball Nations League 2026",
            description = "VNL 2026.",
            channel = channel("Moji (480p)", groupTitle = "English"),
        )

        assertThat(floHockey.isCompetitiveEvent).isTrue()
        assertThat(floHockey.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(floHockey.sport).isEqualTo(SportType.HOCKEY)
        assertThat(floHockey.competitors).containsExactly("Chicago Steel", "Omaha Lancers").inOrder()
        assertThat(golazo.isCompetitiveEvent).isTrue()
        assertThat(golazo.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(golazo.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(golazo.league).isEqualTo("EFL Championship")
        assertThat(cbsGolazo.isCompetitiveEvent).isTrue()
        assertThat(cbsGolazo.eventType).isEqualTo(SportsEventType.LIVE_EVENT)
        assertThat(beIn1.isCompetitiveEvent).isTrue()
        assertThat(beIn1.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(beIn1.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(beIn1.league).isEqualTo("Premier League")
        assertThat(beIn1.competitors).containsExactly("Everton", "Manchester City").inOrder()
        assertThat(beInXtra.isCompetitiveEvent).isTrue()
        assertThat(beInXtra.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(beInXtra.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(beInXtra.league).isEqualTo("Ligue 1")
        assertThat(beInXtra.competitors).containsExactly("Angers SCO", "Olympique de Marsella").inOrder()
        assertThat(fightBox.isCompetitiveEvent).isTrue()
        assertThat(fightBox.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(fightBox.sport).isEqualTo(SportType.BOXING)
        assertThat(swerveCombat.isCompetitiveEvent).isTrue()
        assertThat(swerveCombat.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(swerveCombat.sport).isEqualTo(SportType.BOXING)
        assertThat(swerveCombat.competitors).containsExactly("Pague", "Richman").inOrder()
        assertThat(mgg.isCompetitiveEvent).isTrue()
        assertThat(mgg.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(mgg.sport).isEqualTo(SportType.MOTORSPORT)
        assertThat(moji.isCompetitiveEvent).isTrue()
        assertThat(moji.eventType).isEqualTo(SportsEventType.SCHEDULED_EVENT)
        assertThat(moji.sport).isEqualTo(SportType.VOLLEYBALL)
        assertThat(moji.competitors).containsExactly("Belgium", "Germany").inOrder()
    }

    private fun classify(
        title: String,
        description: String = "",
        genre: String? = null,
        category: String? = null,
        channel: Channel = channel("Sports Channel"),
        hasArchive: Boolean = false,
    ): SportsClassification = SportsProgrammeClassifier.classify(
        program = Program(
            channelId = "epg-channel",
            title = title,
            description = description,
            genre = genre,
            category = category,
            hasArchive = hasArchive,
        ),
        channel = channel,
    )

    private fun channel(name: String, groupTitle: String? = null): Channel = Channel(
        id = name.hashCode().toLong(),
        name = name,
        streamUrl = "test://sports/$name",
        providerId = 1L,
        groupTitle = groupTitle,
    )
}
