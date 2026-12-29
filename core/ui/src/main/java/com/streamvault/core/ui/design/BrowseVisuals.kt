package com.streamvault.core.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor as TouchContentColor
import androidx.compose.material3.MaterialTheme as TouchMaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonBorder
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceBorder
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor as TvContentColor
import androidx.tv.material3.MaterialTheme
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.LocalAppLayout

/** Browsing surfaces deliberately do not change the settings or VOD player palette. */
internal fun AppPalette.forBrowsing(): AppPalette = copy(
    canvas = if (isLight) canvas else lerp(canvas, Color.Black, 0.32f),
    canvasElevated = if (isLight) canvas else lerp(canvasElevated, Color.Black, 0.22f),
    surface = if (isLight) surface else lerp(surface, Color.Black, 0.16f),
    surfaceElevated = lerp(surface, surfaceElevated, 0.48f),
    surfaceEmphasis = lerp(surfaceEmphasis, brand, if (isLight) 0.04f else 0.08f),
    textTertiary = if (isLight) lerp(textSecondary, textTertiary, 0.15f)
        else lerp(textTertiary, textSecondary, 0.35f),
    onPrimary = contentOnColor(brand),
    outline = textPrimary.copy(alpha = if (isLight) 0.12f else 0.09f),
    heroBottom = if (isLight) heroBottom else lerp(heroBottom, Color.Black, 0.24f),
)

/** Picks readable ink for a solid accent, including future custom palettes. */
fun contentOnColor(color: Color): Color = if (color.luminance() > 0.179f) Color.Black else Color.White

@Composable
fun browsePrimaryButtonColors() = ButtonDefaults.colors(
    containerColor = BrowseColors.Brand,
    contentColor = BrowseColors.OnPrimary,
    focusedContainerColor = BrowseColors.Brand,
    focusedContentColor = BrowseColors.OnPrimary,
    // Disabled keeps the secondary fill so the button stays visible instead of vanishing into the surface.
    disabledContainerColor = BrowseColors.ControlContainer,
    disabledContentColor = BrowseColors.TextTertiary,
)

/**
 * Fills for a selectable nav or list item. Selected is an opaque tonal fill (no stroke, no alpha over
 * artwork). Focus on an unselected item brightens the fill; a selected item keeps its fill because the
 * label contrast margin is thin in some themes, so the ring and scale carry the focus change.
 */
@Composable
fun selectableSurfaceColors(selected: Boolean) = ClickableSurfaceDefaults.colors(
    containerColor = if (selected) BrowseColors.SelectedContainer else Color.Transparent,
    contentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary,
    focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
    focusedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
)

/**
 * Secondary button: the theme-tinted control fill with no stroke, the same fill inputs and chips rest on. It is the one
 * secondary fill (rule 13); surfaceElevated is too close to the surface to read as a button, and surfaceAccent swings
 * from 1.29:1 to 1.94:1 across themes. The focus ring and scale carry the focus state.
 */
@Composable
fun secondaryButtonColors() = ButtonDefaults.colors(
    containerColor = BrowseColors.ControlContainer,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.ControlContainer,
    focusedContentColor = BrowseColors.TextPrimary,
    disabledContainerColor = BrowseColors.ControlContainer,
    disabledContentColor = BrowseColors.TextTertiary,
)

/** Secondary clickable surface: same look as [secondaryButtonColors] for Surface-based controls. */
@Composable
fun secondarySurfaceColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.ControlContainer,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.ControlContainer,
    focusedContentColor = BrowseColors.TextPrimary,
)

/** Buttons get no stroke at rest; the focus ring is the only stroke. */
@Composable
fun focusRingButtonBorder(shape: RoundedCornerShape): ButtonBorder {
    val focusRing = Border(
        border = BorderStroke(BrowseFocusSpec.SelectableRingWidth, BrowseColors.Focus),
        shape = shape,
    )
    return ButtonDefaults.border(focusedBorder = focusRing, pressedBorder = pressedBorderFor(focusRing))
}

