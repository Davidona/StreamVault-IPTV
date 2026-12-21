package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.feature.settings.R

/** What a saved provider is to the source the user is watching now. */
enum class ProviderUse {
    NotInUse,

    /** The provider is the source by itself. */
    InUse,

    /** A combined source is in use and this provider is switched on in it. */
    InCombinedSource
}

/**
 * Follows the Live TV source, the choice the user made, and not the active provider flag: that flag stays on one provider
 * while a combined source is in use, so it would mark a provider "In use" that is not the source.
 */
internal fun providerUse(
    providerId: Long,
    activeLiveSource: ActiveLiveSource?,
    activeProviderId: Long?,
    combinedProfiles: List<CombinedM3uProfile>
): ProviderUse {
    val combined = (activeLiveSource as? ActiveLiveSource.CombinedM3uSource)
        ?.let { source -> combinedProfiles.firstOrNull { it.id == source.profileId } }
    if (combined != null) {
        val isMember = combined.members.any { it.providerId == providerId && it.enabled }
        return if (isMember) ProviderUse.InCombinedSource else ProviderUse.NotInUse
    }
    val inUseId = (activeLiveSource as? ActiveLiveSource.ProviderSource)?.providerId ?: activeProviderId
    return if (providerId == inUseId) ProviderUse.InUse else ProviderUse.NotInUse
}

internal fun SettingsUiState.providerUse(providerId: Long): ProviderUse =
    providerUse(providerId, activeLiveSource, activeProviderId, combinedProfiles)

/** Fill of a provider tab or combined source chip: the app's selected fill, or the quiet secondary one. */
internal fun sourceTabContainer(palette: AppPalette, selected: Boolean): Color =
    if (selected) palette.selectedContainer else palette.surfaceAccent

internal fun sourceTabContent(palette: AppPalette, selected: Boolean): Color =
    if (selected) palette.onSelectedContainer else palette.textPrimary

/** The check mark and label that mark the source in use, the same on provider tabs, provider cards and combined sources. */
@Composable
internal fun SourceInUseBadge(
    modifier: Modifier = Modifier,
    inCombinedSource: Boolean = false
) {
    Row(
        modifier = modifier
            .background(AppColors.SurfaceAccent, SettingsDetailShapes.Badge)
            .padding(horizontal = SettingsDesignTokens.space8, vertical = SettingsDesignTokens.space4),
        horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space4),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = AppColors.TextPrimary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = stringResource(
                if (inCombinedSource) R.string.settings_provider_in_combined else R.string.settings_provider_in_use
            ),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = AppColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Lets a long server name wrap after its dots and hyphens instead of inside a word. */
internal fun breakableProviderName(name: String): String =
    if (name.length <= 24 || ' ' in name) name else name.replace(Regex("[.-]"), "$0\u200B")
