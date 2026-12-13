package com.streamvault.feature.settings.presentation

import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isPortraitLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.shell.CoreAppScreenScaffold
import com.streamvault.core.ui.components.shell.UiDestination
import com.streamvault.feature.settings.R

internal enum class SettingsLayoutMode { COMPACT, TV }

internal fun settingsLayoutMode(widthDp: Int): SettingsLayoutMode =
    if (widthDp < 600) SettingsLayoutMode.COMPACT else SettingsLayoutMode.TV

@Composable
internal fun SettingsScreenFrame(
    currentRoute: String,
    destinations: List<UiDestination>,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // A phone on its side gets the shell too, so the other destinations stay one tap away.
    if ((isPortraitLayout() || currentAppLayout().isPhone) && destinations.isNotEmpty()) {
        CoreAppScreenScaffold(
            currentDestinationId = currentRoute,
            destinations = destinations,
            onDestinationSelected = onNavigate,
            title = stringResource(R.string.settings_title),
            modifier = modifier,
            // Settings draws its own title row with Back and search. Read by the phone frame only: the television
            // never reaches this call.
            topBarVisible = false,
            showScreenHeader = false
        ) {
            Box(Modifier.fillMaxSize(), content = content)
        }
    } else {
        Box(modifier, content = content)
    }
}

@Composable
internal fun SettingsAdaptiveLayout(
    compactNavigationVisible: Boolean = false,
    navigation: @Composable (compact: Boolean) -> Unit,
    content: @Composable (compact: Boolean) -> Unit
) {
    val phone = currentAppLayout().isPhone
    // Phones decide here, on purpose: a phone on its side and an upright tablet (600dp or wider) get a 200dp category
    // list beside the content; an upright phone keeps one pane at a time. The television rules below are untouched.
    val phoneTwoPane = phone && isWidePhoneLayout()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactLayout = if (phone) {
            !phoneTwoPane
        } else {
            isPortraitLayout() || settingsLayoutMode(maxWidth.value.toInt()) == SettingsLayoutMode.COMPACT
        }
        if (compactLayout) {
            Box(Modifier.fillMaxSize()) {
                if (compactNavigationVisible) navigation(true) else content(true)
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                navigation(false)
                Box(Modifier.weight(1f).fillMaxHeight()) { content(false) }
            }
        }
    }
}
