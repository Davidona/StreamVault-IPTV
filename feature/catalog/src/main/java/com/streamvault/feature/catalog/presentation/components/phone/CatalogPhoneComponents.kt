package com.streamvault.feature.catalog.presentation.components.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.PHONE_MAX_WIDTH_DP
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.HeroScrimAlpha
import com.streamvault.feature.catalog.presentation.components.VodHeroModel

/** Narrowest poster a phone grid may show. A roomy window (an upright tablet) uses a wider one. */
internal val PhonePosterGridMinCellCompact = 100.dp

/**
 * Card and grid sizes of the catalog screens in the phone layouts (phone plan, section 3.3). The sizes that are
 * read in composition are larger in a roomy window (an upright tablet, [isRoomyPhoneLayout]), so a tablet does not
 * show phone-sized cards.
 */
internal object CatalogPhoneMetrics {
    /** Poster in a shelf: three and a bit are visible on a 360dp phone, five on an 800dp tablet. */
    val PosterWidth: Dp @Composable get() = if (isRoomyPhoneLayout()) 144.dp else 112.dp
    val PosterHeight: Dp @Composable get() = if (isRoomyPhoneLayout()) 216.dp else 168.dp

    /** Landscape card in a shelf (Continue Watching, episodes). */
    val WideCardWidth: Dp @Composable get() = if (isRoomyPhoneLayout()) 256.dp else 200.dp
    val WideCardHeight: Dp @Composable get() = if (isRoomyPhoneLayout()) 144.dp else 112.dp

    /** Channel logo tile in a shelf. */
    val ChannelTileSize: Dp @Composable get() = if (isRoomyPhoneLayout()) 96.dp else 72.dp

    /** Top of a poster's "more" button: below the star and the watched tick the card draws in that corner. */
    val PosterMenuTopOffset: Dp = 24.dp

    /** Narrowest poster a grid may show; the columns share whatever width is left over. */
    val PosterGridMinCell: Dp @Composable get() = if (isRoomyPhoneLayout()) 132.dp else PhonePosterGridMinCellCompact

    /** A phone held upright always shows at least this many poster columns. */
    const val PosterGridMinColumns = 3

    /** Poster height over width. */
    const val PosterAspect = 1.5f

    /** Smallest height of a primary action or a text field. */
    val MinTouchTarget = 48.dp

    /** Widest a hero's action row grows, so a tablet does not stretch one button across the screen. */
    val HeroActionsMaxWidth = 420.dp
    val HeroMaxHeightPhone = 240.dp
    val HeroMaxHeightTablet = 360.dp
    val HeroHeightLandscape = 200.dp
    val HeroScrimFade = 24.dp
    val HeroPosterWidth: Dp @Composable get() = if (isRoomyPhoneLayout()) 112.dp else 84.dp
}

/** Columns and card size of a poster grid. */
internal data class PhonePosterGridSpec(val columns: Int, val cardWidth: Dp, val cardHeight: Dp)

/**
 * Fits as many [minCell]-wide posters into [availableWidth] as will go, never fewer than [minColumns], and shares
 * the width between them. 328dp (a 360dp phone inside its gutters) gives three columns; a 768dp tablet gives six.
 */
internal fun phonePosterGridSpec(
    availableWidth: Dp,
    gap: Dp,
    minCell: Dp = PhonePosterGridMinCellCompact,
    minColumns: Int = CatalogPhoneMetrics.PosterGridMinColumns,
): PhonePosterGridSpec {
    val fit = ((availableWidth + gap) / (minCell + gap)).toInt()
    val columns = maxOf(minColumns, fit)
    val cardWidth = ((availableWidth - gap * (columns - 1)) / columns).coerceAtLeast(0.dp)
    return PhonePosterGridSpec(columns, cardWidth, cardWidth * CatalogPhoneMetrics.PosterAspect)
}

/**
 * Padding that puts content on the screen gutter. The phone shell already pads a screen by
 * [LocalPhoneContentGutter]; this is the rest of the way to [com.streamvault.core.ui.design.AppSpacing.screenGutter].
 */
@Composable
internal fun phoneInnerGutter(): Dp =
    (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)

/**
 * `edgeBleed` for a `FocusSafeLazyColumn` whose items must be able to reach the screen edges. The list bleeds
 * [FocusOverflowPadding] by itself; this adds the rest of the shell's content padding.
 */
@Composable
internal fun phoneListEdgeBleed(): Dp = (LocalPhoneContentGutter.current - FocusOverflowPadding).coerceAtLeast(0.dp)

/** Lets one item of a padded screen reach the screen edges. The list around it must bleed as far ([phoneListEdgeBleed]). */
internal fun Modifier.phoneBleedToScreenEdges(horizontal: Dp): Modifier = layout { measurable, constraints ->
    val px = horizontal.roundToPx()
    val width = constraints.maxWidth + 2 * px
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-px, 0) }
}

