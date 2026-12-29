package com.streamvault.core.ui.components.shell

import com.streamvault.core.ui.design.ProvideClearOfFadeBringIntoView
import com.streamvault.core.ui.layout.AdaptiveRow

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.AppSpacing
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.GlassTier
import com.streamvault.core.ui.design.fadeWhenMoreContent
import com.streamvault.core.ui.design.glassSurface
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.shellHorizontalInset
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.browseBackdrop
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.design.AppMotion
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.design.LocalAppShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.rememberTvInteractionSounds
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isPortraitLayout
import java.util.Locale

enum class NavigationChrome {
    Rail,
    TopBar
}

data class UiDestination(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    /** A label of ten characters or fewer for the phone bar and rail, where [label] would be cut off. */
    val shortLabel: String = label,
)

/** Search drawn as an icon-only glass pill before the top bar. Its destination never appears as a tab there. */
@Immutable
data class TopBarSearch(
    val destinationId: String,
    val contentDescription: String
)

/** A close (exit app) icon pill at the end of the top bar. Provided through [LocalTopBarClose] when the user enables it. */
@Immutable
data class TopBarClose(
    val contentDescription: String,
    val onClick: () -> Unit
)

val LocalTopBarClose = staticCompositionLocalOf<TopBarClose?> { null }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun CoreAppScreenScaffold(
    currentDestinationId: String,
    destinations: List<UiDestination>,
    onDestinationSelected: (String) -> Unit,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    navigationChrome: NavigationChrome = NavigationChrome.Rail,
    topBarVisible: Boolean = true,
    compactHeader: Boolean = false,
    showScreenHeader: Boolean = true,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    topBarActions: (@Composable RowScope.() -> Unit)? = null,
    topBarOverlaysContent: Boolean = false,
    topBarTier: GlassTier = GlassTier.Bar,
    brand: (@Composable () -> Unit)? = null,
    topBarSearch: TopBarSearch? = null,
    contentPadding: PaddingValues = PaddingValues(),
    phoneBrandTitle: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val spacing = LocalAppSpacing.current
    // The one place the shell chooses between the television frame and the phone frame.
    val appLayout = currentAppLayout()

    Box(
        modifier = modifier
            .fillMaxSize()
            // A test tag, not an accessibility label: TalkBack must not announce it.
            .semantics { testTagsAsResourceId = true }
            .testTag("streamvault.destination:$currentDestinationId")
            .browseBackdrop()
    ) {
        if (appLayout.isPhone) {
            PhoneScaffold(
                landscape = appLayout == AppLayout.PhoneLandscape,
                currentDestinationId = currentDestinationId,
                destinations = destinations,
                onDestinationSelected = onDestinationSelected,
                title = title,
                subtitle = subtitle,
                topBarVisible = topBarVisible,
                showScreenHeader = showScreenHeader,
                header = header,
                topBarActions = topBarActions,
                // The brand mark stands in for the title on Home only; other screens name themselves.
                brand = brand.takeIf { phoneBrandTitle },
                topBarSearch = topBarSearch,
                contentPadding = contentPadding,
                content = content,
            )
        } else if (isPortraitLayout()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (showScreenHeader) {
                        AppScreenHeader(title = title, subtitle = subtitle, compact = true)
                        Spacer(Modifier.height(8.dp))
                    }
                    header?.invoke(this)
                    Column(Modifier.weight(1f).fillMaxWidth().padding(contentPadding), content = content)
                }
                PortraitNavigation(currentDestinationId, destinations, onDestinationSelected, topBarActions)
            }
        } else if (navigationChrome == NavigationChrome.Rail) {
            Row(modifier = Modifier.fillMaxSize()) {
                DestinationRail(
                    currentDestinationId = currentDestinationId,
                    destinations = destinations,
                    onDestinationSelected = onDestinationSelected,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(spacing.railWidth)
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = spacing.lg,
                            end = spacing.screenGutter,
                            top = spacing.safeTop,
                            bottom = spacing.safeBottom
                        )
                ) {
                    if (showScreenHeader) {
                        AppScreenHeader(
                            title = title,
                            subtitle = subtitle,
                            modifier = Modifier.fillMaxWidth(),
                            compact = compactHeader
                        )
                        if (header != null) {
                            Spacer(modifier = Modifier.height(spacing.lg))
                            header()
                        }
                        Spacer(modifier = Modifier.height(spacing.lg))
                    } else if (header != null) {
                        header()
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding)
                    ) {
                        content()
                    }
                }
            }
        } else {
            val barTop = spacing.md
            val contentInset = if (topBarVisible) barTop + TopBarHeight + spacing.topBarContentGap else barTop
            val downTarget = remember { TopBarDownTarget() }
            CompositionLocalProvider(
                LocalTopBarContentInset provides contentInset,
                LocalTopBarDownTarget provides downTarget
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Composed before the content so default focus order is unchanged; zIndex only lifts its drawing.
                    if (topBarVisible) {
                        TopNavigationBar(
                            currentDestinationId = currentDestinationId,
                            destinations = destinations,
                            onDestinationSelected = onDestinationSelected,
                            tier = topBarTier,
                            brand = brand,
                            search = topBarSearch,
                            close = LocalTopBarClose.current,
                            actions = topBarActions,
                            brandScrim = topBarOverlaysContent,
                            downTarget = downTarget.takeIf { topBarOverlaysContent },
                            modifier = Modifier
                                .zIndex(1f)
                                .fillMaxWidth()
                                .padding(start = spacing.md, end = spacing.md, top = barTop)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = spacing.shellHorizontalInset,
                                end = spacing.shellHorizontalInset,
                                top = if (topBarOverlaysContent) 0.dp else contentInset,
                                bottom = spacing.sm
                            )
                    ) {
                        if (showScreenHeader) {
                            AppScreenHeader(
                                title = title,
                                subtitle = subtitle,
                                modifier = Modifier.fillMaxWidth(),
                                compact = true
                            )
                            if (header != null) {
                                Spacer(modifier = Modifier.height(spacing.xs))
                                header()
                            }
                            Spacer(modifier = Modifier.height(spacing.xs))
                        } else if (header != null) {
                            header()
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(contentPadding)
                        ) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

/** Space the shell leaves between the bottom edge of the top bar and the content inset. */
val AppSpacing.topBarContentGap: Dp get() = sm

/**
 * Distance from the top of a top-bar screen to the first row that must stay clear of the floating bar. Screens that
 * pass `topBarOverlaysContent = true` apply it as list content padding so rows scroll under the glass.
 */
val LocalTopBarContentInset = compositionLocalOf { 0.dp }

/**
 * Where Down from the top bar goes on a screen whose content scrolls under the bar. Rows under the glass still count
 * as "below" for the focus search, so without an explicit target Down stalls on them. The screen sets [requester] to
 * its initial focus target.
 */
class TopBarDownTarget {
    var requester: FocusRequester? = null
}

val LocalTopBarDownTarget = compositionLocalOf { TopBarDownTarget() }

private val TopBarHeight = 48.dp
private val TopNavFadeWidth = 32.dp
private val TopNavIconSize = 18.dp
// Same height as a tab: titleSmall line height (20) plus xs padding above and below.
private val TopNavSearchPillSize = 36.dp
// Brand scrim shape: an ellipse centred on the screen's top edge, so it starts flush with the edge and fades out
// smoothly on the right and bottom instead of ending on a rectangle's hard sides.
private val TopNavScrimCenterX = 120.dp
private val TopNavScrimRadiusX = 340.dp
private val TopNavScrimRadiusY = 96.dp
// Inner share of the radius that stays near-opaque. Covers the mark and most of the search pill. The vertical radius
// stops above the first content row title so that text is never dimmed.
private const val TopNavScrimPlateau = 0.7f

/**
 * Fades the canvas in behind the brand mark and search pill so the logo keeps its contrast while rows scroll under
 * the bar. The tab pill is opaque glass and needs nothing. Limited to this region on purpose: a full-width gradient
 * cost about 1.1 ms of GPU p50 when measured on the TV, this one covers a fraction of the pixels. Drawn in the
 * draw phase with no layer, and it is not focusable.
 *
 * The receiver must sit at the bar's top-start corner; [topInset] and [startInset] are the distances from there to
 * the screen's top and start edges.
 */
private fun Modifier.brandScrim(canvas: Color, topInset: Dp, startInset: Dp): Modifier =
    drawWithCache {
        val radiusY = TopNavScrimRadiusY.toPx()
        val scaleX = TopNavScrimRadiusX.toPx() / radiusY
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val centerX = if (isRtl) {
            size.width + startInset.toPx() - TopNavScrimCenterX.toPx()
        } else {
            -startInset.toPx() + TopNavScrimCenterX.toPx()
        }
        val center = Offset(centerX, -topInset.toPx())
        val brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to canvas.copy(alpha = 0.92f),
                TopNavScrimPlateau to canvas.copy(alpha = 0.92f),
                1f to Color.Transparent
            ),
            center = center,
            radius = radiusY
        )
        onDrawBehind {
            // The gradient is circular, so stretch it horizontally around its centre to get the ellipse.
            withTransform({ scale(scaleX = scaleX, scaleY = 1f, pivot = center) }) {
                drawRect(
                    brush = brush,
                    topLeft = Offset(center.x - radiusY, center.y),
                    size = Size(radiusY * 2f, radiusY)
                )
            }
        }
    }

@Composable
fun AppScreenHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    compact: Boolean = false
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!eyebrow.isNullOrBlank()) {
            Text(
                text = eyebrow,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.Brand
            )
        }
        Text(
            text = title,
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.displaySmall,
            color = BrowseColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TopNavigationBar(
    currentDestinationId: String,
    destinations: List<UiDestination>,
    onDestinationSelected: (String) -> Unit,
    tier: GlassTier,
    brand: (@Composable () -> Unit)?,
    search: TopBarSearch?,
    close: TopBarClose?,
    actions: (@Composable RowScope.() -> Unit)?,
    modifier: Modifier = Modifier,
    brandScrim: Boolean = false,
    downTarget: TopBarDownTarget? = null
) {
    val spacing = LocalAppSpacing.current
    val scrollState = rememberScrollState()
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val pillColors = topNavPillColors(BrowseColors.current, tier)
    val tabs = remember(destinations, search) { topBarTabs(destinations, search) }
    // Down from a pill goes to the screen's target when it set one. Handled as a key event on the wrappers around the
    // pills, because the geometric search does not leave the bar while rows scroll under it.
    val downProperties = if (downTarget == null) {
        Modifier
    } else {
        Modifier.onPreviewKeyEvent { event ->
            val target = downTarget.requester
            // Falls through to the default search when the target is not attached, so the bar is never a dead end.
            target != null && event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown &&
                target.requestFocusSafely(tag = "TopNavigationBar", target = "Screen initial target")
        }
    }
    Row(
        modifier = modifier.height(TopBarHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        if (brand != null) {
            val canvas = BrowseColors.current.canvas
            Box(
                // Fills the bar's height so its top is the bar's top, which the scrim measures its insets from.
                modifier = if (brandScrim) {
                    Modifier
                        .fillMaxHeight()
                        .brandScrim(canvas = canvas, topInset = spacing.md, startInset = spacing.md)
                } else {
                    Modifier
                },
                contentAlignment = Alignment.CenterStart
            ) { brand() }
        }
        // One focus group for the search pill and the tabs, so entering from anywhere lands on the active item.
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .focusProperties {
                    // onEnter returns Unit: a returned requester is discarded, so focus is redirected explicitly.
                    onEnter = {
                        val targetId = topBarEntryTargetId(currentDestinationId, tabs, search)
                        focusRequesters[targetId]?.requestFocus()
                    }
                }
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            if (search != null) {
                Box(modifier = downProperties) {
                    TopNavigationSearchPill(
                        search = search,
                        selected = currentDestinationId.startsWith(search.destinationId),
                        tier = tier,
                        colors = pillColors,
                        focusRequester = focusRequesters.getOrPut(search.destinationId) { FocusRequester() },
                        onDestinationSelected = onDestinationSelected
                    )
                }
            }
            // A focused tab is scrolled clear of the fade at the pill edge instead of being drawn under it.
            ProvideClearOfFadeBringIntoView(TopNavFadeWidth) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .glassSurface(tier, CircleShape)
                        .then(downProperties)
                        // Inside the glass so the pill background stays solid and only the tabs fade.
                        .fadeWhenMoreContent(scrollState, edgeInset = 0.dp, fadeWidth = TopNavFadeWidth)
                        .horizontalScroll(scrollState)
                        // Inside the scroll so the first and last pills keep room for their focus scale and ring.
                        .padding(horizontal = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    tabs.forEach { destination ->
                        val requester = focusRequesters.getOrPut(destination.id) { FocusRequester() }
                        TopNavigationButton(
                            destination = destination,
                            selected = currentDestinationId.startsWith(destination.id),
                            colors = pillColors,
                            focusRequester = requester,
                            onClick = {
                                if (!currentDestinationId.startsWith(destination.id)) {
                                    onDestinationSelected(destination.id)
                                }
                            }
                        )
                    }
                }
            }
        }
        val status = LocalTopBarStatus.current
        if (status != null) {
            // Before the close button, at the end of the bar. Plain status: nothing here takes focus.
            TopBarStatusPill(
                status = status,
                contentColor = pillColors.restContent,
                textStyle = MaterialTheme.typography.titleSmall,
                modifier = Modifier.glassSurface(tier, CircleShape)
            )
        }
        if (close != null) {
            TopNavigationCloseButton(close = close, tier = tier, colors = pillColors)
        }
        if (actions != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                content = actions
            )
        }
    }
}

