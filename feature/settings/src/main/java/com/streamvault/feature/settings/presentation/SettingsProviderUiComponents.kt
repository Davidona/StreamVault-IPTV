package com.streamvault.feature.settings.presentation

import com.streamvault.feature.settings.presentation.*

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.Secondary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.ProviderAvailabilityStatus
import com.streamvault.domain.model.ProviderStatus
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

@Composable
public fun ProviderSelectorTab(
    provider: Provider,
    isSelected: Boolean,
    isActive: Boolean,
    showType: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .mouseClickable(
                focusRequester = focusRequester,
                onClick = onClick
            ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) Primary.copy(alpha = 0.18f) else SurfaceElevated,
            focusedContainerColor = Primary.copy(alpha = 0.34f)
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isSelected) Primary.copy(alpha = 0.45f) else com.streamvault.core.ui.design.AppColors.Divider
                )
            ),
            focusedBorder = Border(
                border = BorderStroke(
                    width = 2.dp,
                    color = Primary
                )
            )
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = provider.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = OnBackground,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (showType) {
                    Text(
                        text = if (ManagedPlaylists.isManagedPlaylist(provider)) {
                            stringResource(R.string.settings_provider_source_playlist)
                        } else {
                            provider.type.name
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
            if (isActive) {
                Text(
                    text = stringResource(R.string.settings_provider_in_use),
                    style = MaterialTheme.typography.labelSmall,
                    // Primary on the focused chip (primary at 34%) measured 4.07:1 in classic_blue, under the 4.5 floor.
                    color = OnBackground,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
public fun ProviderCompactStat(
    title: String,
    count: Int
) {
    ProviderCompactStat(
        title = title,
        value = ProviderCatalogCountUiModel(count, ProviderCatalogCountStatus.READY)
    )
}

@Composable
public fun ProviderCompactStat(
    title: String,
    value: ProviderCatalogCountUiModel,
    syncingLabel: String = stringResource(R.string.settings_catalog_count_syncing),
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val compact = maxWidth < 100.dp
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = SettingsDetailShapes.Row,
            colors = SurfaceDefaults.colors(
                containerColor = com.streamvault.core.ui.design.AppColors.current.canvas.copy(alpha = 0.6f)
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = if (compact) 8.dp else 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Text(
                    text = value.count.toString(),
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = OnBackground
                )
                providerCatalogStatusTagText(value, syncingLabel)?.let { tag ->
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = Secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun providerCatalogStatusTagText(
    value: ProviderCatalogCountUiModel,
    syncingLabel: String
): String? = when (value.status) {
    ProviderCatalogCountStatus.QUEUED -> stringResource(R.string.settings_catalog_count_queued)
    ProviderCatalogCountStatus.SYNCING -> syncingLabel
    ProviderCatalogCountStatus.PARTIAL -> stringResource(R.string.settings_catalog_count_partial)
    ProviderCatalogCountStatus.FAILED -> stringResource(R.string.settings_catalog_count_failed)
    ProviderCatalogCountStatus.PENDING,
    ProviderCatalogCountStatus.READY -> null
}

public fun ProviderCatalogCountUiModel.shouldShowCatalogStatusTag(): Boolean =
    status != ProviderCatalogCountStatus.PENDING && status != ProviderCatalogCountStatus.READY

@Composable
public fun ProviderStatusBadge(
    status: ProviderStatus,
    requiresAttention: Boolean = false
) {
    val (label, color) = when (status) {
        ProviderStatus.ACTIVE -> stringResource(R.string.settings_status_active) to Primary
        ProviderStatus.PARTIAL -> stringResource(
            if (requiresAttention) {
                R.string.settings_status_requires_attention
            } else {
                R.string.settings_status_partial
            }
        ) to Secondary
        ProviderStatus.ERROR -> stringResource(R.string.settings_status_error) to ErrorColor
        ProviderStatus.EXPIRED -> stringResource(R.string.settings_status_expired) to ErrorColor
        ProviderStatus.DISABLED -> stringResource(R.string.settings_status_disabled) to TextSecondary
        ProviderStatus.UNKNOWN -> stringResource(R.string.settings_status_unknown) to TextSecondary
    }

    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), SettingsDetailShapes.Badge)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
public fun ProviderConnectionStatusBadge(availability: ProviderAvailabilityUiState) {
    val (label, color) = when {
        availability.isChecking -> stringResource(R.string.settings_provider_connection_checking) to Secondary
        else -> when (availability.status) {
            ProviderAvailabilityStatus.ONLINE ->
                stringResource(R.string.settings_provider_connection_online) to Primary
            ProviderAvailabilityStatus.UNAVAILABLE ->
                stringResource(R.string.settings_provider_connection_unavailable) to ErrorColor
            ProviderAvailabilityStatus.AUTHENTICATION_REQUIRED ->
                stringResource(R.string.settings_provider_connection_authentication_required) to ErrorColor
            ProviderAvailabilityStatus.UNKNOWN ->
                stringResource(R.string.settings_provider_connection_unknown) to TextSecondary
        }
    }

    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), SettingsDetailShapes.Badge)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}
