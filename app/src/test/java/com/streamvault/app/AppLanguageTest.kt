package com.streamvault.app

import android.content.res.Configuration
import android.view.View
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppLanguageTest {
    private val application = RuntimeEnvironment.getApplication()
    private val originalDefault = Locale.getDefault()

    @Before
    fun setUp() {
        AppLanguage.captureSystemConfiguration(Configuration(application.resources.configuration))
        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)
    }

    @After
    fun tearDown() {
        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)
        Locale.setDefault(originalDefault)
    }

    @Test
    fun `in-app language changes application context strings`() {
        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Cancel")

        AppLanguage.apply(application.resources, "de")

        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Abbrechen")
        assertThat(Locale.getDefault().language).isEqualTo("de")
    }

    @Test
    fun `system preference restores the system language`() {
        AppLanguage.apply(application.resources, "de")
        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)

        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Cancel")
    }

    @Test
    fun `right to left language updates layout direction`() {
        AppLanguage.apply(application.resources, "ar")

        assertThat(application.resources.configuration.layoutDirection)
            .isEqualTo(View.LAYOUT_DIRECTION_RTL)
    }

    @Test
    fun `wrap follows the chosen language and is a no-op for system`() {
        assertThat(AppLanguage.wrap(application)).isSameInstanceAs(application)

        AppLanguage.apply(application.resources, "de")

        assertThat(AppLanguage.wrap(application).getString(R.string.settings_cancel)).isEqualTo("Abbrechen")
    }

    @Test
    fun `new startup and plugin strings are localized`() {
        AppLanguage.apply(application.resources, "fr")

        assertThat(application.getString(R.string.db_startup_retry)).isEqualTo("Réessayer")
        assertThat(application.getString(R.string.update_check_http_failed, 429))
            .isEqualTo("Échec de la recherche de mises à jour : HTTP 429")
    }
}
