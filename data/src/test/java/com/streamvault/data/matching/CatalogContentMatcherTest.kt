package com.streamvault.data.matching

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CatalogContentMatcherTest {

    private data class Row(val id: Int, val name: String?, val url: String?)

    private fun resolve(candidates: List<Row>, expectedUrl: String?, expectedName: String?): Row? =
        CatalogContentMatcher.resolveUnique(
            candidates = candidates,
            expectedUrl = expectedUrl,
            expectedName = expectedName,
            name = { it.name },
            url = { it.url }
        )

    @Test
    fun `titleKey ignores case diacritics and repeated whitespace`() {
        assertThat(CatalogContentMatcher.titleKey("  Café   DU\tMonde "))
            .isEqualTo(CatalogContentMatcher.titleKey("cafe du monde"))
        assertThat(CatalogContentMatcher.titleKey("Café   DU Monde")).isEqualTo("cafe du monde")
    }

    @Test
    fun `titleKey is null for null blank or mark-only input`() {
        assertThat(CatalogContentMatcher.titleKey(null)).isNull()
        assertThat(CatalogContentMatcher.titleKey("")).isNull()
        assertThat(CatalogContentMatcher.titleKey("   \t ")).isNull()
        // A lone combining accent normalises to nothing.
        assertThat(CatalogContentMatcher.titleKey("́")).isNull()
    }

    @Test
    fun `titleKey keeps non-Latin scripts distinct`() {
        assertThat(CatalogContentMatcher.titleKey("ערוץ 11")).isNotEqualTo(CatalogContentMatcher.titleKey("ערוץ 12"))
        assertThat(CatalogContentMatcher.titleKey("Новости")).isEqualTo("новости")
    }

    @Test
    fun `basicTitleKey only trims and lowercases`() {
        assertThat(CatalogContentMatcher.basicTitleKey("  Café  ")).isEqualTo("café")
        // Unlike titleKey, interior whitespace and diacritics are preserved.
        assertThat(CatalogContentMatcher.basicTitleKey("A  B")).isEqualTo("a  b")
        assertThat(CatalogContentMatcher.basicTitleKey(" ")).isNull()
        assertThat(CatalogContentMatcher.basicTitleKey(null)).isNull()
    }

    @Test
    fun `urlKey is null for blank urls`() {
        assertThat(CatalogContentMatcher.urlKey(null)).isNull()
        assertThat(CatalogContentMatcher.urlKey("   ")).isNull()
    }

    @Test
    fun `urlKey ignores host case default port and fragment`() {
        val canonical = CatalogContentMatcher.urlKey("http://example.com/live/1.ts")
        assertThat(CatalogContentMatcher.urlKey("HTTP://EXAMPLE.com:80/live/1.ts#frag")).isEqualTo(canonical)
        assertThat(CatalogContentMatcher.urlKey("http://example.com:8080/live/1.ts")).isNotEqualTo(canonical)
    }

    @Test
    fun `urlKey tells apart streams picked by a short key or ts value`() {
        val rows = listOf(Row(1, "Sport", "http://a.example/play.php?key=102"))

        assertThat(resolve(rows, "http://a.example/play.php?key=101", "News")).isNull()
        assertThat(CatalogContentMatcher.urlKey("http://a.example/play.php?ts=7"))
            .isNotEqualTo(CatalogContentMatcher.urlKey("http://a.example/play.php?ts=8"))
        // Timestamps still do not count.
        assertThat(CatalogContentMatcher.urlKey("http://a.example/1.ts?ts=1767225600"))
            .isEqualTo(CatalogContentMatcher.urlKey("http://a.example/1.ts?ts=1767229999"))
    }

    @Test
    fun `resolveUnique picks the single url match even when names are ambiguous`() {
        val rows = listOf(
            Row(1, "News", "http://a.example/1.ts"),
            Row(2, "News", "http://a.example/2.ts")
        )

        assertThat(resolve(rows, "http://a.example/2.ts", "News")?.id).isEqualTo(2)
    }

    @Test
    fun `resolveUnique never picks between two url matches and falls through to the title`() {
        val rows = listOf(
            Row(1, "Alpha", "http://a.example/same.ts"),
            Row(2, "Beta", "http://a.example/same.ts")
        )

        // Two rows share the URL, so the URL tier is ambiguous; the title tier is then unique.
        assertThat(resolve(rows, "http://a.example/same.ts", "beta")?.id).isEqualTo(2)
        assertThat(resolve(rows, "http://a.example/same.ts", "Gamma")).isNull()
    }

    @Test
    fun `resolveUnique returns null when both tiers are ambiguous`() {
        val rows = listOf(
            Row(1, "Same", "http://a.example/x.ts"),
            Row(2, "Same", "http://a.example/x.ts")
        )

        assertThat(resolve(rows, "http://a.example/x.ts", "Same")).isNull()
    }

    @Test
    fun `resolveUnique falls back to the title when the url is gone`() {
        val rows = listOf(
            Row(1, "Sports HD", "http://new.example/1.ts"),
            Row(2, "Movies HD", "http://new.example/2.ts")
        )

        assertThat(resolve(rows, "http://old.example/1.ts", "  SPORTS hd ")?.id).isEqualTo(1)
    }

    @Test
    fun `resolveUnique with no url and no name matches nothing`() {
        val rows = listOf(Row(1, null, null), Row(2, "", ""))

        assertThat(resolve(rows, null, null)).isNull()
        assertThat(resolve(rows, "  ", "   ")).isNull()
        assertThat(resolve(emptyList(), "http://a.example/1.ts", "x")).isNull()
    }

    @Test
    fun `resolveUnique honours a custom name key`() {
        val rows = listOf(Row(1, "Café", null), Row(2, "Cafe", null))

        val basic = CatalogContentMatcher.resolveUnique(
            candidates = rows,
            expectedUrl = null,
            expectedName = "cafe",
            name = { it.name },
            url = { it.url },
            nameKey = CatalogContentMatcher::basicTitleKey
        )
        val folded = CatalogContentMatcher.resolveUnique(
            candidates = rows,
            expectedUrl = null,
            expectedName = "cafe",
            name = { it.name },
            url = { it.url }
        )

        assertThat(basic?.id).isEqualTo(2)
        // The diacritic-folding key sees two equal titles and refuses to guess.
        assertThat(folded).isNull()
    }

    @Test
    fun `resolveTitleTieBreak returns the only candidate without consulting tie-breaks`() {
        val only = Row(1, "T", null)

        assertThat(CatalogContentMatcher.resolveTitleTieBreak(listOf(only), emptyList())).isSameInstanceAs(only)
    }

    @Test
    fun `resolveTitleTieBreak narrows in order until one survives`() {
        val rows = listOf(
            Row(1, "Show", "http://x/season1"),
            Row(2, "Show", "http://x/season2"),
            Row(3, "Show", "http://x/season2")
        )

        val resolved = CatalogContentMatcher.resolveTitleTieBreak(
            rows,
            listOf<Pair<String?, (Row) -> String?>>(
                "season2" to { it.url?.substringAfterLast('/') },
                "3" to { it.id.toString() }
            )
        )

        assertThat(resolved?.id).isEqualTo(3)
    }

    @Test
    fun `resolveTitleTieBreak skips blank hints and tie-breaks that match nothing`() {
        val rows = listOf(Row(1, "Show", "a"), Row(2, "Show", "b"))

        val resolved = CatalogContentMatcher.resolveTitleTieBreak(
            rows,
            listOf<Pair<String?, (Row) -> String?>>(
                null to { it.url },
                "  " to { it.url },
                "zzz" to { it.url },
                "B" to { it.url }
            )
        )

        assertThat(resolved?.id).isEqualTo(2)
    }

    @Test
    fun `resolveTitleTieBreak stays ambiguous when tie-breaks cannot separate candidates`() {
        val rows = listOf(Row(1, "Show", "a"), Row(2, "Show", "a"))

        assertThat(
            CatalogContentMatcher.resolveTitleTieBreak(
                rows,
                listOf<Pair<String?, (Row) -> String?>>("a" to { it.url })
            )
        ).isNull()
        assertThat(CatalogContentMatcher.resolveTitleTieBreak(rows, emptyList())).isNull()
        assertThat(CatalogContentMatcher.resolveTitleTieBreak(emptyList<Row>(), emptyList())).isNull()
    }
}
