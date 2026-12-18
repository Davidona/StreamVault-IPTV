package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.OnSurfaceDim
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.feature.settings.R

/** Touch target of every action button and of the Wi-Fi row on a phone. */
private val TouchTarget = 48.dp

/**
 * Phone version of [RecordingActionsCard]: every action is a full-width 48dp button in one column (three buttons in
 * a row, as on television, would leave each about 80dp wide), and the Wi-Fi row is 48dp tall.
 */
@Composable
internal fun RecordingActionsCardPhone(
    wifiOnlyRecording: Boolean,
    onWifiOnlyRecordingChange: (Boolean) -> Unit,
    onChooseFolder: () -> Unit,
    onUseAppStorage: () -> Unit,
    onChangePattern: () -> Unit,
    onChangeRetention: () -> Unit,
    onChangeConcurrency: () -> Unit,
    onChangePadding: () -> Unit,
    onOpenBrowser: () -> Unit,
    onRepairSchedule: () -> Unit,
    onUseUsbStorage: (() -> Unit)?
) {
    val spacing = LocalAppSpacing.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_choose_folder), onChooseFolder)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_use_app_storage), onUseAppStorage)
            if (onUseUsbStorage != null) {
                PhoneRecordingActionButton(stringResource(R.string.settings_recording_use_usb_storage), onUseUsbStorage)
            }
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_pattern_title), onChangePattern)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_retention_title), onChangeRetention)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_concurrency_title), onChangeConcurrency)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_open_browser), onOpenBrowser)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_reconcile), onRepairSchedule)
            PhoneRecordingActionButton(stringResource(R.string.settings_recording_padding_title), onChangePadding)
            TvClickableSurface(
                onClick = { onWifiOnlyRecordingChange(!wifiOnlyRecording) },
                modifier = Modifier.fillMaxWidth(),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    focusedContainerColor = Primary.copy(alpha = 0.12f)
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(
                        border = androidx.compose.foundation.BorderStroke(2.dp, com.streamvault.core.ui.theme.FocusBorder),
                        shape = RoundedCornerShape(10.dp)
                    )
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = TouchTarget)
                        .padding(horizontal = spacing.xs, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_recording_wifi_only),
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = wifiOnlyRecording,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Primary,
                            checkedTrackColor = Primary.copy(alpha = 0.3f),
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = OnSurfaceDim.copy(alpha = 0.2f)
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneRecordingActionButton(label: String, onClick: () -> Unit) {
    RecordingActionButton(
        label = label,
        accent = OnBackground,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    )
}
