package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * Android reads a bare `"` as a quoting mark and drops it from the text. A shown quote must be written `\"`.
 * A value wrapped in quotes as a whole is allowed: that keeps its outer spaces.
 */
class StringResourceQuotingTest {

    @Test
    fun noTranslationLosesItsQuotationMarks() {
        val sourceRoots = listOf("src", "../core", "../feature", "../player/src", "../data/src").map(::File)
        val files = sourceRoots
            .flatMap { root -> root.walkTopDown().onEnter { it.name != "build" }.toList() }
            .filter { it.extension == "xml" && it.parentFile.name.startsWith("values") }
            .filter { "/src/main/res/" in it.invariantSeparatorsPath }
        assertThat(files.size).isGreaterThan(100)

        val damaged = files.flatMap { file ->
            Regex("""<(string|item)\b[^>]*?(?<!/)>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(file.readText())
                .filter { losesQuotes(it.groupValues[2]) }
                .map { "${file.invariantSeparatorsPath}: ${it.value}" }
        }

        assertThat(damaged).isEmpty()
    }

    @Test
    fun theCheckFindsBareQuotes() {
        assertThat(losesQuotes("Group \"%1\$s\" created")).isTrue()
        assertThat(losesQuotes("\"%1\$s\" conflicts with %2\$s")).isTrue()
        assertThat(losesQuotes("Group \\\"%1\$s\\\" created")).isFalse()
        assertThat(losesQuotes("\". \"")).isFalse()
        assertThat(losesQuotes("<xliff:g id=\"name\">%s</xliff:g>")).isFalse()
    }

    private fun losesQuotes(value: String): Boolean {
        // Escaped characters and the quotes of markup attributes are not text.
        val text = value.replace(Regex("""\\.|<[^>]*>|<!\[CDATA\[.*?]]>""", RegexOption.DOT_MATCHES_ALL), "")
        val wrapped = text.length > 1 && text.startsWith('"') && text.endsWith('"') && text.count { it == '"' } == 2
        return '"' in text && !wrapped
    }
}
