package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test

class EpgSourceDisplayNameTest {
    @Test
    fun `only auto-named playlist guide sources carry a number`() {
        assertThat(playlistEpgSourceNumber("Playlist EPG 1")).isEqualTo(1)
        assertThat(playlistEpgSourceNumber("Playlist EPG 12")).isEqualTo(12)
        assertThat(playlistEpgSourceNumber("Playlist EPGs")).isNull()
        assertThat(playlistEpgSourceNumber("Playlist EPG ")).isNull()
        assertThat(playlistEpgSourceNumber("My Playlist EPG 2")).isNull()
        assertThat(playlistEpgSourceNumber("Sports guide")).isNull()
    }

    @Test
    fun `playlist guide name is translated with the same placeholder in every advertised locale`() {
        val root = repositoryRoot().resolve("feature/settings/src/main/res")
        val english = readStrings(root.resolve("values/strings.xml")).getValue("settings_epg_playlist_source_name")
        assertThat(english).contains("%1\$d")
        val locales = advertisedLocales().filter { it != "en" }
        assertThat(locales).isNotEmpty()
        locales.forEach { locale ->
            val dir = if (locale == "zh-TW") "values-zh-rTW" else "values-$locale"
            val value = readStrings(root.resolve("$dir/strings.xml"))["settings_epg_playlist_source_name"]
            assertWithMessage("settings_epg_playlist_source_name in $locale").that(value).isNotNull()
            assertWithMessage("settings_epg_playlist_source_name in $locale").that(value!!.isNotBlank()).isTrue()
            assertWithMessage("placeholder in $locale").that(value.contains("%1\$d")).isTrue()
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