/** Colors of one [FocusPill] use: nav tabs on a glass tier, or chips on the page. */
@Immutable
internal data class PillColors(
    val restContainer: Color,
    val restContent: Color,
    val selectedContainer: Color,
    val selectedContent: Color,
    val focusedContainer: Color,
    val focusedContent: Color,
    val ring: Color
)

/** Nav pill colors for one glass tier. Pairs are covered by GlassPaletteContrastTest in every theme. */
internal fun topNavPillColors(palette: AppPalette, tier: GlassTier): PillColors =
    if (tier == GlassTier.OverVideo) {
        PillColors(
            restContainer = Color.Transparent,
            restContent = palette.onGlassOverVideo,
            selectedContainer = palette.navSelected,
            selectedContent = palette.onNavSelected,
            focusedContainer = palette.focusOverVideo,
            focusedContent = palette.onFocusOverVideo,
            ring = palette.focusOverVideo
        )
    } else {
        PillColors(
            restContainer = Color.Transparent,
            restContent = palette.textSecondary,
            selectedContainer = palette.navSelected,
            selectedContent = palette.onNavSelected,
            focusedContainer = palette.focus,
            focusedContent = palette.onFocus,
            ring = palette.focus
        )
    }

// Drawn outside the pill: tv-material's Border paints inside the shape and cannot stand off it.
// The corner radius assumes a full pill (CircleShape).
private fun Modifier.pillFocusRing(color: Color, isFocused: () -> Boolean): Modifier = drawWithCache {
    val ringWidth = FocusSpec.NavRingWidth.toPx()
    val outset = FocusSpec.NavRingGap.toPx() + ringWidth / 2f
    val ringSize = Size(size.width + outset * 2f, size.height + outset * 2f)
    val cornerRadius = CornerRadius(ringSize.height / 2f)
    val stroke = Stroke(width = ringWidth)
    onDrawBehind {
        if (isFocused()) {
            drawRoundRect(
                color = color,
                topLeft = Offset(-outset, -outset),
                size = ringSize,
                cornerRadius = cornerRadius,
                style = stroke
            )
        }
    }
}

