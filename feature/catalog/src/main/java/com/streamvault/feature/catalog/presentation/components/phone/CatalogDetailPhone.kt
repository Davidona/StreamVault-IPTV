package com.streamvault.feature.catalog.presentation.components.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.PHONE_MAX_WIDTH_DP
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.DetailBackButton
import com.streamvault.feature.catalog.presentation.components.formatVodRatingLabel
import com.streamvault.core.ui.R as CoreR

/** Sizes of the movie and series detail pages in the phone layouts (phone plan, section 7.5). */
internal object CatalogDetailPhoneMetrics {
    /** Backdrop height cap on a phone held upright. */
    val BackdropHeightPhone = 220.dp

    /** Backdrop height cap on an upright tablet. */
    val BackdropHeightTablet = 320.dp

    /** Plain surface band that carries the back button when a title has no backdrop. */
    val BackdropBandHeight = 64.dp

    val PosterWidth = 96.dp
    val PosterHeight = 144.dp

    /** Start column of a phone on its side: poster, title, Play and the action row. */
    val StartColumnWidth = 280.dp

    val BackButtonSize = 48.dp
    val MinTouchTarget = 48.dp

    const val PlotCollapsedLines = 4
    const val TitleMaxLines = 3
}

/** Widest the Play button grows, so a tablet does not stretch one button across the screen. */
internal val PhoneDetailPlayMaxWidth = 420.dp

/** Fixed width of the Play button on an upright tablet, where it shares one line with the secondary actions. */
private val PhoneDetailTabletPlayWidth = 280.dp

/** Header poster on an upright tablet, 2:3. */
private val PhoneDetailTabletPosterWidth = 144.dp
private val PhoneDetailTabletPosterHeight = 216.dp

/** Longest line of the plot on an upright tablet. */
private val PhoneDetailTabletPlotMaxWidth = 640.dp

/** Horizontal padding that puts an item of a detail page on the screen gutter. */
@Composable
internal fun Modifier.phoneDetailGutter(): Modifier = padding(horizontal = LocalAppSpacing.current.screenGutter)

/** Backdrop height: 16:9 up to a cap that is taller on an upright tablet. */
@Composable
internal fun phoneDetailBackdropHeight(): Dp {
    val widthDp = LocalConfiguration.current.screenWidthDp
    val cap = if (widthDp >= PHONE_MAX_WIDTH_DP) {
        CatalogDetailPhoneMetrics.BackdropHeightTablet
    } else {
        CatalogDetailPhoneMetrics.BackdropHeightPhone
    }
    return minOf((widthDp * 9f / 16f).dp, cap)
}

/** Facts sit in two columns on an upright tablet and in one on a phone. */
@Composable
internal fun phoneDetailTwoColumnFacts(): Boolean =
    currentAppLayout() == AppLayout.PhonePortrait && LocalConfiguration.current.screenWidthDp >= PHONE_MAX_WIDTH_DP

/**
 * Back button of a detail page. Over a backdrop it is white on a black scrim disc (rule 9: the scrim is the disc
 * only); on a plain surface it is the theme's secondary circle button.
 */
@Composable
internal fun PhoneDetailBackButton(
    contentDescription: String,
    onBack: () -> Unit,
    overArtwork: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!overArtwork) {
        DetailBackButton(contentDescription = contentDescription, onClick = onBack, modifier = modifier)
        return
    }
    Box(
        modifier = modifier
            .size(CatalogDetailPhoneMetrics.BackButtonSize)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = BadgeScrimAlpha)),
    ) {
        TvIconButton(
            onClick = onBack,
            modifier = Modifier.fillMaxSize(),
            shape = IconButtonDefaults.shape(CircleShape),
            colors = IconButtonDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = Color.White,
                focusedContainerColor = Color.Transparent,
                focusedContentColor = Color.White,
            ),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = contentDescription,
            )
        }
    }
}

/** Full-width backdrop with the back button in its start corner, or a plain surface band when there is no backdrop. */
@Composable
internal fun PhoneDetailBackdrop(
    backdropUrl: String?,
    backContentDescription: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val hasBackdrop = !backdropUrl.isNullOrBlank()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (hasBackdrop) phoneDetailBackdropHeight() else CatalogDetailPhoneMetrics.BackdropBandHeight)
            .background(AppColors.SurfaceElevated),
    ) {
        if (hasBackdrop) {
            AsyncImage(
                model = rememberCrossfadeImageModel(backdropUrl),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(horizontalBias = 0f, verticalBias = -0.5f),
            )
        }
        PhoneDetailBackButton(
            contentDescription = backContentDescription,
            onBack = onBack,
            overArtwork = hasBackdrop,
            modifier = Modifier.align(Alignment.TopStart).padding(spacing.xs),
        )
    }
}

