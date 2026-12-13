package com.streamvault.core.ui.components.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.GlassTier
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.layout.PHONE_MAX_WIDTH_DP
import com.streamvault.core.ui.design.glassLayersFor
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface

/** Most items the phone bar or rail shows. With more destinations than this, the last slot becomes "More". */
internal const val PHONE_NAVIGATION_SLOTS = 5

/** Items on the bottom bar of an upright tablet, where five would leave most of the bar empty. */
internal const val TABLET_NAVIGATION_SLOTS = 7

/** How many items the bottom bar shows at this window width: a tablet's bar has room for two more. */
internal fun phoneBottomBarSlots(widthDp: Int): Int =
    if (widthDp >= PHONE_MAX_WIDTH_DP) TABLET_NAVIGATION_SLOTS else PHONE_NAVIGATION_SLOTS

/** Bottom bar height above the gesture area (phone plan, section 3.3). */
internal val PhoneBottomBarHeight = 64.dp

/** Rail width on a phone on its side (phone plan, section 3.3). */
internal val PhoneRailWidth = 80.dp

private val PhoneRailItemMinHeight = 48.dp
private val PhoneRailItemMaxHeight = 64.dp
private val PhoneNavPillWidth = 56.dp
private val PhoneNavPillHeight = 28.dp
private val PhoneNavIconSize = 22.dp
private val PhoneMoreRowMinHeight = 56.dp
private val PhoneBarLineWidth = 1.dp

/**
 * What the phone bar and rail show for one screen. Search is never a tab: it has its own button, as on the TV bar.
 * [primary] are the visible tabs, [overflow] the ones behind "More".
 */
@Immutable
internal data class PhoneNavigationPlan(
    val primary: List<UiDestination>,
    val overflow: List<UiDestination>,
    val activeId: String?,
    val onSearch: Boolean,
) {
    val showsMore: Boolean get() = overflow.isNotEmpty()

    /** "More" is the active item when the current screen is one of the tabs behind it. */
    val moreSelected: Boolean get() = activeId != null && overflow.any { it.id == activeId }
}

/**
 * Splits [destinations] (already in the order the user configured) into visible tabs and the "More" list. All of
 * them are visible when they fit in [slots]; otherwise the first `slots - 1` are, and "More" takes the last slot.
 */
internal fun phoneNavigationPlan(
    destinations: List<UiDestination>,
    searchId: String?,
    currentDestinationId: String,
    slots: Int = PHONE_NAVIGATION_SLOTS,
): PhoneNavigationPlan {
    val tabs = if (searchId == null) destinations else destinations.filterNot { it.id == searchId }
    val primary = if (tabs.size <= slots) tabs else tabs.take(slots - 1)
    val onSearch = searchId != null && currentDestinationId.startsWith(searchId)
    val active = if (onSearch) {
        null
    } else {
        tabs.filter { currentDestinationId.startsWith(it.id) }.maxByOrNull { it.id.length }
    }
    return PhoneNavigationPlan(
        primary = primary,
        overflow = tabs.drop(primary.size),
        activeId = active?.id,
        onSearch = onSearch,
    )
}

/**
 * Height of one rail item in pixels: the rail's height shared out, never under the touch minimum and never over the
 * maximum. Whole pixels, rounded down, so that items that fit do not overflow by a rounding pixel and get an edge fade.
 */
internal fun phoneRailItemHeightPx(availablePx: Int, itemCount: Int, gapPx: Int, minPx: Int, maxPx: Int): Int {
    if (itemCount <= 0) return maxPx
    val share = (availablePx - gapPx * (itemCount - 1)) / itemCount
    return share.coerceIn(minPx, maxPx)
}

/** Fill of the phone bar and rail: the TV top bar's glass, opaque, so it reads as the same bar docked to an edge. */
internal fun phoneBarFill(palette: AppPalette): Color =
    glassLayersFor(palette, GlassTier.Bar, reducedEffects = true).fill

/** Ink of a tab that is not the current one, and of its icon. */
internal fun phoneNavRestInk(palette: AppPalette): Color = palette.textSecondary

/** Ink of the current tab's label, and of any tab while it is pressed or holds keyboard focus. */
internal fun phoneNavActiveInk(palette: AppPalette): Color = palette.textPrimary

/** Pill behind the current tab's icon, and the icon's ink on it: the TV bar's selected pair. */
internal fun phoneNavPill(palette: AppPalette): Color = palette.navSelected