@Composable
private fun TopNavigationButton(
    destination: UiDestination,
    selected: Boolean,
    colors: PillColors,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    FocusPill(
        selected = selected,
        colors = colors,
        role = Role.Tab,
        onClick = onClick,
        modifier = modifier,
        focusRequester = focusRequester
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (selected) destination.selectedIcon else destination.icon,
                // The visible label already names the tab.
                contentDescription = null,
                modifier = Modifier.size(TopNavIconSize)
            )
            Text(
                text = destination.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else null,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TopNavigationSearchPill(
    search: TopBarSearch,
    selected: Boolean,
    tier: GlassTier,
    colors: PillColors,
    focusRequester: FocusRequester,
    onDestinationSelected: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .size(TopBarHeight)
            .glassSurface(tier, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        FocusPill(
            selected = selected,
            colors = colors,
            role = Role.Tab,
            onClick = { if (!selected) onDestinationSelected(search.destinationId) },
            focusRequester = focusRequester
        ) {
            Box(modifier = Modifier.size(TopNavSearchPillSize), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = search.contentDescription,
                    modifier = Modifier.size(TopNavIconSize)
                )
            }
        }
    }
}

@Composable
private fun TopNavigationCloseButton(
    close: TopBarClose,
    tier: GlassTier,
    colors: PillColors
) {
    Box(
        modifier = Modifier
            .size(TopBarHeight)
            .glassSurface(tier, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        FocusPill(
            selected = null,
            colors = colors,
            role = Role.Button,
            onClick = close.onClick
        ) {
            Box(modifier = Modifier.size(TopNavSearchPillSize), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = close.contentDescription,
                    modifier = Modifier.size(TopNavIconSize)
                )
            }
        }
    }
}

/**
 * Shared pill body for nav tabs and chips: rest, selected and focused fills, the outset focus ring, focus scale and
 * semantics. [selected] is null for a control that has no selected state, so none is announced.
 */
@Composable
internal fun FocusPill(
    selected: Boolean?,
    colors: PillColors,
    role: Role,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    content: @Composable (focused: Boolean) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val sounds = rememberTvInteractionSounds()
    val reducedEffects = LocalReducedEffects.current
    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> FocusSpec.PressedScale
            isFocused -> FocusSpec.NavFocusedScale
            else -> 1f
        },
        animationSpec = if (reducedEffects) snap() else AppMotion.FocusSpec,
        label = "pillScale"
    )

    Surface(
        onClick = {
            sounds.playSelect()
            onClick()
        },
        modifier = modifier
            .focusRequester(focusRequester)
            .mouseClickable(
                focusRequester = focusRequester,
                onClick = {
                    sounds.playSelect()
                    onClick()
                }
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .zIndex(if (isFocused) 1f else 0f)
            .pillFocusRing(colors.ring) { isFocused }
            .onFocusChanged {
                if (it.isFocused && !isFocused) sounds.playNavigate()
                isFocused = it.isFocused
            }
            .semantics {
                this.role = role
                if (selected != null) this.selected = selected
            },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        // Scale is applied above so the ring, drawn outside the Surface, scales with the pill.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected == true) colors.selectedContainer else colors.restContainer,
            contentColor = if (selected == true) colors.selectedContent else colors.restContent,
            // A selected pill keeps its tonal fill and label when focused; the ring and scale carry focus. Its fill
            // is light enough in the dark themes to give the label 9:1, so it cannot also stay 3:1 apart from the
            // focus fill that an unselected pill takes.
            focusedContainerColor = if (selected == true) colors.selectedContainer else colors.focusedContainer,
            focusedContentColor = if (selected == true) colors.selectedContent else colors.focusedContent,
            pressedContainerColor = if (selected == true) colors.selectedContainer else colors.focusedContainer,
            pressedContentColor = if (selected == true) colors.selectedContent else colors.focusedContent
        ),
        interactionSource = interactionSource
    ) {
        content(isFocused)
    }
}

