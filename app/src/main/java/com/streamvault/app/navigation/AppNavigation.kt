package com.streamvault.app.navigation

import com.streamvault.core.ui.design.BrowseVisualStyle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.streamvault.app.R
import com.streamvault.app.playback.rememberPlaybackPlatformHost
import com.streamvault.app.ui.components.shell.LocalAppDestinationItems
import com.streamvault.app.ui.components.shell.rememberAppDestinationItems
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.components.shell.LocalShellEdgeInsets
import com.streamvault.core.ui.components.shell.LocalTopBarClose
import com.streamvault.core.ui.components.shell.ShellEdgeInsets
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.streamvault.core.ui.components.shell.LocalTopBarStatus
import com.streamvault.core.ui.components.shell.TopBarClose
import com.streamvault.core.ui.components.shell.TopBarStatus
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import com.streamvault.feature.settings.api.SettingsPlatformHost
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import com.streamvault.core.ui.design.browseBackdrop
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.LocalAppLayout

@Composable
fun AppNavigation(
    coordinator: AppNavigationCoordinator,
    settingsPlatformHost: SettingsPlatformHost,
    catalogPlatformHost: CatalogPlatformHost? = null,
    onCloseApp: () -> Unit,
    showCloseButton: Boolean = false,
    onImmersiveRouteChanged: (Boolean) -> Unit = {},
    navController: NavHostController = rememberNavController()
) {
    val navigator = remember(navController) { NavControllerNavigator(navController) }
    val state by coordinator.state.collectAsStateWithLifecycle()
    val pending by coordinator.pendingCommand.collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val playbackPlatformHost = rememberPlaybackPlatformHost()

    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(coordinator) {
        coordinator.foreignProviderNotices.collect { notice ->
            val message = notice.providerName?.let { resources.getString(R.string.external_link_other_provider_named, it) }
                ?: resources.getString(R.string.external_link_other_provider)
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    val isExitPromptRoot = shouldArmExitPrompt(
        route = currentBackStackEntry?.destination?.route,
        hasPreviousEntry = navController.previousBackStackEntry != null
    )
    ExitOnDoubleBackHandler(enabled = isExitPromptRoot, onExit = onCloseApp)
    // Phones: Back on any other tab goes to Home first, and Home then shows the exit prompt. Registered after
    // the exit handler, so it wins over it, and before the NavHost, so inner handlers still win over this.
    BackHandler(
        enabled = LocalAppLayout.current?.isPhone == true && shouldReturnHomeOnBack(
            route = currentBackStackEntry?.destination?.route,
            hasPreviousEntry = navController.previousBackStackEntry != null,
            homeAvailable = AppTopLevelDestination.HOME in state.topLevelDestinations
        )
    ) { coordinator.requestTopLevelNavigation(AppDestination.Home) }

    NavigationCommandEffect(
        pending = pending,
        currentBackStackEntry = currentBackStackEntry,
        navigator = navigator,
        acknowledge = coordinator::acknowledge
    )
    DestinationResumedEffect(currentBackStackEntry, coordinator::onDestinationResumed)
    CatalogLayoutReconciliationEffect(
        state = state,
        currentBackStackEntry = currentBackStackEntry,
        onTopLevelDestinationRequested = coordinator::requestTopLevelNavigation
    )

    val navigationDestinations = rememberAppDestinationItems(
        configuredDestinations = state.topLevelDestinations - state.hiddenTopLevelDestinations,
        catalogLayout = state.catalogLayout ?: CatalogLayout.SPLIT
    )

    val closeLabel = stringResource(R.string.nav_close_app)
    val topBarClose = remember(showCloseButton, closeLabel, onCloseApp) {
        if (showCloseButton) TopBarClose(contentDescription = closeLabel, onClick = onCloseApp) else null
    }
    val refreshStatusViewModel: CatalogRefreshStatusViewModel = hiltViewModel()
    val refreshStatus by refreshStatusViewModel.status.collectAsStateWithLifecycle(initialValue = null)
    val refreshStatusRes = refreshStatus?.let { catalogRefreshLabelRes(it.section) }
    val refreshStatusLabel = refreshStatusRes?.let { stringResource(it) }
    CompositionLocalProvider(
        LocalAppDestinationItems provides navigationDestinations,
        LocalTopBarClose provides topBarClose
    ) {
        val route = currentBackStackEntry?.destination?.route.orEmpty()
        // The notice belongs to the browsing shell; the player and multi-view take the whole screen and show none.
        val topBarStatus = remember(refreshStatusLabel, route) {
            refreshStatusLabel?.takeUnless { isImmersiveRoute(route) }?.let(::TopBarStatus)
        }
        CompositionLocalProvider(LocalTopBarStatus provides topBarStatus) {
        val appLayout = LocalAppLayout.current
        val touchWindow = appLayout != null && appLayout != AppLayout.Tv
        // The upright player is a page (video on top, list under it), so it keeps the system bars.
        val immersiveRoute = isImmersiveRoute(route) && !isUprightPlayerPage(route, appLayout)
        if (touchWindow) {
            LaunchedEffect(immersiveRoute) { onImmersiveRouteChanged(immersiveRoute) }
        }
        BrowseVisualStyle(enabled = !route.startsWith(AppRoutePatterns.SETTINGS) &&
            !route.startsWith("parental_control_groups") && route != AppRoutePatterns.PLAYER) {
            // Phones and tablets show the system bars while browsing, so content is kept clear of them, of the
            // gesture area and of a display cutout. The keyboard is left to each screen, as before. Only the player and multi-view take the whole screen. On a
            // television the host is composed exactly as before, with no wrapper.
            if (touchWindow) {
                val edgeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                val density = LocalDensity.current
                val layoutDirection = LocalLayoutDirection.current
                // The same distances the box below pads by, for the phone bar and rail to paint over.
                val shellEdge = if (immersiveRoute) ShellEdgeInsets() else with(density) {
                    ShellEdgeInsets(
                        left = edgeInsets.getLeft(this, layoutDirection).toDp(),
                        top = edgeInsets.getTop(this).toDp(),
                        right = edgeInsets.getRight(this, layoutDirection).toDp(),
                        bottom = edgeInsets.getBottom(this).toDp()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (immersiveRoute) Modifier
                            else Modifier.browseBackdrop().windowInsetsPadding(edgeInsets)
                        )
                ) {
                CompositionLocalProvider(LocalShellEdgeInsets provides shellEdge) {
                AppNavHost(
                    navController = navController,
                    actions = navigator,
                    catalogDetailActions = navigator,
                    payloads = navigator,
                    playbackPlatformHost = playbackPlatformHost,
                    settingsPlatformHost = settingsPlatformHost,
                    catalogPlatformHost = catalogPlatformHost,
                    navigationDestinations = navigationDestinations,
                    startupReady = state.startupTarget != null,
                    onStartupNavigationRequested = coordinator::requestStartupNavigation,
                    onTopLevelDestinationRequested = coordinator::requestTopLevelNavigation,
                    onCloseApp = onCloseApp
                )
                }
                }
            } else {
                AppNavHost(
                    navController = navController,
                    actions = navigator,
                    catalogDetailActions = navigator,
                    payloads = navigator,
                    playbackPlatformHost = playbackPlatformHost,
                    settingsPlatformHost = settingsPlatformHost,
                    catalogPlatformHost = catalogPlatformHost,
                    navigationDestinations = navigationDestinations,
                    startupReady = state.startupTarget != null,
                    onStartupNavigationRequested = coordinator::requestStartupNavigation,
                    onTopLevelDestinationRequested = coordinator::requestTopLevelNavigation,
                    onCloseApp = onCloseApp
                )
            }
        }
        }
    }
}

/** Routes that take the whole screen on a phone or tablet: system bars hidden, no inset padding. */
internal fun isImmersiveRoute(route: String?): Boolean =
    route == AppRoutePatterns.PLAYER || route == AppRoutePatterns.MULTI_VIEW

/** The player in an upright window: the video takes a band at the top and the rest is a normal page. */
internal fun isUprightPlayerPage(route: String?, layout: AppLayout?): Boolean =
    route == AppRoutePatterns.PLAYER && layout == AppLayout.PhonePortrait

/**
 * On the last screen the first Back only shows a prompt; the exit happens on a second Back
 * within the gate window. Registered before the NavHost, so inner handlers keep priority.
 */
@Composable
internal fun ExitOnDoubleBackHandler(enabled: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    val message = stringResource(R.string.exit_press_back_again)
    val gate = remember { DoubleBackExitGate() }
    var toast by remember { mutableStateOf<Toast?>(null) }

    LaunchedEffect(enabled) { gate.reset() }
    BackHandler(enabled = enabled) {
        if (gate.onBack(SystemClock.elapsedRealtime())) {
            toast?.cancel()
            onExit()
        } else {
            toast?.cancel()
            toast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
        }
    }
}

@Composable
internal fun CatalogLayoutReconciliationEffect(
    state: AppNavigationState,
    currentBackStackEntry: NavBackStackEntry?,
    onTopLevelDestinationRequested: (AppDestination) -> Unit
) {
    // destination.route is the registered pattern (e.g. live_tv?categoryId={categoryId}), which does not decode.
    val currentRoute = currentBackStackEntry?.concreteRoute()
    LaunchedEffect(
        state.catalogLayout,
        state.lastSplitCatalogType,
        state.splitPreferenceReady,
        state.hiddenTopLevelDestinations,
        currentRoute
    ) {
        catalogRedirect(state, currentRoute)?.let(onTopLevelDestinationRequested)
    }
}

/** Where the screen at [route] has to give way to under [state], or null when it stays. */
internal fun catalogRedirect(state: AppNavigationState, route: String?): AppDestination? {
    val layout = state.catalogLayout ?: return null
    val currentDestination = route?.let(AppRouteCodec::decode) ?: return null
    val resolvedDestination = resolveCatalogDestination(
        layout = layout,
        requested = currentDestination,
        lastSplitCatalogType = state.lastSplitCatalogType,
        splitPreferenceReady = state.splitPreferenceReady
    )
    return when {
        // The active provider turned this section off (or a deep link or stale back stack led here).
        resolvedDestination.isHiddenBy(state.hiddenTopLevelDestinations) -> AppDestination.Home
        resolvedDestination != currentDestination -> resolvedDestination
        else -> null
    }
}

@Composable
internal fun NavigationCommandEffect(
    pending: PendingNavigationCommand?,
    currentBackStackEntry: NavBackStackEntry?,
    navigator: NavControllerNavigator,
    acknowledge: (Long) -> Unit
) {
    var executingCommandId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(pending?.id, currentBackStackEntry) {
        val command = pending ?: return@LaunchedEffect
        val entry = currentBackStackEntry ?: return@LaunchedEffect
        if (executingCommandId == command.id) return@LaunchedEffect
        // Mark the command as executing only once the entry is RESUMED. If the back-stack entry
        // changes while we wait, this effect is cancelled and the restarted effect must still be
        // able to run the command; otherwise the queue head never gets acknowledged.
        entry.lifecycle.awaitResumed()
        executingCommandId = command.id
        if (navigator.execute(command.command)) {
            acknowledge(command.id)
        } else {
            executingCommandId = null
        }
    }
}

@Composable
internal fun DestinationResumedEffect(
    currentBackStackEntry: NavBackStackEntry?,
    onDestinationResumed: (AppDestination) -> Unit
) {
    LaunchedEffect(currentBackStackEntry) {
        val entry = currentBackStackEntry ?: return@LaunchedEffect
        entry.lifecycle.awaitResumed()
        // destination.route is the registered pattern (e.g. live_tv?categoryId={categoryId}),
        // which does not decode; rebuild the concrete route from the entry's arguments.
        entry.concreteRoute()
            ?.let(AppRouteCodec::decode)
            ?.let(onDestinationResumed)
    }
}
