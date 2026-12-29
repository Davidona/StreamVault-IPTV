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
    fun `screenshot cases keep non-football competitions out of football and UEFA Champions League`() {
        val ehf = classify(
            title = "EHF Men's Champions League: Aalborg Håndbold vs Orlen Wisła Płock (2 december 2026)",
            category = "Sports Series",
            channel = channel("Pluto TV Handball"),
        )
        assertThat(ehf.isCompetitiveEvent).isTrue()
        assertThat(ehf.sport).isEqualTo(SportType.HANDBALL)
        assertThat(ehf.league).isEqualTo("EHF Men's Champions League")

        val ehfWithHandballClub = classify(
            title = "EHF Men's Champions League: Paris Saint-Germain Handball vs One Veszprém HC (10 december 2026)",
            category = "Sports Series",
            channel = channel("Pluto TV Handball"),
        )
        assertThat(ehfWithHandballClub.sport).isEqualTo(SportType.HANDBALL)
        assertThat(ehfWithHandballClub.league).isEqualTo("EHF Men's Champions League")

        val strongman = classify(
            title = "Kraftsport: Strongman Champions League",
            category = "Kraftsport",
            channel = channel("More Than Sports TV"),
        )
        assertThat(strongman.sport).isEqualTo(SportType.OTHER)
        assertThat(strongman.league).isEqualTo("Strongman Champions League")

        val strongmanFinals = classify(
            title = "SCL 2017 Strongman Champions League Mexico World Finals",
            category = "Kraftsport",
            channel = channel("More Than Sports TV"),
        )
        assertThat(strongmanFinals.sport).isEqualTo(SportType.OTHER)
        assertThat(strongmanFinals.league).isEqualTo("Strongman Champions League")
    }

    @Test
    fun `qualified non-football aliases win over generic football league names`() {
        val cev = classify(
            title = "CEV Champions League Volley: Trentino vs Jastrzębski Węgiel",
            category = "Sports",
        )
        assertThat(cev.sport).isEqualTo(SportType.VOLLEYBALL)
        assertThat(cev.league).isEqualTo("CEV Champions League Volley")

        val darts = classify(
            title = "Premier League Darts: Luke Littler vs Luke Humphries",
            category = "Sports",
            channel = channel("Sky Sports"),
        )
        assertThat(darts.sport).isEqualTo(SportType.DARTS)
        assertThat(darts.league).isEqualTo("Premier League Darts")

        val cricket = classify(
            title = "Live - Indian Street Premier League T10 Cricket",
            category = "Cricket",
            channel = channel("Star Sports Khel"),
        )
        assertThat(cricket.sport).isEqualTo(SportType.CRICKET)
        assertThat(cricket.league).isEqualTo("Indian Street Premier League")

        val handball = classify(
            title = "Ligue 1 Handball: Paris Saint-Germain vs Nantes",
            category = "Sports",
            channel = channel("beIN Sports"),
        )
        assertThat(handball.sport).isEqualTo(SportType.HANDBALL)
        assertThat(handball.league).isNotEqualTo("Ligue 1")
        assertThat(handball.leagueInfo?.sport).isEqualTo(SportType.HANDBALL)

        val volleyball = classify(
            title = "Serie A Volleyball: Perugia vs Trentino",
            category = "Sports",
        )
        assertThat(volleyball.sport).isEqualTo(SportType.VOLLEYBALL)
        assertThat(volleyball.league).isNotEqualTo("Serie A")
        assertThat(volleyball.leagueInfo?.sport).isNotEqualTo(SportType.FOOTBALL)

        val bundesligaHandball = classify(
            title = "Handball-Bundesliga: THW Kiel vs SG Flensburg-Handewitt",
            category = "Sports",
        )
        assertThat(bundesligaHandball.sport).isEqualTo(SportType.HANDBALL)
        assertThat(bundesligaHandball.league).isEqualTo("Handball-Bundesliga")

        val secondBundesliga = classify(
            title = "2. Bundesliga: Schalke 04 vs Hertha BSC",
            category = "Sports",
        )
        assertThat(secondBundesliga.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(secondBundesliga.league).isEqualTo("2. Bundesliga")
    }

    @Test
    fun `regional premier leagues and women's competitions keep their identity`() {
        val egyptian = classify(
            title = "Egyptian Premier League",
            category = "Football",
            channel = channel("Jordan Sport"),
        )
        assertThat(egyptian.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(egyptian.league).isEqualTo("Egyptian Premier League")

        val scottish = classify(
            title = "Live: Scottish Premier League Soccer",
            category = "Sports Soccer",
            channel = channel("CBS Sports Golazo Network"),
        )
        assertThat(scottish.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(scottish.league).isEqualTo("Scottish Premiership")

        val wsl = classify(
            title = "Barclays Women's Super League: Arsenal vs Chelsea",
            category = "Football",
            channel = channel("Sky Sports"),
        )
        assertThat(wsl.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(wsl.league).isEqualTo("Women's Super League")

        val wslShort = classify(
            title = "WSL: Arsenal vs Chelsea",
            category = "Football",
            channel = channel("Sky Sports"),
        )
        assertThat(wslShort.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(wslShort.league).isEqualTo("Women's Super League")

        val surfing = classify(
            title = "World Surf League 2026 - Pro Portugal (Direto)",
            channel = channel("Sports Channel"),
        )
        assertThat(surfing.sport).isEqualTo(SportType.OTHER)
        assertThat(surfing.league).isEqualTo("World Surf League")

        val serieAWomen = classify(
            title = "Football: Serie A Women's Cup",
            category = "Sports",
        )
        assertThat(serieAWomen.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(serieAWomen.league).isEqualTo("Serie A Women")

        val algerian = classify(
            title = "Ligue 1 Mobilis: CR Témouchent vs USM Alger",
            category = "Football",
        )
        assertThat(algerian.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(algerian.league).isEqualTo("Ligue Professionnelle 1")

        val french = classify(
            title = "Ligue 1 McDonald's: Paris Saint-Germain vs Olympique de Marseille",
            category = "Football",
        )
        assertThat(french.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(french.league).isEqualTo("Ligue 1")

        val tunisian = classify(
            title = "Ligue 1 Tunisie: Espérance vs Étoile du Sahel",
            category = "Football",
        )
        assertThat(tunisian.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(tunisian.league).isEqualTo("Tunisian Ligue Professionnelle 1")

        val caf = classify(
            title = "CAF Champions League: MC Alger vs Club Africain",
            category = "Football",
        )
        assertThat(caf.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(caf.league).isEqualTo("CAF Champions League")

        val uefaWomen = classify(
            title = "UEFA Women's Champions League: Barcelona vs Lyon",
            category = "Football",
        )
        assertThat(uefaWomen.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(uefaWomen.league).isEqualTo("UEFA Women's Champions League")
    }

    @Test
    fun `college football and provider league hints resolve American football`() {
        val college = classify(
            title = "College Football",
            category = "Sports",
            channel = channel("ESPN (United States) (1080p)"),
        )
        assertThat(college.sport).isEqualTo(SportType.AMERICAN_FOOTBALL)
        assertThat(college.league).isEqualTo("College Football")

        val college150 = classify(
            title = "College Football 150: The American Game",
            category = "Series Football",
            channel = channel("ESPNU HD (720p)"),
        )
        assertThat(college150.sport).isEqualTo(SportType.AMERICAN_FOOTBALL)
        assertThat(college150.league).isEqualTo("College Football")

        assertThat(SportsProgrammeClassifier.sportForProvider("football", "EHF Men's Champions League"))
            .isEqualTo(SportType.HANDBALL)
        assertThat(SportsProgrammeClassifier.sportForProvider("football", "Premier League Darts"))
            .isEqualTo(SportType.DARTS)
    }

    @Test
    fun `lexical league-like phrases in entertainment and anime are not sports`() {
        val french = classify(
            title = "Cette arnaqueuse en série a ruiné leur vie !",
            category = "Entertainment",
            channel = channel("Crimes Enquêtes Faits Divers", groupTitle = "French"),
        )
        assertThat(french.sport).isEqualTo(SportType.UNKNOWN)
        assertThat(french.league).isNull()
        assertThat(french.isSports).isFalse()

        val anime = classify(
            title = "Detective Conan: La vida en peligro por una reaparición. La Liga Juvenil de Detectives en La Gruta",
            category = "Anime",
            channel = channel("Detective Conan", groupTitle = "Anime"),
        )
        assertThat(anime.sport).isEqualTo(SportType.UNKNOWN)
        assertThat(anime.league).isNull()
        assertThat(anime.isSports).isFalse()

        val can = classify(
            title = "You can watch this movie tonight",
            category = "Entertainment",
            channel = channel("Movies", groupTitle = "Entertainment"),
        )
        assertThat(can.sport).isEqualTo(SportType.UNKNOWN)
        assertThat(can.league).isNull()

        val afcon = classify(
            title = "CAN 2025: Algeria vs Zambia",
            category = "Football",
            channel = channel("beIN Sports"),
        )
        assertThat(afcon.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(afcon.league).isEqualTo("Africa Cup of Nations")
    }

    @Test
    fun `entertainment show mentioning UFC only in description is not a sports event`() {
        val snackWars = classify(
            title = "Snack Wars - S0 E35",
            description = "UFC Star Alexander Volkanovski joins us for Snack Wars: UK v Australia.",
            category = "Entertainment",
            channel = channel("LADbible", groupTitle = "English"),
        )

        assertThat(snackWars.isSports).isFalse()
        assertThat(snackWars.isCompetitiveEvent).isFalse()
        assertThat(snackWars.sport).isEqualTo(SportType.UNKNOWN)
        assertThat(snackWars.league).isNull()
        assertThat(snackWars.competitors).isEmpty()
        assertThat(snackWars.displayTitle).isEqualTo("Snack Wars - S0 E35")
    }

    @Test
    fun `expanded registry cases classify with the right sport and canonical league`() {
        val legaBasket = classify(
            title = "Lega Basket Serie A: Olimpia Milano vs Virtus Bologna",
            category = "Sports",
            channel = channel("Sky Sports"),
        )
        assertThat(legaBasket.sport).isEqualTo(SportType.BASKETBALL)
        assertThat(legaBasket.league).isEqualTo("Lega Basket Serie A")

        val spfl = classify(
            title = "SPFL PREMIERSHIP - Scottish Premiership - Celtic v Aberdeen - 12 Nov 2023",
            category = "Sports",
            channel = channel("Sky Sports"),
        )
        assertThat(spfl.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(spfl.league).isEqualTo("Scottish Premiership")

        val botola = classify(
            title = "Botola Pro: Raja Casablanca vs Wydad AC",
            category = "Football",
        )
        assertThat(botola.sport).isEqualTo(SportType.FOOTBALL)
        assertThat(botola.league).isEqualTo("Botola Pro")

        val lnb = classify(
            title = "LNB Pro A: Monaco vs ASVEL",
            category = "Basketball",
        )
        assertThat(lnb.sport).isEqualTo(SportType.BASKETBALL)
        assertThat(lnb.league).isEqualTo("LNB Élite")

        val usOpenTennis = classify(
            title = "US Open Tennis: Alcaraz vs Sinner",
            category = "Tennis",
            channel = channel("Tennis Channel"),
        )
        assertThat(usOpenTennis.sport).isEqualTo(SportType.TENNIS)
        assertThat(usOpenTennis.league).isEqualTo("US Open (Tennis)")

        val usOpenGolf = classify(
            title = "US Open Golf: Round 1",
            category = "Golf",
            channel = channel("Golf Channel"),
        )
        assertThat(usOpenGolf.sport).isEqualTo(SportType.GOLF)
        assertThat(usOpenGolf.league).isEqualTo("US Open (Golf)")

        val usOpenBare = classify(
            title = "US Open",
            category = "Entertainment",
        )
        assertThat(usOpenBare.sport).isEqualTo(SportType.UNKNOWN)
        assertThat(usOpenBare.league).isNull()
        assertThat(usOpenBare.isSports).isFalse()
    }

    @Test
    fun `football filter returns only football events after classification`() {
        val inputs = listOf(
            classify("EHF Men's Champions League: Aalborg Håndbold vs Orlen Wisła Płock", category = "Sports Series") to "EHF Men's Champions League handball",
            classify("Serie A Volleyball: Perugia vs Trentino", category = "Sports") to "Serie A Volleyball",
            classify("Ligue 1 McDonald's: Paris Saint-Germain vs Olympique de Marseille", category = "Football") to "Ligue 1 football",
            classify("College Football", category = "Sports", channel = channel("ESPN")) to "College Football",
            classify("Formula 1 Japanese Grand Prix Qualifying", category = "Motorsport") to "Formula 1",
            classify("Premier League Darts: Luke Littler vs Luke Humphries", category = "Sports") to "Premier League Darts",
            classify("Live - Indian Street Premier League T10 Cricket", category = "Cricket") to "Indian Street Premier League T10 Cricket",
            classify("Premier League: Arsenal vs Liverpool", category = "Football") to "Premier League Arsenal vs Liverpool",
        )
        val start = 1_800_000_000_000L
        val events = inputs.mapIndexed { index, (classification, title) ->
            SportsEvent(
                id = "event-$index",
                title = title,
                league = classification.league,
                categoryLabel = classification.categoryLabel,
                description = "",
                sport = classification.sport,
                startTime = start,
                endTime = start + 7_200_000L,
                broadcasts = emptyList(),
                confidence = classification.confidence,
                competitors = emptyList(),
                session = classification.session,
                eventType = SportsEventType.LIVE_EVENT,
                rawProgrammeRefs = emptyList(),
                leagueInfo = classification.leagueInfo,
            )
        }

        val footballEvents = events.filter { it.matches(SportsSportFilter.FOOTBALL) }
        assertThat(footballEvents.map(SportsEvent::title))
            .containsExactly("Ligue 1 football", "Premier League Arsenal vs Liverpool").inOrder()
        assertThat(footballEvents.all { it.sport == SportType.FOOTBALL }).isTrue()

        val discoveredFootball = events.filter {
            it.matchesDiscovery(SportsHubUiState(selectedSportFilter = SportsSportFilter.FOOTBALL))
        }
        assertThat(discoveredFootball.map(SportsEvent::title))
            .containsExactly("Ligue 1 football", "Premier League Arsenal vs Liverpool").inOrder()
        assertThat(discoveredFootball.none { it.matches(SportsSportFilter.OTHER) }).isTrue()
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
        groupTitle = groupTitle,
        streamUrl = "test://sports/$name",
        providerId = 1L,
    )
}
