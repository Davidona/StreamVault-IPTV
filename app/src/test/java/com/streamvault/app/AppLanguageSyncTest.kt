package com.streamvault.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppLanguageSyncTest {

    private var androidTags = ""
    private var lastSynced: String? = null
    private val writes = mutableListOf<String>()

    private val sync = AppLanguageSync(
        framework = object : FrameworkLanguage {
            override fun read() = androidTags
            override fun write(languageTag: String) {
                writes += languageTag
                androidTags = languageTag
            }
        },
        readLastSynced = { lastSynced },
        writeLastSynced = { lastSynced = it }
    )

    @Test
    fun `language stored by an older version is handed to Android`() {
        assertThat(sync.reconcile("de")).isNull()
        assertThat(androidTags).isEqualTo("de")
    }

    @Test
    fun `first run adopts the language chosen in Android settings`() {
        androidTags = "fr-FR"

        assertThat(sync.reconcile("system")).isEqualTo("fr")
        assertThat(writes).isEmpty()
    }

    @Test
    fun `a later change in Android settings replaces the in-app language`() {
        sync.reconcile("de")
        androidTags = "fr"

        assertThat(sync.reconcile("de")).isEqualTo("fr")
        assertThat(sync.reconcile("fr")).isNull()
        assertThat(writes).containsExactly("de")
    }

    @Test
    fun `clearing the language in Android settings returns the app to system`() {
        sync.reconcile("de")
        androidTags = ""

        assertThat(sync.reconcile("de")).isEqualTo("system")
    }

    @Test
    fun `in-app changes are written once`() {
        sync.reconcile("de")

        assertThat(sync.reconcile("zh-TW")).isNull()
        assertThat(sync.reconcile("zh-TW")).isNull()
        assertThat(sync.reconcile("system")).isNull()

        assertThat(writes).containsExactly("de", "zh-TW", "").inOrder()
    }

    @Test
    fun `aliases of the same language are not a change`() {
        sync.reconcile("he")
        androidTags = "iw-IL"

        assertThat(sync.reconcile("iw")).isEqualTo(null)
        assertThat(writes).containsExactly("he")
    }
}
