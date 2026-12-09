package com.streamvault.feature.live.home

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.feature.live.presentation.components.LiveQuickFiltersContent

@Composable
fun LiveQuickFiltersDialog(
    title: String,
    subtitle: String,
    closeLabel: String,
    savedFilters: List<String>,
    categorySearchQuery: String,
    activeFilter: String?,
    hiddenCategoriesButtonLabel: String?,
    hiddenChannelsButtonLabel: String?,
    chipTitle: String,
    allLabel: String,
    emptyLabel: String,
    addChipLabel: String,
    onShowHiddenCategories: () -> Unit,
    onShowHiddenChannels: () -> Unit,
    onAddFilter: () -> Unit,
    onAllSelected: () -> Unit,
    onSavedFilterSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Every row is secondary, so initial focus goes to the first one. The group requester hands focus to its first child.
    val contentFocusRequester = remember { FocusRequester() }
    PremiumDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        widthFraction = 0.55f,
        heightFraction = 0.9f,
        bodyHeightFraction = 0.8f,
        initialBodyFocusRequester = contentFocusRequester,
        content = {
            LiveQuickFiltersContent(
                modifier = Modifier.focusRequester(contentFocusRequester).focusGroup(),
                savedFilters = savedFilters,
                categorySearchQuery = categorySearchQuery,
                activeFilter = activeFilter,
                hiddenCategoriesButtonLabel = hiddenCategoriesButtonLabel,
                hiddenChannelsButtonLabel = hiddenChannelsButtonLabel,
                chipTitle = chipTitle,
                allLabel = allLabel,
                emptyLabel = emptyLabel,
                addChipLabel = addChipLabel,
                onShowHiddenCategories = onShowHiddenCategories,
                onShowHiddenChannels = onShowHiddenChannels,
                onAddFilter = onAddFilter,
                onAllSelected = onAllSelected,
                onSavedFilterSelected = onSavedFilterSelected
            )
        },
        footer = {
            PremiumDialogFooterButton(label = closeLabel, onClick = onDismiss)
        }
    )
}
