package com.streamvault.core.ui.localization

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class AppLocaleSupportTest {

    private fun resolveSystem(tag: String): String? =
        matchSupportedLocale(Locale.forLanguageTag(tag))?.toLanguageTag()

    @Test
    fun `norwegian aliases resolve to nb`() {
        assertThat(resolveSystem("no")).isEqualTo("nb")
        assertThat(resolveSystem("no-NO")).isEqualTo("nb")
        assertThat(resolveSystem("nn")).isEqualTo("nb")
        assertThat(resolveSystem("nn-NO")).isEqualTo("nb")
        assertThat(resolveSystem("nb-NO")).isEqualTo("nb")
        assertThat(localeForLanguageTag("no").toLanguageTag()).isEqualTo("nb")
    }

    @Test
    fun `tagalog aliases resolve to fil`() {
        assertThat(resolveSystem("tl")).isEqualTo("fil")
        assertThat(resolveSystem("tl-PH")).isEqualTo("fil")
        assertThat(resolveSystem("fil-PH")).isEqualTo("fil")
        assertThat(localeForLanguageTag("tl").toLanguageTag()).isEqualTo("fil")
    }

    private fun resolve(requested: String, vararg system: String): String =
        resolveSupportedLocale(
            listOf(Locale.forLanguageTag(requested)),
            system.map(Locale::forLanguageTag)
        ).toLanguageTag()

    @Test
    fun `device region and regional preferences are kept`() {
        assertThat(resolve("en-GB", "en-GB")).isEqualTo("en-GB")
        assertThat(resolve("es-MX", "es-MX")).isEqualTo("es-MX")
        assertThat(resolve("en", "fr-FR", "en-AU")).isEqualTo("en-AU")
        assertThat(resolve("ar-EG-u-nu-latn", "ar-EG-u-nu-latn")).isEqualTo("ar-EG-u-nu-latn")
        assertThat(resolve("zh-Hant-HK", "zh-Hant-HK")).isEqualTo("zh-Hant-HK")
        assertThat(resolve("no-NO", "no-NO")).isEqualTo("nb-NO")
    }

    @Test
    fun `region of another language is not borrowed`() {
        assertThat(resolve("de", "en-US")).isEqualTo("de")
        assertThat(resolve("zh", "zh-Hant-TW")).isEqualTo("zh")
        assertThat(resolve("xx", "en-GB")).isEqualTo("en")
    }

    @Test
    fun `serbian latin falls back to croatian and cyrillic stays serbian`() {
        assertThat(resolveSystem("sr-Latn-RS")).isEqualTo("hr")
        assertThat(resolveSystem("sr-Cyrl-RS")).isEqualTo("sr")
        assertThat(resolveSystem("sr-RS")).isEqualTo("sr")
        assertThat(resolve("sr", "sr-Latn-RS")).isEqualTo("sr")
    }

    @Test
    fun `existing aliases and unsupported locales are unchanged`() {
        assertThat(resolveSystem("iw")).isEqualTo("he")
        assertThat(resolveSystem("zh-HK")).isEqualTo("zh-TW")
        assertThat(resolveSystem("xx")).isNull()
    }
}
