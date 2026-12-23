package com.streamvault.feature.provider.navigation

import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.NavigationActions
import com.streamvault.core.navigation.NavigationOptions
import com.streamvault.feature.provider.api.ProviderBackupPreviewContent
import com.streamvault.feature.provider.api.ProviderLocalBackup
import com.streamvault.feature.provider.setup.ProviderSetupScreen
import com.streamvault.feature.provider.singlestream.SingleStreamDialog
import com.streamvault.domain.model.ManagedPlaylistEntry

fun NavGraphBuilder.registerProviderGraph(
    actions: NavigationActions,
    startupReady: Boolean,
    onStartupNavigationRequested: (AppDestination) -> Unit,
    backupPreviewContent: ProviderBackupPreviewContent,
    localBackups: () -> List<ProviderLocalBackup> = { emptyList() },
) {
    composable(
        route = ProviderRoutePatterns.PROVIDER_SETUP,
        arguments = listOf(
            navArgument("providerId") { type = NavType.LongType; defaultValue = -1L },
            navArgument("importUri") { type = NavType.StringType; defaultValue = "" },
            navArgument("m3uUrl") { type = NavType.StringType; defaultValue = "" }
        )
    ) { backStackEntry ->
        val providerId = backStackEntry.arguments?.getLong("providerId")?.takeIf { it != -1L }
        val importUri = backStackEntry.arguments?.getString("importUri")?.takeIf { it.isNotBlank() }
        val m3uUrl = backStackEntry.arguments?.getString("m3uUrl")?.takeIf { it.isNotBlank() }
        ProviderSetupScreen(
            editProviderId = providerId,
            initialImportUri = importUri,
            initialM3uUrl = m3uUrl,
            onBack = { leaveProviderSetup(actions) },
            backupPreviewContent = backupPreviewContent,
            localBackups = localBackups,
            onProviderAdded = dropUnlessResumed {
                // All create-provider protocols finish through this shared route.
                // Only edits return to the screen that launched setup.
                completeProviderSetup(actions, isEditing = providerId != null) {
                    onStartupNavigationRequested(AppDestination.ProviderSetup())
                }
            }
        )
    }
    registerSingleStreamDestination(actions)
}

/**
 * The Single stream dialog as its own destination, for entry points that have no screen of their
 * own to show it over (a stream link opened from another app). Screens that do, such as provider
 * setup and Live TV, show [SingleStreamDialog] directly.
 */
private fun NavGraphBuilder.registerSingleStreamDestination(actions: NavigationActions) {
    composable(
        route = ProviderRoutePatterns.SINGLE_STREAM,
        arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" })
    ) { backStackEntry ->
        val prefillUrl = backStackEntry.arguments?.getString("url")?.takeIf { it.isNotBlank() }
        SingleStreamDialog(
            initialEntry = prefillUrl?.let { ManagedPlaylistEntry(name = "", url = it) },
            onPlay = { request -> actions.openPlayer(request) },
            onDismiss = { actions.back() },
            // Replaces this dialog's entry in one step: after back() the entry below is not resumed yet,
            // so a following navigate() would be dropped.
            onAddAsProvider = { url -> actions.returnTo(AppDestination.ProviderSetup(m3uUrl = url)) }
        )
    }
}

// On first run setup is the only screen, so Back goes to Welcome.
internal fun leaveProviderSetup(actions: NavigationActions) {
    if (!actions.back()) actions.returnTo(AppDestination.Welcome)
}

internal fun completeProviderSetup(
    actions: NavigationActions,
    isEditing: Boolean,
    onStartupNavigationRequested: () -> Unit
) {
    if (!isEditing) {
        actions.navigate(
            AppDestination.Home,
            NavigationOptions(
                launchSingleTop = true,
                popUpTo = AppDestination.ProviderSetup(),
                inclusive = true
            )
        )
    } else if (!actions.back()) {
        onStartupNavigationRequested()
    }
}
