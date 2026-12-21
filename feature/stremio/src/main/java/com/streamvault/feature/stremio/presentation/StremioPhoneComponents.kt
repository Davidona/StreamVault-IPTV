package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.stremio.R

/** The smallest touch target on a phone: 48dp x 48dp. */
internal val StremioPhoneTouchTarget = 48.dp

/** Minimum height of a list row on a phone. */
internal val StremioPhoneRowMinHeight = 56.dp

/** Widest a centred empty or error state grows, so an upright tablet does not stretch the text. */
internal val StremioPhoneMessageMaxWidth = 360.dp

private val ChipIconSize = 18.dp
private val ChipMaxWidth = 280.dp

/**
 * Padding that puts content on the screen gutter. The phone shell already pads a screen by [LocalPhoneContentGutter];
 * this is the rest of the way to the screen gutter.
 */
@Composable
internal fun stremioPhoneInnerGutter(): Dp =
    (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)

/** 48dp minimum height on a phone; the television keeps the modifier chain it had. */
@Composable
internal fun Modifier.stremioPhoneTouchHeight(): Modifier =
    if (currentAppLayout().isPhone) heightIn(min = StremioPhoneTouchTarget) else this

@Composable
internal fun StremioPhoneIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TvIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(StremioPhoneTouchTarget),
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}

/** Back button at the start, an optional title and subtitle, then trailing actions. Every control is 48dp. */
@Composable
internal fun StremioPhoneBackBar(
    backDescription: String,
    onBack: () -> Unit,
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = StremioPhoneTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StremioPhoneIconButton(Icons.AutoMirrored.Filled.ArrowBack, backDescription, onBack)
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = spacing.xs),
            verticalArrangement = Arrangement.Center,
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/**
 * A 48dp chip. The selected chip is marked by a check and the tonal fill (never colour alone); a locked chip carries a
 * lock icon.
 */
@Composable
internal fun StremioPhoneChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    locked: Boolean = false,
    leadingIcon: ImageVector? = null,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated
    val ink = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = StremioPhoneTouchTarget)
            .widthIn(max = ChipMaxWidth)
            .semantics { this.selected = selected; role = Role.Tab },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = ink,
            focusedContainerColor = container,
            focusedContentColor = ink,
            disabledContainerColor = BrowseColors.SurfaceElevated,
            disabledContentColor = BrowseColors.TextTertiary,
        ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = StremioPhoneTouchTarget)
                .padding(horizontal = spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            }
            if (locked) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.a11y_locked),
                    modifier = Modifier.size(ChipIconSize),
                )
            }
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A message panel; an error carries a warning icon as well as the error ink. */
@Composable
internal fun StremioPhoneMessage(message: String, modifier: Modifier = Modifier, error: Boolean = false) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .browsePanel(BrowseShapes.Control)
            .padding(horizontal = spacing.sm, vertical = spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = BrowseColors.Live,
                modifier = Modifier.size(ChipIconSize),
            )
        }
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            color = if (error) BrowseColors.Live else BrowseColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** An error line with a 48dp Retry-style action beside it. */
@Composable
internal fun StremioPhoneErrorRow(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Warning,
            contentDescription = null,
            tint = BrowseColors.Live,
            modifier = Modifier.size(ChipIconSize),
        )
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            color = BrowseColors.Live,
            style = MaterialTheme.typography.bodyMedium,
        )
        StremioPhoneSecondaryButton(label = actionLabel, onClick = onAction)
    }
}

/** Secondary (filled control, no stroke) button of at least 48dp. */
@Composable
internal fun StremioPhoneSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    busy: Boolean = false,
) {
    val spacing = LocalAppSpacing.current
    com.streamvault.core.ui.interaction.TvSecondaryButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minHeight = StremioPhoneTouchTarget,
    ) {
        if (busy) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(ChipIconSize),
                strokeWidth = 2.dp,
                color = BrowseColors.Brand,
            )
        } else if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(ChipIconSize))
        }
        Text(
            text = label,
            modifier = Modifier.padding(start = if (busy || leadingIcon != null) spacing.xs else 0.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** The one primary action of a screen: filled brand, at least 48dp, full width unless a modifier says otherwise. */
@Composable
internal fun StremioPhonePrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val spacing = LocalAppSpacing.current
    com.streamvault.core.ui.interaction.TvPrimaryButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = StremioPhoneTouchTarget),
        enabled = enabled,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(ChipIconSize))
        }
        Text(
            text = label,
            modifier = Modifier.padding(start = if (leadingIcon != null) spacing.xs else 0.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Centred empty, loading or error state. */
@Composable
internal fun StremioPhoneCenteredState(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = StremioPhoneMessageMaxWidth).padding(horizontal = spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            content = content,
        )
    }
}

/** Plain secondary-ink body text used in the centred states. */
@Composable
internal fun StremioPhoneStateText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = BrowseColors.TextSecondary,
        textAlign = TextAlign.Center,
    )
}

/** Ink colour for text over artwork: only used on a black scrim of 55% or more. */
internal val StremioPhoneScrimInk = Color.White

/** Black scrim behind controls drawn over artwork (55% or more, rule 9). */
internal const val StremioPhoneScrimAlpha = 0.6f
