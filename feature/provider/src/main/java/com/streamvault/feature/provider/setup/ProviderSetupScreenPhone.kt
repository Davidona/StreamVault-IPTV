package com.streamvault.feature.provider.setup

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.streamvault.core.ui.design.FocusSafeLazyRow
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.phone.PhoneBarIconAction
import com.streamvault.core.ui.components.phone.PhoneTopBar
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.provider.R

/** The form, the chip row and the pinned button never grow wider than this; wider windows centre them. */
internal val ProviderPhoneContentMaxWidth = 640.dp

/** Smallest touch target (phone plan, section 3.3): a source chip and the pinned button's minimum. */
private val ChipMinHeight = 48.dp

/** Size of the check that marks the selected chip, the same 16dp as on the television tabs. */
private val ChipCheckSize = 16.dp

/**
 * Provider setup on a phone, an upright tablet, or a phone on its side: top bar, a row of source-type chips, the
 * scrolling [form], and the one primary action pinned at the bottom.
 *
 * This screen sits outside the app shell. The navigation host already keeps non-immersive routes clear of the system
 * bars, the gesture area and a display cutout on touch windows, so the only inset handled here is the keyboard
 * ([imePadding], applied once on the whole column, which lifts the pinned button with it).
 *
 * [form] receives the modifier to size itself in the space between the chips and the pinned button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProviderSetupPhoneLayout(
    sourceType: SourceType,
    isEditing: Boolean,
    isLoading: Boolean,
    onBack: () -> Unit,
    onSelectSource: (SourceType) -> Unit,
    onImportClick: () -> Unit,
    onSingleStreamClick: () -> Unit,
    selectedFocusRequester: FocusRequester,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    form: @Composable (Modifier) -> Unit
) {
    val compact = currentAppLayout() == AppLayout.PhoneLandscape
    // On its side the keyboard leaves almost no height: the chips give way until it closes.
    val showChips = !(compact && WindowInsets.isImeVisible)
    Column(modifier = modifier.fillMaxSize().imePadding()) {
        PhoneTopBar(
            title = stringResource(if (isEditing) R.string.setup_edit_provider else R.string.setup_provider_title),
            navigationIcon = Icons.AutoMirrored.Filled.ArrowBack,
            navigationLabel = stringResource(R.string.stalker_transport_go_back),
            onNavigationClick = onBack,
            compact = compact,
            actions = {
                if (!isEditing) {
                    PhoneBarIconAction(
                        icon = Icons.Default.PlayCircleOutline,
                        label = stringResource(R.string.single_stream_title),
                        onClick = onSingleStreamClick
                    )
                    PhoneBarIconAction(
                        icon = Icons.Default.SettingsBackupRestore,
                        label = stringResource(R.string.settings_restore_data),
                        onClick = onImportClick
                    )
                }
            }
        )
        if (showChips) {
            ProviderSourceChips(
                sourceType = sourceType,
                isEditing = isEditing,
                onSelect = onSelectSource,
                selectedFocusRequester = selectedFocusRequester
            )
        }
        form(Modifier.weight(1f).fillMaxWidth())
        // On its side with the keyboard up there is room for one field only, so the pinned button steps aside with
        // the chips and comes back when the keyboard closes. Upright it stays pinned above the keyboard.
        if (showChips) {
            ProviderPhonePrimaryBar(
                sourceType = sourceType,
                isEditing = isEditing,
                isLoading = isLoading,
                onClick = onPrimaryClick
            )
        }
    }
}

/**
 * All five source types in one horizontally scrolling row. The selected chip is a filled [BrowseColors.SelectedContainer]
 * with a check, so selection is never colour alone; it is scrolled into view whenever it changes, including on entry
 * and when a shared file selects the M3U file type. While editing only the current type is shown, and tapping it does
 * nothing, as on the television tabs. Chips take no focus ring under a finger (the touch click wrapper keeps them out
 * of focus in touch mode); with a keyboard the standard selectable ring appears.
 */
@Composable
private fun ProviderSourceChips(
    sourceType: SourceType,
    isEditing: Boolean,
    onSelect: (SourceType) -> Unit,
    selectedFocusRequester: FocusRequester
) {
    val spacing = LocalAppSpacing.current
    val listState = rememberLazyListState()
    val types = if (isEditing) listOf(sourceType) else SourceType.entries
    // A chip that is off screen is not composed yet, so the row itself brings the chosen type into view.
    LaunchedEffect(sourceType, types.size) {
        val index = types.indexOf(sourceType)
        if (index >= 0) listState.animateScrollToItem(index)
    }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        FocusSafeLazyRow(
            modifier = Modifier
                .widthIn(max = ProviderPhoneContentMaxWidth)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = spacing.screenGutter, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(types, key = { it.name }) { type ->
                val selected = type == sourceType
                SourceChip(
                    label = stringResource(sourceTypeLabelRes(type)),
                    selected = selected,
                    onClick = { if (!isEditing) onSelect(type) },
                    modifier = if (selected) Modifier.focusRequester(selectedFocusRequester) else Modifier
                )
            }
        }
    }
}

private fun sourceTypeLabelRes(type: SourceType): Int = when (type) {
    SourceType.XTREAM -> R.string.setup_xtream
    SourceType.STALKER -> R.string.setup_stalker
    SourceType.M3U_URL -> R.string.setup_tab_url
    SourceType.M3U_FILE -> R.string.setup_tab_file
    SourceType.JELLYFIN -> R.string.setup_tab_jellyfin
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) {
        if (selected) {
            // Wait for the row to be laid out, so the first selection on entry has a position to scroll to.
            withFrameNanos { }
            runCatching { bringIntoView.bringIntoView() }
        }
    }
    val contentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.bringIntoViewRequester(bringIntoView),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer,
            contentColor = contentColor,
            focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
            focusedContentColor = contentColor
        ),
        border = selectableFocusBorder(BrowseShapes.Control)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = ChipMinHeight)
                .padding(horizontal = spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(ChipCheckSize),
                    tint = contentColor
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

/**
 * The one primary action of the current form (Log in, Add or Save, with the same labels and loading state as the
 * television button), full width minus the gutters and at most [ProviderPhoneContentMaxWidth] wide. It sits outside
 * the scrolling form, so it is always on screen and rides above the keyboard with the rest of the column.
 */
@Composable
private fun ProviderPhonePrimaryBar(
    sourceType: SourceType,
    isEditing: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val connects = sourceType == SourceType.XTREAM || sourceType == SourceType.STALKER
    val label = when {
        isLoading -> stringResource(if (connects) R.string.setup_connecting else R.string.setup_validating)
        isEditing -> stringResource(R.string.setup_save)
        else -> stringResource(if (connects) R.string.setup_login else R.string.setup_add)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = spacing.sm),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = ProviderPhoneContentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = spacing.screenGutter)
        ) {
            ActionButton(text = label, isLoading = isLoading, onClick = onClick)
        }
    }
}