/**
 * The only stroke an interactive item gets: the focus ring. It is drawn outside the item with a gap (tv-material's
 * Border inset draws outward), so on a selected chip it stands against the surface around the chip, not on the pale
 * selected fill, where the ring cannot reach 3:1 in every theme.
 *
 * [shape] is the item's own shape. The ring's corners are widened by the gap ([focusRingShape]) so they run parallel to
 * the item's corners.
 */
@Composable
fun selectableFocusBorder(shape: Shape): ClickableSurfaceBorder {
    val focusRing = Border(
        border = BorderStroke(BrowseFocusSpec.SelectableRingWidth, BrowseColors.Focus),
        inset = BrowseFocusSpec.SelectableRingInset,
        shape = focusRingShape(shape),
    )
    return ClickableSurfaceDefaults.border(focusedBorder = focusRing, pressedBorder = pressedBorderFor(focusRing))
}

/**
 * The default ring of `TvClickableSurface`, for cards and plain controls. It sits on the item's edge and names no shape,
 * so it takes the item's own corners whatever they are. It also fits the room `FocusSafeLazyRow` leaves around a tall
 * card, which the gap of [selectableFocusBorder] does not: there the row cut the ring off at the top and bottom.
 */
@Composable
fun cardFocusBorder(): ClickableSurfaceBorder {
    val focusRing = Border(BorderStroke(BrowseFocusSpec.SelectableRingWidth, BrowseColors.Focus))
    return ClickableSurfaceDefaults.border(focusedBorder = focusRing, pressedBorder = pressedBorderFor(focusRing))
}

/** Shape for a ring drawn [BrowseFocusSpec.SelectableRingInset] outside an item of this [shape]. */
fun focusRingShape(shape: Shape): Shape = OutsetShape(shape, BrowseFocusSpec.SelectableRingInset)

/**
 * The outline of [base] grown by [outset] on every side. The size it is asked for already includes the growth, as
 * tv-material's Border passes it. Drawing [base] itself at that size would keep its corner radius, which leaves the
 * ring's corners tighter than the item's and the gap uneven.
 */
internal data class OutsetShape(val base: Shape, val outset: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val growth = with(density) { outset.toPx() }
        val itemSize = Size(
            (size.width - growth * 2f).coerceAtLeast(0f),
            (size.height - growth * 2f).coerceAtLeast(0f),
        )
        val item = (base.createOutline(itemSize, layoutDirection, density) as? Outline.Rounded)?.roundRect
            ?: return base.createOutline(size, layoutDirection, density)
        fun CornerRadius.grown() = if (x > 0f && y > 0f) CornerRadius(x + growth, y + growth) else this
        return Outline.Rounded(
            RoundRect(
                rect = Rect(0f, 0f, size.width, size.height),
                topLeft = item.topLeftCornerRadius.grown(),
                topRight = item.topRightCornerRadius.grown(),
                bottomRight = item.bottomRightCornerRadius.grown(),
                bottomLeft = item.bottomLeftCornerRadius.grown(),
            )
        )
    }
}

/**
 * The border an item shows while pressed. On a television a press is the OK key on the focused item, so the focus
 * ring stays (tv-material's own default). Under a finger nothing is focused and the ring belongs to keys only, so a
 * touch press shows no stroke. With no layout provided (previews, component tests) this is the television answer.
 */
@Composable
@ReadOnlyComposable
fun pressedBorderFor(focusRing: Border): Border {
    val layout = LocalAppLayout.current
    return if (layout != null && layout != AppLayout.Tv) Border.None else focusRing
}

