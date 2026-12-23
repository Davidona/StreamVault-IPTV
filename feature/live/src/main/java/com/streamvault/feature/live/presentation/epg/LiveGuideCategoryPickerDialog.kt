package com.streamvault.feature.live.presentation.epg

import androidx.compose.ui.platform.LocalContext
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.feature.live.home.localizedName
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseFocusSpec
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import com.streamvault.core.ui.components.dialogs.maxHeightFraction
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvClickableSurface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.size
import androidx.tv.material3.Icon
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.model.Category
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.live.home.matchesSearch
import com.streamvault.feature.live.presentation.epg.phone.LiveGuideCategoryPickerSheetPhone

/** Up to this many categories fit without scrolling, so the panel wraps them. */
private const val PICKER_ROWS_WITHOUT_SCROLL = 4

data class LiveGuideCategoryPickerLabels(
    val title: String,
    val cancel: String,
    val searchLabel: String,
    val searchPlaceholder: String,
    val clearSearch: String,
    val parentalControl: String,
    val matchesCount: (Int) -> String,
    val channelCount: (Int) -> String,
    val jumpNow: String
)

@Composable
fun LiveGuideCategoryPickerDialog(
    categories: List<Category>,
    selectedCategoryId: Long,
    labels: LiveGuideCategoryPickerLabels,
    isCategoryLocked: (Category) -> Boolean,
    onDismiss: () -> Unit,
    onCategorySelected: (Category) -> Unit
) {
    if (currentAppLayout().isPhone) {
        LiveGuideCategoryPickerSheetPhone(
            categories = categories,
            selectedCategoryId = selectedCategoryId,
            labels = labels,
            isCategoryLocked = isCategoryLocked,
            onDismiss = onDismiss,
            onCategorySelected = onCategorySelected
        )
        return
    }
    val spacing = LocalAppSpacing.current
    var query by rememberSaveable { mutableStateOf("") }
    var shouldFocusFirstCategory by rememberSaveable { mutableStateOf(true) }
    val searchFocusRequester = remember { FocusRequester() }
    val firstCategoryFocusRequester = remember { FocusRequester() }
    val resources = LocalContext.current.resources
    val filteredCategories = remember(categories, query, resources) {
        val trimmed = query.trim()
        val baseCategories = if (trimmed.isBlank()) {
            categories
        } else {
            categories.filter { it.matchesSearch(trimmed, resources) }
        }
        val selectedCategory = baseCategories.firstOrNull { it.id == selectedCategoryId }
        buildList {
            if (selectedCategory != null) add(selectedCategory)
            addAll(baseCategories.filterNot { it.id == selectedCategoryId })
        }
    }

    LiveGuideCategoryPickerModal(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.52f)
                // A long list keeps its height while the search narrows it, so the panel does not jump around.
                .then(
                    if (categories.size > PICKER_ROWS_WITHOUT_SCROLL) Modifier.fillMaxHeight(0.78f)
                    else Modifier.maxHeightFraction(0.78f)
                )
                .focusGroup(),
            colors = SurfaceDefaults.colors(containerColor = BrowseColors.Surface),
            shape = BrowseShapes.Panel
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs / 2)) {
                        Text(
                            text = labels.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = BrowseColors.TextPrimary
                        )
                        Text(
                            text = labels.matchesCount(filteredCategories.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = BrowseColors.TextSecondary
                        )
                    }
                    LiveGuideShortcutChip(
                        label = labels.cancel,
                        onClick = onDismiss,
                        tertiary = true
                    )
                }

                LiveGuideProgramSearchRow(
                    query = query,
                    onQueryChange = { query = it },
                    onClear = { query = "" },
                    searchLabel = labels.searchLabel,
                    searchPlaceholder = labels.searchPlaceholder,
                    clearLabel = labels.clearSearch,
                    focusRequester = searchFocusRequester,
                    contentPadding = PaddingValues(0.dp),
                    showLabel = false,
                    onSearchFieldActivated = {
                        shouldFocusFirstCategory = false
                    }
                )

                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    itemsIndexed(
                        items = filteredCategories,
                        key = { index, category -> liveGuideCategoryKey(category, index) }
                    ) { _, category ->
                        val isSelected = category.id == selectedCategoryId
                        val isLocked = isCategoryLocked(category)
                        TvClickableSurface(
                            onClick = { onCategorySelected(category) },
                            modifier = if (category.id == filteredCategories.firstOrNull()?.id) {
                                Modifier.focusRequester(firstCategoryFocusRequester)
                            } else {
                                Modifier
                            },
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated,
                                focusedContainerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
                                contentColor = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
                                focusedContentColor = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
                            ),
                            // No focus scale: on a row this wide it pushes the ring past the list, which clips it.
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                            // Outside ring: a selected row keeps its pale fill when focused.
                            border = selectableFocusBorder(BrowseShapes.Control)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = spacing.md, vertical = spacing.sm),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs / 2)) {
                                    Text(
                                        text = category.localizedName(),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
                                    )
                                    category.providerLabel?.let { provider ->
                                        Text(
                                            text = provider,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isLocked) {
                                        Text(
                                            text = labels.parentalControl,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary
                                        )
                                    } else if (category.count > 0) {
                                        Text(
                                            text = labels.channelCount(category.count),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(spacing.xs / 2),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = labels.jumpNow,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = BrowseColors.OnSelectedContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(filteredCategories, shouldFocusFirstCategory) {
        if (shouldFocusFirstCategory && filteredCategories.isNotEmpty()) {
            firstCategoryFocusRequester.requestFocusSafely()
            shouldFocusFirstCategory = false
        }
    }
}

private fun liveGuideCategoryKey(category: Category, index: Int): String {
    return "category:${category.id}:${category.name.trim()}:$index"
}

@Composable
private fun LiveGuideCategoryPickerModal(
    onDismiss: () -> Unit,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = contentAlignment
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable(
                        onClick = onDismiss,
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    )
            )
            content()
        }
    }
}
