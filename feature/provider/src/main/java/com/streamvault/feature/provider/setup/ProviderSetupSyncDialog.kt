package com.streamvault.feature.provider.setup

import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.TvInitialFocus
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.provider.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.progress.extractProgressFraction
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.design.browse.*

@Composable
fun SyncProgressDialog(
    message: String,
    quickConnectCode: String? = null,
    serverUrl: String? = null,
    onCancel: (() -> Unit)? = null
) {
    if (quickConnectCode != null && serverUrl != null) {
        val qrCodeBitmap = remember(quickConnectCode, serverUrl) {
            generateJellyfinQuickConnectQrCode(serverUrl, quickConnectCode)
        }
        PremiumDialog(
            title = stringResource(R.string.setup_jellyfin_quick_connect),
            subtitle = stringResource(R.string.setup_jellyfin_quick_connect_subtitle),
            // Back cancels the running setup when it can be cancelled.
            onDismissRequest = { onCancel?.invoke() },
            widthFraction = 0.38f,
            heightFraction = null,
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Phone: the code is read on the same device, so there is nothing to scan the QR with.
                    if (qrCodeBitmap != null && !currentAppLayout().isPhone) {
                        Box(
                            modifier = Modifier
                                .size(200.dp)
                                .background(Color.White, BrowseShapes.Artwork)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = qrCodeBitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.setup_jellyfin_quick_connect_qr),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.setup_jellyfin_quick_connect_code, quickConnectCode),
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            },
            footer = { SyncProgressCancelButton(onCancel) }
        )
    } else {
        val fraction = extractProgressFraction(message)
        val animatedFraction by animateFloatAsState(
            targetValue = fraction ?: 0f,
            animationSpec = tween(durationMillis = 400),
            label = "syncFraction"
        )
        PremiumDialog(
            title = stringResource(R.string.settings_syncing_title),
            subtitle = stringResource(R.string.settings_syncing_subtitle),
            // Back cancels the running setup when it can be cancelled.
            onDismissRequest = { onCancel?.invoke() },
            widthFraction = 0.32f,
            heightFraction = null,
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = Primary)
                    StatusPill(
                        label = stringResource(R.string.settings_syncing_btn),
                        containerColor = PrimaryGlow
                    )
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { animatedFraction },
                            color = Primary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(
                            color = Primary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnBackground,
                        textAlign = TextAlign.Center
                    )
                }
            },
            footer = { SyncProgressCancelButton(onCancel) }
        )
    }
}

/**
 * Secondary Cancel action for the connect/sync dialog. It is the only action in the dialog,
 * so it takes initial focus explicitly (AGENTS.md rule 17).
 */
@Composable
private fun SyncProgressCancelButton(onCancel: (() -> Unit)?) {
    if (onCancel == null) return
    val focusRequester = remember { FocusRequester() }
    PremiumDialogFooterButton(
        label = stringResource(R.string.add_group_cancel),
        onClick = onCancel,
        modifier = Modifier.focusRequester(focusRequester)
    )
    TvInitialFocus(focusRequester)
}

// ??? ActionButton ?????????????????????????????????????????????????????????????
