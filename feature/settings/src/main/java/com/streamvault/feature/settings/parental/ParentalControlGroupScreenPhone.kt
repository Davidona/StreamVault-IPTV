package com.streamvault.feature.settings.parental

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.phone.PhoneTopBar
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.settings.R
import com.streamvault.feature.settings.presentation.SettingsDesignTokens
import com.streamvault.feature.settings.presentation.localizedName

/** Touch target of every chip, button and the smallest height of a category row's tap area. */
private val TouchTarget = 48.dp

/** A category row is at least this tall. */
private val RowMinHeight = 56.dp

/** The lock / eye icon at the end of a category row. */
private val StateIconSize = 24.dp

/**
 * Phone body of [ParentalControlGroupScreen]: one column with a back bar, a full-width search field, scrolling chip
 * rows for the content type and the mode, and then the category rows. A whole row toggles its lock (or visibility);
 * its state is an icon plus a word. The dialogs, the Back handling and the PIN flow stay in the shared screen.
 *
 * The screen is its own navigation destination, not a page inside the app shell, and the app host already keeps it
 * clear of the system bars, so this body adds no inset handling.
 */
@Composable
internal fun ParentalControlGroupBodyPhone(
    uiState: ParentalControlGroupUiState,
    viewModel: ParentalControlGroupViewModel,
    selectedType: ContentType,
    onTypeSelected: (ContentType) -> Unit,
    currentMode: CategoryControlsMode,
    onModeSelected: (CategoryControlsMode) -> Unit,
    filteredCategories: List<CategoryControlItem>,
    hiddenCount: Int,
    visibleCount: Int,
    showChannelOrderMode: Boolean,
    showCategoryOrderAction: Boolean,
    onOpenCategoryOrder: () -> Unit,
    channelOrderSummaryContent: (@Composable (Long, Category, () -> Unit, () -> Unit) -> Unit)?,
    onChannelOrderRequested: (Category, Boolean) -> Unit,
    onSave: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val spacing = LocalAppSpacing.current
    val wide = isWidePhoneLayout()
    val gutter = spacing.screenGutter

    Box(modifier = Modifier.fillMaxSize().background(AppColors.Canvas)) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            PhoneTopBar(
                title = stringResource(R.string.settings_provider_category_controls_title),
                subtitle = stringResource(R.string.settings_provider_category_controls_subtitle),
                navigationIcon = Icons.AutoMirrored.Rounded.ArrowBack,
                navigationLabel = stringResource(R.string.settings_back_to_category, stringResource(R.string.settings_privacy)),
                onNavigationClick = viewModel::requestExit,
                compact = currentAppLayout() == AppLayout.PhoneLandscape
            )

            if (wide) {
                // Search and content type share a row on a phone on its side and on an upright tablet.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = gutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneCategorySearch(uiState, viewModel, Modifier.weight(1f))
                    PhoneContentTypeRow(selectedType, onTypeSelected, Modifier.weight(1f), 0.dp)
                }
            } else {
                PhoneCategorySearch(uiState, viewModel, Modifier.fillMaxWidth().padding(horizontal = gutter))
                PhoneContentTypeRow(selectedType, onTypeSelected, Modifier.fillMaxWidth(), gutter)
            }

            if (uiState.isLoading) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else {
                FocusSafeLazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = gutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    fadeWidth = 0.dp
                ) {
                    item(key = "mode:protection") {
                        CategoryModeChip(
                            label = stringResource(R.string.settings_category_mode_protection),
                            selected = currentMode == CategoryControlsMode.PROTECTION,
                            onClick = { onModeSelected(CategoryControlsMode.PROTECTION) },
                            modifier = Modifier.heightIn(min = TouchTarget)
                        )
                    }
                    item(key = "mode:visibility") {
                        CategoryModeChip(
                            label = stringResource(R.string.settings_category_mode_visibility),
                            selected = currentMode == CategoryControlsMode.VISIBILITY,
                            onClick = { onModeSelected(CategoryControlsMode.VISIBILITY) },
                            modifier = Modifier.heightIn(min = TouchTarget)
                        )
                    }
                    if (showChannelOrderMode) {
                        item(key = "mode:channel_order") {
                            CategoryModeChip(
                                label = stringResource(R.string.settings_category_reorder_channels),
                                selected = currentMode == CategoryControlsMode.CHANNEL_ORDER,
                                onClick = { onModeSelected(CategoryControlsMode.CHANNEL_ORDER) },
                                modifier = Modifier.heightIn(min = TouchTarget)
                            )
                        }
                    }
                    if (showCategoryOrderAction) {
                        item(key = "action:category_order") {
                            CategoryModeChip(
                                label = stringResource(R.string.settings_category_reorder_categories),
                                selected = false,
                                onClick = onOpenCategoryOrder,
                                modifier = Modifier.heightIn(min = TouchTarget)
                            )
                        }
                    }
                }

                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = gutter, end = gutter, bottom = spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    item(key = "summary") {
                        when (currentMode) {
                            CategoryControlsMode.PROTECTION -> PhoneSummaryPanel(
                                title = stringResource(R.string.settings_category_protection_summary_title),
                                body = stringResource(
                                    if (uiState.hasParentalPin) R.string.settings_category_protection_summary_body
                                    else R.string.settings_category_protection_summary_body_no_pin
                                )
                            ) {
                                // Save is the one primary button of the screen.
                                TvPrimaryButton(
                                    onClick = onSave,
                                    enabled = uiState.hasPendingProtectionChanges,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget)
                                ) {
                                    PhoneButtonLabel(
                                        if (uiState.hasPendingProtectionChanges) {
                                            stringResource(
                                                R.string.settings_category_protection_save,
                                                uiState.pendingProtectionChangeCount
                                            )
                                        } else {
                                            stringResource(R.string.settings_category_protection_save_idle)
                                        }
                                    )
                                }
                                TvSecondaryButton(
                                    onClick = viewModel::resetProtectionChanges,
                                    enabled = uiState.hasPendingProtectionChanges,
                                    modifier = Modifier.fillMaxWidth(),
                                    minHeight = TouchTarget
                                ) {
                                    PhoneButtonLabel(stringResource(R.string.settings_category_protection_reset))
                                }
                            }
                            CategoryControlsMode.VISIBILITY -> PhoneSummaryPanel(
                                title = stringResource(R.string.settings_category_visibility_summary_title),
                                body = pluralStringResource(R.plurals.settings_category_visibility_summary_body, hiddenCount, hiddenCount)
                            ) {
                                TvSecondaryButton(
                                    onClick = { viewModel.hideAllCategories(selectedType) },
                                    enabled = visibleCount > 0,
                                    modifier = Modifier.fillMaxWidth(),
                                    minHeight = TouchTarget
                                ) {
                                    PhoneButtonLabel(stringResource(R.string.settings_hide_all_categories))
                                }
                                TvSecondaryButton(
                                    onClick = { viewModel.unhideAllCategories(selectedType) },
                                    enabled = hiddenCount > 0,
                                    modifier = Modifier.fillMaxWidth(),
                                    minHeight = TouchTarget
                                ) {
                                    PhoneButtonLabel(stringResource(R.string.settings_unhide_all_categories))
                                }
                            }
                            CategoryControlsMode.CHANNEL_ORDER -> Unit
                        }
                    }

                    if (filteredCategories.isEmpty()) {
                        item(key = "empty") { EmptyCategoryMessage() }
                    } else {
                        items(filteredCategories, key = { it.key }) { item ->
                            when (currentMode) {
                                CategoryControlsMode.PROTECTION -> {
                                    val locked = item.category.isAdult || item.isProtected
                                    PhoneCategoryRow(
                                        title = item.category.localizedName(),
                                        status = when {
                                            item.category.isAdult -> stringResource(R.string.settings_category_status_auto_locked)
                                            item.isProtected -> stringResource(R.string.settings_category_status_locked)
                                            else -> stringResource(R.string.settings_category_status_unlocked)
                                        },
                                        icon = if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                        enabled = !item.category.isAdult,
                                        onClick = { viewModel.toggleCategoryProtection(item.category) }
                                    )
                                }
                                CategoryControlsMode.VISIBILITY -> PhoneCategoryRow(
                                    title = item.category.localizedName(),
                                    // The word names the action a tap performs; the icon shows the current state.
                                    status = if (item.isHidden) {
                                        stringResource(R.string.settings_unhide_category)
                                    } else {
                                        stringResource(R.string.settings_hide_category)
                                    },
                                    icon = if (item.isHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    note = if (item.hiddenInSources.isNotEmpty()) hiddenInSourcesLabel(item) else null,
                                    enabled = true,
                                    onClick = { viewModel.toggleCategoryHidden(item) }
                                )
                                CategoryControlsMode.CHANNEL_ORDER -> {
                                    if (channelOrderSummaryContent != null) {
                                        channelOrderSummaryContent.invoke(
                                            uiState.providerId,
                                            item.category,
                                            { onChannelOrderRequested(item.category, true) },
                                            { onChannelOrderRequested(item.category, false) }
                                        )
                                    } else {
                                        CategoryModeChip(
                                            label = item.category.localizedName(),
                                            selected = false,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget),
                                            onClick = { onChannelOrderRequested(item.category, false) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = spacing.md),
        )
    }
}

@Composable
private fun PhoneCategorySearch(
    uiState: ParentalControlGroupUiState,
    viewModel: ParentalControlGroupViewModel,
    modifier: Modifier,
) {
    SearchInput(
        value = uiState.searchQuery,
        onValueChange = viewModel::onSearchQueryChange,
        placeholder = stringResource(R.string.settings_provider_category_controls_search),
        onSearch = {},
        modifier = modifier
    )
}

@Composable
private fun PhoneContentTypeRow(
    selectedType: ContentType,
    onTypeSelected: (ContentType) -> Unit,
    modifier: Modifier,
    gutter: androidx.compose.ui.unit.Dp,
) {
    val spacing = LocalAppSpacing.current
    FocusSafeLazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        fadeWidth = 0.dp
    ) {
        items(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), key = { it.name }) { type ->
            CategoryModeChip(
                label = contentTypeTabLabel(type),
                selected = selectedType == type,
                onClick = { onTypeSelected(type) },
                modifier = Modifier.heightIn(min = TouchTarget)
            )
        }
    }
}

@Composable
private fun PhoneSummaryPanel(
    title: String,
    body: String,
    actions: @Composable () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.groupSurface, RoundedCornerShape(SettingsDesignTokens.groupRadius))
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondaryText,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis
        )
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) { actions() }
    }
}

@Composable
private fun PhoneButtonLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

/** A full-width row at least 56dp tall; the whole row is the tap target and shows its state as an icon and a word. */
@Composable
private fun PhoneCategoryRow(
    title: String,
    status: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    note: String? = null,
) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val shape = RoundedCornerShape(SettingsDesignTokens.groupRadius)
    TvClickableSurface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = RowMinHeight),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = colors.groupSurface,
            focusedContainerColor = colors.focusedSurface
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(SettingsDesignTokens.focusStroke, colors.focusOutline),
                shape = shape
            )
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (note != null) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(StateIconSize),
                tint = colors.primaryText
            )
            Text(
                text = status,
                style = MaterialTheme.typography.labelLarge,
                color = colors.primaryText,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = StatusMaxWidth)
            )
        }
    }
}

/** The state word at the end of a row wraps beyond this width instead of squeezing the title. */
private val StatusMaxWidth = 112.dp