@Composable
fun AppHeroHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null
) {
    Surface(
        modifier = modifier,
        shape = BrowseShapes.Hero,
        colors = SurfaceDefaults.colors(containerColor = BrowseColors.SurfaceElevated),
        border = Border(BorderStroke(1.dp, BrowseColors.Outline), shape = BrowseShapes.Hero)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BrowseShapes.Hero)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(BrowseColors.Surface, BrowseColors.SurfaceEmphasis, BrowseColors.Brand.copy(alpha = 0.16f))
                    )
                )
                .padding(if (isPortraitLayout()) 18.dp else 32.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AppScreenHeader(title = title, subtitle = subtitle, eyebrow = eyebrow, compact = isPortraitLayout())
                if (actions != null) {
                    Row(
                        modifier = if (isPortraitLayout()) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
                if (footer != null) footer()
            }
        }
    }
}

@Composable
fun AppSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    actionFocusRequester: FocusRequester? = null
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = if (onActionClick != null && !actionLabel.isNullOrBlank()) Modifier.weight(1f) else Modifier,
            verticalArrangement = Arrangement.spacedBy(spacing.xxs)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
                modifier = Modifier.semantics { heading() }
            )
            if (!subtitle.isNullOrBlank()) {
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = BrowseColors.TextTertiary)
            }
        }
        if (onActionClick != null && !actionLabel.isNullOrBlank()) {
            val palette = BrowseColors.current
            val colors = remember(palette) { sectionActionColors(palette) }
            val ownFocusRequester = remember { FocusRequester() }
            FocusPill(
                selected = null,
                colors = colors,
                role = Role.Button,
                onClick = onActionClick,
                focusRequester = actionFocusRequester ?: ownFocusRequester
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // The label names the action; the chevron only signals "go further" and mirrors in RTL.
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(SectionActionIconSize)
                    )
                }
            }
        }
    }
}

