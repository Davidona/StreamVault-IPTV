package com.streamvault.core.ui.components.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface

private val ActionChevronSize = 18.dp

/**
 * Ink of the section action. `brand` on the browse canvas is 4.17:1 in the `vintage` palette (below the 4.5:1 floor
 * for 14sp text), so the action uses `textPrimary` in every theme; the label weight and the chevron set it apart
 * from the title.
 */
internal fun phoneSectionActionInk(palette: AppPalette): Color = palette.textPrimary

/** Ink of the optional count after the section title. */
internal fun phoneSectionCountInk(palette: AppPalette): Color = palette.textSecondary

/**
 * Section title row for phone screens, in the style of the shell's section header (`titleMedium` in `textPrimary`).
 *
 * [count] is an optional preformatted count shown after the title. When both [actionLabel] and [onAction] are set,
 * a tertiary text action (no container or stroke at rest, at least 48dp tall) is placed at the end.
 */
@Composable
fun PhoneSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    count: String? = null,
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).heightIn(min = PhoneMinTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (!count.isNullOrBlank()) {
                Spacer(Modifier.width(spacing.xs))
                Text(
                    text = count,
                    style = MaterialTheme.typography.bodySmall,
                    color = phoneSectionCountInk(palette),
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }
        if (onAction != null && !actionLabel.isNullOrBlank()) {
            val ink = phoneSectionActionInk(palette)
            val colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = ink,
                focusedContainerColor = palette.surfaceEmphasis,
                focusedContentColor = palette.textPrimary,
                pressedContainerColor = palette.surfaceEmphasis,
                pressedContentColor = palette.textPrimary,
            )
            TvClickableSurface(
                onClick = onAction,
                modifier = Modifier.heightIn(min = PhoneMinTouchTarget),
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                colors = colors,
                border = selectableFocusBorder(BrowseShapes.Control),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = PhoneMinTouchTarget)
                        .padding(horizontal = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // The label names the action; the chevron only signals "go further" and mirrors in RTL.
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(ActionChevronSize),
                    )
                }
            }
        }
    }
}
