package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.ui.unit.Dp
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.rememberCoroutineScope
import com.streamvault.core.ui.interaction.mouseClickable
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.streamvault.core.ui.components.AppChipGroup
import com.streamvault.core.ui.components.AppDropdownPill
import com.streamvault.core.ui.components.AppFilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.tv.material3.Icon
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.feature.catalog.presentation.components.ChipRowItem
import com.streamvault.feature.catalog.presentation.components.ChipRowSection
import com.streamvault.core.ui.design.BrowseColors.TextPrimary as TextPrimary
import com.streamvault.core.ui.design.BrowseColors.TextTertiary as OnSurfaceDim
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.domain.util.SearchTextNormalizer
import com.streamvault.feature.catalog.presentation.components.SelectionChip
import com.streamvault.feature.catalog.presentation.components.SelectionChipRow
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.components.shell.AppSectionHeader

@Composable
fun VodSectionHeader(
    title: String,
    onSeeAll: (() -> Unit)? = null,
    seeAllLabel: String = stringResource(R.string.action_see_all),
    // A header inside a grid that already pads its content passes 0.dp so it lines up with the cards.
    horizontalInset: Dp = 20.dp
) {
    AppSectionHeader(
        title = title,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = horizontalInset, end = horizontalInset, top = 14.dp, bottom = 8.dp),
        actionLabel = onSeeAll?.let { seeAllLabel },
        onActionClick = onSeeAll
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VodActionChipRow(
    actions: List<VodActionChip>,
    selectedKey: String? = null,
    modifier: Modifier = Modifier,
    firstActionFocusRequester: FocusRequester? = null
) {
    ChipRowSection(
        chips = actions.map { action ->
            ChipRowItem(
                key = action.key,
                label = action.label,
                supportingText = action.detail,
                onClick = action.onClick
            )
        },
        selectedKey = selectedKey,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 20.dp),
        chipHorizontalPadding = 14,
        supportingTextStyle = MaterialTheme.typography.labelSmall,
        supportingTextMaxLines = 1,
        firstItemFocusRequester = firstActionFocusRequester,
        // The hero is always above this row. No room below: the next row's header carries its own top padding.
        verticalPadding = PaddingValues(top = HeroTrailingGap)
    )
}

private val CategoryPillMaxWidth = 280.dp

