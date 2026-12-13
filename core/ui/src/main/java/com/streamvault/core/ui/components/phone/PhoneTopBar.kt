package com.streamvault.core.ui.components.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvIconButton

/** Bar height with the phone held upright (phone plan, section 3.3). */
private val PortraitBarHeight = 56.dp

/** Bar height on a phone on its side, where height is the scarce dimension (phone plan, section 3.3). */
private val LandscapeBarHeight = 48.dp

/** Smallest touch target for the navigation button and for each action. */
internal val PhoneMinTouchTarget = 48.dp

/** Ink of the top-bar title. Drawn on the screen backdrop, which runs from `canvas` to `canvasElevated`. */
internal fun phoneTopBarTitleInk(palette: AppPalette): Color = palette.textPrimary

/** Ink of the top-bar subtitle. Drawn on the screen backdrop, which runs from `canvas` to `canvasElevated`. */
internal fun phoneTopBarSubtitleInk(palette: AppPalette): Color = palette.textSecondary

/**
 * Title bar for phone screens. It has no container of its own: it sits on the screen backdrop, with no scrim, stroke
 * or elevation.
 *
 * [navigationIcon] (for example a back arrow, passed as a mirrored vector by the caller) adds a 48dp button at the
 * start; [navigationLabel] is its localized content description and is required whenever the icon is set. [actions]
 * are placed at the end; each one should be at least 48dp x 48dp, which [PhoneBarIconAction] provides.
 * [compact] selects the 48dp landscape height instead of the 56dp portrait one. [titleContent] replaces the title and
 * subtitle text, for the brand mark on Home; [title] is then not shown.
 */
@Composable
fun PhoneTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: ImageVector? = null,
    navigationLabel: String? = null,
    onNavigationClick: () -> Unit = {},
    compact: Boolean = false,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compact) LandscapeBarHeight else PortraitBarHeight)
            .padding(horizontal = spacing.screenGutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null) {
            PhoneBarIconAction(icon = navigationIcon, label = navigationLabel, onClick = onNavigationClick)
            Spacer(Modifier.width(spacing.xs))
        }
        if (titleContent != null) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { titleContent() }
        } else Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = phoneTopBarTitleInk(palette),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = phoneTopBarSubtitleInk(palette),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            content = actions,
        )
    }
}

/**
 * Icon-only tertiary action for [PhoneTopBar]: a 48dp x 48dp [TvIconButton] with no container at rest.
 * [label] is the localized content description.
 */
@Composable
fun PhoneBarIconAction(
    icon: ImageVector,
    label: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvIconButton(
        onClick = onClick,
        modifier = modifier.size(PhoneMinTouchTarget),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}
