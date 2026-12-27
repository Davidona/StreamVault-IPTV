package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SearchTextMatcherTest {
    /** Query to a name it must find. The in-memory search boxes share this one matcher. */
    private val variants = listOf(
        "احمد" to "أحمد حلمي",
        "أحمد" to "احمد حلمي",
        "اسلام" to "قناة إسلام",
        "امال" to "آمال ماهر",
        "شاطئ" to "شاطي",
        "الاهلي" to "الأهلي TV",
        "الاهلي" to "أهلي مصر",
        "اهلي مصري" to "الأهلي المصري",
        "الأهلي المصري" to "اهلي مصري",
        "الاهلي" to "كأس للأهلي",
        "احمد" to "فيلم لأحمد",
        "احمد" to "محمد وأحمد",
        "العربي" to "ناشيونال بالعربي",
        "عربي" to "ناشيونال بالعربي",
        "الاهلي" to "كالأهلي",
        "اهلي" to "فالأهلي",
        "احمد ومحمد" to "أحمد ومحمد",
        "مدرسه" to "مدرسة المشاغبين",
        "مدرسة" to "مدرسه المشاغبين",
        "مصطفي" to "مصطفى",
        "مصطفى" to "مصطفي",
        "محمد" to "مُحَمَّد",
        "مُحَمَّد" to "محمد",
        "العربية" to "العـــربية",
        "العـــربية" to "العربيه",
        "كورة" to "\u06A9ورة",
        "\u06A9ورة" to "كورة",
        "عربي" to "عرب\u06CC",
        "قناة 2" to "قناة ٢",
        "قناة ٢" to "قناة 2",
        "٢" to "MBC 2",
        "2" to "MBC ٢",
        "bein الرياضيه" to "beIN الرياضية 1",
        "οδος" to "ΟΔΌΣ",
        "ελλαδα" to "Ελλάδα",
        "елки" to "Ёлки",
        "ЁЛКИ" to "елки",
        "שלום" to "שָׁלוֹם",
        "ＣＮＮ" to "CNN",
        "é" to "cafe",
        "cafe" to "Café",
    )

    private val unrelated = listOf(
        "احمد" to "محمد",
        "احمد" to "الجزيرة",
        "الاهلي" to "الزمالك",
        "مصري اهلي" to "الأهلي المصري",
        "المصري" to "مصر",
        "елки" to "волки",
        "и" to "й",
        "שלום" to "ישראל",
        "cnn" to "قناة",
        "sky news" to "News Sky",
        "هاشمي" to "الأهلي",
    )

    @Test
    fun variantsMatch() {
        variants.forEach { (query, name) ->
            assertWithMessage("$query finds $name").that(SearchTextMatcher(query).matches(name)).isTrue()
        }
    }

    @Test
    fun phraseMatchesAcrossAParticleBeforeTheArticle() {
        assertThat(SearchTextMatcher("ناشيونال عربي").matches("ناشيونال بالعربي")).isTrue()
        assertThat(SearchTextMatcher("فريق اهلي").matches("فريق كالأهلي")).isTrue()
    }

    @Test
    fun unrelatedNamesDoNotMatch() {
        unrelated.forEach { (query, name) ->
            assertWithMessage("$query finds $name").that(SearchTextMatcher(query).matches(name)).isFalse()
        }
    }

    @Test
    fun asciiResultsAreTheSameAsPlainContains() = runTest {
        val names = listOf("Sky News", "News Sky", "CNN", "cnn HD", "ALAN", "Al Jazeera", "9-1-1", "A&E [HD]", "", " ")
        val queries = listOf("cnn", "CNN ", " hd", "news sky", "sky news", "al", "-1", "&", "[", "|", " ", "zzz")
        queries.forEach { query ->
            assertWithMessage("'$query'").that(SearchableList(names, { it }).filter(query))
                .isEqualTo(names.filter { it.contains(query, ignoreCase = true) })
        }
    }

    @Test
    fun everyResultOfPlainContainsIsKept() {
        (variants + unrelated).flatMap { listOf(it.first, it.second) }.distinct().let { texts ->
            texts.forEach { query ->
                texts.filter { it.contains(query, ignoreCase = true) }.forEach { name ->
                    assertWithMessage("$query finds $name").that(SearchTextMatcher(query).matches(name)).isTrue()
                }
            }
        }
    }

    @Test
    fun queryThatFoldsToNothingIsMatchedAsTyped() {
        listOf("\u0640", "\u064E\u0651", "\u200F").forEach { query ->
            assertThat(SearchTextMatcher(query).matches("محمد")).isFalse()
            assertThat(SearchTextMatcher(query).matches("CNN")).isFalse()
        }
        assertThat(SearchTextMatcher("\u0640").matches("العـربية")).isTrue()
    }

    @Test
    fun listMatchesAnyOfItsTextsAndKeepsTheOrder() = runTest {
        val rows = listOf("أحمد" to null, "CNN" to "احمد", "BBC" to "News")

        assertThat(SearchableList(rows, { it.first }, { it.second }).filter("احمد")).containsExactly(rows[0], rows[1]).inOrder()
    }

    @Test
    fun listFoldsItsTextsOnlyOnce() = runTest {
        var reads = 0
        val list = SearchableList(listOf("أحمد", "محمد"), { reads++; it })
        assertThat(reads).isEqualTo(0)

        list.filter("احمد")
        list.filter("محمد")

        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun listMatchesOneNameOfAnItemNotWordsFromTwo() = runTest {
        val list = SearchableList.ofNames(listOf("C + Action" to "C+ Action", "أهلي" to "مباشر")) { listOf(it.first, it.second) }

        assertThat(list.filter("C+").map { it.first }).containsExactly("C + Action")
        assertThat(list.filter("مباشر").map { it.first }).containsExactly("أهلي")
        assertThat(list.filter("اهلي مباشر")).isEmpty()
    }

    @Test
    fun cancelledSearchStopsBeforeTheEndOfTheList() = runTest {
        var compared = 0
        val names = object : AbstractList<String>() {
            override val size = 100_000
            override fun get(index: Int): String = "Channel".also { compared++ }
        }
        val list = SearchableList(names, { it })
        list.filter("x")
        val fullSearch = compared
        compared = 0

        val search = launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineContext.cancel()
            list.filter("x")
        }
        search.join()

        assertThat(search.isCancelled).isTrue()
        assertThat(compared).isLessThan(fullSearch / 100)
    }
}