/**
 * Filter row of a VOD grid: the screen's own actions, a Sort group (single choice), the category pill and a pill that
 * opens the full filter dialog. Sort values not offered in [sortOptions] stay reachable through the dialog, so no
 * selected chip is shown for them. The grid already pads its content, so the first chip lines up with the first card
 * and [FocusSafeLazyRow] supplies the room for the focus ring.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VodFilterRow(
    leadingActions: List<VodActionChip>,
    sortLabel: String,
    sortOptions: List<SelectionChip>,
    selectedSortKey: String,
    onSortSelected: (String) -> Unit,
    categoryLabel: String,
    categoryName: String,
    onCategoryClick: () -> Unit,
    moreLabel: String,
    moreValue: String,
    onMoreClick: () -> Unit,
    trailingActions: List<VodActionChip>,
    modifier: Modifier = Modifier,
    firstActionFocusRequester: FocusRequester? = null,
    // Horizontal padding the shell puts around the screen; the row grows into it so cards slide off the screen edge.
    edgeGutter: Dp = LocalAppSpacing.current.shellHorizontalInset
) {
    val listState = rememberLazyListState()
    val selectedSortFocus = remember { FocusRequester() }
    val hasSelectedSort = sortOptions.any { it.key == selectedSortKey }
    FocusSafeLazyRow(
        state = listState,
        // Entering the row lands on the selected sort chip (focus landing rule), else on the last focused control.
        modifier = modifier
            .fillMaxWidth()
            .enterOnActiveItem(
                ActiveRowTarget(selectedSortFocus, leadingActions.size, listState).takeIf { hasSelectedSort }
            )
            .suppressParentVerticalScroll(),
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = edgeGutter,
        edgeGutterEnd = edgeGutter
    ) {
        itemsIndexed(leadingActions, key = { _, action -> action.key }) { index, action ->
            AppFilterChip(
                label = action.label,
                selected = false,
                onClick = action.onClick,
                modifier = if (index == 0 && firstActionFocusRequester != null) {
                    Modifier.focusRequester(firstActionFocusRequester)
                } else {
                    Modifier
                }
            )
        }
        item(key = "sort") {
            AppChipGroup(
                label = sortLabel,
                activeChipFocusRequester = selectedSortFocus.takeIf { hasSelectedSort }
            ) {
                sortOptions.forEach { option ->
                    val isSelected = option.key == selectedSortKey
                    AppFilterChip(
                        label = option.label,
                        selected = isSelected,
                        onClick = { onSortSelected(option.key) },
                        modifier = if (isSelected) Modifier.focusRequester(selectedSortFocus) else Modifier
                    )
                }
            }
        }
        item(key = "category") {
            // Provider category names can be long; the pill ellipsizes instead of pushing the other controls away.
            AppDropdownPill(
                label = categoryLabel,
                value = categoryName,
                onClick = onCategoryClick,
                modifier = Modifier.widthIn(max = CategoryPillMaxWidth)
            )
        }
        item(key = "more") {
            AppDropdownPill(label = moreLabel, value = moreValue, onClick = onMoreClick)
        }
        items(trailingActions, key = { it.key }) { action ->
            AppFilterChip(label = action.label, selected = false, onClick = action.onClick)
        }
    }
}

/** What the hero shows for one title. [metadata] is already formatted for the locale. */
data class VodHeroModel(
    val title: String,
    val kicker: String,
    val metadata: List<String>,
    val plot: String,
    val posterUrl: String?,
    val backdropUrl: String?
)

// Provider genre fields are comma or slash separated lists; the hero shows the first.
internal fun firstGenre(genre: String?): String? =
    genre?.split(',', '/')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

private val YearPattern = Regex("""\d{4}""")

internal fun releaseYear(releaseDate: String?): String? =
    releaseDate?.let { YearPattern.find(it)?.value }

internal fun heroMetadata(rating: Float, year: String?, genre: String?): List<String> = listOfNotNull(
    formatVodRatingLabel(rating).takeIf { rating > 0f },
    year?.takeIf { it.isNotBlank() },
    firstGenre(genre)
)

// Sync stores "Category <id>" on a title when the provider list gave no category name, so the label is not a name.
private val PlaceholderCategoryName = Regex("""Category \d+""")

internal fun heroKicker(categoryName: String?): String =
    categoryName.orEmpty().trim().takeUnless { PlaceholderCategoryName.matches(it) }.orEmpty()

/** The kicker from the category the screen already names for its shelves, when it has one. */
fun VodHeroModel.withCategoryName(name: String?): VodHeroModel =
    if (name.isNullOrBlank()) this else copy(kicker = name)

// Parental levels 1 and 2 lock adult or protected titles until their category is unlocked. Level 3 hides them from
// the category list instead, so nothing reaches a title-level check.
internal fun isVodTitleLocked(
    isAdult: Boolean,
    isUserProtected: Boolean,
    categoryId: Long?,
    parentalControlLevel: Int,
    unlockedCategoryIds: Set<Long>,
    providerId: Long = 0L
): Boolean =
    (isAdult || isUserProtected) &&
        parentalControlLevel in 1..2 &&
        (categoryId == null || (
            kotlin.math.abs(categoryId) !in unlockedCategoryIds &&
                // A combined source unlocks its own id for the category; titles keep the provider's.
                kotlin.math.abs(CombinedVodScope.categoryId(providerId, categoryId)) !in unlockedCategoryIds
            ))

