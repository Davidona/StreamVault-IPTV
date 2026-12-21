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

    @Test
    fun `existing aliases and unsupported locales are unchanged`() {
        assertThat(resolveSystem("iw")).isEqualTo("he")
        assertThat(resolveSystem("zh-HK")).isEqualTo("zh-TW")
        assertThat(resolveSystem("xx")).isNull()
    }
}