/**
 * Icon-only action that sits beside a section header action, such as pinning a category. [selected] shows as the
 * tonal fill and the icon the caller swaps (outlined to filled), so it never relies on color alone.
 */
@Composable
fun AppSectionToggleAction(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = BrowseColors.current
    val colors = remember(palette) { sectionActionColors(palette) }
    FocusPill(
        selected = selected,
        colors = colors,
        role = Role.Button,
        onClick = onClick,
        modifier = modifier
    ) {
        Box(modifier = Modifier.size(SectionActionToggleSize), contentAlignment = Alignment.Center) {
            Icon(imageVector = icon, contentDescription = contentDescription, modifier = Modifier.size(SectionActionIconSize))
        }
    }
}

// Same size as the nav search pill and chips, so a header action lines up with them.
private val SectionActionToggleSize = 36.dp
private val SectionActionIconSize = 18.dp

/** Section header action colors: no fill at rest, tonal when selected. Pairs are covered by SectionActionContrastTest. */
internal fun sectionActionColors(palette: AppPalette): PillColors = PillColors(
    restContainer = Color.Transparent,
    restContent = palette.textSecondary,
    selectedContainer = palette.selectedContainer,
    selectedContent = palette.onSelectedContainer,
    focusedContainer = palette.focus,
    focusedContent = palette.onFocus,
    ring = palette.focus
)

// Pills over channel logos: a 16% tint disappears on a busy logo. Fully opaque, because at 0.9 a white logo lifts the
// vintage brand fill enough to drop the ink below 4.5:1.
const val ArtworkPillAlpha = 1f

