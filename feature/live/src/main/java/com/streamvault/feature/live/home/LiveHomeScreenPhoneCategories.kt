@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.streamvault.feature.live.home

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.domain.model.Category
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.feature.live.R
import kotlinx.coroutines.flow.first

private val SheetCorner = 20.dp
private val CategoryRowMinHeight = 56.dp

// -- Chip row (phone upright) ---------------------------------------------------------------------------------------

/**
 * A "Categories" chip that opens the full list, then one chip per shortcut: the personal entries
 * (Favourites, Recent, groups, All channels) and pinned categories, in the order of the TV sidebar. Provider categories
 * stay in the sheet, so a provider with a thousand groups never makes the row a thousand chips long.
 */
@Composable
internal fun LivePhoneCategoryChips(
    m: LivePhoneModel,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val listState = rememberLazyListState()
    val uiState = m.uiState
    val selectedId = uiState.selectedCategory?.id
    val selectedLabel = stringResource(R.string.label_selected)
    val lockedLabel = stringResource(R.string.a11y_locked)
    val pinnedLabel = stringResource(R.string.live_phone_pinned)
    // From the unfiltered list: a query typed in the sheet's search must not empty the shortcut row.
    val shortcuts = remember(uiState.categories, uiState.pinnedCategoryIds) {
        livePhoneShortcutCategories(uiState.categories, uiState.pinnedCategoryIds)
    }

    // The category chip (item 0) is the way into the full list, so the row rests at the start. It scrolls only when less
    // than a touch target of the open shortcut is on screen (changed from the sheet, a deep link or the view model), and
    // then only as far as needed. A chip that shows its leading check mark and some of its name counts as in view. An
    // open category without a chip scrolls back to the category chip.
    val minShownPx = with(LocalDensity.current) { LivePhoneTouchTarget.roundToPx() }
    LaunchedEffect(selectedId, shortcuts) {
        val target = shortcuts.indexOfFirst { it.id == selectedId }.let { if (it >= 0) it + 1 else 0 }
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > target }
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == target }
        val visibleEnd = info.viewportEndOffset - info.afterContentPadding
        val shown = item?.let { minOf(it.offset + it.size, visibleEnd) - maxOf(it.offset, 0) } ?: 0
        when {
            target == 0 || item == null -> listState.animateScrollToItem(target)
            shown >= minOf(minShownPx, item.size) -> Unit
            item.offset < 0 -> listState.animateScrollBy(item.offset.toFloat())
            else -> listState.animateScrollBy((item.offset + item.size - visibleEnd).toFloat())
        }
    }

    FocusSafeLazyRow(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(horizontal = livePhoneInnerGutter()),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = shellGutter,
        edgeGutterEnd = shellGutter,
        // Chips slide off the screen edge itself, so there is nothing to fade against.
        fadeWidth = 0.dp,
    ) {
        item(key = "category-picker") {
            LivePhoneChip(
                // The open category is named by the heading right below, so the chip stays short and the shortcuts fit.
                text = stringResource(R.string.home_categories_title),
                selected = false,
                locked = false,
                pinned = false,
                stateDescriptionText = null,
                onClick = onOpenAll,
                onLongClick = null,
                trailingIcon = Icons.Default.ExpandMore,
            )
        }
        items(shortcuts, key = { it.id }) { category ->
            val locked = m.isCategoryLocked(category)
            val pinned = category.id in uiState.pinnedCategoryIds
            val isSelected = category.id == selectedId
            LivePhoneChip(
                text = category.localizedName(),
                supportingText = category.providerLabel,
                selected = isSelected,
                locked = locked,
                pinned = pinned,
                stateDescriptionText = listOfNotNull(
                    selectedLabel.takeIf { isSelected },
                    lockedLabel.takeIf { locked },
                    pinnedLabel.takeIf { pinned }
                ).joinToString(", ").ifBlank { null },
                onClick = { m.selectCategory(category) },
                // Long-press is the shortcut; the options also open from the overflow row of the category sheet.
                onLongClick = { m.showCategoryOptions(category) },
            )
        }
    }
}

/** The categories that get a chip on an upright phone: personal entries and pins, in sidebar order. */
internal fun livePhoneShortcutCategories(categories: List<Category>, pinnedCategoryIds: Set<Long>): List<Category> =
    categories.filter {
        it.isVirtual || it.id == ChannelRepository.ALL_CHANNELS_ID || it.id in pinnedCategoryIds
    }

/**
 * A 48dp category chip. Selected, locked and pinned are shown by icons (check, lock, pin) as well as the fill, never by
 * colour alone. Rest is the control fill with no stroke.
 */
