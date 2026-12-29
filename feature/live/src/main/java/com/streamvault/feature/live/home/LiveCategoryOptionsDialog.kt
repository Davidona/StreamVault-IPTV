package com.streamvault.feature.live.home

import com.streamvault.core.ui.components.dialogs.dialogPanel
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.rememberDialogOpenGestureBlocker
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.domain.model.Category
import kotlinx.coroutines.delay

data class LiveCategoryOptionsDialogLabels(
    val hint: String,
    val setDefault: String,
    val pin: String,
    val unpin: String,
    val rename: String,
    val hide: String,
    val hideFromLiveTv: String,
    val clearRecent: String,
    val hiddenChannels: String,
    val reorder: String,
    val useDefaultChannelOrder: String,
    val reorderCategories: String,
    val manageOnPhone: String,
    val organizeM3u: String,
    val lock: String,
    val unlock: String,
    val delete: String,
    val cancel: String
)

@Composable
fun LiveCategoryOptionsDialog(
    category: Category,
    labels: LiveCategoryOptionsDialogLabels,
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
    onManageOnPhone: (() -> Unit)? = null,
    onOrganizeM3u: (() -> Unit)? = null,
    onUseDefaultChannelOrder: (() -> Unit)? = null,
    onReorderCategories: (() -> Unit)? = null,
    onShowHiddenChannels: (() -> Unit)? = null
) {
    var canInteract by remember { mutableStateOf(false) }
    val blockOpenGesture = rememberDialogOpenGestureBlocker()
    LaunchedEffect(Unit) {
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
            val dialogMaxHeight = (maxHeight - 32.dp).coerceAtLeast(120.dp)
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
                        .heightIn(max = dialogMaxHeight)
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
                        text = labels.hint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfaceDim
                    )

                    FocusSafeLazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (onSetAsDefault != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.setDefault,
                                onClick = { if (canInteract) onSetAsDefault() }
                            )
                        }

                        if (onTogglePinned != null) item {
                            LiveCategoryOptionsAction(
                                label = if (isPinned) labels.unpin else labels.pin,
                                onClick = { if (canInteract) onTogglePinned() }
                            )
                        }

                        if (onRename != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.rename,
                                onClick = { if (canInteract) onRename() }
                            )
                        }

                        if (onHide != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.hide,
                                onClick = {
                                    if (canInteract) {
                                        onHide()
                                        onDismissRequest()
                                    }
                                }
                            )
                        }

                        if (onHideFromLiveTV != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.hideFromLiveTv,
                                onClick = { if (canInteract) onHideFromLiveTV() }
                            )
                        }

                        if (onClearAll != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.clearRecent,
                                onClick = { if (canInteract) onClearAll() },
                                destructive = true
                            )
                        }

                        if (onReorderChannels != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.reorder,
                                onClick = {
                                    if (canInteract) {
                                        onReorderChannels()
                                        onDismissRequest()
                                    }
                                }
                            )
                        }

                        if (onManageOnPhone != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.manageOnPhone,
                                onClick = {
                                    if (canInteract) {
                                        onManageOnPhone()
                                        onDismissRequest()
                                    }
                                }
                            )
                        }

                        if (onUseDefaultChannelOrder != null) item {
                            LiveCategoryOptionsAction(label = labels.useDefaultChannelOrder, onClick = {
                                if (canInteract) { onUseDefaultChannelOrder(); onDismissRequest() }
                            })
                        }
                        if (onReorderCategories != null) item {
                            LiveCategoryOptionsAction(label = labels.reorderCategories, onClick = {
                                if (canInteract) { onReorderCategories(); onDismissRequest() }
                            })
                        }

                        if (onShowHiddenChannels != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.hiddenChannels,
                                onClick = { if (canInteract) { onShowHiddenChannels(); onDismissRequest() } }
                            )
                        }

                        if (onOrganizeM3u != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.organizeM3u,
                                onClick = { if (canInteract) onOrganizeM3u() }
                            )
                        }

                        if (onToggleLock != null) item {
                            LiveCategoryOptionsAction(
                                label = if (category.isUserProtected) labels.unlock else labels.lock,
                                onClick = { if (canInteract) onToggleLock() }
                            )
                        }

                        if (onDelete != null) item {
                            LiveCategoryOptionsAction(
                                label = labels.delete,
                                onClick = { if (canInteract) onDelete() },
                                destructive = true
                            )
                        }

                        item {
                            Button(
                                onClick = safeDismiss,
                                modifier = Modifier.mouseClickable(onClick = safeDismiss),
                                shape = ButtonDefaults.shape(BrowseShapes.Control),
                                colors = secondaryButtonColors(),
                                border = focusRingButtonBorder(BrowseShapes.Control),
                                scale = ButtonDefaults.scale(focusedScale = BrowseFocusSpec.FocusedScale)
                            ) {
                                Text(labels.cancel)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveCategoryOptionsAction(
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
