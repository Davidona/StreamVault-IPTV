package com.streamvault.app

/** How long the first frame may wait for the saved language and theme before using defaults. */
internal const val STARTUP_PREFERENCES_TIMEOUT_MS = 1_500L

/**
 * SET-32: the themed UI is shown once both the saved language and theme have loaded, or after the
 * timeout so a stuck DataStore read can never hold the first frame forever.
 */
internal fun isStartupReady(
    languageLoaded: Boolean,
    themeLoaded: Boolean,
    timedOut: Boolean
): Boolean = timedOut || (languageLoaded && themeLoaded)
