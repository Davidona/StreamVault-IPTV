package com.streamvault.feature.catalog.presentation.components.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.feature.catalog.R
import kotlinx.coroutines.delay

@Composable
fun DeleteGroupDialog(
    groupName: String,
    onDismissRequest: () -> Unit,
    onConfirmDelete: () -> Unit,
    body: String = stringResource(R.string.home_delete_group_body, groupName)
) {
    var canInteract by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(500)
        canInteract = true
    }

    val safeDismiss = { if (canInteract) onDismissRequest() }

    // Same dialog as the Live delete-group dialog: the shared footer buttons keep Cancel apart from the panel and mark
    // Delete as the one destructive action.
    PremiumDialog(
        title = stringResource(R.string.home_delete_group_title),
        subtitle = body,
        onDismissRequest = safeDismiss,
        widthFraction = 0.36f,
        content = {},
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.home_delete_group_cancel),
                onClick = safeDismiss
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.home_delete_group_confirm),
                onClick = { if (canInteract) onConfirmDelete() },
                destructive = true
            )
        }
    )
}
