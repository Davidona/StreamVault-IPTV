package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Phones: Back on a root tab other than Home goes to Home, and only Home shows the exit prompt. */
class PhoneBackToHomeTest {
    @Test
    fun `a root tab other than Home returns to Home`() {
        listOf(
            AppRoutePatterns.LIVE_TV, AppRoutePatterns.SPORTS, AppRoutePatterns.MOVIES, AppRoutePatterns.SERIES,
            AppRoutePatterns.VOD, AppRoutePatterns.DOWNLOADS, AppRoutePatterns.EPG, AppRoutePatterns.SEARCH,
            AppRoutePatterns.SETTINGS, AppRoutePatterns.PLUGINS,
        ).forEach { route ->
            assertThat(shouldReturnHomeOnBack(route, hasPreviousEntry = false, homeAvailable = true)).isTrue()
        }
    }

    @Test
    fun `a route with arguments counts as its tab`() {
        assertThat(
            shouldReturnHomeOnBack("${AppRoutePatterns.SETTINGS}?openTrakt=true", hasPreviousEntry = false, homeAvailable = true)
        ).isTrue()
    }

    @Test
    fun `Home itself keeps the exit prompt`() {
        assertThat(shouldReturnHomeOnBack(AppRoutePatterns.HOME, hasPreviousEntry = false, homeAvailable = true)).isFalse()
        assertThat(shouldArmExitPrompt(AppRoutePatterns.HOME, hasPreviousEntry = false)).isTrue()
    }

    @Test
    fun `a screen with something behind it pops as usual`() {
        assertThat(shouldReturnHomeOnBack(AppRoutePatterns.MOVIES, hasPreviousEntry = true, homeAvailable = true)).isFalse()
    }

    @Test
    fun `without Home in the navigation the tab keeps the exit prompt`() {
        assertThat(shouldReturnHomeOnBack(AppRoutePatterns.MOVIES, hasPreviousEntry = false, homeAvailable = false)).isFalse()
    }

    @Test
    fun `screens outside the tabs are left alone`() {
        assertThat(shouldReturnHomeOnBack(AppRoutePatterns.PLAYER, hasPreviousEntry = false, homeAvailable = true)).isFalse()
        assertThat(shouldReturnHomeOnBack(null, hasPreviousEntry = false, homeAvailable = true)).isFalse()
    }
}