/** Theme-derived colors, also available to non-composable drawing helpers. */
object BrowseColors {
    private var source = AppPalette.classicBlue()
    private var resolved = source.forBrowsing()
    val current: AppPalette
        get() {
            val palette = AppColors.current
            if (palette != source) {
                source = palette
                resolved = palette.forBrowsing()
            }
            return resolved
        }
    val Canvas get() = current.canvas
    val CanvasElevated get() = current.canvasElevated
    val Surface get() = current.surface
    val SurfaceElevated get() = current.surfaceElevated
    val SurfaceEmphasis get() = current.surfaceEmphasis
    val SurfaceAccent get() = current.surfaceAccent
    val ControlContainer get() = current.controlContainer
    val SelectedContainer get() = current.selectedContainer
    val OnSelectedContainer get() = current.onSelectedContainer
    val Brand get() = current.brand
    val BrandMuted get() = current.brandMuted
    val BrandStrong get() = current.brandStrong
    val OnPrimary get() = current.onPrimary
    val Focus get() = current.focus
    val TextPrimary get() = current.textPrimary
    val TextSecondary get() = current.textSecondary
    val TextTertiary get() = current.textTertiary
    val TextDisabled get() = current.textDisabled
    val Live get() = current.live
    val Success get() = current.success
    val Warning get() = current.warning
    // Badges over artwork keep bright ink regardless of the surrounding screen theme.
    val MediaWarning = Color(0xFFFFC766)
    val Info get() = current.info
    val Divider get() = current.divider
    val Outline get() = current.outline
    val HeroTop get() = current.heroTop
    val HeroBottom get() = current.heroBottom
    val GlassBase get() = current.glassBase
    val GlassBar get() = current.glassBar
    val GlassPanel get() = current.glassPanel
    val GlassOverVideo get() = current.glassOverVideo
    val GlassStroke get() = current.glassStroke
    val GlassHighlight get() = current.glassHighlight
    val GlassSheen get() = current.glassSheen
    val NavSelected get() = current.navSelected
    val OnNavSelected get() = current.onNavSelected
    val OnFocus get() = current.onFocus
    val FocusOverVideo get() = current.focusOverVideo
    val OnFocusOverVideo get() = current.onFocusOverVideo
    val OnGlassOverVideo get() = current.onGlassOverVideo
    val AccentSoft get() = current.accentSoft
}

object BrowseShapes {
    val Artwork = RoundedCornerShape(10.dp)
    val Control = RoundedCornerShape(10.dp)
    val Panel = RoundedCornerShape(16.dp)
    val Hero = RoundedCornerShape(20.dp)
}

object BrowseFocusSpec {
    const val FocusedScale = 1.035f
    const val PressedScale = 0.98f
    val BorderWidth = 2.dp
    val CardBorderWidth = 2.dp
    val SelectableRingWidth = 3.dp
    // Space between a selectable item's edge and its outside focus ring.
    val SelectableRingGap = 2.dp
    // How far outside the item's edge the ring is drawn.
    val SelectableRingInset = SelectableRingWidth + SelectableRingGap
    // Nav pills are small, so they scale further than cards to stay identifiable at TV distance (rule 15).
    const val NavFocusedScale = 1.06f
    val NavRingWidth = 2.dp
    // The ring stands off the pill so the bar shows between them, matching the approved halo look without a glow.
    val NavRingGap = 3.dp
}

val LocalBrowseVisuals = staticCompositionLocalOf { false }

