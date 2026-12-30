package com.streamvault.feature.system.presentation.welcome

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.components.phone.PhoneScrollColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browseBackdrop
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.feature.system.R
import com.streamvault.feature.system.api.WelcomeSyncProgress

/** Touch target floor for buttons and the checkbox row. */
private val TouchTarget = 48.dp

/** Widest the welcome card grows, so a tablet does not stretch it. */
private val CardMaxWidth = 560.dp

/**
 * Phone version of [WelcomeContent]: same backdrop and hero card as the television layout, with phone copy, full width
 * buttons, a scrolling card and its own handling of the system bars (the welcome screen sits outside the app shell).
 */
@Composable
internal fun WelcomeContentPhone(
    hasProviders: Boolean?,
    syncProgress: WelcomeSyncProgress?,
    onNavigateToHome: () -> Unit,
    onNavigateToSetup: () -> Unit,
    dontAskAgain: Boolean,
    onDontAskAgainChanged: (Boolean) -> Unit,
    isLoadingSlow: Boolean = false,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .browseBackdrop()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(spacing.screenGutter),
            contentAlignment = Alignment.Center
        ) {
            when (hasProviders) {
                false -> WelcomeStartCardPhone(
                    dontAskAgain = dontAskAgain,
                    onDontAskAgainChanged = onDontAskAgainChanged,
                    onNavigateToHome = onNavigateToHome,
                    onNavigateToSetup = onNavigateToSetup,
                )

                else -> WelcomeLoadingCardPhone(syncProgress = syncProgress, isLoadingSlow = isLoadingSlow)
            }
        }
    }
}

@Composable
private fun WelcomeLoadingCardPhone(syncProgress: WelcomeSyncProgress?, isLoadingSlow: Boolean) {
    val spacing = LocalAppSpacing.current
    Surface(
        modifier = Modifier
            .widthIn(max = CardMaxWidth)
            .fillMaxWidth(),
        shape = BrowseShapes.Hero,
        colors = SurfaceDefaults.colors(containerColor = BrowseColors.Surface.copy(alpha = 0.9f))
    ) {
        PhoneScrollColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            val pillLabel = if (syncProgress != null) {
                stringResource(sectionLabelRes(syncProgress.section))
            } else {
                stringResource(R.string.app_name)
            }
            val pillColor = if (syncProgress != null) {
                sectionColor(syncProgress.section)
            } else {
                BrowseColors.BrandMuted
            }
            StatusPill(
                label = pillLabel,
                containerColor = pillColor,
                textStyle = MaterialTheme.typography.labelMedium
            )
            if (syncProgress == null) {
                CircularProgressIndicator(color = BrowseColors.Brand)
            }
            Text(
                text = stringResource(R.string.welcome_loading_title),
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = if (syncProgress != null && syncProgress.currentLabel.isNotBlank()) {
                syncProgress.currentLabel
            } else {
                stringResource(welcomeLoadingSubtitleRes(isLoadingSlow))
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (syncProgress != null) {
                if (syncProgress.total > 0) {
                    LinearProgressIndicator(
                        progress = { syncProgress.current.toFloat() / syncProgress.total.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = BrowseColors.Brand,
                        trackColor = BrowseColors.BrandMuted
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = BrowseColors.Brand,
                        trackColor = BrowseColors.BrandMuted
                    )
                }
                Text(
                    text = pluralStringResource(R.plurals.sync_items_indexed_format, syncProgress.itemsIndexed, syncProgress.itemsIndexed),
                    style = MaterialTheme.typography.labelLarge,
                    color = BrowseColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun WelcomeStartCardPhone(
    dontAskAgain: Boolean,
    onDontAskAgainChanged: (Boolean) -> Unit,
    onNavigateToHome: () -> Unit,
    onNavigateToSetup: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    // Side by side on a phone on its side (or an upright tablet); stacked, primary on top, otherwise.
    val sideBySide = isWidePhoneLayout()
    Surface(
        modifier = Modifier
            .widthIn(max = CardMaxWidth)
            .fillMaxWidth(),
        shape = BrowseShapes.Hero,
        colors = SurfaceDefaults.colors(containerColor = BrowseColors.Surface.copy(alpha = 0.9f))
    ) {
        PhoneScrollColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            StatusPill(
                label = stringResource(R.string.app_name),
                containerColor = BrowseColors.BrandMuted,
                textStyle = MaterialTheme.typography.labelMedium
            )
            Text(
                text = stringResource(R.string.welcome_phone_title),
                style = MaterialTheme.typography.headlineSmall,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.welcome_phone_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
            if (sideBySide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    SetupProviderButton(onNavigateToSetup, Modifier.weight(1f))
                    SetupLaterButton(onNavigateToHome, Modifier.weight(1f))
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    SetupProviderButton(onNavigateToSetup, Modifier.fillMaxWidth())
                    SetupLaterButton(onNavigateToHome, Modifier.fillMaxWidth())
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TouchTarget)
                    .toggleable(
                        value = dontAskAgain,
                        role = Role.Checkbox,
                        onValueChange = onDontAskAgainChanged,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                Checkbox(
                    checked = dontAskAgain,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = BrowseColors.Brand,
                        uncheckedColor = BrowseColors.TextSecondary,
                        checkmarkColor = BrowseColors.OnPrimary,
                    ),
                )
                Text(
                    text = stringResource(R.string.welcome_dont_ask_again),
                    style = MaterialTheme.typography.bodyLarge,
                    color = BrowseColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** The one primary action of the screen: filled brand, centred label. */
@Composable
private fun SetupProviderButton(onClick: () -> Unit, modifier: Modifier) {
    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = TouchTarget),
        colors = browsePrimaryButtonColors()
    ) {
        Text(
            text = stringResource(R.string.welcome_setup_provider),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SetupLaterButton(onClick: () -> Unit, modifier: Modifier) {
    TvSecondaryButton(
        onClick = onClick,
        modifier = modifier,
        minHeight = TouchTarget
    ) {
        Text(
            text = stringResource(R.string.welcome_setup_later),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
