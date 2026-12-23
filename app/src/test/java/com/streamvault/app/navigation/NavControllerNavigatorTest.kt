package com.streamvault.app.navigation

import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.NavigationCommand
import com.streamvault.core.navigation.NavigationOptions
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavControllerNavigatorTest {
    @Test
    fun backKeepsTheOnlyScreen() {
        val navController = mock<NavHostController> {
            on { previousBackStackEntry } doReturn null
        }

        assertThat(NavControllerNavigator(navController).back()).isFalse()
        verify(navController, never()).popBackStack()
    }

    @Test
    fun popUpToSetupMatchesAnySetupEntry() {
        assertThat(popUpToRoute(AppDestination.ProviderSetup()))
            .isEqualTo(AppRoutePatterns.PROVIDER_SETUP)
        assertThat(popUpToRoute(AppDestination.ProviderSetup(importUri = "content://backup")))
            .isEqualTo(AppRoutePatterns.PROVIDER_SETUP)
    }

    @Test
    fun backPopsWhenAScreenIsBelow() {
        val previous = mock<NavBackStackEntry>()
        val navController = mock<NavHostController> {
            on { previousBackStackEntry } doReturn previous
            on { popBackStack() } doReturn true
        }

        assertThat(NavControllerNavigator(navController).back()).isTrue()
        verify(navController).popBackStack()
    }

    @Test
    fun theWelcomeReplacementIsDroppedOnceWelcomeIsGone() {
        val resumed = mock<Lifecycle> { on { currentState } doReturn Lifecycle.State.RESUMED }
        val settings = mock<NavDestination> { on { route } doReturn AppRoutePatterns.SETTINGS_DESTINATION }
        val entry = mock<NavBackStackEntry> {
            on { lifecycle } doReturn resumed
            on { destination } doReturn settings
        }
        val navController = mock<NavHostController> { on { currentBackStackEntry } doReturn entry }

        val done = NavControllerNavigator(navController).execute(
            NavigationCommand.Navigate(
                AppDestination.Home,
                NavigationOptions(popUpTo = AppDestination.Welcome, inclusive = true, onlyFromPopUpTo = true)
            )
        )

        assertThat(done).isTrue()
        verify(navController, never()).navigate(any<String>(), any<NavOptionsBuilder.() -> Unit>())
    }

    @Test
    fun aNewNavigationOntoAReusedEntryOffersItsArgumentAgain() {
        val handle = SavedStateHandle(mapOf("navigationArgumentApplied" to true))
        val resumed = mock<Lifecycle> { on { currentState } doReturn Lifecycle.State.RESUMED }
        val bundle = mock<Bundle> { on { getString("query") } doReturn "news" }
        val entry = mock<NavBackStackEntry> {
            on { lifecycle } doReturn resumed
            on { arguments } doReturn bundle
            on { savedStateHandle } doReturn handle
        }
        val navController = mock<NavHostController> { on { currentBackStackEntry } doReturn entry }

        NavControllerNavigator(navController).navigate(AppDestination.Search("news"), NavigationOptions(launchSingleTop = true))

        assertThat(handle.get<Boolean>("navigationArgumentApplied")).isFalse()
    }
}