internal fun phoneNavPillInk(palette: AppPalette): Color = palette.onNavSelected

/** Container of a tab while a finger is on it. */
internal fun phoneNavPressedContainer(palette: AppPalette): Color = palette.surfaceEmphasis

/**
 * Draws the bar's fill past the item's own bounds by the given distances, so the fill also covers the gesture
 * area, the status bar strip or a display cutout next to the bar. The app root keeps content clear of those areas;
 * only this fill runs into them. A hairline on the side that faces the content separates the bar from it:
 * [lineOnTop] is for the bottom bar, otherwise the line is on the end side, for the rail.
 */
@Composable
internal fun Modifier.phoneBarSurface(left: Dp, top: Dp, right: Dp, bottom: Dp, lineOnTop: Boolean): Modifier {
    val reducedEffects = LocalReducedEffects.current
    return drawWithCache {
        val palette = BrowseColors.current
        val fill = phoneBarFill(palette)
        val line = glassLayersFor(palette, GlassTier.Bar, reducedEffects).stroke
        val rtl = layoutDirection == LayoutDirection.Rtl
        val leftPx = left.toPx()
        val topPx = top.toPx()
        val rightPx = right.toPx()
        val bottomPx = bottom.toPx()
        val lineWidth = PhoneBarLineWidth.toPx()
        onDrawBehind {
            drawRect(
                color = fill,
                topLeft = Offset(-leftPx, -topPx),
                size = Size(size.width + leftPx + rightPx, size.height + topPx + bottomPx),
            )
            if (lineOnTop) {
                drawRect(
                    color = line,
                    topLeft = Offset(-leftPx, 0f),
                    size = Size(size.width + leftPx + rightPx, lineWidth),
                )
            } else {
                val x = if (rtl) 0f else size.width - lineWidth
                drawRect(
                    color = line,
                    topLeft = Offset(x, -topPx),
                    size = Size(lineWidth, size.height + topPx + bottomPx),
                )
            }
        }
    }
}

/**
 * Bottom bar for a phone held upright: icon over label, the current tab's icon in the TV bar's selected pill.
 * [edge] is what the app root padded the screen by; the bar's fill is drawn over the bottom and side parts of it.
 */