/**
 * One shelf of a phone browse screen: a title with an optional "See all" action, then a row of cards that slides
 * off both screen edges. The first card lines up with the title on the screen gutter.
 */
@Composable
internal fun <T : Any> PhoneShelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
    count: String? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    Column(modifier = modifier.fillMaxWidth()) {
        PhoneSectionHeader(
            title = title,
            // The card row below reaches a few dp up over this header to leave room for a focused card. The header
            // is kept on top so that "See all" keeps its whole 48dp touch target.
            modifier = Modifier.padding(start = inner).zIndex(1f),
            actionLabel = stringResource(R.string.category_see_all),
            onAction = onSeeAll,
            count = count,
        )
        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = inner),
            horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            // Cards slide off the screen edge itself, so there is nothing to fade against.
            fadeWidth = 0.dp,
        ) {
            items(items = items, key = key) { item -> itemContent(item) }
        }
    }
}

/** Height of the phone hero for the current window: 16:9 up to a cap upright, a fixed short band on its side. */
@Composable
internal fun phoneHeroHeight(): Dp {
    val widthDp = LocalConfiguration.current.screenWidthDp
    if (currentAppLayout() == AppLayout.PhoneLandscape) return CatalogPhoneMetrics.HeroHeightLandscape
    val cap = if (widthDp >= PHONE_MAX_WIDTH_DP) CatalogPhoneMetrics.HeroMaxHeightTablet else CatalogPhoneMetrics.HeroMaxHeightPhone
    return minOf((widthDp * 9f / 16f).dp, cap)
}

/**
 * The featured title of a phone browse screen: full-width artwork with the copy stacked at the bottom on a scrim,
 * one filled primary and at most one secondary. Without a backdrop it is an opaque theme surface with the poster.
 * The television keeps `VodHero`.
 */
@Composable
internal fun PhoneVodHero(
    model: VodHeroModel,
    actionLabel: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val type = LocalAppTypeTokens.current
    val hasBackdrop = model.backdropUrl != null
    // Over artwork the ink is fixed white on the scrim (rule 2); on the opaque surface it follows the theme.
    val primaryInk = if (hasBackdrop) Color.White else AppColors.TextPrimary
    val secondaryInk = if (hasBackdrop) Color.White else AppColors.TextSecondary
    val scrim = Color.Black.copy(alpha = HeroScrimAlpha)
    Box(
        modifier = modifier
            .phoneBleedToScreenEdges(LocalPhoneContentGutter.current)
            .fillMaxWidth()
            .height(phoneHeroHeight())
            .background(if (hasBackdrop) AppColors.Canvas else AppColors.SurfaceElevated),
    ) {
        if (model.backdropUrl != null) {
            AsyncImage(
                model = rememberCrossfadeImageModel(model.backdropUrl),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                // Crops from the top so heads stay in the picture above the copy.
                alignment = BiasAlignment(horizontalBias = 0f, verticalBias = -0.5f),
            )
        }
        Column(modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            if (hasBackdrop) {
                // The scrim covers the copy only (rule 9) and eases in above it so the artwork has no hard line.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(CatalogPhoneMetrics.HeroScrimFade)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, scrim))),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (hasBackdrop) Modifier.background(scrim) else Modifier)
                    .padding(horizontal = spacing.screenGutter)
                    .padding(top = if (hasBackdrop) 0.dp else spacing.md, bottom = spacing.md),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    if (model.kicker.isNotBlank()) {
                        Text(
                            text = type.kicker(model.kicker),
                            style = MaterialTheme.typography.labelMedium,
                            color = secondaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = model.title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = primaryInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (model.metadata.isNotEmpty()) {
                        Text(
                            text = model.metadata.joinToString("  ·  "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = secondaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .padding(top = spacing.xs)
                            .widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvButton(
                            onClick = onActionClick,
                            modifier = Modifier.weight(1f).heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                            colors = browsePrimaryButtonColors(),
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (secondaryActionLabel != null && onSecondaryActionClick != null) {
                            TvSecondaryButton(
                                onClick = onSecondaryActionClick,
                                // Up to half the row, so a long translation cannot squeeze the primary out.
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                            ) {
                                Text(
                                    text = secondaryActionLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (!hasBackdrop && model.posterUrl != null) {
                    AsyncImage(
                        model = rememberCrossfadeImageModel(model.posterUrl),
                        contentDescription = null,
                        modifier = Modifier
                            .size(
                                width = CatalogPhoneMetrics.HeroPosterWidth,
                                height = CatalogPhoneMetrics.HeroPosterWidth * CatalogPhoneMetrics.PosterAspect,
                            )
                            .clip(BrowseShapes.Artwork),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
    }
}
