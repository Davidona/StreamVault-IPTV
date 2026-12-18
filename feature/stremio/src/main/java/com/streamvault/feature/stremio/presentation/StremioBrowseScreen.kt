package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.stremio.R
import com.streamvault.feature.stremio.api.StremioScaffoldContent
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.model.stremio.StremioMetaPreview
import com.streamvault.domain.model.stremio.installFingerprint

@Composable
internal fun StremioBrowseScreen(
    scaffold: StremioScaffoldContent,
    showContinueWatching: Boolean,
    addonsViewModel: AddonsViewModel,
    browseViewModel: StremioCatalogBrowseViewModel,
    onManageAddons: () -> Unit,
    onOpenItem: (Long, StremioMetaPreview) -> Unit,
    onOpenHistory: (StremioPlaybackHistory, Long) -> Unit
) {
    val addonsState = addonsViewModel.state.collectAsStateWithLifecycle().value
    var showContinueWatchingDialog by rememberSaveable { mutableStateOf(false) }
    if (showContinueWatchingDialog && currentAppLayout().isPhone) {
        // On a phone the list stays inside the shell, so the bottom bar and the content gutter remain.
        scaffold(
            AppDestination.Addons,
            stringResource(R.string.stremio_continue_watching),
            null,
            true,
            false,
            false
        ) {
            StremioViewingContent(onBack = { showContinueWatchingDialog = false }, onOpen = { addonId, history -> onOpenHistory(history, addonId) }, onDetails = onOpenItem)
        }
        return
    }
    if (showContinueWatchingDialog) {
        StremioViewingContent(onBack = { showContinueWatchingDialog = false }, onOpen = { addonId, history -> onOpenHistory(history, addonId) }, onDetails = onOpenItem)
        return
    }
    scaffold(
        AppDestination.Addons,
        stringResource(R.string.stremio_browse_title),
        null,
        true,
        false,
        false
    ) {
        StremioCatalogBrowseContent(
            viewModel = browseViewModel,
            onOpenItem = onOpenItem,
            onManageAddons = onManageAddons,
            onContinueWatching = if (showContinueWatching) {
                { showContinueWatchingDialog = true }
            } else null
        )
    }

}
