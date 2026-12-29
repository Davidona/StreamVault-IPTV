package com.streamvault.app

import android.content.res.Configuration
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
class AppLanguageSystemChangeTest {
    private val application = RuntimeEnvironment.getApplication()
    private val originalDefault = Locale.getDefault()

    @Before
    fun setUp() {
        AppLanguage.captureSystemConfiguration(Configuration(application.resources.configuration))
        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)
    }

    @After
    fun tearDown() {
        AppLanguage.captureSystemConfiguration(Configuration().apply { setLocale(Locale.ENGLISH) })
        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)
        Locale.setDefault(originalDefault)
    }

    private fun systemConfig(locale: Locale) = Configuration(application.resources.configuration).apply {
        setLocale(locale)
    }

    @Test
    fun `system locale change keeps an explicit in-app language`() {
        AppLanguage.apply(application.resources, "de")

        AppLanguage.onSystemConfigurationChanged(application.resources, systemConfig(Locale.FRENCH))

        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Abbrechen")
        assertThat(Locale.getDefault().language).isEqualTo("de")
    }

    @Test
    fun `system locale change is followed while the preference is system`() {
        AppLanguage.onSystemConfigurationChanged(application.resources, systemConfig(Locale.GERMAN))

        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Abbrechen")
        assertThat(Locale.getDefault().language).isEqualTo("de")
    }

    @Test
    fun `switching back to system after a system change restores the new system language`() {
        AppLanguage.apply(application.resources, "fr")
        AppLanguage.onSystemConfigurationChanged(application.resources, systemConfig(Locale.GERMAN))

        AppLanguage.apply(application.resources, AppLanguage.SYSTEM)

        assertThat(application.getString(R.string.settings_cancel)).isEqualTo("Abbrechen")
    }

    @Test
    fun `serbian latin device gets latin script strings`() {
        AppLanguage.onSystemConfigurationChanged(
            application.resources,
            systemConfig(Locale.forLanguageTag("sr-Latn-RS"))
        )
        val expected = application.createConfigurationContext(systemConfig(Locale.forLanguageTag("hr")))

        assertThat(application.getString(R.string.settings_cancel))
            .isEqualTo(expected.getString(R.string.settings_cancel))
    }

    @Test
    fun `wrap returns a context in the chosen language without touching the base`() {
        AppLanguage.apply(application.resources, "fr")

        val wrapped = AppLanguage.wrap(application)

        assertThat(wrapped.getString(R.string.db_startup_retry)).isEqualTo("Réessayer")
        assertThat(wrapped).isNotSameInstanceAs(application)
    }

    @Test
    fun `right to left and left to right layout directions follow the language`() {
        AppLanguage.apply(application.resources, "ar")
        assertThat(application.resources.configuration.layoutDirection)
            .isEqualTo(android.view.View.LAYOUT_DIRECTION_RTL)

        AppLanguage.apply(application.resources, "de")
        assertThat(application.resources.configuration.layoutDirection)
            .isEqualTo(android.view.View.LAYOUT_DIRECTION_LTR)
    }
}
