package com.streamvault.app.navigation

import android.annotation.SuppressLint
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.NavigationActions
import com.streamvault.core.navigation.NavigationCommand
import com.streamvault.core.navigation.NavigationOptions
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.core.ui.platform.offerNavigationArgumentAgain
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.MovieDetailPresentationHint
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SeriesDetailPresentationHint

internal class NavControllerNavigator(
    private val navController: NavHostController
) : NavigationActions, CatalogDetailNavigationActions, AppNavigationPayloads {

    fun execute(command: NavigationCommand): Boolean = when (command) {
        is NavigationCommand.StremioItem -> if (isResumed()) {
            navController.navigate(command.route) { launchSingleTop = true }; true
        } else false
        is NavigationCommand.Navigate -> navigateIfResumed(command.destination, command.options)
        is NavigationCommand.OpenPlayer -> openPlayerIfResumed(command.request)
        NavigationCommand.Back -> {
            back()
            true
        }
        is NavigationCommand.ReturnTo -> returnTo(command.destination)
    }

    override fun navigate(destination: AppDestination, options: NavigationOptions) {
        navigateIfResumed(destination, options)
    }

    override fun openPlayer(request: PlayerNavigationRequest) {
        openPlayerIfResumed(request)
    }

    // Popping the only entry would leave the NavHost with nothing to draw.
    override fun back(): Boolean =
        navController.previousBackStackEntry != null && navController.popBackStack()

    override fun returnTo(destination: AppDestination?): Boolean {
        val route = destination?.let(AppRouteCodec::encode)
        val hasReturnTarget = !route.isNullOrBlank()
        val hasTargetInBackStack = hasReturnTarget && hasBackStackEntry(route!!)
        return when (planReturnNavigation(hasReturnTarget, hasTargetInBackStack, navController.previousBackStackEntry != null)) {
            ReturnNavigationPlan.PopToTarget -> navController.popBackStack(route!!, false)
            ReturnNavigationPlan.NavigateToTarget -> navigateReplacingCurrent(destination!!)
            ReturnNavigationPlan.PopPrevious -> navController.popBackStack()
            ReturnNavigationPlan.NavigateHome -> navigateReplacingCurrent(AppDestination.Home)
        }
    }

    internal fun navigateIfResumed(
        destination: AppDestination,
        options: NavigationOptions = NavigationOptions()
    ): Boolean {
        if (navController.currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != true) {
            return false
        }
        // Done, not postponed: the screen it was meant to replace is gone.
        if (options.onlyFromPopUpTo &&
            navController.currentBackStackEntry?.destination?.route != options.popUpTo?.let(::popUpToRoute)
        ) {
            return true
        }
        if (options.popUpToRoot) leaveScreensOpenedOverTheTab()
        val rootDestinationId = if (options.popUpToRoot) rootDestinationId() else null
        val route = AppRouteCodec.encode(destination)
        navController.navigate(route) {
            apply(options, rootDestinationId)
        }
        if (options.popUpToRoot) leaveOtherTabRestoredFor(route)
        offerArgumentAgain(destination)
        return true
    }

    /**
     * An outside request, or a link inside a screen, can open one tab's screen over another tab. Saved with the tab
     * below, it would come back whenever that tab is selected and the tab would look dead.
     */
    @SuppressLint("RestrictedApi")
    private fun leaveScreensOpenedOverTheTab() {
        fun screens() = navController.currentBackStack.value.filter { it.destination !is NavGraph }
        while (screens().size > ROOT_AND_TAB && screens().last().tabRoute() != null) {
            if (!navController.popBackStack()) return
        }
    }

    /** The library also saves the first screen popped off the root under the root, and restores it for the root's tab. */
    private fun leaveOtherTabRestoredFor(route: String) {
        while (true) {
            val shown = navController.currentBackStackEntry?.tabRoute() ?: return
            if (shown == route.substringBefore('?') || !back()) return
        }
    }

    private fun NavBackStackEntry.tabRoute(): String? =
        destination.route?.substringBefore('?')?.takeIf { it in TAB_ROUTES }

    // A single-top or restored entry keeps what it remembers, including that its argument was already applied.
    private fun offerArgumentAgain(destination: AppDestination) {
        val entry = navController.currentBackStackEntry ?: return
        val arguments = entry.arguments ?: return
        val carriesRequested = when (destination) {
            is AppDestination.LiveTv ->
                destination.categoryId != null && arguments.getLong("categoryId") == destination.categoryId
            is AppDestination.Search ->
                !destination.query.isNullOrBlank() && arguments.getString("query") == destination.query
            is AppDestination.Settings ->
                !destination.backupUri.isNullOrBlank() && arguments.getString("backupUri") == destination.backupUri
            else -> false
        }
        if (carriesRequested) entry.savedStateHandle.offerNavigationArgumentAgain()
    }

    override fun openMovieDetail(movie: Movie, returnDestination: AppDestination?) {
        if (!isResumed()) return
        navController.currentBackStackEntry?.savedStateHandle?.set(
            MOVIE_DETAIL_PRESENTATION_HINT_KEY,
            movie.toMovieDetailPresentationHint()
        )
        navigateIfResumed(AppDestination.MovieDetail(movie.id, returnDestination))
    }

    override fun openSeriesDetail(series: Series, returnDestination: AppDestination?) {
        if (!isResumed()) return
        navController.currentBackStackEntry?.savedStateHandle?.set(
            SERIES_DETAIL_PRESENTATION_HINT_KEY,
            series.toSeriesDetailPresentationHint()
        )
        navigateIfResumed(AppDestination.SeriesDetail(series.id, returnDestination))
    }

    override fun consumePlayerRequest(entry: NavBackStackEntry): PlayerNavigationRequest? =
        entry.savedStateHandle.get<PlayerNavigationRequest>(PLAYER_REQUEST_KEY)
            ?: navController.previousBackStackEntry?.savedStateHandle
                ?.get<PlayerNavigationRequest>(PLAYER_REQUEST_KEY)
                ?.also { entry.savedStateHandle[PLAYER_REQUEST_KEY] = it }

    override fun consumeMoviePresentationHint(entry: NavBackStackEntry): MovieDetailPresentationHint? =
        entry.savedStateHandle.get<MovieDetailPresentationHint>(MOVIE_DETAIL_PRESENTATION_HINT_KEY)
            ?: navController.previousBackStackEntry?.savedStateHandle
                ?.get<MovieDetailPresentationHint>(MOVIE_DETAIL_PRESENTATION_HINT_KEY)
                ?.also { entry.savedStateHandle[MOVIE_DETAIL_PRESENTATION_HINT_KEY] = it }

    override fun consumeSeriesPresentationHint(entry: NavBackStackEntry): SeriesDetailPresentationHint? =
        entry.savedStateHandle.get<SeriesDetailPresentationHint>(SERIES_DETAIL_PRESENTATION_HINT_KEY)
            ?: navController.previousBackStackEntry?.savedStateHandle
                ?.get<SeriesDetailPresentationHint>(SERIES_DETAIL_PRESENTATION_HINT_KEY)
                ?.also { entry.savedStateHandle[SERIES_DETAIL_PRESENTATION_HINT_KEY] = it }

    private fun openPlayerIfResumed(request: PlayerNavigationRequest): Boolean {
        if (!isResumed()) return false
        navController.currentBackStackEntry?.savedStateHandle?.set(PLAYER_REQUEST_KEY, request)
        navController.navigate(AppRouteCodec.encode(AppDestination.Player)) {
            launchSingleTop = true
        }
        return true
    }

    private fun hasBackStackEntry(route: String): Boolean =
        runCatching { navController.getBackStackEntry(route) }.isSuccess

    private fun isResumed(): Boolean =
        navController.currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true

    private fun navigateReplacingCurrent(destination: AppDestination): Boolean {
        if (!isResumed()) return false
        val currentDestinationId = navController.currentBackStackEntry?.destination?.id
        navController.navigate(AppRouteCodec.encode(destination)) {
            launchSingleTop = true
            restoreState = true
            currentDestinationId?.let { destinationId ->
                popUpTo(destinationId) {
                    inclusive = true
                    saveState = shouldSaveCurrentState()
                }
            }
        }
        return true
    }

    private fun shouldSaveCurrentState(): Boolean =
        shouldSaveCurrentStateOnReplacement(
            navController.currentBackStackEntry?.destination?.route
        )

    /**
     * First real destination on the back stack (the graph entry is skipped), or null when empty.
     * Navigation exposes the full back stack only through the library-restricted
     * `currentBackStack`; the graph's start destination is not a substitute, because the root
     * can be replaced (Welcome -> Home) and Back must land on whatever is at the bottom now.
     */
    @SuppressLint("RestrictedApi")
    private fun rootDestinationId(): Int? =
        navController.currentBackStack.value
            .firstOrNull { it.destination !is NavGraph }
            ?.destination?.id

    private fun NavOptionsBuilder.apply(options: NavigationOptions, rootDestinationId: Int?) {
        launchSingleTop = options.launchSingleTop
        restoreState = options.restoreState
        rootDestinationId?.let { rootId ->
            popUpTo(rootId) {
                inclusive = false
                saveState = options.saveState && shouldSaveCurrentState()
            }
        }
        options.popUpTo?.let { destination ->
            popUpTo(popUpToRoute(destination)) {
                inclusive = options.inclusive
                saveState = options.saveState && shouldSaveCurrentState()
            }
        }
    }

    private companion object {
        /** The first screen, and the tab opened from it. */
        const val ROOT_AND_TAB = 2

        val TAB_ROUTES = setOf(
            AppRoutePatterns.HOME,
            AppRoutePatterns.LIVE_TV,
            AppRoutePatterns.SPORTS,
            AppRoutePatterns.MOVIES,
            AppRoutePatterns.SERIES,
            AppRoutePatterns.VOD,
            AppRoutePatterns.DOWNLOADS,
            AppRoutePatterns.EPG,
            AppRoutePatterns.SEARCH,
            AppRoutePatterns.PLUGINS,
            AppRoutePatterns.ADDONS,
            AppRoutePatterns.SETTINGS
        )
    }
}

/**
 * Setup opened with an import file or a playlist address carries it in its route, so an encoded
 * destination without them would not match that entry. The route pattern matches any of them.
 */
internal fun popUpToRoute(destination: AppDestination): String = when (destination) {
    is AppDestination.ProviderSetup -> AppRoutePatterns.PROVIDER_SETUP
    else -> AppRouteCodec.encode(destination)
}
