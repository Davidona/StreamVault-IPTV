package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test

/**
 * AGENTS.md localization contract for the player module: every default string exists, is non-blank
 * and keeps its format placeholders in every locale the app advertises.
 */
class PlayerStringResourceParityTest {

    private val repositoryRoot: File = findRepositoryRoot()
    private val resourcesRoot = repositoryRoot.resolve("player/src/main/res")
    private val defaultStrings = readStrings(resourcesRoot.resolve("values/strings.xml"))
    private val advertisedLocales = readAdvertisedLocales(repositoryRoot.resolve("app/src/main/res/xml/locales_config.xml"))

    private fun valuesDirectoryFor(languageTag: String): String = when (languageTag) {
        "en" -> "values"
        "zh-TW" -> "values-zh-rTW"
        else -> "values-$languageTag"
    }

    private fun stringsFor(languageTag: String): Map<String, String> {
        val file = resourcesRoot.resolve("${valuesDirectoryFor(languageTag)}/strings.xml")
        assertWithMessage("player strings file for $languageTag").that(file.isFile).isTrue()
        return readStrings(file)
    }

    /** Conversion characters of every format specifier, ignoring argument positions. */
    private fun placeholders(text: String): List<String> =
        Regex("""%(?:\d+\$)?([sdf])""").findAll(text).map { it.groupValues[1] }.sorted().toList()

    @Test
    fun `the player module has default strings and the app advertises locales`() {
        assertThat(defaultStrings).isNotEmpty()
        assertThat(advertisedLocales).contains("en")
        assertThat(advertisedLocales.toSet()).hasSize(advertisedLocales.size)
    }

    @Test
    fun `every advertised locale has a player strings file`() {
        for (locale in advertisedLocales) {
            val file = resourcesRoot.resolve("${valuesDirectoryFor(locale)}/strings.xml")
            assertWithMessage("player strings file for $locale").that(file.isFile).isTrue()
        }
    }

    @Test
    fun `every locale defines every default player string`() {
        for (locale in advertisedLocales) {
            val missing = defaultStrings.keys - stringsFor(locale).keys
            assertWithMessage("player strings missing in $locale").that(missing).isEmpty()
        }
    }

    @Test
    fun `no locale defines a player string the default file lacks`() {
        for (locale in advertisedLocales) {
            val extra = stringsFor(locale).keys - defaultStrings.keys
            assertWithMessage("orphan player strings in $locale").that(extra).isEmpty()
        }
    }

    @Test
    fun `no translation is blank`() {
        for (locale in advertisedLocales) {
            val blank = stringsFor(locale).filterValues { it.isBlank() }.keys
            assertWithMessage("blank player strings in $locale").that(blank).isEmpty()
        }
    }

    @Test
    fun `translations keep the format placeholders of the default string`() {
        for (locale in advertisedLocales) {
            val translated = stringsFor(locale)
            val mismatched = defaultStrings.filter { (name, text) ->
                translated[name]?.let { placeholders(it) != placeholders(text) } ?: false
            }.keys
            assertWithMessage("placeholder mismatch in $locale").that(mismatched).isEmpty()
        }
    }

    @Test
    fun `positional placeholders are used whenever a string has several arguments`() {
        for ((name, text) in defaultStrings) {
            val specifiers = Regex("""%(?:\d+\$)?[sdf]""").findAll(text).map { it.value }.toList()
            if (specifiers.size > 1) {
                assertWithMessage("string $name uses positional arguments")
                    .that(specifiers.all { it.contains('$') })
                    .isTrue()
            }
        }
    }

    private fun findRepositoryRoot(): File {
        val workingDirectory = System.getProperty("user.dir") ?: "."
        var current: File? = File(workingDirectory).absoluteFile
        while (current != null) {
            if (File(current, "app/src/main/res/xml/locales_config.xml").isFile &&
                File(current, "player/src/main/res").isDirectory
            ) {
                return current
            }
            current = current.parentFile
        }
        error("Could not find the repository root from $workingDirectory")
    }

    private fun newDocumentBuilder() = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    }.newDocumentBuilder()

    private fun readStrings(file: File): Map<String, String> {
        val nodes = newDocumentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { index ->
            val node = nodes.item(index)
            val name = node.attributes.getNamedItem("name")?.nodeValue ?: error("String without name in $file")
            name to node.textContent
        }
    }

    private fun readAdvertisedLocales(file: File): List<String> {
        val nodes = newDocumentBuilder().parse(file).getElementsByTagName("locale")
        return (0 until nodes.length).map { index ->
            nodes.item(index).attributes.getNamedItem("android:name")?.nodeValue
                ?: error("Locale entry without android:name in $file")
        }
    }
}
