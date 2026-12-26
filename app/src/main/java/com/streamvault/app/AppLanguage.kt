package com.streamvault.app

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import com.streamvault.core.ui.localization.AppliedAppLocale
import com.streamvault.core.ui.localization.isSerbianLatin
import com.streamvault.core.ui.localization.resolveAppLocale
import java.util.Locale

/**
 * Applies the in-app language preference to process-wide resources.
 *
 * Compose screens already receive a locale-wrapped context from MainActivity, but view models,
 * singletons, workers, services, notifications and TV home-screen rows resolve strings through the
 * Application resources. [apply] updates those resources so every non-Activity caller follows the
 * stored preference too. The preference remains the single source of truth.
 */
internal object AppLanguage {
    const val SYSTEM = "system"

    @Volatile
    private var systemConfiguration: Configuration? = null

    @Volatile
    private var currentTag: String = SYSTEM

    /** What Android's per-app language setting holds, which can name a region. */
    @Volatile
    private var chosenLocales: LocaleList? = null

    /** Remember the untouched system configuration so "system" can be restored later. */
    fun captureSystemConfiguration(configuration: Configuration, perAppLocales: LocaleList? = null) {
        systemConfiguration = Configuration(configuration)
        chosenLocales = perAppLocales
    }

    /**
     * The configuration to resolve [languageTag] against. A picked language takes its region from the
     * device's own locales, which [current] may no longer list.
     */
    fun baseConfiguration(languageTag: String, current: Configuration): Configuration {
        if (languageTag == SYSTEM) return current
        return withChosenLocales(systemConfiguration ?: return current)
    }

    private fun withChosenLocales(system: Configuration): Configuration {
        val chosen = chosenLocales?.takeUnless { it.isEmpty } ?: return system
        // Android 7 rejects a repeated locale.
        val locales = (List(chosen.size()) { chosen[it] } + List(system.locales.size()) { system.locales[it] })
            .distinct()
        return Configuration(system).apply { setLocales(LocaleList(*locales.toTypedArray())) }
    }

    /** Re-applies the last requested language after the system configuration changed. */
    fun onSystemConfigurationChanged(
        resources: Resources,
        newSystemConfiguration: Configuration,
        perAppLocales: LocaleList? = null
    ) {
        captureSystemConfiguration(newSystemConfiguration, perAppLocales)
        apply(resources, currentTag)
    }

    fun apply(resources: Resources, languageTag: String) {
        val system = systemConfiguration ?: Configuration(resources.configuration).also { systemConfiguration = it }
        currentTag = languageTag
        val locale = resolveLocale(languageTag, system)
        val updated = Configuration(resources.configuration)
        if (languageTag == SYSTEM) {
            updated.setLocales(systemResourceLocales(system))
        } else {
            updated.setLocale(locale)
        }
        updated.setLayoutDirection(locale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(updated, resources.displayMetrics)
        Locale.setDefault(locale)
        AppliedAppLocale.publish(locale.toLanguageTag())
    }

    /**
     * Wraps [base] so an Activity that is not themed through MainActivity (for example the
     * TV-input setup screen) resolves strings in the chosen language.
     */
    fun wrap(base: Context): Context {
        val tag = currentTag
        if (tag == SYSTEM) return base
        val system = systemConfiguration ?: return base
        val configuration = Configuration(base.resources.configuration)
        val locale = resolveLocale(tag, system)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return base.createConfigurationContext(configuration)
    }

    /** The device list, led by the fallback for a language whose script the app does not ship. */
    private fun systemResourceLocales(system: Configuration): LocaleList {
        val first = system.locales[0] ?: return system.locales
        if (!isSerbianLatin(first)) return system.locales
        val fallback = resolveAppLocale(preferredLanguageTag = SYSTEM, baseConfiguration = system)
        // Android 7 rejects a repeated locale.
        val others = List(system.locales.size()) { system.locales[it] }.filterNot { it == fallback }
        return LocaleList(fallback, *others.toTypedArray())
    }

    private fun resolveLocale(languageTag: String, system: Configuration): Locale =
        if (languageTag == SYSTEM) {
            system.locales[0] ?: Locale.getDefault()
        } else {
            resolveAppLocale(preferredLanguageTag = languageTag, baseConfiguration = withChosenLocales(system))
        }
}