@Composable
fun BrowseVisualStyle(enabled: Boolean = true, content: @Composable () -> Unit) {
    val palette = BrowseColors.current
    val originalShapes = LocalAppShapes.current
    val typography = MaterialTheme.typography
    val touchTypography = TouchMaterialTheme.typography
    CompositionLocalProvider(
        LocalBrowseVisuals provides enabled,
        TvContentColor provides if (enabled) palette.textPrimary else TvContentColor.current,
        TouchContentColor provides if (enabled) palette.textPrimary else TouchContentColor.current,
        LocalAppShapes provides if (enabled) AppShapes(
            xSmall = RoundedCornerShape(6.dp),
            small = BrowseShapes.Artwork,
            medium = BrowseShapes.Panel,
            large = BrowseShapes.Hero,
            xLarge = BrowseShapes.Hero,
        ) else originalShapes,
    ) {
        MaterialTheme(typography = typography, colorScheme = if (enabled) MaterialTheme.colorScheme.copy(
            onPrimary = palette.onPrimary,
            background = palette.canvas,
            surface = palette.surface,
            surfaceVariant = palette.surfaceElevated,
        ) else MaterialTheme.colorScheme) {
            TouchMaterialTheme(typography = if (enabled) touchTypography.copy(
                titleLarge = typography.titleLarge,
                titleMedium = typography.titleMedium,
                titleSmall = typography.titleSmall,
                bodyLarge = typography.bodyLarge,
                bodyMedium = typography.bodyMedium,
                bodySmall = typography.bodySmall,
                labelLarge = typography.labelLarge,
                labelMedium = typography.labelMedium,
                labelSmall = typography.labelSmall,
            ) else touchTypography, colorScheme = if (enabled) TouchMaterialTheme.colorScheme.copy(
                onPrimary = palette.onPrimary,
                background = palette.canvas,
                surface = palette.surface,
                surfaceVariant = palette.surfaceElevated,
                outline = palette.outline,
            ) else TouchMaterialTheme.colorScheme, content = content)
        }
    }
}

/** Static ambient light: no blur layers, animation, or extra focus targets on TV. */
fun Modifier.browseBackdrop(): Modifier = drawWithCache {
    val palette = BrowseColors.current
    val base = Brush.verticalGradient(listOf(palette.canvasElevated, palette.canvas))
    val ambient = Brush.radialGradient(
        colors = listOf(palette.brand.copy(alpha = if (palette.isLight) 0.07f else 0.10f), Color.Transparent),
        center = Offset(size.width * 0.8f, -size.height * 0.2f),
        radius = size.width * 0.85f,
    )
    onDrawBehind { drawRect(base); drawRect(ambient) }
}

/**
 * The colour [browseBackdrop] has at a list's top and bottom edge, for `FocusSafeLazyColumn(fadeBackdropAt = ...)`.
 * It lives beside the gradient so the edge fade follows a change to it. The brand glow is not matched: it is a few
 * percent of brand over the corner, below what a 28dp strip shows.
 */
@Composable
fun rememberBrowseFadeBackdrop(): (edgeY: Float) -> Color {
    val top = BrowseColors.CanvasElevated
    val bottom = BrowseColors.Canvas
    return remember(top, bottom) { { edgeY -> if (edgeY <= 0f) top else bottom } }
}

/**
 * Edge colours for a list that scrolls over a hero image (detail pages): the hero's own top tint where content slides
 * under the top edge, the page canvas at the bottom, which is opaque below the hero. The tint is 80% opaque, so the
 * artwork shows through a little at the very top, as it does through the hero gradient.
 */
@Composable
fun rememberHeroPageFadeBackdrop(): (edgeY: Float) -> Color {
    val top = BrowseColors.HeroTop
    val bottom = BrowseColors.Canvas
    return remember(top, bottom) { { edgeY -> if (edgeY <= 0f) top else bottom } }
}

fun Modifier.browsePanel(shape: RoundedCornerShape = BrowseShapes.Panel): Modifier =
    clip(shape)
        .background(Brush.verticalGradient(listOf(BrowseColors.SurfaceElevated, BrowseColors.Surface)))
        .border(1.dp, BrowseColors.Outline, shape)

enum class GlassTier { Bar, Panel, OverVideo }

/** What one glass surface draws, already resolved for the theme, tier and reduced-effects setting. */
@Immutable
internal data class GlassLayers(
    val fill: Color,
    val sheen: Color?,
    val stroke: Color,
    val highlight: Color,
)