/** Type, rating and an optional extra badge ("x left"). On a surface, so it follows the theme; 12sp text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneDetailBadges(
    kindLabel: String,
    rating: Float,
    modifier: Modifier = Modifier,
    trailingLabel: String? = null,
) {
    val spacing = LocalAppSpacing.current
    val style = MaterialTheme.typography.labelMedium
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        StatusPill(
            label = kindLabel,
            containerColor = AppColors.SurfaceEmphasis,
            contentColor = AppColors.TextPrimary,
            textStyle = style,
        )
        if (rating > 0f) {
            StatusPill(
                label = formatVodRatingLabel(rating),
                containerColor = AppColors.Warning,
                contentColor = contentOnColor(AppColors.Warning),
                textStyle = style,
            )
        }
        if (!trailingLabel.isNullOrBlank()) {
            StatusPill(
                label = trailingLabel,
                containerColor = AppColors.SurfaceEmphasis,
                contentColor = AppColors.TextPrimary,
                textStyle = style,
            )
        }
    }
}

/** Poster beside the title block: optional badges, title (three lines at most) and a wrapping metadata line. */
@Composable
internal fun PhoneDetailHeader(
    posterUrl: String?,
    title: String,
    metadata: String,
    titleStyle: TextStyle,
    modifier: Modifier = Modifier,
    badges: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val roomy = isRoomyPhoneLayout()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(
                    width = if (roomy) PhoneDetailTabletPosterWidth else CatalogDetailPhoneMetrics.PosterWidth,
                    height = if (roomy) PhoneDetailTabletPosterHeight else CatalogDetailPhoneMetrics.PosterHeight,
                )
                .clip(BrowseShapes.Artwork)
                .background(AppColors.SurfaceElevated),
        ) {
            if (!posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = rememberCrossfadeImageModel(posterUrl),
                    // The title is read right beside the poster.
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            badges?.invoke()
            Text(
                text = title,
                style = titleStyle,
                color = AppColors.TextPrimary,
                maxLines = CatalogDetailPhoneMetrics.TitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (metadata.isNotBlank()) {
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextSecondary,
                    maxLines = CatalogDetailPhoneMetrics.TitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The one primary of a detail page: filled brand, 48dp tall, full width up to [PhoneDetailPlayMaxWidth]. */
@Composable
internal fun PhoneDetailPlayButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    TvButton(
        onClick = onClick,
        modifier = modifier
            .widthIn(max = PhoneDetailPlayMaxWidth)
            .fillMaxWidth()
            .heightIn(min = CatalogDetailPhoneMetrics.MinTouchTarget),
        colors = browsePrimaryButtonColors(),
    ) {
        // The button is wider than its label; without a full-width row the label would sit at the start.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(spacing.xs))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "More" secondary button of the action row; opens an action sheet. */
@Composable
internal fun PhoneDetailMoreButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    DetailActionButton(
        label = stringResource(CoreR.string.navigation_more),
        onClick = onClick,
        modifier = modifier,
        icon = Icons.Filled.MoreHoriz,
    )
}

/**
 * Plot of four lines; a tap on it expands and collapses it. The visible "Show more / Show less" label (with its
 * arrow) names the state, and shows only when the text does not fit.
 */
@Composable
internal fun PhoneDetailPlot(text: String, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    val toggleable = expanded || overflows
    val roomy = isRoomyPhoneLayout()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (roomy) Modifier.widthIn(max = PhoneDetailTabletPlotMaxWidth) else Modifier)
            .then(
                if (toggleable) Modifier.clickable(role = Role.Button) { expanded = !expanded } else Modifier
            ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else CatalogDetailPhoneMetrics.PlotCollapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result -> if (!expanded) overflows = result.hasVisualOverflow },
        )
        if (toggleable) {
            Row(
                modifier = Modifier.heightIn(min = CatalogDetailPhoneMetrics.MinTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                Text(
                    text = stringResource(if (expanded) R.string.detail_plot_show_less else R.string.detail_plot_show_more),
                    style = MaterialTheme.typography.labelLarge,
                    color = AppColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AppColors.TextPrimary,
                )
            }
        }
    }
}

internal data class PhoneDetailFact(val label: String, val value: String)

/** Facts with the label above the value, full width; two columns on an upright tablet. */
@Composable
internal fun PhoneDetailFacts(facts: List<PhoneDetailFact>, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    val twoColumns = phoneDetailTwoColumnFacts()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Panel)
            .background(AppColors.SurfaceElevated)
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        if (twoColumns) {
            facts.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    pair.forEach { fact ->
                        Box(modifier = Modifier.weight(1f)) { PhoneDetailFactEntry(fact) }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else {
            facts.forEach { fact -> PhoneDetailFactEntry(fact) }
        }
    }
}

@Composable
private fun PhoneDetailFactEntry(fact: PhoneDetailFact) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xxs),
    ) {
        Text(
            text = fact.label,
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = fact.value,
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextPrimary,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Centred loading or error text with a back button, for a detail page that has nothing to show yet. */
@Composable
internal fun PhoneDetailMessage(
    message: String,
    backContentDescription: String,
    onBack: () -> Unit,
    isError: Boolean,
    modifier: Modifier = Modifier,
    extra: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    Box(modifier = modifier.fillMaxSize().background(AppColors.Canvas)) {
        PhoneDetailBackButton(
            contentDescription = backContentDescription,
            onBack = onBack,
            overArtwork = false,
            modifier = Modifier.align(Alignment.TopStart).padding(spacing.xs),
        )
        Column(
            modifier = Modifier.align(Alignment.Center).phoneDetailGutter(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isError) AppColors.Live else AppColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            extra?.invoke()
        }
    }
}

/**
 * The page skeleton shared by movie and series detail.
 *
 * Upright: one list: backdrop with the back button, poster and title block, the Play primary, one row of secondary
 * actions, then [content]. On its side: a start column of [StartColumnWidth](CatalogDetailPhoneMetrics.StartColumnWidth)
 * (back, poster, title, Play, actions) beside the list of [content]. Both scroll, so a 360dp-tall window never clips.
 */
@Composable
internal fun PhoneDetailLayout(
    backdropUrl: String?,
    backContentDescription: String,
    onBack: () -> Unit,
    posterUrl: String?,
    title: String,
    metadata: String,
    badges: @Composable () -> Unit,
    primaryAction: (@Composable () -> Unit)?,
    secondaryActions: LazyListScope.() -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val gutter = spacing.screenGutter
    val roomy = isRoomyPhoneLayout()
    if (currentAppLayout() == AppLayout.PhoneLandscape) {
        val startPadding = Modifier.padding(start = gutter, end = spacing.sm)
        Row(modifier = modifier.fillMaxSize().background(AppColors.Canvas)) {
            FocusSafeLazyColumn(
                modifier = Modifier.width(CatalogDetailPhoneMetrics.StartColumnWidth).fillMaxHeight(),
                contentPadding = PaddingValues(vertical = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                fadeHeight = 0.dp,
            ) {
                item(key = "phone-detail-top") {
                    Row(
                        modifier = Modifier.fillMaxWidth().then(startPadding),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhoneDetailBackButton(
                            contentDescription = backContentDescription,
                            onBack = onBack,
                            overArtwork = false,
                        )
                        Box(modifier = Modifier.weight(1f)) { badges() }
                    }
                }
                item(key = "phone-detail-header") {
                    PhoneDetailHeader(
                        posterUrl = posterUrl,
                        title = title,
                        metadata = metadata,
                        titleStyle = MaterialTheme.typography.titleLarge,
                        modifier = startPadding,
                    )
                }
                if (primaryAction != null) {
                    item(key = "phone-detail-primary") {
                        Box(modifier = Modifier.fillMaxWidth().then(startPadding)) { primaryAction() }
                    }
                }
                item(key = "phone-detail-actions") {
                    PhoneDetailActionRow(
                        contentPadding = PaddingValues(start = gutter, end = spacing.sm),
                        actions = secondaryActions,
                    )
                }
            }
            FocusSafeLazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentPadding = PaddingValues(top = spacing.md, bottom = spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
                fadeHeight = 0.dp,
                content = content,
            )
        }
    } else {
        FocusSafeLazyColumn(
            modifier = modifier.fillMaxSize().background(AppColors.Canvas),
            contentPadding = PaddingValues(bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
            fadeHeight = 0.dp,
        ) {
            item(key = "phone-detail-backdrop") {
                PhoneDetailBackdrop(
                    backdropUrl = backdropUrl,
                    backContentDescription = backContentDescription,
                    onBack = onBack,
                )
            }
            item(key = "phone-detail-header") {
                PhoneDetailHeader(
                    posterUrl = posterUrl,
                    title = title,
                    metadata = metadata,
                    titleStyle = if (roomy) {
                        MaterialTheme.typography.headlineLarge
                    } else {
                        MaterialTheme.typography.headlineMedium
                    },
                    modifier = Modifier.phoneDetailGutter(),
                    badges = badges,
                )
            }
            if (roomy) {
                // Tablet: Play at a fixed width, then the secondary actions, all on one line.
                item(key = "phone-detail-actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (primaryAction != null) {
                            Box(
                                modifier = Modifier
                                    .padding(start = gutter)
                                    .width(PhoneDetailTabletPlayWidth),
                            ) { primaryAction() }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            PhoneDetailActionRow(
                                contentPadding = PaddingValues(
                                    start = if (primaryAction != null) spacing.xs else gutter,
                                    end = gutter,
                                ),
                                actions = secondaryActions,
                            )
                        }
                    }
                }
            } else {
                if (primaryAction != null) {
                    item(key = "phone-detail-primary") {
                        Box(modifier = Modifier.fillMaxWidth().phoneDetailGutter()) { primaryAction() }
                    }
                }
                item(key = "phone-detail-actions") {
                    PhoneDetailActionRow(
                        contentPadding = PaddingValues(horizontal = gutter),
                        actions = secondaryActions,
                    )
                }
            }
            content()
        }
    }
}

/** One scrolling row of secondary buttons, each at least 48dp tall, running to the screen edges. */
@Composable
private fun PhoneDetailActionRow(
    contentPadding: PaddingValues,
    actions: LazyListScope.() -> Unit,
) {
    FocusSafeLazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
        verticalAlignment = Alignment.CenterVertically,
        fadeWidth = 0.dp,
        content = actions,
    )
}
