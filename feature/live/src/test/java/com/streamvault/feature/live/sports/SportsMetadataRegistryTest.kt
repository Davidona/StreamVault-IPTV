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
            listOf("LNB Pro A") to "LNB Pro A",
        )

        leagueAliases.forEach { (aliases, displayName) ->
            aliases.forEach { alias ->
                val league = SportsLeagueRegistry.detect(alias)
                assertThat(league?.displayName).isEqualTo(displayName)
                assertThat(league?.id).isEqualTo(displayName.lowercase().replace(' ', '-'))
                assertThat(league?.aliases).contains(SportsTextNormalizer.normalize(alias))
            }
        }

        assertThat(SportsLeagueRegistry.detect("UCLUP"))
            .isNull()
        assertThat(SportsLeagueRegistry.detect("EFL"))
            .isNull()
        assertThat(SportsLeagueRegistry.detect("EFL Cup"))
            .isNull()
        assertThat(SportsLeagueRegistry.detect("EPL")?.id)
            .isEqualTo(SportsLeagueRegistry.detect("Premier League")?.id)
    }

    @Test
    fun detectsAlgerianCompetitionsAndNationalTeam() {
        val ligue1Aliases = listOf(
            "Ligue Professionnelle 1", "Ligue 1 Algérie", "Ligue 1 Algeria", "Algerian Ligue 1",
            "Ligue 1 Mobilis", "Ligue 1 Mobilis Algérie", "الرابطة المحترفة الأولى",
        )
        ligue1Aliases.forEach { alias ->
            val league = SportsLeagueRegistry.detect(alias)
            assertThat(league?.displayName).isEqualTo("Ligue Professionnelle 1")
            assertThat(league?.sport).isEqualTo(SportType.FOOTBALL)
            assertThat(league?.aliases).contains(SportsTextNormalizer.normalize(alias))
        }
        assertThat(SportsLeagueRegistry.detect("Ligue 1 Mobilis: CR Témouchent vs USM Alger")?.displayName)
            .isEqualTo("Ligue Professionnelle 1")

        val ligue2Aliases = listOf(
            "Ligue 2 Algérie", "Ligue 2 Algeria", "Ligue 2 Mobilis", "Algerian Ligue 2",
            "Algerian League 2", "الرابطة المحترفة الثانية",
        )
        ligue2Aliases.forEach { alias ->
            val league = SportsLeagueRegistry.detect(alias)
            assertThat(league?.displayName).isEqualTo("Ligue 2 Algérie")
            assertThat(league?.sport).isEqualTo(SportType.FOOTBALL)
        }

        val coupeAliases = listOf("Coupe d'Algérie", "Coupe d'Algerie", "Algerian Cup", "كأس الجزائر")
        coupeAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("Coupe d'Algérie")
        }

        val nationalTeamAliases = listOf(
            "Algeria", "Algérie", "Algerian National Team", "Les Verts", "Équipe d'Algérie",
            "المنتخب الجزائري",
        )
        nationalTeamAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("Algeria")
        }
        assertThat(SportsLeagueRegistry.detect("Algeria vs Zambia")?.displayName).isEqualTo("Algeria")
        assertThat(SportsLeagueRegistry.detect("Algeria vs Zambia")?.sport).isEqualTo(SportType.FOOTBALL)
    }

    @Test
    fun detectsAfricanAndArabCompetitions() {
        val afconAliases = listOf(
            "Africa Cup of Nations", "AFCON", "CAN", "TotalEnergies AFCON",
            "Coupe d'Afrique des Nations", "كأس أمم أفريقيا",
        )
        afconAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("Africa Cup of Nations")
        }
        val afconQualifyingAliases = listOf(
            "AFCON Qualifying", "Africa Cup of Nations Qualifying", "CAN Qualifying",
            "TotalEnergies AFCON Qualifying",
        )
        afconQualifyingAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("AFCON Qualifying")
        }
        assertThat(SportsLeagueRegistry.detect("AFCON Qualifying: Algeria vs Zambia")?.displayName)
            .isEqualTo("AFCON Qualifying")

        val cafChampionsLeagueAliases = listOf(
            "CAF Champions League", "African Champions League", "Ligue des Champions de la CAF",
            "دوري أبطال أفريقيا",
        )
        cafChampionsLeagueAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("CAF Champions League")
        }
        assertThat(
            SportsLeagueRegistry.detect("CAF Champions League: MC Alger vs Club Africain")?.displayName,
        ).isEqualTo("CAF Champions League")

        val cafConfederationAliases = listOf(
            "CAF Confederation Cup", "CAF Confederations Cup", "Coupe de la Confédération",
            "كأس الكونفدرالية الأفريقية",
        )
        cafConfederationAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("CAF Confederation Cup")
        }

        val arabAliases = listOf("Arab Club Champions Cup", "Arab Champions League", "King Salman Club Cup")
        arabAliases.forEach { alias ->
            assertThat(SportsLeagueRegistry.detect(alias)?.displayName).isEqualTo("Arab Club Champions Cup")
        }
    }

    @Test
    fun keepsGenericFrenchLigueAliasesFromMatchingAlgerianCompetitions() {
        assertThat(SportsLeagueRegistry.detect("Ligue 1")?.displayName).isEqualTo("Ligue 1")
        assertThat(SportsLeagueRegistry.detect("Ligue 1: Marseille vs Lyon")?.displayName).isEqualTo("Ligue 1")
        assertThat(SportsLeagueRegistry.detect("Ligue 1 Algérie")?.displayName)
            .isEqualTo("Ligue Professionnelle 1")
        assertThat(SportsLeagueRegistry.detect("Ligue 2")).isNull()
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
}
