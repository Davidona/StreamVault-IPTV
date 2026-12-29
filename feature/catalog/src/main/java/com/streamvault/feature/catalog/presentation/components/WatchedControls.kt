package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.AppDialogButton
import com.streamvault.core.ui.components.dialogs.AppAlertDialog
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.catalog.R

private val WatchedTickSize = 16.dp

/** Icon of the action that changes a title from [watched] to the other state. Never a tick: that means watched. */
internal fun watchedActionIcon(watched: Boolean): ImageVector =
    if (watched) Icons.Filled.VisibilityOff else Icons.Filled.Visibility

/** Tick on the artwork of a watched title, on its own scrim. Null [contentDescription] when the card says it. */
@Composable
internal fun WatchedTick(contentDescription: String?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = BadgeScrimAlpha), BrowseShapes.Control)
            .padding(LocalAppSpacing.current.xxs)
    ) {
        Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(WatchedTickSize)
        )
    }
}

/** Asked first because resume positions and watched marks of the whole season go. Cancel takes the initial focus. */
@Composable
internal fun SeasonUnwatchedDialog(seasonName: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { cancelFocus.requestFocus() }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            AppDialogButton(
                text = stringResource(R.string.watched_unmark_season),
                onClick = onConfirm,
                primary = true
            )
        },
        dismissButton = {
            AppDialogButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                primary = false,
                focusRequester = cancelFocus
            )
        },
        title = {
            Text(
                text = seasonName,
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Text(
                text = stringResource(R.string.watched_unmark_season_message),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary
            )
        },
        containerColor = BrowseColors.SurfaceElevated,
        titleContentColor = BrowseColors.TextPrimary,
        textContentColor = BrowseColors.TextSecondary
    )
}
