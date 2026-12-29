package com.streamvault.feature.catalog.presentation.components

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.shell.AppMessageState
import com.streamvault.core.ui.design.AppColors
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.vod.VodLibrarySync

/** An empty Movies or Series library: says whether it is still importing, and offers a refresh if not. */
@Composable
internal fun VodEmptyLibrary(
    sync: VodLibrarySync,
    noTitlesTitle: String,
    onRefresh: (() -> Unit)?,
    actionModifier: Modifier = Modifier,
) {
    val action: (@Composable () -> Unit)? = when {
        sync == VodLibrarySync.IMPORTING -> {
            { CircularProgressIndicator(color = AppColors.Brand) }
        }
        onRefresh != null -> {
            {
                DetailActionButton(
                    label = stringResource(R.string.vod_refresh_now),
                    onClick = onRefresh,
                    modifier = actionModifier,
                    primary = true,
                    icon = null,
                )
            }
        }
        else -> null
    }
    AppMessageState(
        title = when (sync) {
            VodLibrarySync.IMPORTING -> stringResource(R.string.vod_importing_title)
            VodLibrarySync.NOTHING_IMPORTED -> noTitlesTitle
            else -> stringResource(R.string.vod_sync_needed_title)
        },
        subtitle = stringResource(
            when (sync) {
                VodLibrarySync.IMPORTING -> R.string.vod_importing_subtitle
                VodLibrarySync.NOTHING_IMPORTED -> R.string.vod_nothing_imported_subtitle
                VodLibrarySync.REFRESH_FAILED -> R.string.vod_refresh_failed_subtitle
                VodLibrarySync.NEEDS_REFRESH -> R.string.vod_sync_needed_subtitle
            }
        ),
        action = action,
    )
}
