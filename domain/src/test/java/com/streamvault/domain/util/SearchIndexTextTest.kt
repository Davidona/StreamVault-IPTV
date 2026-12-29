package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class SearchIndexTextTest {
    private fun assertAllFindEachOther(vararg spellings: String) {
        for (query in spellings) for (title in spellings) {
            assertWithMessage("query <$query> title <$title>").that(SearchIndexText.matches(title, query)).isTrue()
        }
    }

    @Test fun `hamza forms, harakat, tatweel, marks and presentation forms`() = assertAllFindEachOther(
        "احمد", "أحمد", "إحمد", "آحمد", "ٱحمد", "أَحْمَد", "احـــمد", "\u200Fأحمد\u200F", "ﺃﺣﻤﺪ"
    )
    @Test fun `hamza on ya and waw`() { assertAllFindEachOther("رئيس", "رييس"); assertAllFindEachOther("مؤامرة", "موامره") }
    @Test fun `ta marbuta`() = assertAllFindEachOther("ليلة", "ليله", "لَيْلَة")
    @Test fun `alef maqsura`() = assertAllFindEachOther("مصطفى", "مصطفي", "مصطفی")
    @Test fun `persian letters`() = assertAllFindEachOther("كرة", "کرة", "کره")
    @Test fun `digits`() = assertAllFindEachOther("موسم ٢", "موسم 2", "موسم ۲")
    @Test fun `article`() = assertAllFindEachOther("الأهلي", "الاهلى", "اهلي", "أهلي")
    @Test fun `latin, greek, cyrillic, hebrew`() {
        assertAllFindEachOther("Café", "cafe", "CAFÉ"); assertAllFindEachOther("οδός", "ΟΔΟΣ")
        assertAllFindEachOther("Ёлки", "елки"); assertAllFindEachOther("שָׁלוֹם", "שלום")
    }

    @Test fun `an attached letter does not hide the word`() {
        for (title in listOf("والأهلي", "للأهلي", "لأهلي")) assertThat(SearchIndexText.matches(title, "الأهلي")).isTrue()
        assertThat(SearchIndexText.matches("وأحمد", "احمد")).isTrue()
    }

    @Test fun `the article after attached letters does not hide the word`() {
        val titles = mapOf(
            "الأهلي" to listOf(
                "بالأهلي", "كالأهلي", "فالأهلي", "والأهلي", "للأهلي",
                "وبالأهلي", "فبالأهلي", "وكالأهلي", "فكالأهلي", "وللأهلي", "فللأهلي"
            ),
            "العربي" to listOf("مدبلج بالعربي", "مدبلج وبالعربي", "بِالْعَرَبِيّ"),
            // Three letters after the article: the query keeps the article, so both forms must be in the key.
            "الليل" to listOf("بالليل", "وبالليل", "والليل", "لليل", "ولليل"),
            "النيل" to listOf("بالنيل", "للنيل", "وللنيل", "كالنيل"),
            // The word itself starts with the letter that "لل" absorbs.
            "اللعبة" to listOf("للعبة", "باللعبة", "وللعبة"),
            "اللاعبين" to listOf("للاعبين")
        )
        for ((word, attached) in titles) for (title in attached) for (query in listOf(word, word.removePrefix("ال"))) {
            assertWithMessage("query <$query> title <$title>").that(SearchIndexText.matches(title, query)).isTrue()
        }
        // Two letters after the article are only found with it.
        for (title in listOf("بالحب", "والحب", "للحب")) {
            assertWithMessage(title).that(SearchIndexText.matches(title, "الحب")).isTrue()
            assertWithMessage(title).that(SearchIndexText.matches(title, "حب")).isFalse()
        }
        assertThat(SearchIndexText.matches("مدبلج بألمانيا", "ألمانيا")).isTrue()
    }

    @Test fun `and before a word does not hide it`() {
        val found = listOf(
            "توم وجيري" to "جيري", "توم وجيري" to "توم جيري", "ألف ليلة وليلة" to "ليله", "ريا وسكينة" to "سكينه",
            "أحمر وبالون" to "بالون", "دينا وبنت" to "بنت"
        )
        for ((title, query) in found) {
            assertWithMessage("query <$query> title <$title>").that(SearchIndexText.matches(title, query)).isTrue()
        }
        // Accepted: the first letter of a word cannot be told from "and".
        assertThat(SearchIndexText.indexKey("وردة")).isEqualTo("ورده|رده")
        // Too little would be left, or the letter is not wa.
        assertThat(SearchIndexText.indexKey("وعد")).isEqualTo("وعد")
        assertThat(SearchIndexText.indexKey("واحد")).isEqualTo("واحد")
        assertThat(SearchIndexText.matches("لبنان", "بنان")).isFalse()
    }

    @Test fun `half typed words with the article match attached forms`() {
        for (query in listOf("الا", "الاه", "الاهل")) for (title in listOf("بالأهلي", "وبالأهلي", "للأهلي")) {
            assertWithMessage("query <$query> title <$title>").that(SearchIndexText.matches(title, query)).isTrue()
        }
    }

    @Test fun `words that only look like they have an article`() {
        val apart = listOf(
            "بالون" to "ون", "بالون" to "نون", "باليه" to "يه", "والد" to "الد", "والدي" to "دي", "كالي" to "ي",
            "وكالة" to "اله", "وكالات" to "الات", "وكالات" to "آلات", "ولايات" to "آيات", "لالاند" to "اند",
            "فلافل" to "افل", "الله" to "له", "لله" to "له"
        )
        for ((title, query) in apart) {
            assertWithMessage("query <$query> title <$title>").that(SearchIndexText.matches(title, query)).isFalse()
        }
    }

    @Test fun `stored keys`() {
        val keys = mapOf(
            "الأهلي" to "الاهلي|اهلي", "أهلي" to "اهلي", "بالون" to "بالون|الون", "وأحمد" to "واحمد|احمد",
            "بالعربي" to "بالعربي|عربي|العربي", "وبالعربي" to "وبالعربي|عربي|العربي",
            "للأهلي" to "للاهلي|اهلي|الاهلي|لاهلي|اللاهلي", "للحب" to "للحب|الحب|لحب|اللحب", "لبنان" to "لبنان"
        )
        for ((name, key) in keys) assertWithMessage(name).that(SearchIndexText.indexKey(name)).isEqualTo(key)
    }

    @Test fun `mixed arabic and latin, any word order`() {
        assertThat(SearchIndexText.matches("AR | أحمد مكي - Season ٣", "season 3 احمد")).isTrue()
        assertThat(SearchIndexText.matches("AR | أحمد مكي", "احمد lupin")).isFalse()
    }

    @Test fun `different words stay apart`() {
        assertThat(SearchIndexText.matches("محمد", "احمد")).isFalse()
        assertThat(SearchIndexText.matches("الي", "ي")).isFalse()
        assertThat(SearchIndexText.matches("anything", "  ")).isFalse()
    }

    @Test fun `plain ascii keys are the trimmed lowercase name`() =
        assertThat(SearchIndexText.indexKey(" Spider-Man 2 ")).isEqualTo("spider-man 2")
}
