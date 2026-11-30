package com.streamvault.core.ui.localization

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test

class EpisodeLabelLocalizationTest {
    @Test
    fun `episode label is translated with the same placeholder in every advertised locale`() {
        val root = repositoryRoot().resolve("core/ui/src/main/res")
        val english = readStrings(root.resolve("values/strings.xml")).getValue("episode_number_label")
        assertThat(english).contains("%1\$d")
        val locales = advertisedLocales().filter { it != "en" }
        assertThat(locales).isNotEmpty()
        locales.forEach { locale ->
            val dir = if (locale == "zh-TW") "values-zh-rTW" else "values-$locale"
            val value = readStrings(root.resolve("$dir/strings.xml"))["episode_number_label"]
            assertWithMessage("episode_number_label in $locale").that(value).isNotNull()
            assertWithMessage("episode_number_label in $locale").that(value!!.isNotBlank()).isTrue()
            assertWithMessage("episode_number_label placeholder in $locale").that(value.contains("%1\$d")).isTrue()
        }
    }

    private fun repositoryRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "app/src/main/res/xml/locales_config.xml").isFile) return current
            current = current.parentFile
        }
        error("repository root not found")
    }

    private fun documentBuilder() = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder()

    private fun readStrings(file: File): Map<String, String> {
        val nodes = documentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val node = nodes.item(i)
            node.attributes.getNamedItem("name").nodeValue to node.textContent
        }
    }

    private fun advertisedLocales(): List<String> {
        val nodes = documentBuilder().parse(repositoryRoot().resolve("app/src/main/res/xml/locales_config.xml"))
            .getElementsByTagName("locale")
        return (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("android:name").nodeValue }
    }
}
