package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TraktImportPluralTest {

    private fun imported(count: Int): String = RuntimeEnvironment.getApplication().resources
        .getQuantityString(com.streamvault.feature.settings.R.plurals.trakt_sync_imported_count, count, count)

    @Test
    @Config(qualifiers = "ru")
    fun `russian import count uses every form`() {
        assertThat(imported(1)).isEqualTo("Импортирована 1 локальная запись.")
        assertThat(imported(2)).isEqualTo("Импортированы 2 локальные записи.")
        assertThat(imported(11)).isEqualTo("Импортировано 11 локальных записей.")
    }
}