@Composable
internal fun PhoneBottomBar(
    plan: PhoneNavigationPlan,
    moreLabel: String,
    edge: ShellEdgeInsets,
    onDestinationClick: (UiDestination) -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(PhoneBottomBarHeight)
            .phoneBarSurface(left = edge.left, top = 0.dp, right = edge.right, bottom = edge.bottom, lineOnTop = true)
            .selectableGroup()
            .padding(horizontal = spacing.xxs, vertical = spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        plan.primary.forEach { destination ->
            val selected = destination.id == plan.activeId
            PhoneNavItem(
                icon = if (selected) destination.selectedIcon else destination.icon,
                label = destination.shortLabel,
                spokenLabel = destination.label,
                selected = selected,
                onClick = { onDestinationClick(destination) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        if (plan.showsMore) {
            PhoneNavItem(
                icon = Icons.Default.MoreHoriz,
                label = moreLabel,
                selected = plan.moreSelected,
                onClick = onMoreClick,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

/**
 * Navigation rail for a phone on its side, on the start edge. Search sits first, as it does on the TV bar; there
 * is no top bar in this orientation to hold it. The rail scrolls if a very short screen cannot fit the items at
 * their minimum height.
 */
@Composable
internal fun PhoneNavigationRail(
    plan: PhoneNavigationPlan,
    search: TopBarSearch?,
    moreLabel: String,
    edge: ShellEdgeInsets,
    onDestinationClick: (UiDestination) -> Unit,
    onSearchClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val gap = spacing.xxs
    // The rail is on the start edge, which is the right side of the window in a right-to-left locale.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(
        modifier = modifier
            .width(PhoneRailWidth)
            .fillMaxHeight()
            .phoneBarSurface(
                left = if (rtl) 0.dp else edge.left,
                top = edge.top,
                right = if (rtl) edge.right else 0.dp,
                bottom = edge.bottom,
                lineOnTop = false,
            ),
    ) {
        val itemCount = plan.primary.size + (if (search != null) 1 else 0) + (if (plan.showsMore) 1 else 0)
        val itemHeight = with(LocalDensity.current) {
            phoneRailItemHeightPx(
                // The list below keeps FocusOverflowPadding clear above and below its items.
                availablePx = constraints.maxHeight - FocusOverflowPadding.roundToPx() * 2,
                itemCount = itemCount,
                gapPx = gap.roundToPx(),
                minPx = PhoneRailItemMinHeight.roundToPx(),
                maxPx = PhoneRailItemMaxHeight.roundToPx(),
            ).toDp()
        }
        val itemModifier = Modifier.fillMaxWidth().height(itemHeight)
        // Lazy only for the shared edge fade and scroll-into-view behaviour; there are at most six items.
        FocusSafeLazyColumn(
            modifier = Modifier.fillMaxSize().selectableGroup(),
            contentPadding = PaddingValues(horizontal = spacing.xxs),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (search != null) {
                item(key = "phone-rail-search") {
                    PhoneNavItem(
                        icon = Icons.Default.Search,
                        label = search.contentDescription,
                        selected = plan.onSearch,
                        onClick = onSearchClick,
                        modifier = itemModifier,
                    )
                }
            }
            items(plan.primary, key = { it.id }) { destination ->
                val selected = destination.id == plan.activeId
                PhoneNavItem(
                    icon = if (selected) destination.selectedIcon else destination.icon,
                    label = destination.shortLabel,
                    spokenLabel = destination.label,
                    selected = selected,
                    onClick = { onDestinationClick(destination) },
                    modifier = itemModifier,
                )
            }
            if (plan.showsMore) {
                item(key = "phone-rail-more") {
                    PhoneNavItem(
                        icon = Icons.Default.MoreHoriz,
                        label = moreLabel,
                        selected = plan.moreSelected,
                        onClick = onMoreClick,
                        modifier = itemModifier,
                    )
                }
            }
        }
    }
}

/**
 * One tab of the bar or rail. The current tab is marked three ways (rule 10): the pill behind its icon, the filled
 * icon the caller passes, and a heavier label. The whole cell is the touch target.
 */
@Composable
private fun PhoneNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    // The full name, read out by a screen reader when the visible label is a shortened wording.
    spokenLabel: String = label,
) {
    val palette = BrowseColors.current
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.semantics {
            this.selected = selected
            role = Role.Tab
            if (spokenLabel != label) contentDescription = spokenLabel
        },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (selected) phoneNavActiveInk(palette) else phoneNavRestInk(palette),
            focusedContainerColor = Color.Transparent,
            focusedContentColor = phoneNavActiveInk(palette),
            pressedContainerColor = phoneNavPressedContainer(palette),
            pressedContentColor = phoneNavActiveInk(palette),
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = spacing.xxs),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(width = PhoneNavPillWidth, height = PhoneNavPillHeight)
                    .background(if (selected) phoneNavPill(palette) else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    // The visible label already names the tab.
                    contentDescription = null,
                    tint = if (selected) phoneNavPillInk(palette) else LocalContentColor.current,
                    modifier = Modifier.size(PhoneNavIconSize),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                // With a shortened label the tab is announced by its full name only, not by both wordings.
                modifier = if (spokenLabel != label) Modifier.clearAndSetSemantics { } else Modifier,
            )
        }
    }
}

/**
 * The destinations that do not fit the bar or rail. It uses the shared dialog, so it is a bottom sheet with the
 * phone upright and a side sheet with the phone on its side.
 */
@Composable
internal fun PhoneMoreSheet(
    title: String,
    plan: PhoneNavigationPlan,
    onDestinationClick: (UiDestination) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    PremiumDialog(
        title = title,
        onDismissRequest = onDismissRequest,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                plan.overflow.forEach { destination ->
                    PhoneMoreRow(
                        destination = destination,
                        selected = destination.id == plan.activeId,
                        onClick = {
                            onDismissRequest()
                            onDestinationClick(destination)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun PhoneMoreRow(destination: UiDestination, selected: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PhoneMoreRowMinHeight)
            .semantics {
                this.selected = selected
                role = Role.Tab
            },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) BrowseColors.SelectedContainer else Color.Transparent,
            contentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
            focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceEmphasis,
            focusedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PhoneMoreRowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (selected) destination.selectedIcon else destination.icon,
                contentDescription = null,
            )
            Text(
                text = destination.label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                // Second sign of the current screen besides the container colour (rule 10).
                Icon(imageVector = Icons.Default.Check, contentDescription = null)
            }
        }
    }
}
