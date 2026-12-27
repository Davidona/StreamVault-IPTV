package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GuideSearchTermsTest {

    private fun match(query: String, title: String, description: String = "", subtitle: String? = null) =
        GuideSearchTerms.parse(query)?.match(title, subtitle, description)

    @Test
    fun `finds both teams in any order and with other words between them`() {
        assertThat(match("arsenal chelsea", "Premier League: Chelsea v Arsenal")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("Arsenal - Chelsea", "Chelsea v Arsenal")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("arsenal chelsea", "Arsenal v Everton")).isNull()
    }

    @Test
    fun `reports whether the title alone matched`() {
        assertThat(match("chelsea", "Live Football", description = "Arsenal v Chelsea")).isEqualTo(GuideTextMatch.DETAILS)
        assertThat(match("chelsea", "Live Football", subtitle = "Arsenal v Chelsea")).isEqualTo(GuideTextMatch.DETAILS)
        assertThat(match("football chelsea", "Live Football", description = "Arsenal v Chelsea"))
            .isEqualTo(GuideTextMatch.DETAILS)
    }

    @Test
    fun `matches the start of a word, not its middle`() {
        assertThat(match("roma", "AS Roma v Lazio")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("roma", "Aromatherapy")).isNull()
        assertThat(match("roma", "Aromas of Roma")).isEqualTo(GuideTextMatch.TITLE)
    }

    @Test
    fun `ignores accents and case in either direction`() {
        assertThat(match("atletico", "Atlético Madrid")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("BESIKTAS", "Beşiktaş")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("Köln", "1. FC Koln")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("зенит", "ЗЕНИТ - Спартак")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("الاهلي", "الأهلي ضد الزمالك")).isEqualTo(GuideTextMatch.TITLE)
    }

    @Test
    fun `finds Arabic words in every spelling, with or without the article and attached letters`() {
        assertThat(match("الاهلي", "مباراة أهلي جدة")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("اهلي", "الأهلي ضد الزمالك")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("الزمالك الاهلي", "الأهلي والزمالك")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("كتاب", "کتاب")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("مباراه 2", "مباراة ٢")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("٢٤ ساعة", "24 ساعه")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("احمد", "محمد", description = "بطولة أحمد")).isEqualTo(GuideTextMatch.DETAILS)
        assertThat(match("احمد", "محمد")).isNull()
    }

    @Test
    fun `a joiner still ends a word`() {
        assertThat(match("می\u200Cخواهم", "می\u200Cخواهم")).isEqualTo(GuideTextMatch.TITLE)
        assertThat(match("خواهم", "می\u200Cخواهم")).isEqualTo(GuideTextMatch.TITLE)
    }

    @Test
    fun `finds text inside a run of a script written without spaces`() {
        assertThat(match("巨人", "プロ野球巨人対阪神")).isEqualTo(GuideTextMatch.TITLE)
    }

    @Test
    fun `query punctuation never reaches the pattern`() {
        assertThat(GuideSearchTerms.parse("*[]?%_")).isNull()
        val filters = GuideSearchTerms.parse("100% [live]*")!!.filters
        assertThat(filters.map { it.like }).containsExactly("%live%", "%100%")
        assertThat(filters.map { it.glob }).contains("*100*")
    }

    @Test
    fun `a word that is not ASCII is never looked for in ASCII text`() {
        assertThat(GuideSearchTerms.parse("зенит")!!.filters.single().like).isNull()
        assertThat(GuideSearchTerms.parse("Köln")!!.filters.single().like).isEqualTo("%koln%")
    }

    @Test
    fun `spellings next to each other are written as a range`() {
        val glob = GuideSearchTerms.parse("e")!!.filters.single().glob
        assertThat(glob).startsWith("*[Ee")
        assertThat(glob).contains("è-ë")
        assertThat(glob).contains("Ē-ě")
    }
}
