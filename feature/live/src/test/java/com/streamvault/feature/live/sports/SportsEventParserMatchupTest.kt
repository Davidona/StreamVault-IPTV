package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SportsEventParserMatchupTest {
    @Test
    fun `at and x inside ordinary titles are not fixtures`() {
        listOf(
            "Live at the Masters",
            "Golf at Augusta",
            "Inside Look at Week 5",
            "Tennis x Fitness Special",
        ).forEach { title ->
            assertThat(SportsEventParser.extractMatchup(title)).isNull()
        }
    }

    @Test
    fun `at and x separate competitors when both sides are known teams`() {
        assertThat(SportsEventParser.extractMatchup("Boston Celtics at Miami Heat"))
            .isEqualTo("Boston Celtics" to "Miami Heat")
        assertThat(SportsEventParser.extractMatchup("Brazil x Argentina"))
            .isEqualTo("Brazil" to "Argentina")
    }

    @Test
    fun `at and x separate any competitors when a sports signal is present`() {
        assertThat(SportsEventParser.extractMatchup("Detroit Lions at Chicago Bears", hasSportsSignal = true))
            .isEqualTo("Detroit Lions" to "Chicago Bears")
        assertThat(SportsEventParser.extractMatchup("Ceará x Fortaleza", hasSportsSignal = true))
            .isEqualTo("Ceará" to "Fortaleza")
        assertThat(SportsEventParser.extractMatchup("Live at the Masters", hasSportsSignal = true)).isNull()
        assertThat(SportsEventParser.extractMatchup("Golf at Augusta", hasSportsSignal = true)).isNull()
        assertThat(SportsEventParser.extractMatchup("Detroit Lions at Chicago Bears")).isNull()
    }

    @Test
    fun `at with only one known team is not a fixture`() {
        assertThat(SportsEventParser.extractMatchup("Brazil at Sunrise")).isNull()
    }

    @Test
    fun `vs versus v and at-sign keep working for any competitors`() {
        assertThat(SportsEventParser.extractMatchup("Foo FC vs Bar United")).isEqualTo("Foo FC" to "Bar United")
        assertThat(SportsEventParser.extractMatchup("Alpha versus Beta")).isEqualTo("Alpha" to "Beta")
        assertThat(SportsEventParser.extractMatchup("Alpha v Beta")).isEqualTo("Alpha" to "Beta")
        assertThat(SportsEventParser.extractMatchup("Alpha @ Beta")).isEqualTo("Alpha" to "Beta")
    }

    @Test
    fun `womens and youth sides keep their marker and are not the senior teams`() {
        assertThat(SportsEventParser.extractMatchup("Arsenal (W) vs Chelsea (W)"))
            .isEqualTo("Arsenal (W)" to "Chelsea (W)")
        assertThat(SportsEventParser.extractMatchup("Arsenal vs Chelsea (U21) [HD]"))
            .isEqualTo("Arsenal" to "Chelsea (U21)")
        assertThat(SportsEventParser.extractMatchup("Arsenal vs Chelsea (England)"))
            .isEqualTo("Arsenal" to "Chelsea")
        assertThat(SportsEventParser.canonicalCompetitor("Arsenal (W)"))
            .isEqualTo(SportsEventParser.canonicalCompetitor("Arsenal Women"))
        assertThat(SportsEventParser.canonicalCompetitor("Arsenal (W)")).isNotEqualTo("arsenal")
        assertThat(SportsEventParser.canonicalCompetitor("Chelsea U-21"))
            .isEqualTo(SportsEventParser.canonicalCompetitor("Chelsea (U21)"))
        assertThat(SportsEventParser.canonicalCompetitor("Man Utd (W)")).isEqualTo("manchester united women")
        assertThat(SportsAliasRegistry.aliasesForCanonical("arsenal women")).contains("arsenal w")
    }
}