/** The eyebrow label for what the configured featured mode picked, as develop's featured card showed it. */
internal fun featuredModeLabelRes(mode: com.streamvault.domain.model.VodFeaturedMode, series: Boolean): Int = when (mode) {
    com.streamvault.domain.model.VodFeaturedMode.LATEST_RELEASE -> R.string.featured_latest
    com.streamvault.domain.model.VodFeaturedMode.RECENTLY_ADDED -> if (series) R.string.featured_updated else R.string.featured_added
    com.streamvault.domain.model.VodFeaturedMode.RANDOM -> R.string.featured_random
    com.streamvault.domain.model.VodFeaturedMode.FOR_YOU -> R.string.featured_for_you
    com.streamvault.domain.model.VodFeaturedMode.UP_NEXT -> R.string.featured_up_next
    com.streamvault.domain.model.VodFeaturedMode.CONTINUE_WATCHING,
    com.streamvault.domain.model.VodFeaturedMode.HIDDEN -> R.string.featured_continue
}

/**
 * The hero shows only the title the configured featured mode chose: Hidden, or a mode that yields nothing (or only a
 * locked title, which would reveal its backdrop and plot), means no hero at all.
 */
internal fun <T : Any> featuredHeroTitle(featured: T?, isLocked: (T) -> Boolean): T? = featured?.takeUnless(isLocked)

// The shelf rows load a slim projection with no backdrop and no plot. The hero resolves the full row (and one provider
// details call) for its single title, so the backdrop is optional and the poster is the fallback artwork.
fun Movie.toVodHeroModel() = VodHeroModel(
    title = name,
    kicker = heroKicker(categoryName),
    metadata = heroMetadata(rating, year ?: releaseYear(releaseDate), genre),
    plot = plot.orEmpty().trim(),
    posterUrl = posterUrl?.takeIf { it.isNotBlank() },
    backdropUrl = backdropUrl?.takeIf { it.isNotBlank() }
)

fun Series.toVodHeroModel() = VodHeroModel(
    title = name,
    kicker = heroKicker(categoryName),
    metadata = heroMetadata(rating, releaseYear(releaseDate), genre),
    plot = plot.orEmpty().trim(),
    posterUrl = posterUrl?.takeIf { it.isNotBlank() },
    backdropUrl = backdropUrl?.takeIf { it.isNotBlank() }
)

/**
 * [item] enriched by [resolve] (a local row lookup, possibly a provider call). Shows [item] at once and swaps in the
 * resolved copy when it arrives; a new [item] cancels the pending resolve, which is what keeps fast browsing free of
 * provider traffic.
 */
@Composable
fun <T : Any> rememberHeroDetails(item: T?, resolve: suspend (T) -> T): T? =
    produceState(initialValue = item, item) {
        value = item
        if (item != null) value = resolve(item)
    }.value

data class VodActionChip(
    val key: String,
    val label: String,
    val detail: String? = null,
    val onClick: () -> Unit
)

data class VodCategoryOption(
    val name: String,
    val count: Int,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
    val isLocked: Boolean = false,
    /** Stable list key; distinct categories may share [name]. */
    val key: String = name
)

