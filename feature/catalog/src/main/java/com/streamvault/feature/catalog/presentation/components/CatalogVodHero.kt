package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import com.streamvault.core.ui.components.shell.topBarContentGap
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import kotlinx.coroutines.launch

/** Black at this alpha or more keeps white text at 4.5:1 over any artwork (see VodHeroScrimContrastTest). */
internal const val HeroScrimAlpha = 0.75f
/** The copy owns this share of the hero width (start side); the sharp artwork owns the rest, edge to edge. */
private const val HeroCopyWidthFraction = 0.54f
/** How far past the copy edge the blurred layer fades out, as a share of the hero width. */
private const val HeroFadeWidthFraction = 0.22f
/** Zoom of the blurred copy, so it reads as a soft wash of colour rather than a second picture. */
private const val BlurredBackdropZoom = 1.6f
/**
 * The blurred layer decodes small and is blurred once on the CPU ([SmoothBlurTransformation]), so the upscale shows no
 * blocks and the GPU runs no blur pass (P3). The radius is about 25 dp of blur at the layer's 4 dp per source pixel.
 */
private const val BlurSourceWidthPx = 160
private const val BlurSourceHeightPx = 90
private const val BlurSourceRadiusPx = 6
/** Extra art below the action row, so the backdrop reaches the next row's title instead of ending above it. */
private val HeroBottomExtension = 12.dp
/** 4dp under the primary button (the TV button's 40dp minimum), so the secondary is never the larger one. */
private val HeroSecondaryButtonHeight = 36.dp
/** The primary's 10dp radius on 40dp is a 0.25 ratio; the same ratio keeps the smaller button's corners matching. */
private val HeroSecondaryButtonShape = RoundedCornerShape(9.dp)
private val HeroContentHeight = 280.dp + HeroBottomExtension
/** Short on purpose: the art stays visible almost to the edges, and the ease hides where the fade starts. */
private val HeroFadeHeight = 24.dp
private const val BackdropVerticalBias = -0.5f
private val HeroPosterHeight = 208.dp
private val HeroPosterWidth = 139.dp

/** What a list must bleed (beyond its focus overflow) for [VodHero] to reach the screen edges through the shell inset. */
@Composable
fun heroEdgeBleed(): Dp = LocalAppSpacing.current.shellHorizontalInset - FocusOverflowPadding

/**
 * Lets the hero reach the screen edges: the shell pads its content by [shellHorizontalInset], and the list adds
 * [FocusOverflowPadding] above its first item, which would leave a band of canvas over the art.
 */
private fun Modifier.bleedToScreenEdges(horizontal: Dp, top: Dp): Modifier = layout { measurable, constraints ->
    val horizontalPx = horizontal.roundToPx()
    val topPx = top.roundToPx()
    val width = constraints.maxWidth + 2 * horizontalPx
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height - topPx) { placeable.place(-horizontalPx, -topPx) }
}

/**
 * Full-width hero that scrolls with the list. With a backdrop, the sharp art fills the end side from the edge of the
 * copy to the screen edge. Behind the copy is a zoomed, blurred, darkened copy of the same art that fades into the
 * sharp art just past the copy edge. Without a backdrop it is an opaque theme surface with the poster on the end side.
 *
 * [topInset] extends the hero under a floating top bar; the copy stays clear of it. The art starts at the bar's bottom
 * edge, without the content gap, so the backdrop fades in straight from the bar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VodHero(
    model: VodHeroModel,
    actionLabel: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    actionModifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null
) {
    val type = LocalAppTypeTokens.current
    val spacing = LocalAppSpacing.current
    val hasBackdrop = model.backdropUrl != null
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val artTop = (topInset - spacing.topBarContentGap).coerceAtLeast(0.dp)
    // Over artwork the ink is fixed white on the darkened layer (rule 2); on the opaque surface it follows the theme.
    val primaryInk = if (hasBackdrop) Color.White else AppColors.TextPrimary
    val secondaryInk = if (hasBackdrop) Color.White else AppColors.TextSecondary
    // The hero is taller than its button, so the default focus scroll reveals only the button and leaves the top of
    // the panel clipped. Asking for the whole hero keeps it fully visible while its button is focused.
    val heroInView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Box(
        modifier = modifier
            .bleedToScreenEdges(horizontal = spacing.shellHorizontalInset, top = FocusOverflowPadding)
            .fillMaxWidth()
            .height(HeroContentHeight + topInset)
            .bringIntoViewRequester(heroInView)
            .background(if (hasBackdrop) AppColors.Canvas else AppColors.SurfaceElevated)
    ) {
        if (model.backdropUrl != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = artTop)
                    .fillMaxHeight()
                    .fillMaxWidth(1f - HeroCopyWidthFraction)
            ) {
                AsyncImage(
                    model = rememberCrossfadeImageModel(model.backdropUrl),
                    contentDescription = null,
                    // Crops from the top so heads stay in; the bar's inset keeps faces from sitting under it.
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(horizontalBias = 0f, verticalBias = BackdropVerticalBias)
                )
            }
            BlurredBackdrop(
                url = model.backdropUrl,
                isRtl = isRtl,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(top = artTop)
                    .fillMaxHeight()
                    .fillMaxWidth(HeroCopyWidthFraction + HeroFadeWidthFraction)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = artTop)
                    .fillMaxWidth()
                    .height(HeroFadeHeight)
                    .background(edgeFadeBrush(AppColors.Canvas, fadesIn = false))
            )
        } else if (model.posterUrl != null) {
            AsyncImage(
                model = rememberCrossfadeImageModel(model.posterUrl),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = topInset, end = spacing.screenGutter)
                    .size(width = HeroPosterWidth, height = HeroPosterHeight)
                    .clip(BrowseShapes.Artwork),
                contentScale = ContentScale.Crop
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(HeroFadeHeight)
                .background(edgeFadeBrush(AppColors.Canvas, fadesIn = true))
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = spacing.screenGutter, bottom = spacing.lg + HeroBottomExtension)
                .fillMaxWidth(HeroCopyWidthFraction)
                .padding(end = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs)
        ) {
            if (model.kicker.isNotBlank()) {
                Text(
                    text = type.kicker(model.kicker),
                    style = type.labelKicker,
                    color = secondaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = model.title,
                style = MaterialTheme.typography.displaySmall,
                color = primaryInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (model.metadata.isNotEmpty()) {
                Text(
                    text = model.metadata.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // Two lines are always reserved so the plot arriving later does not move the title or the button.
            Text(
                text = model.plot,
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryInk,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.padding(top = spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvButton(
                    onClick = onActionClick,
                    modifier = actionModifier
                        .onFocusChanged { if (it.hasFocus) scope.launch { heroInView.bringIntoView() } },
                    colors = browsePrimaryButtonColors()
                ) {
                    Text(text = actionLabel, style = MaterialTheme.typography.labelLarge)
                }
                if (secondaryActionLabel != null && onSecondaryActionClick != null) {
                    // Smaller than the primary beside it (label size and padding), so a secondary is never the larger one.
                    TvSecondaryButton(
                        onClick = onSecondaryActionClick,
                        contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xxs),
                        minHeight = 0.dp,
                        shape = HeroSecondaryButtonShape,
                        modifier = Modifier
                            .height(HeroSecondaryButtonHeight)
                            .onFocusChanged { if (it.hasFocus) scope.launch { heroInView.bringIntoView() } }
                    ) {
                        Text(text = secondaryActionLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * A zoomed, darkened, blurred copy of the backdrop that is opaque up to the edge of the copy and fades out over the
 * following [HeroFadeWidthFraction], revealing the sharp art underneath. Offscreen compositing is needed for the fade
 * mask and covers only this layer.
 */