// The dark tier looks the same in every theme, so its edge lines are fixed rather than taken from light palettes,
// whose dark stroke and bright highlight are meant for light glass. Over video only (rule 2).
private val OverVideoStroke = Color(0x1AFFFFFF)
private val OverVideoHighlight = Color(0x29FFFFFF)

private const val SHEEN_EXTENT = 0.4f
private val GlassLineWidth = 1.dp

internal fun glassLayersFor(palette: AppPalette, tier: GlassTier, reducedEffects: Boolean): GlassLayers {
    val translucentFill = when (tier) {
        // An opaque base is folded into the fill here, so the base costs no extra draw over the same pixels.
        GlassTier.Bar -> palette.glassBar.compositeOver(palette.glassBase)
        GlassTier.Panel -> palette.glassPanel.compositeOver(palette.glassBase)
        GlassTier.OverVideo -> palette.glassOverVideo
    }
    val overVideo = tier == GlassTier.OverVideo
    return GlassLayers(
        fill = if (reducedEffects) translucentFill.copy(alpha = 1f) else translucentFill,
        // Panel tier only. A sheen on the dark tier lets bright artwork push the selected pill under 3:1
        // (GlassPaletteContrastTest). On the bar, which is on every screen, the sheen's gradient over the top 40%
        // cost 4 to 5 ms of GPU p50 on the TV's Home top nav (36.3 ms without, 40.9 with, 37.7 before the redesign).
        sheen = palette.glassSheen.takeUnless { reducedEffects || tier != GlassTier.Panel },
        stroke = if (overVideo) OverVideoStroke else palette.glassStroke,
        highlight = if (overVideo) OverVideoHighlight else palette.glassHighlight,
    )
}

/**
 * Layered glass in one draw pass behind the content: tier fill, a sheen over the top 40% (panel tier), a 1dp hairline and a 1dp
 * solid highlight along the top edge. No blur, no graphicsLayer, no offscreen alpha (P3).
 *
 * The highlight is a plain 1dp rect, not a gradient stroke that follows the corners down the sides: that stroke cost 6 to 7 ms of GPU p50 on the
 * TV's Home top nav (32.4 ms without it, 39.0 to 40.6 with it), the rect costs nothing measurable.
 */
@Composable
fun Modifier.glassSurface(tier: GlassTier, shape: Shape): Modifier {
    val reducedEffects = LocalReducedEffects.current
    return drawWithCache {
        val layers = glassLayersFor(BrowseColors.current, tier, reducedEffects)
        val outline = shape.createOutline(size, layoutDirection, this)
        val lineWidth = GlassLineWidth.toPx()
        // Strokes straddle their path, so inset the outline by half a line to keep the lines inside the bounds.
        val lineOutline = shape.createOutline(
            Size(size.width - lineWidth, size.height - lineWidth),
            layoutDirection,
            this,
        )
        val lineStroke = Stroke(width = lineWidth)
        val sheenBottom = size.height * SHEEN_EXTENT
        val sheenBrush = layers.sheen?.let {
            Brush.verticalGradient(listOf(it, it.copy(alpha = 0f)), startY = 0f, endY = sheenBottom)
        }
        // The top edge is straight between the corner arcs, so the highlight spans that part only.
        val cornerInset = ((outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f)
            .coerceAtMost(size.width / 2f)
        val highlightWidth = size.width - cornerInset * 2f
        onDrawBehind {
            drawOutline(outline, layers.fill)
            if (sheenBrush != null) {
                // Scissor to the sheen band so the transparent part of the gradient is never rasterised.
                clipRect(bottom = sheenBottom) { drawOutline(outline, sheenBrush) }
            }
            translate(lineWidth / 2f, lineWidth / 2f) {
                drawOutline(lineOutline, layers.stroke, style = lineStroke)
            }
            if (highlightWidth > 0f) {
                drawRect(
                    color = layers.highlight,
                    topLeft = Offset(cornerInset, 0f),
                    size = Size(highlightWidth, lineWidth),
                )
            }
        }
    }
}
