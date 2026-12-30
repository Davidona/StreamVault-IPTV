package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AppLandingDestination
import org.junit.Test

class DoubleBackExitGateTest {
    private val gate = DoubleBackExitGate(windowMillis = 2_000L)

    @Test
    fun firstBackDoesNotExit() {
        assertThat(gate.onBack(nowMillis = 10_000L)).isFalse()
    }

    @Test
    fun secondBackInsideWindowExits() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 11_500L)).isTrue()
    }

    @Test
    fun secondBackExactlyAtWindowEdgeExits() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 12_000L)).isTrue()
    }

    @Test
    fun secondBackAfterWindowOnlyRearms() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 12_001L)).isFalse()
        assertThat(gate.onBack(nowMillis = 13_000L)).isTrue()
    }

    @Test
    fun resetDisarmsTheGate() {
        gate.onBack(nowMillis = 10_000L)
        gate.reset()
        assertThat(gate.onBack(nowMillis = 10_500L)).isFalse()
    }

    @Test
    fun gateRearmsAfterConfirmedExit() {
        gate.onBack(nowMillis = 10_000L)
        gate.onBack(nowMillis = 10_500L)
        assertThat(gate.onBack(nowMillis = 11_000L)).isFalse()
    }

    @Test
    fun exitPromptArmsOnAnyTopLevelRootRoute() {
        listOf(
            AppRoutePatterns.HOME,
            AppRoutePatterns.LIVE_TV_DESTINATION,
            AppRoutePatterns.SPORTS,
            AppRoutePatterns.MOVIES,
            AppRoutePatterns.SERIES,
            AppRoutePatterns.VOD,
            AppRoutePatterns.DOWNLOADS,
            AppRoutePatterns.EPG_DESTINATION,
            AppRoutePatterns.SETTINGS_DESTINATION,
            AppRoutePatterns.SEARCH_DESTINATION,
            AppRoutePatterns.PLUGINS
        ).forEach { route ->
            assertThat(shouldArmExitPrompt(route, hasPreviousEntry = false)).isTrue()
        }
    }

    @Test
    fun exitPromptArmsOnEveryStartScreen() {
        AppLandingDestination.entries.forEach { landing ->
            val route = AppRouteCodec.encode(landing.toAppDestination())
            assertThat(shouldArmExitPrompt(route, hasPreviousEntry = false)).isTrue()
        }
    }

    @Test
    fun exitPromptDoesNotArmWithPreviousEntryOrOnNonTabRoutes() {
        assertThat(shouldArmExitPrompt(AppRoutePatterns.HOME, hasPreviousEntry = true)).isFalse()
        assertThat(shouldArmExitPrompt(AppRoutePatterns.WELCOME, hasPreviousEntry = false)).isFalse()
        assertThat(shouldArmExitPrompt(AppRoutePatterns.PROVIDER_SETUP, hasPreviousEntry = false)).isFalse()
        assertThat(shouldArmExitPrompt(AppRoutePatterns.PLAYER, hasPreviousEntry = false)).isFalse()
        assertThat(shouldArmExitPrompt(AppRoutePatterns.MOVIE_DETAIL, hasPreviousEntry = false)).isFalse()
        assertThat(shouldArmExitPrompt(null, hasPreviousEntry = false)).isFalse()
    }
}
