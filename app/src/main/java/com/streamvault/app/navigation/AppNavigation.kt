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
import com.streamvault.core.ui.components.shell.LocalTopBarClose
import com.streamvault.core.ui.components.shell.TopBarClose
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import com.streamvault.feature.settings.api.SettingsPlatformHost

@Composable
fun AppNavigation(
    coordinator: AppNavigationCoordinator,
    settingsPlatformHost: SettingsPlatformHost,
    catalogPlatformHost: CatalogPlatformHost? = null,
    onCloseApp: () -> Unit,
    showCloseButton: Boolean = false,
    navController: NavHostController = rememberNavController()
) {
    val navigator = remember(navController) { NavControllerNavigator(navController) }
    val state by coordinator.state.collectAsStateWithLifecycle()
    val pending by coordinator.pendingCommand.collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val playbackPlatformHost = rememberPlaybackPlatformHost()

    val context = LocalContext.current
    LaunchedEffect(coordinator) {
        coordinator.foreignProviderNotices.collect { notice ->
            val message = notice.providerName?.let { context.getString(R.string.external_link_other_provider_named, it) }
                ?: context.getString(R.string.external_link_other_provider)
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    val isExitPromptRoot = shouldArmExitPrompt(
        route = currentBackStackEntry?.destination?.route,
        hasPreviousEntry = navController.previousBackStackEntry != null
    )
    ExitOnDoubleBackHandler(enabled = isExitPromptRoot, onExit = onCloseApp)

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
        configuredDestinations = state.topLevelDestinations,
        catalogLayout = state.catalogLayout ?: CatalogLayout.SPLIT
    )

    val closeLabel = stringResource(R.string.nav_close_app)
    val topBarClose = remember(showCloseButton, closeLabel, onCloseApp) {
        if (showCloseButton) TopBarClose(contentDescription = closeLabel, onClick = onCloseApp) else null
    }
    CompositionLocalProvider(
        LocalAppDestinationItems provides navigationDestinations,
        LocalTopBarClose provides topBarClose
    ) {
        val route = currentBackStackEntry?.destination?.route.orEmpty()
        BrowseVisualStyle(enabled = !route.startsWith(AppRoutePatterns.SETTINGS) &&
            !route.startsWith("parental_control_groups") && route != AppRoutePatterns.PLAYER) {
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
    LaunchedEffect(
        state.catalogLayout,
        state.lastSplitCatalogType,
        state.splitPreferenceReady,
        currentBackStackEntry?.destination?.route
    ) {
        val layout = state.catalogLayout ?: return@LaunchedEffect
        val currentDestination = currentBackStackEntry?.destination?.route
            ?.let(AppRouteCodec::decode)
            ?: return@LaunchedEffect
        val resolvedDestination = resolveCatalogDestination(
            layout = layout,
            requested = currentDestination,
            lastSplitCatalogType = state.lastSplitCatalogType,
            splitPreferenceReady = state.splitPreferenceReady
        )
        if (resolvedDestination != currentDestination) {
            onTopLevelDestinationRequested(resolvedDestination)
        }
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
