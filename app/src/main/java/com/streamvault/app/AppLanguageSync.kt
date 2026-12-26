package com.streamvault.app

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.streamvault.core.ui.localization.supportedAppLanguageTag

/** Android's per-app language setting (Android 13+). */
internal interface FrameworkLanguage {
    /** The language tags chosen in Android settings, or empty for the system default. */
    fun read(): String
    fun write(languageTag: String)
}

/**
 * Keeps the in-app language preference and Android's per-app language equal.
 *
 * The preference stays the source of truth for the app. The value both sides last agreed on tells
 * which of them changed since, so a change on either side is carried to the other exactly once.
 */
internal class AppLanguageSync(
    private val framework: FrameworkLanguage,
    private val readLastSynced: () -> String?,
    private val writeLastSynced: (String) -> Unit
) {
    /**
     * Brings both sides together. Returns the value the preference must be changed to when Android's
     * setting won, or null when the preference stays as it is.
     */
    fun reconcile(storedTag: String): String? {
        val stored = normalize(storedTag)
        val system = normalize(framework.read())
        val lastSynced = readLastSynced()
        val androidWins = if (lastSynced == null) {
            // First run: a language an older version stored is kept.
            stored == AppLanguage.SYSTEM
        } else {
            system != lastSynced
        }
        val agreed = if (androidWins) system else stored
        // Recorded before writing, so the configuration change that follows finds nothing to do.
        if (agreed != lastSynced) writeLastSynced(agreed)
        if (system != agreed) {
            framework.write(if (agreed == AppLanguage.SYSTEM) "" else agreed)
        }
        return agreed.takeIf { it != stored }
    }

    private fun normalize(languageTags: String): String =
        supportedAppLanguageTag(languageTags.substringBefore(',')) ?: AppLanguage.SYSTEM

    companion object {
        private const val PREFERENCES = "app_language_sync"
        private const val KEY_LAST_SYNCED = "last_synced"

        /** Null before Android 13, which has no per-app language setting. */
        fun create(context: Context): AppLanguageSync? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return null
            // Not in DataStore: it describes this device and must not travel with a backup.
            val marker = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            return AppLanguageSync(
                framework = PlatformLanguage(localeManager),
                readLastSynced = { marker.getString(KEY_LAST_SYNCED, null) },
                writeLastSynced = { marker.edit { putString(KEY_LAST_SYNCED, it) } }
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class PlatformLanguage(private val localeManager: LocaleManager) : FrameworkLanguage {
    override fun read(): String = localeManager.applicationLocales.toLanguageTags()

    override fun write(languageTag: String) {
        localeManager.applicationLocales = LocaleList.forLanguageTags(languageTag)
    }
}