@Composable
fun VodCategoryPickerDialog(
    title: String,
    subtitle: String,
    categories: List<VodCategoryOption>,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    val filteredCategories = remember(categories, query) {
        val normalized = query.trim()
        if (normalized.isBlank()) categories
        else {
            val foldedQuery = SearchTextNormalizer.normalize(normalized)
            categories.filter { SearchTextNormalizer.normalize(it.name).contains(foldedQuery) }
        }
    }

    PremiumDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        widthFraction = 0.52f,
        content = {
            SearchInput(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.vod_category_picker_search_placeholder),
                focusRequester = searchFocusRequester,
                modifier = Modifier.fillMaxWidth()
            )

            if (filteredCategories.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.vod_category_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceDim
                    )
                }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isTelevisionDevice = rememberIsTelevisionDevice()
                    val listHeight = when {
                        maxWidth < 700.dp -> 300.dp
                        !isTelevisionDevice && maxWidth < 1280.dp -> 360.dp
                        else -> 420.dp
                    }

                    FocusSafeLazyColumn(
                        modifier = Modifier.height(listHeight),
                        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
                    ) {
                        items(filteredCategories, key = { it.key }) { category ->
                            TvClickableSurface(
                                onClick = {
                                    category.onClick()
                                    onDismiss()
                                },
                                onLongClick = category.onLongClick?.let { action ->
                                    {
                                        action()
                                        onDismiss()
                                    }
                                },
                                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                                colors = secondarySurfaceColors(),
                                border = selectableFocusBorder(BrowseShapes.Control),
                                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                            ) {
                                val spacing = LocalAppSpacing.current
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = spacing.md, vertical = spacing.sm),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = category.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (category.isLocked) {
                                        Spacer(modifier = Modifier.width(spacing.xs))
                                        Text(
                                            text = stringResource(R.string.home_locked_short),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = AppColors.TextSecondary
                                        )
                                    }
                                    if (category.count > 0) {
                                        Spacer(modifier = Modifier.width(spacing.xs))
                                        Text(
                                            text = category.count.toString(),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = AppColors.TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.category_options_cancel),
                onClick = onDismiss
            )
        }
    )
}

@Composable
fun VodBrowseOptionsDialog(
    title: String,
    filterTitle: String,
    filterChips: List<SelectionChip>,
    selectedFilterKey: String,
    onFilterSelected: (String) -> Unit,
    sortTitle: String,
    sortChips: List<SelectionChip>,
    selectedSortKey: String,
    onSortSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Explicit target so RTL lands on the selected chip, not whichever chip the layout puts first.
    val initialFocus = remember { FocusRequester() }
    PremiumDialog(
        title = title,
        onDismissRequest = onDismiss,
        widthFraction = 0.6f,
        bodyHeightFraction = 0.6f,
        initialBodyFocusRequester = initialFocus,
        content = {
            VodBrowseOptionsSection(
                title = filterTitle,
                chips = filterChips,
                selectedKey = selectedFilterKey,
                onChipSelected = onFilterSelected,
                initialFocusRequester = initialFocus
            )
            VodBrowseOptionsSection(
                title = sortTitle,
                chips = sortChips,
                selectedKey = selectedSortKey,
                onChipSelected = onSortSelected
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.category_options_cancel),
                onClick = onDismiss
            )
        }
    )
}

@Composable
private fun VodBrowseOptionsSection(
    title: String,
    chips: List<SelectionChip>,
    selectedKey: String,
    onChipSelected: (String) -> Unit,
    initialFocusRequester: FocusRequester? = null
) {
    val focusKey = chips.firstOrNull { it.key == selectedKey }?.key ?: chips.firstOrNull()?.key
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.TextTertiary
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            chips.forEach { chip ->
                VodBrowseOptionChip(
                    label = chip.label,
                    supportingText = chip.supportingText,
                    selected = chip.key == selectedKey,
                    onClick = { onChipSelected(chip.key) },
                    modifier = if (initialFocusRequester != null && chip.key == focusKey) {
                        Modifier.focusRequester(initialFocusRequester)
                    } else {
                        Modifier
                    }
                )
            }
        }
    }
}

private val OptionChipCheckSize = 18.dp

@Composable
private fun VodBrowseOptionChip(
    label: String,
    supportingText: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        modifier = modifier.mouseClickable(onClick = onClick, interactionSource = interactionSource),
        interactionSource = interactionSource,
        colors = if (selected) selectableSurfaceColors(selected = true) else secondarySurfaceColors(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) {
                    // The check backs up the tonal fill so selection never rests on color alone.
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(OptionChipCheckSize)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            supportingText?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

