package com.streamvault.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import java.util.Locale

/**
 * Resolves a player-module string in the language the UI currently shows.
 *
 * The app language selection sets the process locale, but the injected application context can
 * still carry the device configuration instead of the UI's localized wrapper.
 */
// Standalone library lint cannot see that the app disables bundle language splits.
@SuppressLint("AppBundleLocaleChanges")
internal fun Context.getLocalizedPlayerString(@StringRes id: Int, vararg formatArgs: Any): String {
    val configuration = Configuration(resources.configuration)
    configuration.setLocale(Locale.getDefault())
    return createConfigurationContext(configuration).getString(id, *formatArgs)
}