// A crisp drop shadow drawn as two offset rounded rects under the pill: no blur and no render-node elevation, so it
// costs two small fills per pill. Modifier.shadow was tried first and its platform alpha is too low to show on a
// light backdrop (measured: 2 of 255 levels under a light pill). A light fill sits on a light backdrop more often and
// has less contrast to lose, so the shadow ramps up with the fill's luminance instead of sampling the backdrop.
internal data class PillShadow(val nearOffset: Dp, val nearAlpha: Float, val farOffset: Dp, val farAlpha: Float)

private val PillShadowDark = PillShadow(nearOffset = 1.dp, nearAlpha = 0.20f, farOffset = 2.5.dp, farAlpha = 0.12f)
private val PillShadowLight = PillShadow(nearOffset = 1.5.dp, nearAlpha = 0.25f, farOffset = 4.dp, farAlpha = 0.16f)
// The far layer is wider than the pill so the shadow fades out at the sides instead of ending flush.
private val PillShadowFarSpread = 1.dp

internal fun pillShadowFor(container: Color): PillShadow {
    val t = container.luminance().coerceIn(0f, 1f)
    return PillShadow(
        nearOffset = lerp(PillShadowDark.nearOffset, PillShadowLight.nearOffset, t),
        nearAlpha = androidx.compose.ui.util.lerp(PillShadowDark.nearAlpha, PillShadowLight.nearAlpha, t),
        farOffset = lerp(PillShadowDark.farOffset, PillShadowLight.farOffset, t),
        farAlpha = androidx.compose.ui.util.lerp(PillShadowDark.farAlpha, PillShadowLight.farAlpha, t)
    )
}

private fun isStatusFill(color: Color): Boolean =
    color == AppColors.Live || color == AppColors.Brand || color == AppColors.Warning ||
        color == AppColors.Success || color == AppColors.Info

/**
 * The one pill look in every screen: a solid fill, fully rounded, no stroke. It must not read the browse style,
 * because that flag flips to false the moment a screen navigates to the player, and the outgoing screen would
 * redraw with different corners for the exit transition.
 *
 * Ink: an explicit [contentColor] wins. Otherwise a solid status fill gets black or white by luminance, and a
 * black fill gets white (a theme's text color can be dark on the light themes), and anything else gets the theme text color.
 */
