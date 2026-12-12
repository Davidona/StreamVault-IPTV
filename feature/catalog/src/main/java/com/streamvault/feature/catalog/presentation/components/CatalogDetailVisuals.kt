package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.domain.model.VodCopy
import com.streamvault.feature.catalog.R

private val detailPanelShape = RoundedCornerShape(20.dp)
private val detailControlShape = RoundedCornerShape(11.dp)

/** Minimum touch target for phone layouts (AGENTS.md rule 20). */
internal val DetailMinTouchTarget = 48.dp

@Composable
fun DetailInfoPanel(
    modifier: Modifier = Modifier,
    spacing: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(detailPanelShape)
            .background(
                Brush.horizontalGradient(
                    listOf(AppColors.SurfaceElevated.copy(alpha = 0.96f),
                        AppColors.Surface.copy(alpha = 0.89f))
                )
            )
            .border(1.dp, AppColors.Outline, detailPanelShape)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content
    )
}

@Composable
fun DetailSectionHeading(title: String, subtitle: String? = null) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(
            Modifier.width(4.dp).height(if (subtitle == null) 24.dp else 38.dp)
                .background(AppColors.Brand, RoundedCornerShape(3.dp))
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.TextPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary)
            }
        }
    }
}

@Composable
fun DetailActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = if (primary) Icons.Default.PlayArrow else null,
    compact: Boolean = false,
    maxLines: Int = Int.MAX_VALUE
) {
    val spacing = LocalAppSpacing.current
    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = DetailMinTouchTarget),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape = detailControlShape),
        // A focused primary stays filled brand; the ring and scale carry focus.
        colors = if (primary) {
            ButtonDefaults.colors(
                containerColor = AppColors.Brand,
                contentColor = AppColors.OnPrimary,
                focusedContainerColor = AppColors.Brand,
                focusedContentColor = AppColors.OnPrimary
            )
        } else {
            secondaryButtonColors()
        },
        border = focusRingButtonBorder(detailControlShape),
        scale = ButtonDefaults.scale(focusedScale = BrowseFocusSpec.FocusedScale),
        contentPadding = PaddingValues(
            horizontal = if (compact) spacing.sm else spacing.md,
            vertical = if (compact) spacing.xs else spacing.sm
        )
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null)
            Spacer(Modifier.width(spacing.xs))
        }
        // 14sp: the smallest size allowed for text read on TV (rule 20).
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * "Also on": one secondary chip per other provider of the active combined source that holds this title.
 * Renders nothing when [copies] is empty. Chips are secondary [DetailActionButton]s (no stroke at rest,
 * focus ring on focus), so the row adds no primary action.
 */
@Composable
fun DetailAlsoOnRow(
    copies: List<VodCopy>,
    onOpenCopy: (VodCopy) -> Unit,
    modifier: Modifier = Modifier,
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp
) {
    if (copies.isEmpty()) return
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
    ) {
        Text(
            text = stringResource(R.string.movie_detail_also_on),
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary
        )
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        ) {
            items(copies, key = { it.providerId }) { copy ->
                val description = stringResource(R.string.movie_detail_also_on_open, copy.providerName)
                DetailActionButton(
                    label = copy.providerName,
                    onClick = { onOpenCopy(copy) },
                    modifier = Modifier.semantics { contentDescription = description },
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Back is an icon-only circle in the secondary control style (opaque fill, no scrim), like the favorite
 * button. The fill stays readable over any hero artwork, unlike a translucent scrim on a dark hero top.
 */
@Composable
fun DetailBackButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SecondaryCircleIconButton(
        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier
    )
}

/** Dialog close: the same secondary icon circle as [DetailBackButton], so the focused X never turns into a solid white disc. */
@Composable
fun DetailCloseButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SecondaryCircleIconButton(
        imageVector = Icons.Default.Close,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier
    )
}

@Composable
private fun SecondaryCircleIconButton(
    imageVector: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier
) {
    TvIconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(shape = CircleShape),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(BrowseFocusSpec.SelectableRingWidth, AppColors.Focus),
                shape = CircleShape
            )
        ),
        colors = ButtonDefaults.colors(
            containerColor = AppColors.ControlContainer,
            contentColor = AppColors.TextPrimary,
            focusedContainerColor = AppColors.SurfaceAccent,
            focusedContentColor = AppColors.TextPrimary
        )
    ) {
        Icon(imageVector, contentDescription = contentDescription)
    }
}

/** Favorite is a secondary control in both states; on and off differ by icon shape, not by a brand fill. */
@Composable
fun DetailFavoriteButton(
    isFavorite: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    SecondaryCircleIconButton(
        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
        contentDescription = stringResource(
            if (isFavorite) R.string.favorites_remove else R.string.favorites_add
        ),
        onClick = onToggle,
        modifier = modifier
    )
}

/**
 * Leading check of a selected chip, so selection never relies on the fill alone. The chip's semantics announce the
 * selection, so the icon has no description. Emitted into the chip's own Row, with the gap that follows it.
 * [size] must not exceed the chip's label line height, or the selected chip grows taller than its neighbours.
 */
@Composable
fun SelectedChipCheck(size: Dp = ButtonDefaults.IconSize) {
    Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        modifier = Modifier.size(size)
    )
    Spacer(modifier = Modifier.width(LocalAppSpacing.current.xs))
}

/**
 * Version picker entry: selected is the tonal container plus a leading check (never a second filled-brand button next
 * to Play). The pale selected fill cannot hold the 3:1 focus ring against itself, so a focused selected entry swaps to
 * the focused tonal fill like its neighbours; the check keeps the selection visible without color.
 */
@Composable
fun DetailVariantButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    TvButton(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = DetailMinTouchTarget)
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        shape = ButtonDefaults.shape(shape = BrowseShapes.Control),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) AppColors.SelectedContainer else AppColors.ControlContainer,
            contentColor = if (selected) AppColors.OnSelectedContainer else AppColors.TextPrimary,
            focusedContainerColor = AppColors.SurfaceAccent,
            focusedContentColor = AppColors.TextPrimary
        ),
        border = focusRingButtonBorder(BrowseShapes.Control)
    ) {
        if (selected) SelectedChipCheck()
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
