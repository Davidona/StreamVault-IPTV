package com.streamvault.feature.settings.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.streamvault.core.navigation.NavigationActions
import com.streamvault.core.ui.components.shell.UiDestination
import com.streamvault.core.ui.platform.oneTimeArgument
import com.streamvault.feature.settings.api.SettingsPlatformHost

/** Stable route patterns owned by the settings feature. */
object SettingsRoutePatterns {
    const val SETTINGS = "settings"
    const val SETTINGS_DESTINATION = "settings?backupUri={backupUri}&openOpenSubtitlesSignIn={openOpenSubtitlesSignIn}&openTrakt={openTrakt}"
    const val PARENTAL_CONTROL_GROUPS = "parental_control_groups/{providerId}"
}

/**
 * Registers settings-owned destinations without depending on the app navigation
 * controller or route codec. The app supplies the platform/composition content.
 */
fun NavGraphBuilder.registerSettingsGraph(
    actions: NavigationActions,
    platformHost: SettingsPlatformHost,
    navigationDestinations: List<UiDestination>,
    settingsContent: @Composable (
        backupUri: String?,
        openOpenSubtitlesSignIn: Boolean,
        openTrakt: Boolean,
        SettingsPlatformHost,
        List<UiDestination>,
        onBack: () -> Unit,
    ) -> Unit,
    parentalControlContent: @Composable (
        onBack: () -> Unit,
        navigationDestinations: List<UiDestination>,
    ) -> Unit,
) {
    composable(
        route = SettingsRoutePatterns.SETTINGS_DESTINATION,
        arguments = listOf(
            navArgument("backupUri") { type = NavType.StringType; defaultValue = "" },
            navArgument("openOpenSubtitlesSignIn") { type = NavType.BoolType; defaultValue = false },
            navArgument("openTrakt") { type = NavType.BoolType; defaultValue = false },
        )
    ) { backStackEntry ->
        val backupUri = backStackEntry.arguments?.getString("backupUri")?.takeIf { it.isNotBlank() }
        val openOpenSubtitlesSignIn = backStackEntry.arguments?.getBoolean("openOpenSubtitlesSignIn") == true
        val openTrakt = backStackEntry.arguments?.getBoolean("openTrakt") == true
        settingsContent(backStackEntry.savedStateHandle.oneTimeArgument(backupUri), openOpenSubtitlesSignIn, openTrakt, platformHost, navigationDestinations, actions::back)
    }

    composable(
        route = SettingsRoutePatterns.PARENTAL_CONTROL_GROUPS,
        arguments = listOf(
            navArgument("providerId") { type = NavType.LongType }
        )
    ) {
        parentalControlContent(actions::back, navigationDestinations)
    }
}