@Composable
fun StatusPill(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = AppColors.SurfaceEmphasis,
    contentColor: Color = Color.Unspecified,
    cornerRadius: Dp = 999.dp,
    horizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 4.dp,
    textStyle: TextStyle = MaterialTheme.typography.labelSmall,
    // Set for pills drawn over artwork: a near-solid container carrying [contentColor], instead of the fill's own alpha.
    containerAlpha: Float? = null
) {
    val resolvedContentColor = when {
        contentColor.isSpecified -> contentColor
        containerAlpha == null && isStatusFill(containerColor) -> contentOnColor(containerColor)
        containerColor.copy(alpha = 1f) == Color.Black -> Color.White
        else -> AppColors.TextPrimary
    }
    StatusPillContainer(modifier, containerColor, cornerRadius, horizontalPadding, verticalPadding, containerAlpha) {
        Text(text = label, style = textStyle, color = resolvedContentColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The fill, shape and shadow of a [StatusPill], for pills whose content is more than one label. */
@Composable
internal fun StatusPillContainer(
    modifier: Modifier,
    containerColor: Color,
    cornerRadius: Dp,
    horizontalPadding: Dp,
    verticalPadding: Dp,
    containerAlpha: Float? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val shadow = remember(containerColor) { pillShadowFor(containerColor) }
    Box(
        modifier = modifier
            .drawBehind {
                val radius = CornerRadius(minOf(cornerRadius.toPx(), size.height / 2f))
                val spread = PillShadowFarSpread.toPx()
                drawRoundRect(
                    color = Color.Black.copy(alpha = shadow.farAlpha),
                    topLeft = Offset(-spread, shadow.farOffset.toPx()),
                    size = Size(size.width + spread * 2f, size.height),
                    cornerRadius = radius
                )
                drawRoundRect(
                    color = Color.Black.copy(alpha = shadow.nearAlpha),
                    topLeft = Offset(0f, shadow.nearOffset.toPx()),
                    size = size,
                    cornerRadius = radius
                )
            }
            .clip(shape)
            .background(if (containerAlpha != null) containerColor.copy(alpha = containerAlpha) else containerColor)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    ) {
        content()
    }
}

/**
 * "Series", "Movies": the content-kind pill on a details hero. [AppPalette.brandMuted] is a 20% tint, so drawn
 * directly it takes on whatever artwork is behind it (white text on pale artwork fell to about 1.1:1). Compositing
 * it onto the surface gives an opaque fill whose ratio does not depend on the artwork.
 */
internal fun kindPillContainer(palette: AppPalette): Color = palette.brandMuted.compositeOver(palette.surface)

@Composable
fun KindPill(
    label: String,
    modifier: Modifier = Modifier,
    // Settings rows read on a TV pass a 14sp style (project rule 20); the details hero keeps the label style.
    textStyle: TextStyle = MaterialTheme.typography.labelSmall
) {
    val palette = AppColors.current
    StatusPill(
        label = label,
        modifier = modifier,
        containerColor = kindPillContainer(palette),
        contentColor = palette.textPrimary,
        textStyle = textStyle
    )
}

/** What a badge is drawn on. Over artwork the ink stays bright in every theme; on a surface it follows the palette. */
enum class BadgeTone { OverArtwork, OnSurface }

// The one scrim alpha for text drawn over artwork or video (project rule 9 asks for at least 0.55). Over pure white artwork this keeps white text above 4.5:1 and the amber star above 3:1 with room to spare;
// BadgePaletteContrastTest holds both. Alpha does not change the fill cost, so the margin is free on the TV GPU.
const val BadgeScrimAlpha = 0.6f

// Sized to the 14sp badge text.
private val BadgeIconSize = 14.dp

internal data class BadgeColors(val container: Color, val content: Color, val star: Color)

/** Rules 2 and 9: white ink on a black scrim only over artwork; palette roles everywhere else. */
internal fun badgeColors(tone: BadgeTone, palette: AppPalette): BadgeColors = when (tone) {
    BadgeTone.OverArtwork -> BadgeColors(
        container = Color.Black.copy(alpha = BadgeScrimAlpha),
        content = Color.White,
        star = BrowseColors.MediaWarning
    )
    BadgeTone.OnSurface -> BadgeColors(
        container = palette.controlContainer,
        content = palette.textPrimary,
        star = palette.warning
    )
}

/** Stream quality such as "4K" or "HD". The label is announced as written. */
@Composable
fun QualityBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.OverArtwork
) {
    // Quality labels are provider tokens, not translated copy, so they uppercase the same way in every locale
    // (kicker() would turn "imax" into "İMAX" in Turkish and leave it lowercase in caseless-script locales).
    BadgeBody(tone = tone, contentDescription = text, modifier = modifier) { colors ->
        BadgeText(
            text = text.uppercase(Locale.ROOT),
            style = LocalAppTypeTokens.current.labelKicker,
            color = colors.content
        )
    }
}

/** A rating the caller has already formatted for the locale. The star is decoration; [contentDescription] is read. */
@Composable
fun RatingBadge(
    value: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.OverArtwork
) {
    BadgeBody(tone = tone, contentDescription = contentDescription, modifier = modifier) { colors ->
        Icon(
            imageVector = Icons.Filled.Star,
            contentDescription = null,
            tint = colors.star,
            modifier = Modifier.size(BadgeIconSize)
        )
        BadgeText(text = value, style = LocalAppTypeTokens.current.labelNumeric, color = colors.content)
    }
}

/** Season and episode, formatted by the caller, e.g. "S1 . E4", with a spoken [contentDescription]. */
@Composable
fun EpisodeBadge(
    text: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.OverArtwork
) {
    BadgeBody(tone = tone, contentDescription = contentDescription, modifier = modifier) { colors ->
        BadgeText(text = text, style = LocalAppTypeTokens.current.labelNumeric, color = colors.content)
    }
}

// Badges are never focusable: the card or row that holds them takes focus and the badge only adds its description.
@Composable
private fun BadgeBody(
    tone: BadgeTone,
    contentDescription: String,
    modifier: Modifier,
    content: @Composable RowScope.(BadgeColors) -> Unit
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val colors = remember(tone, palette) { badgeColors(tone, palette) }
    Row(
        modifier = modifier
            .clearAndSetSemantics { this.contentDescription = contentDescription }
            .background(colors.container, LocalAppShapes.current.xSmall)
            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content(colors)
    }
}

@Composable
private fun BadgeText(text: String, style: TextStyle, color: Color) {
    Text(text = text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun AppMessageState(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    shape: RoundedCornerShape? = null,
    containerBrush: Brush? = null,
    borderColor: Color? = null,
    titleStyle: TextStyle = MaterialTheme.typography.titleLarge,
    subtitleStyle: TextStyle = MaterialTheme.typography.bodySmall,
    titleColor: Color = AppColors.TextPrimary,
    subtitleColor: Color = AppColors.TextSecondary,
    titleTextAlign: TextAlign = TextAlign.Start,
    subtitleTextAlign: TextAlign = TextAlign.Start
) {
    val resolvedShape = shape ?: LocalAppShapes.current.large
    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = resolvedShape,
        border = Border(
            border = BorderStroke(if (borderColor != null) 1.dp else 0.dp, borderColor ?: Color.Transparent),
            shape = resolvedShape
        ),
        colors = SurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated)
    ) {
        Column(
            modifier = Modifier
                .then(if (containerBrush != null) Modifier.background(containerBrush) else Modifier)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = title, style = titleStyle, color = titleColor, textAlign = titleTextAlign, modifier = Modifier.fillMaxWidth())
            if (subtitle != null) {
                Text(text = subtitle, style = subtitleStyle, color = subtitleColor, textAlign = subtitleTextAlign, modifier = Modifier.fillMaxWidth())
            }
            if (action != null) {
                Spacer(modifier = Modifier.height(8.dp))
                action()
            }
        }
    }
}

@Composable
fun LoadMoreCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shapes = LocalAppShapes.current
    val focusRequester = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .mouseClickable(focusRequester = focusRequester, onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(shapes.medium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.SurfaceElevated,
            focusedContainerColor = BrowseColors.Brand.copy(alpha = 0.18f)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, BrowseColors.Focus),
                shape = shapes.medium
            )
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = Icons.Default.Info, contentDescription = label, tint = BrowseColors.Brand, modifier = Modifier.size(18.dp))
            Text(text = label, style = MaterialTheme.typography.titleMedium, color = BrowseColors.TextPrimary)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ContentMetadataStrip(
    values: List<String>,
    modifier: Modifier = Modifier
) {
    val filteredValues = values.filter { it.isNotBlank() }
    AdaptiveRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        filteredValues.forEachIndexed { index, value ->
            Text(text = value, style = MaterialTheme.typography.labelMedium, color = BrowseColors.TextSecondary)
            if (index < filteredValues.lastIndex) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(BrowseColors.TextTertiary)
                )
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun DestinationRail(
    currentDestinationId: String,
    destinations: List<UiDestination>,
    onDestinationSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    Box(
        modifier = modifier
            .padding(start = spacing.lg, top = spacing.safeTop, bottom = spacing.safeBottom)
            .browsePanel(BrowseShapes.Panel)
            .focusProperties {
                onEnter = {
                    val activeItem = findActiveDestination(destinations, currentDestinationId)
                    focusRequesters[activeItem?.id] ?: FocusRequester.Default
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = "StreamVault", style = MaterialTheme.typography.titleMedium, color = BrowseColors.TextPrimary)
            Text(text = "TV", style = MaterialTheme.typography.labelSmall, color = BrowseColors.TextTertiary)
            Spacer(modifier = Modifier.height(10.dp))
            destinations.forEach { destination ->
                val requester = focusRequesters.getOrPut(destination.id) { FocusRequester() }
                RailButton(
                    destination = destination,
                    selected = currentDestinationId.startsWith(destination.id),
                    modifier = Modifier.focusRequester(requester),
                    onClick = {
                        if (!currentDestinationId.startsWith(destination.id)) {
                            onDestinationSelected(destination.id)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun RailButton(
    destination: UiDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FocusSpec.FocusedScale else 1f,
        animationSpec = AppMotion.FocusSpec,
        label = "railButtonScale"
    )

    Surface(
        onClick = onClick,
        modifier = modifier
            .semantics {
                contentDescription = destination.label
                onClick(label = destination.label) {
                    onClick()
                    true
                }
            }
            .focusRequester(focusRequester)
            .mouseClickable(focusRequester = focusRequester, onClick = onClick)
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = selectableSurfaceColors(selected),
        border = selectableFocusBorder(BrowseShapes.Panel)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (selected) destination.selectedIcon else destination.icon,
                contentDescription = destination.label,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = destination.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun topBarTabs(destinations: List<UiDestination>, search: TopBarSearch?): List<UiDestination> =
    if (search == null) destinations else destinations.filterNot { it.id == search.destinationId }

/** The item that takes focus when D-pad focus enters the bar: the search pill on Search, else the active tab. */
internal fun topBarEntryTargetId(
    currentDestinationId: String,
    tabs: List<UiDestination>,
    search: TopBarSearch?
): String? =
    if (search != null && currentDestinationId.startsWith(search.destinationId)) {
        search.destinationId
    } else {
        findActiveDestination(tabs, currentDestinationId)?.id
    }

private fun findActiveDestination(
    destinations: List<UiDestination>,
    currentDestinationId: String
): UiDestination? = destinations
    .filter { currentDestinationId.startsWith(it.id) }
    .maxByOrNull { it.id.length }
    ?: destinations.firstOrNull { it.id == currentDestinationId }
