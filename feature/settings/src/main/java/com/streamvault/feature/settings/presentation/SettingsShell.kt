package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.layout.isPortraitLayout
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.text.style.TextOverflow

// Minimum touch target on a phone.
internal val SettingsPhoneTouchTarget = 48.dp

@Composable
internal fun SettingsLocalHeader(
    title: String,
    description: String,
    parentTitle: String?,
    onBack: (() -> Unit)?,
    onSearch: (() -> Unit)? = null,
    onExit: (() -> Unit)? = null,
    searchModifier: Modifier = Modifier,
    backModifier: Modifier = Modifier,
    badge: String? = null,
    // Spoken label for the back button when "Back to <parent>" would read badly (the root's parent is just "Back").
    backDescription: String? = null,
) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val layout = currentAppLayout()
    val phone = layout.isPhone
    // A phone always uses the compact header: a phone on its side is short, and a tablet's second pane is narrow.
    val portrait = isPortraitLayout() || phone
    val phoneLandscape = layout == AppLayout.PhoneLandscape
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (portrait) 48.dp else SettingsDesignTokens.headerMinHeight),
        horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null && parentTitle != null) {
            TvClickableSurface(
                onClick = onBack,
                modifier = if (phone) backModifier.sizeIn(minWidth = SettingsPhoneTouchTarget, minHeight = SettingsPhoneTouchTarget) else backModifier,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(SettingsDesignTokens.groupRadius)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = colors.groupSurface,
                    focusedContainerColor = colors.focusedSurface,
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(
                        BorderStroke(SettingsDesignTokens.focusStroke, colors.focusOutline),
                        shape = RoundedCornerShape(SettingsDesignTokens.groupRadius),
                    )
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            ) {
                Row(
                    // The surface does not hand its minimum size to its content: the row takes it, so the arrow is centred.
                    modifier = (if (phone) Modifier.sizeIn(minWidth = SettingsPhoneTouchTarget, minHeight = SettingsPhoneTouchTarget) else Modifier).padding(
                        horizontal = SettingsDesignTokens.space12,
                        vertical = SettingsDesignTokens.space8,
                    ),
                    horizontalArrangement = if (phone) {
                        Arrangement.spacedBy(SettingsDesignTokens.space8, Alignment.CenterHorizontally)
                    } else {
                        Arrangement.spacedBy(SettingsDesignTokens.space8)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = backDescription
                            ?: stringResource(R.string.settings_back_to_category, parentTitle),
                        tint = colors.primaryText,
                        modifier = Modifier.size(20.dp),
                    )
                    if (!portrait) Text(
                        text = parentTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primaryText,
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space4),
        ) {
            Text(
                text = title,
                style = if (portrait) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                maxLines = if (portrait) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryText,
                modifier = Modifier.semantics { heading() },
            )
            if (badge != null) {
                val badgeShape = RoundedCornerShape(50)
                val warning = AppColors.Warning
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = warning,
                    modifier = Modifier
                        .background(warning.copy(alpha = 0.16f), badgeShape)
                        .border(1.dp, warning.copy(alpha = 0.55f), badgeShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            if (!portrait && description.isNotBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.secondaryText,
                )
            }
        }
        if (onSearch != null) {
            TvIconButton(
                onClick = onSearch,
                modifier = if (phone) searchModifier.size(SettingsPhoneTouchTarget) else searchModifier,
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.settings_search_action),
                    tint = colors.primaryText,
                )
            }
        }
        // Closing the app is a television action: a phone leaves through the system gesture.
        if (onExit != null && !phone) {
            TvIconButton(onClick = onExit) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.settings_close_app),
                    tint = colors.primaryText,
                )
            }
        }
    }
    if (portrait && description.isNotBlank()) {
        if (phone) {
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.secondaryText,
                // Height is scarce on its side: one line there, two upright.
                maxLines = if (phoneLandscape) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
        }
    }
    }
}