@Composable
private fun LivePhoneChip(
    text: String,
    selected: Boolean,
    locked: Boolean,
    pinned: Boolean,
    stateDescriptionText: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    supportingText: String? = null,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer
    val content = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.semantics {
            this.selected = selected
            if (stateDescriptionText != null) stateDescription = stateDescriptionText
        },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = container,
            focusedContentColor = content,
            pressedContainerColor = if (selected) container else BrowseColors.SurfaceEmphasis,
            pressedContentColor = if (selected) content else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(CircleShape),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = LivePhoneTouchTarget)
                .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            if (selected) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(LivePhoneChipIconSize))
            }
            if (locked) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(LivePhoneChipIconSize))
            }
            if (pinned) {
                Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(LivePhoneChipIconSize))
            }
            Column {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Combined source: the provider under the category name, in the chip's own ink (no new color pair).
                if (supportingText != null) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailingIcon != null) {
                Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(LivePhoneChipIconSize))
            }
        }
    }
}

// -- "All categories" sheet ---------------------------------------------------------------------------------------

/** Full-height sheet with the whole category list. Back closes it. */
@Composable
internal fun LivePhoneCategorySheet(
    m: LivePhoneModel,
    onDismiss: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = SheetCorner, topEnd = SheetCorner),
        containerColor = BrowseColors.Surface,
        contentColor = BrowseColors.TextPrimary,
    ) {
        Column(modifier = Modifier.fillMaxHeight().imePadding()) {
            Text(
                text = stringResource(R.string.home_categories_title),
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = spacing.lg, vertical = spacing.xs)
                    .semantics { heading() }
            )
            LivePhoneCategoryPicker(
                m = m,
                onSelected = { category ->
                    onDismiss()
                    m.selectCategory(category)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

// -- Category list: the sheet's content and the wide layouts' side list -----------------------------------------------

/** A category search field over the list of categories with counts, lock and pin state, and per-row options. */
@Composable
internal fun LivePhoneCategoryPicker(
    m: LivePhoneModel,
    onSelected: (Category) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val uiState = m.uiState
    val selectedId = uiState.selectedCategory?.id
    Column(modifier = modifier.fillMaxWidth()) {
        SearchInput(
            value = uiState.categorySearchQuery,
            onValueChange = m.viewModel::updateCategorySearchQuery,
            placeholder = stringResource(R.string.home_search_categories),
            modifier = Modifier.padding(horizontal = spacing.xs, vertical = spacing.xs),
        )
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = spacing.xs, end = spacing.xs, bottom = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            items(m.visibleCategories, key = { it.id }) { category ->
                LivePhoneCategoryRow(
                    category = category,
                    selected = category.id == selectedId,
                    locked = m.isCategoryLocked(category),
                    pinned = category.id in uiState.pinnedCategoryIds,
                    onClick = { onSelected(category) },
                    onOptions = { m.showCategoryOptions(category) },
                )
            }
        }
    }
}

@Composable
private fun LivePhoneCategoryRow(
    category: Category,
    selected: Boolean,
    locked: Boolean,
    pinned: Boolean,
    onClick: () -> Unit,
    onOptions: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val name = category.localizedName()
    val selectedLabel = stringResource(R.string.label_selected)
    val primaryInk = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    val secondaryInk = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .background(if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row and its options button are siblings, so a tap on either is unambiguous.
        TvClickableSurface(
            onClick = onClick,
            onLongClick = if (locked) null else onOptions,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = CategoryRowMinHeight)
                .semantics {
                    this.selected = selected
                    if (selected) stateDescription = selectedLabel
                },
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = primaryInk,
                focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceEmphasis,
                focusedContentColor = primaryInk,
                pressedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceEmphasis,
                pressedContentColor = primaryInk,
            ),
            border = selectableFocusBorder(BrowseShapes.Control),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CategoryRowMinHeight)
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = primaryInk,
                        modifier = Modifier.size(LivePhoneIconSize),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (selected) FontWeight.Bold else null,
                        color = primaryInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    category.providerLabel?.let { provider ->
                        Text(
                            text = provider,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                    ) {
                        Text(
                            text = category.count.toString(),
                            style = LocalAppTypeTokens.current.labelNumeric,
                            color = secondaryInk,
                            maxLines = 1,
                        )
                        if (locked) {
                            LivePhoneStateLabel(Icons.Default.Lock, stringResource(R.string.home_locked_short), secondaryInk)
                        }
                        if (pinned) {
                            LivePhoneStateLabel(Icons.Default.PushPin, stringResource(R.string.live_phone_pinned), secondaryInk)
                        }
                    }
                }
            }
        }
        if (!locked) {
            TvIconButton(
                onClick = onOptions,
                modifier = Modifier.size(LivePhoneTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.live_phone_item_options, name),
                    tint = secondaryInk,
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
        }
    }
}

/** A state of a category as an icon with its label, so lock and pin never rely on colour. */
@Composable
private fun LivePhoneStateLabel(icon: ImageVector, label: String, ink: Color) {
    val spacing = LocalAppSpacing.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(LivePhoneSmallIconSize),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