@Composable
private fun BlurredBackdrop(url: String, isRtl: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(context, url) {
        ImageRequest.Builder(context)
            .data(url)
            .size(Size(BlurSourceWidthPx, BlurSourceHeightPx))
            .transformations(SmoothBlurTransformation(BlurSourceRadiusPx))
            .build()
    }
    val opaqueUntil = HeroCopyWidthFraction / (HeroCopyWidthFraction + HeroFadeWidthFraction)
    val fadeMask = remember(isRtl, opaqueUntil) {
        Brush.horizontalGradient(*heroFadeStops(opaqueUntil, mirrored = isRtl))
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(brush = fadeMask, blendMode = BlendMode.DstIn)
            }
            .graphicsLayer {
                scaleX = BlurredBackdropZoom
                scaleY = BlurredBackdropZoom
            },
        contentScale = ContentScale.Crop,
        alignment = BiasAlignment(horizontalBias = 0f, verticalBias = BackdropVerticalBias),
        filterQuality = FilterQuality.Medium,
        colorFilter = ColorFilter.tint(Color.Black.copy(alpha = HeroScrimAlpha), BlendMode.SrcOver)
    )
}

private const val FadeSteps = 10

/**
 * Mask stops for the blurred layer: opaque up to [opaqueUntil], then a smootherstep ease to transparent at 1. A linear
 * ramp into a layer this dark reads as an edge, because the eye notices the change in brightness near the dark end;
 * the ease starts and ends with zero slope, so there is no visible start or end line. Brush gradients are absolute
 * left to right, so [mirrored] flips the stops by hand for RTL.
 */
internal fun heroFadeStops(opaqueUntil: Float, mirrored: Boolean): Array<Pair<Float, Color>> {
    val forward = buildList {
        add(0f to Color.Black)
        for (step in 0..FadeSteps) {
            val t = step / FadeSteps.toFloat()
            val eased = smootherstep(t)
            add((opaqueUntil + (1f - opaqueUntil) * t) to Color.Black.copy(alpha = 1f - eased))
        }
    }
    return if (mirrored) forward.map { (position, color) -> (1f - position) to color }.reversed().toTypedArray()
    else forward.toTypedArray()
}

private fun smootherstep(t: Float): Float = t * t * t * (t * (6f * t - 15f) + 10f)

@Composable
private fun edgeFadeBrush(canvas: Color, fadesIn: Boolean): Brush =
    remember(canvas, fadesIn) { Brush.verticalGradient(*heroEdgeFadeStops(canvas, fadesIn)) }

/**
 * Vertical stops that blend the hero into [canvas] with the same ease as the side fade. [fadesIn] true goes from
 * transparent to canvas (bottom edge); false goes from canvas to transparent (top edge).
 */
internal fun heroEdgeFadeStops(canvas: Color, fadesIn: Boolean): Array<Pair<Float, Color>> =
    Array(FadeSteps + 1) { step ->
        val t = step / FadeSteps.toFloat()
        val eased = smootherstep(t)
        t to canvas.copy(alpha = if (fadesIn) eased else 1f - eased)
    }
