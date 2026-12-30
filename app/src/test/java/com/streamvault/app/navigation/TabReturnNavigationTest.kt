package com.streamvault.app.navigation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestinationBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.NavType
import androidx.navigation.Navigator
import androidx.navigation.createGraph
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.NavigationCommand
import com.streamvault.core.navigation.NavigationOptions
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Drives a real back stack, because the fault is in what the navigation library saves and restores for a tab. */
@RunWith(RobolectricTestRunner::class)
class TabReturnNavigationTest {
    private lateinit var navController: NavHostController
    private lateinit var navigator: NavControllerNavigator

    @Test
    fun theLiveTabLeavesASearchOpenedOverItFromOutside() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        outsideSearch("news")

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun theLiveTabLeavesTheSearchWhenLiveIsTheFirstScreen() {
        start(AppDestination.LiveTv())
        outsideSearch("news")

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun anotherTabInBetweenDoesNotBringTheSearchBack() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        outsideSearch("news")

        tab(AppDestination.Series)
        assertShowing(AppRoutePatterns.SERIES)
        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun theLiveTabLeavesASearchOpenedOverThePlayer() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        run(NavigationCommand.Navigate(AppDestination.Player))
        outsideSearch("news")

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun severalTabScreensOnTopAreAllLeft() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        outsideSearch("news")
        run(NavigationCommand.Navigate(AppDestination.Settings(backupUri = "content://backup")))

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun theLiveTabKeepsItsOwnStateAfterTheSearch() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        navController.currentBackStackEntry!!.savedStateHandle["category"] = 7L
        outsideSearch("news")

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
        assertThat(navController.currentBackStackEntry!!.savedStateHandle.get<Long>("category")).isEqualTo(7L)
    }

    @Test
    fun theFirstScreenIsReachableAfterOtherTabs() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())

        tab(AppDestination.Home)

        assertShowing(AppRoutePatterns.HOME)
    }

    @Test
    fun theFirstScreenIsReachableAfterItsSearchWasLeftThroughAnotherTab() {
        start(AppDestination.LiveTv())
        outsideSearch("news")
        tab(AppDestination.Series)

        tab(AppDestination.LiveTv())

        assertShowing(LIVE)
    }

    @Test
    fun theFirstScreenStillReturnsToTheDetailItWasLeftOn() {
        start(AppDestination.Home)
        run(NavigationCommand.Navigate(AppDestination.MovieDetail(4L)))
        tab(AppDestination.Series)

        tab(AppDestination.Home)

        assertShowing(AppRoutePatterns.MOVIE_DETAIL)
    }

    @Test
    fun aTabStillReturnsToTheDetailItWasLeftOn() {
        start(AppDestination.Home)
        tab(AppDestination.Movies)
        run(NavigationCommand.Navigate(AppDestination.MovieDetail(4L)))
        tab(AppDestination.Series)

        tab(AppDestination.Movies)

        assertShowing(AppRoutePatterns.MOVIE_DETAIL)
    }

    @Test
    fun backFromAnOutsideSearchReturnsToTheScreenBelow() {
        start(AppDestination.Home)
        tab(AppDestination.LiveTv())
        outsideSearch("news")

        assertThat(navigator.back()).isTrue()

        assertShowing(LIVE)
    }

    private fun start(first: AppDestination) {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        navController = NavHostController(RuntimeEnvironment.getApplication()).apply {
            navigatorProvider.addNavigator(ScreenNavigator())
            setLifecycleOwner(owner)
            setViewModelStore(ViewModelStore())
            val screens = navigatorProvider.getNavigator(ScreenNavigator::class.java)
            graph = createGraph(startDestination = AppRoutePatterns.WELCOME) {
                fun screen(route: String, vararg text: String) = destination(
                    NavDestinationBuilder(screens, route).apply {
                        text.forEach { name -> argument(name) { type = NavType.StringType; nullable = true } }
                    }
                )
                screen(AppRoutePatterns.WELCOME)
                screen(AppRoutePatterns.HOME)
                screen(LIVE, "categoryId")
                screen(AppRoutePatterns.MOVIES)
                screen(AppRoutePatterns.SERIES)
                screen(AppRoutePatterns.PLAYER)
                screen(AppRoutePatterns.SEARCH_DESTINATION, "query")
                screen(AppRoutePatterns.SETTINGS_DESTINATION, "backupUri", "openOpenSubtitlesSignIn", "openTrakt")
                screen(AppRoutePatterns.MOVIE_DETAIL, "returnRoute")
            }
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        navigator = NavControllerNavigator(navController)
        run(
            NavigationCommand.Navigate(
                first,
                NavigationOptions(launchSingleTop = true, popUpTo = AppDestination.Welcome, inclusive = true)
            )
        )
    }

    private fun tab(destination: AppDestination) = run(
        NavigationCommand.Navigate(
            destination,
            NavigationOptions(launchSingleTop = true, restoreState = true, saveState = true, popUpToRoot = true)
        )
    )

    private fun outsideSearch(query: String) {
        run(ExternalNavigationRequest.Search(query).toNavigationCommand()!!)
        assertShowing(AppRoutePatterns.SEARCH_DESTINATION)
    }

    private fun run(command: NavigationCommand) {
        assertWithMessage("$command ran").that(navigator.execute(command)).isTrue()
    }

    private fun assertShowing(route: String) {
        assertThat(navController.currentDestination?.route).isEqualTo(route)
    }

    @Navigator.Name("screen")
    private class ScreenNavigator : Navigator<NavDestination>() {
        override fun createDestination() = NavDestination(this)
        override fun navigate(
            entries: List<NavBackStackEntry>,
            navOptions: NavOptions?,
            navigatorExtras: Extras?
        ) = entries.forEach(state::push)
        override fun popBackStack(popUpTo: NavBackStackEntry, savedState: Boolean) = state.pop(popUpTo, savedState)
    }

    private companion object {
        const val LIVE = AppRoutePatterns.LIVE_TV_DESTINATION
    }
}
