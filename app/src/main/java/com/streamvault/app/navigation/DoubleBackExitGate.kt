package com.streamvault.app.navigation

/**
 * Requires two Back presses within [windowMillis] before the app exits, so a stray press on the
 * last screen does not drop the user out of the app.
 */
internal class DoubleBackExitGate(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {
    private var firstBackAtMillis: Long? = null

    /** Returns true when this press confirms the exit; false when it only arms the gate. */
    fun onBack(nowMillis: Long): Boolean {
        val first = firstBackAtMillis
        if (first != null && nowMillis - first <= windowMillis) {
            firstBackAtMillis = null
            return true
        }
        firstBackAtMillis = nowMillis
        return false
    }

    fun reset() {
        firstBackAtMillis = null
    }

    companion object {
        // Matches the lifetime of a short Toast, so the prompt is gone when the gate disarms.
        const val DEFAULT_WINDOW_MILLIS = 2_000L
    }
}

private val EXIT_PROMPT_ROUTES = setOf(
    AppRoutePatterns.HOME,
    AppRoutePatterns.LIVE_TV,
    AppRoutePatterns.SPORTS,
    AppRoutePatterns.MOVIES,
    AppRoutePatterns.SERIES,
    AppRoutePatterns.VOD,
    AppRoutePatterns.DOWNLOADS,
    AppRoutePatterns.EPG,
    AppRoutePatterns.SEARCH,
    AppRoutePatterns.SETTINGS,
    AppRoutePatterns.PLUGINS,
    AppRoutePatterns.ADDONS
)

/**
 * The "press Back again to exit" prompt arms on any top-level tab that is the bottom of the back
 * stack (the start screen the app opened on), never on Welcome, provider setup or the player.
 */
internal fun shouldArmExitPrompt(route: String?, hasPreviousEntry: Boolean): Boolean =
    !hasPreviousEntry && route != null && route.substringBefore('?') in EXIT_PROMPT_ROUTES

/**
 * Phones only: Back on a top-level tab other than Home goes to Home instead of showing the exit prompt, so the
 * prompt is only ever one Back away from Home. False when the user removed Home from the navigation.
 */
internal fun shouldReturnHomeOnBack(route: String?, hasPreviousEntry: Boolean, homeAvailable: Boolean): Boolean =
    homeAvailable && shouldArmExitPrompt(route, hasPreviousEntry) &&
        route?.substringBefore('?') != AppRoutePatterns.HOME
