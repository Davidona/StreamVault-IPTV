package com.streamvault.feature.catalog.presentation.components.dialogs

import com.streamvault.core.ui.components.dialogs.dialogPanel
import com.streamvault.feature.catalog.presentation.components.localizedName
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.components.dialogs.rememberDialogOpenGestureBlocker
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Alignment
import com.streamvault.domain.model.Category
import kotlinx.coroutines.delay

@Composable
fun CategoryOptionsDialog(
    category: Category,
    onDismissRequest: () -> Unit,
    onSetAsDefault: (() -> Unit)? = null,
    isPinned: Boolean = false,
    onTogglePinned: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onHide: (() -> Unit)? = null,
    onHideFromLiveTV: (() -> Unit)? = null,
    onClearAll: (() -> Unit)? = null,
    onToggleLock: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onReorderChannels: (() -> Unit)? = null,
    onOrganizeM3u: (() -> Unit)? = null
) {
    var canInteract by remember { mutableStateOf(false) }
    val blockOpenGesture = rememberDialogOpenGestureBlocker()
    val actionsFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Every action is secondary, so initial focus goes to the first row. Requesting a focus group moves focus to
        // its first focusable child, which spares tracking which of the optional rows is present (Cancel if none).
        actionsFocusRequester.requestFocusSafely(tag = "CategoryOptionsDialog", target = "first action")
        delay(500)
        canInteract = true
    }

    val safeDismiss = { if (canInteract) onDismissRequest() }

    Dialog(
        onDismissRequest = safeDismiss,
        properties = DialogProperties(
            dismissOnBackPress = canInteract,
            dismissOnClickOutside = canInteract,
            usePlatformDefaultWidth = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val dialogWidth = when {
                maxWidth < 700.dp -> 0.9f
                maxWidth < 1280.dp -> 0.56f
                else -> 0.38f
            }
        Surface(
            modifier = Modifier
                .fillMaxWidth(dialogWidth)
                .onPreviewKeyEvent(blockOpenGesture)
                .dialogPanel(),
            shape = BrowseShapes.Panel,
            colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
        ) {
            Column(
                modifier = Modifier
                    .focusRequester(actionsFocusRequester)
                    .focusGroup()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Primary.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = category.localizedName(),
                    style = MaterialTheme.typography.headlineMedium,
                    color = OnSurface
                )
                Text(
                    text = stringResource(R.string.library_saved_manage_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurfaceDim
                )

                if (onSetAsDefault != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_set_default),
                        onClick = { if (canInteract) onSetAsDefault() }
                    )
                }

                if (onTogglePinned != null) {
                    PremiumDialogAction(
                        label = stringResource(
                            if (isPinned) R.string.category_options_unpin else R.string.category_options_pin
                        ),
                        onClick = {
                            if (canInteract) {
                                onTogglePinned()
                            }
                        }
                    )
                }

                if (onRename != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_rename),
                        onClick = { if (canInteract) onRename() }
                    )
                }

                if (onHide != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_hide),
                        onClick = {
                            if (canInteract) {
                                onHide()
                                onDismissRequest()
                            }
                        }
                    )
                }

                if (onHideFromLiveTV != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_hide_from_live_tv),
                        onClick = { if (canInteract) onHideFromLiveTV() }
                    )
                }

                if (onClearAll != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_clear_recent),
                        onClick = { if (canInteract) onClearAll() },
                        destructive = true
                    )
                }

                if (onReorderChannels != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_reorder),
                        onClick = {
                            if (canInteract) {
                                onReorderChannels()
                                onDismissRequest()
                            }
                        }
                    )
                }

                if (onOrganizeM3u != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.m3u_organize_items),
                        onClick = { if (canInteract) onOrganizeM3u() }
                    )
                }

                if (onToggleLock != null) {
                    PremiumDialogAction(
                        label = if (category.isUserProtected) {
                            stringResource(R.string.category_options_unlock)
                        } else {
                            stringResource(R.string.category_options_lock)
                        },
                        onClick = { if (canInteract) onToggleLock() }
                    )
                }

                if (onDelete != null) {
                    PremiumDialogAction(
                        label = stringResource(R.string.category_options_delete),
                        onClick = { if (canInteract) onDelete() },
                        destructive = true
                    )
                }

                Button(
                    onClick = safeDismiss,
                    modifier = Modifier.mouseClickable(onClick = safeDismiss),
                    shape = ButtonDefaults.shape(BrowseShapes.Control),
                    colors = secondaryButtonColors(),
                    border = focusRingButtonBorder(BrowseShapes.Control),
                    scale = ButtonDefaults.scale(focusedScale = BrowseFocusSpec.FocusedScale)
                ) {
                    Text(stringResource(R.string.category_options_cancel))
                }
            }
        }
        }
    }
}

@Composable
private fun PremiumDialogAction(
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false
) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().mouseClickable(onClick = onClick),
        shape = ButtonDefaults.shape(BrowseShapes.Control),
        colors = ButtonDefaults.colors(
            containerColor = if (destructive) MaterialTheme.colorScheme.errorContainer else BrowseColors.ControlContainer,
            focusedContainerColor = if (destructive) MaterialTheme.colorScheme.errorContainer else BrowseColors.SurfaceAccent,
            contentColor = if (destructive) MaterialTheme.colorScheme.onErrorContainer else BrowseColors.TextPrimary,
            focusedContentColor = if (destructive) MaterialTheme.colorScheme.onErrorContainer else BrowseColors.TextPrimary
        ),
        border = focusRingButtonBorder(BrowseShapes.Control),
        // A destructive row keeps its fill on focus (a solid Live fill fell under 3:1 against the ring), so the scale carries it.
        scale = ButtonDefaults.scale(focusedScale = 1.02f)
    ) {
        Text(label)
    }
}

