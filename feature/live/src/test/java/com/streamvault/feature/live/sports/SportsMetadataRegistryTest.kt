package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SportsMetadataRegistryTest {
    @Test
    fun normalizesUnicodeAndPunctuationForSearch() {
        assertThat(SportsTextNormalizer.normalize("Bayern München & Atlético"))
            .isEqualTo("bayern munchen atletico")
        assertThat(SportsTextNormalizer.normalize("F1: Japanese GP — Qualifying"))
            .isEqualTo("f1 japanese gp qualifying")
    }

    @Test
    fun mapsKnownTeamAliasesToCanonicalNames() {
        val aliases = listOf(
            "Manchester United" to listOf("Manchester United", "Man Utd", "MUFC"),
            "Barcelona" to listOf("FC Barcelona", "Barcelona", "Barça"),
            "Bayern Munich" to listOf("Bayern München", "Bayern Munich"),
            "Borussia Dortmund" to listOf("Borussia Dortmund", "BVB"),
            "Bournemouth" to listOf("AFC Bournemouth", "Bournemouth"),
            "Inter Milan" to listOf("FC Internazionale Milano", "Inter Milan"),
            "Wolverhampton Wanderers" to listOf("Wolves", "Wolverhampton Wanderers FC"),
        )

        aliases.forEach { (canonical, names) ->
            names.forEach { name ->
                assertThat(SportsAliasRegistry.normalizeTeamName(name))
                    .isEqualTo(canonical.lowercase())
            }
        }
    }

    @Test
    fun keepsDistinctTeamsSeparateWhenNamesAreSimilar() {
        assertThat(SportsAliasRegistry.normalizeTeamName("Inter Miami"))
            .isNotEqualTo(SportsAliasRegistry.normalizeTeamName("Inter Milan"))
        assertThat(SportsAliasRegistry.normalizeTeamName("Manchester United Fans"))
            .isNotEqualTo(SportsAliasRegistry.normalizeTeamName("Manchester United"))
    }

    @Test
    fun recognizesLeagueAliasesWithoutMatchingInsideLargerWords() {
        val leagueAliases = listOf(
            listOf("Premier League", "EPL") to "Premier League",
            listOf(
                "EFL Championship", "English Football League Championship", "Sky Bet Championship",
                "EFL English Football League SkyBet Championship",
            ) to "EFL Championship",
            listOf("Champions League", "UCL") to "UEFA Champions League",
            listOf("Formula 1", "Formula One", "F1") to "Formula 1",
            listOf("LNB Pro A", "LNB Élite", "Betclic Élite") to "LNB Élite",
        )

        leagueAliases.forEach { (aliases, displayName) ->
            aliases.forEach { alias ->
                val league = SportsLeagueRegistry.detect(alias)
                assertThat(league?.displayName).isEqualTo(displayName)
                assertThat(league?.id)
                    .isEqualTo(SportsTextNormalizer.normalize(displayName).replace(' ', '-'))
                assertThat(league?.aliases).contains(SportsTextNormalizer.normalize(alias))
            }
        }

        assertThat(SportsLeagueRegistry.detect("UCLUP"))
            .isNull()
        assertThat(SportsLeagueRegistry.detect("EFL"))
            .isNull()
        assertThat(SportsLeagueRegistry.detect("EFL Cup")?.displayName)
            .isEqualTo("EFL Cup")
        assertThat(SportsLeagueRegistry.detect("EFL Cup")?.sport)
            .isEqualTo(SportType.FOOTBALL)
        assertThat(SportsLeagueRegistry.detect("EPL")?.id)
            .isEqualTo(SportsLeagueRegistry.detect("Premier League")?.id)
    }

    @Test
    fun detectsBrazilianCompetitionsBeforeShorterEuropeanAliases() {
        assertThat(SportsLeagueRegistry.detect("Brasileirão Série A")?.displayName)
            .isEqualTo("Brasileirão Série A")
        assertThat(SportsLeagueRegistry.detect("a Série A do futebol masculino brasileiro")?.displayName)
            .isEqualTo("Brasileirão Série A")
        assertThat(SportsLeagueRegistry.detect("Campeonato Brasileiro, Série B")?.displayName)
            .isEqualTo("Brasileirão Série B")
        assertThat(SportsLeagueRegistry.detect("Brasileirão Série B")?.displayName)
            .isEqualTo("Brasileirão Série B")
        assertThat(SportsLeagueRegistry.detect("Semifinal da Libertadores")?.displayName)
            .isEqualTo("Copa Libertadores")
        assertThat(SportsLeagueRegistry.detect("Copa Sul-Americana")?.displayName)
            .isEqualTo("Copa Sul-Americana")
        assertThat(SportsLeagueRegistry.detect("Serie A, primeira divisão da Itália")?.displayName)
            .isEqualTo("Serie A")
    }

    @Test
    fun resolvesQualifiedAliasesBeforeGenericFootballLeagues() {
        assertThat(SportsLeagueRegistry.detect("Champions League")?.displayName)
            .isEqualTo("UEFA Champions League")
        assertThat(SportsLeagueRegistry.detect("CAF Champions League")?.displayName)
            .isEqualTo("CAF Champions League")
        assertThat(SportsLeagueRegistry.detect("EHF Men's Champions League")?.displayName)
            .isEqualTo("EHF Men's Champions League")
        assertThat(SportsLeagueRegistry.detect("CEV Champions League Volley")?.displayName)
            .isEqualTo("CEV Champions League Volley")
        assertThat(SportsLeagueRegistry.detect("Strongman Champions League")?.displayName)
            .isEqualTo("Strongman Champions League")
        assertThat(SportsLeagueRegistry.detect("Scottish Premier League")?.displayName)
            .isEqualTo("Scottish Premiership")
        assertThat(SportsLeagueRegistry.detect("Egyptian Premier League")?.displayName)
            .isEqualTo("Egyptian Premier League")
        assertThat(SportsLeagueRegistry.detect("Premier League Darts")?.displayName)
            .isEqualTo("Premier League Darts")
        assertThat(SportsLeagueRegistry.detect("Indian Street Premier League")?.displayName)
            .isEqualTo("Indian Street Premier League")
        assertThat(SportsLeagueRegistry.detect("Ligue 1 Handball")?.displayName)
            .isEqualTo("Liqui Moly StarLigue")
        assertThat(SportsLeagueRegistry.detect("2. Bundesliga")?.displayName)
            .isEqualTo("2. Bundesliga")
        assertThat(SportsLeagueRegistry.detect("Handball-Bundesliga")?.displayName)
            .isEqualTo("Handball-Bundesliga")
        assertThat(SportsLeagueRegistry.detect("Ligue 1 Mobilis")?.displayName)
            .isEqualTo("Ligue Professionnelle 1")
        assertThat(SportsLeagueRegistry.detect("Ligue 1")?.displayName)
            .isEqualTo("Ligue 1")
    }

    @Test
    fun sportAndContextAwareMatchingDisambiguatesSharedAliases() {
        assertThat(SportsLeagueRegistry.detect("Serie A")?.displayName).isEqualTo("Serie A")
        assertThat(SportsLeagueRegistry.detect("Ligue 1")?.displayName).isEqualTo("Ligue 1")
        assertThat(SportsLeagueRegistry.detect("Bundesliga")?.displayName).isEqualTo("Bundesliga")
        assertThat(SportsLeagueRegistry.detect("Premier League")?.displayName).isEqualTo("Premier League")

        assertThat(
            SportsLeagueRegistry.detectNormalized("serie a", SportType.BASKETBALL, allowAmbiguous = true)?.displayName,
        ).isEqualTo("Lega Basket Serie A")
        assertThat(
            SportsLeagueRegistry.detectNormalized("bundesliga", SportType.HANDBALL, allowAmbiguous = true)?.displayName,
        ).isEqualTo("Handball-Bundesliga")
        assertThat(
            SportsLeagueRegistry.detectNormalized("premier league", SportType.DARTS, allowAmbiguous = true)?.displayName,
        ).isEqualTo("Premier League Darts")
        assertThat(
            SportsLeagueRegistry.detectNormalized("champions league", SportType.HANDBALL, allowAmbiguous = true)?.displayName,
        ).isEqualTo("EHF Men's Champions League")
        assertThat(
            SportsLeagueRegistry.detectNormalized("wsl", SportType.FOOTBALL, allowAmbiguous = true)?.displayName,
        ).isEqualTo("Women's Super League")
        assertThat(
            SportsLeagueRegistry.detectNormalized("wsl", SportType.OTHER, allowAmbiguous = true)?.displayName,
        ).isEqualTo("World Surf League")
        assertThat(
            SportsLeagueRegistry.detectNormalized("serie a", SportType.FOOTBALL, allowAmbiguous = false),
        ).isNull()
        assertThat(
            SportsLeagueRegistry.detectNormalized("world cup", SportType.UNKNOWN, allowAmbiguous = true),
        ).isNull()
    }

    @Test
    fun expandsCoverageForMajorWorldwideCompetitionsAndNewSports() {
        val expected = mapOf(
            "Coupe d'Algérie" to ("Coupe d'Algérie" to SportType.FOOTBALL),
            "Ligue 2 Mobilis" to ("Ligue 2 Algérie" to SportType.FOOTBALL),
            "Ligue Professionnelle 1 Algérie" to ("Ligue Professionnelle 1" to SportType.FOOTBALL),
            "CAF Confederation Cup" to ("CAF Confederation Cup" to SportType.FOOTBALL),
            "Botola Pro" to ("Botola Pro" to SportType.FOOTBALL),
            "Saudi Pro League" to ("Saudi Pro League" to SportType.FOOTBALL),
            "UEFA Euro" to ("UEFA European Championship" to SportType.FOOTBALL),
            "UEFA Nations League" to ("UEFA Nations League" to SportType.FOOTBALL),
            "FIFA World Cup" to ("FIFA World Cup" to SportType.FOOTBALL),
            "Copa América" to ("Copa América" to SportType.FOOTBALL),
            "Liga MX" to ("Liga MX" to SportType.FOOTBALL),
            "Ligue 2 BKT" to ("Ligue 2" to SportType.FOOTBALL),
            "J1 League" to ("J1 League" to SportType.FOOTBALL),
            "K League 1" to ("K League 1" to SportType.FOOTBALL),
            "Chinese Super League" to ("Chinese Super League" to SportType.FOOTBALL),
            "Major League Soccer" to ("Major League Soccer" to SportType.FOOTBALL),
            "Copa Libertadores" to ("Copa Libertadores" to SportType.FOOTBALL),
            "A-League" to ("A-League Men" to SportType.FOOTBALL),
            "Basketball Bundesliga" to ("Basketball Bundesliga" to SportType.BASKETBALL),
            "NCAA Basketball" to ("NCAA Men's Basketball" to SportType.BASKETBALL),
            "Liga ACB" to ("Liga ACB" to SportType.BASKETBALL),
            "EuroBasket" to ("EuroBasket" to SportType.BASKETBALL),
            "Basketball Champions League" to ("Basketball Champions League" to SportType.BASKETBALL),
            "EHF European League" to ("EHF European League" to SportType.HANDBALL),
            "EHF Women's Champions League" to ("EHF Women's Champions League" to SportType.HANDBALL),
            "IHF World Championship" to ("IHF Men's World Championship" to SportType.HANDBALL),
            "SuperLega" to ("SuperLega" to SportType.VOLLEYBALL),
            "Serie A1 Volley Femminile" to ("Serie A1 Women Volleyball" to SportType.VOLLEYBALL),
            "PlusLiga" to ("PlusLiga" to SportType.VOLLEYBALL),
            "Roland-Garros" to ("French Open (Roland-Garros)" to SportType.TENNIS),
            "Australian Open Tennis" to ("Australian Open (Tennis)" to SportType.TENNIS),
            "US Open Tennis" to ("US Open (Tennis)" to SportType.TENNIS),
            "US Open Golf" to ("US Open (Golf)" to SportType.GOLF),
            "Wimbledon" to ("Wimbledon" to SportType.TENNIS),
            "Formula 2" to ("Formula 2" to SportType.MOTORSPORT),
            "IndyCar" to ("IndyCar" to SportType.MOTORSPORT),
            "World Rally Championship" to ("World Rally Championship" to SportType.MOTORSPORT),
            "Tour de France" to ("Tour de France" to SportType.CYCLING),
            "Giro d'Italia" to ("Giro d'Italia" to SportType.CYCLING),
            "Vuelta a España" to ("Vuelta a España" to SportType.CYCLING),
            "The Ashes" to ("The Ashes" to SportType.CRICKET),
            "Big Bash League" to ("Big Bash League" to SportType.CRICKET),
            "Rugby World Cup" to ("Rugby World Cup" to SportType.RUGBY),
            "Top 14" to ("Top 14" to SportType.RUGBY),
            "The Masters" to ("The Masters" to SportType.GOLF),
            "Ryder Cup" to ("Ryder Cup" to SportType.GOLF),
            "World Snooker Championship" to ("World Snooker Championship" to SportType.SNOOKER),
            "One Championship" to ("ONE Championship" to SportType.MMA),
            "Premier Padel" to ("Premier Padel" to SportType.OTHER),
        )
        expected.forEach { (alias, expectation) ->
            val league = SportsLeagueRegistry.detect(alias)
            assertThat(league?.displayName).isEqualTo(expectation.first)
            assertThat(league?.sport).isEqualTo(expectation.second)
        }
        assertThat(SportsLeagueRegistry.detect("LNB Pro A")?.displayName).isEqualTo("LNB Élite")
        assertThat(SportsLeagueRegistry.detect("LNB Pro A")?.sport).isEqualTo(SportType.BASKETBALL)
        assertThat(SportsLeagueRegistry.detect("Scottish Premier League")?.displayName)
            .isEqualTo("Scottish Premiership")
        assertThat(SportsLeagueRegistry.detect("Russian Premier League")?.displayName)
            .isEqualTo("Russian Premier League")
        assertThat(SportsLeagueRegistry.detect("UEFA Champions League")?.displayName)
            .isEqualTo("UEFA Champions League")
    }
}
