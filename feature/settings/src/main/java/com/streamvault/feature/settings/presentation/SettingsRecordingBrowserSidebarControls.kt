package com.streamvault.feature.settings.presentation

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import com.streamvault.core.ui.components.inputFieldColors
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.domain.model.RecordingStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun RecordingBrowserSidebarControls(
    filteredCount: Int,
    totalCount: Int,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    statusFilter: RecordingStatus?,
    onStatusFilterChange: (RecordingStatus?) -> Unit,
    isTelevisionDevice: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.settings_recording_title),
                style = MaterialTheme.typography.titleSmall,
                color = Primary
            )
            Text(
                text = pluralStringResource(R.plurals.settings_recording_items_count, totalCount, filteredCount, totalCount),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactRecordingActionChip(
                label = stringResource(R.string.settings_recording_filter_all),
                accent = if (statusFilter == null) Primary else TextSecondary,
                onClick = { onStatusFilterChange(null) }
            )
            RecordingStatus.entries.forEach { status ->
                CompactRecordingActionChip(
                    label = recordingStatusLabel(status),
                    accent = if (statusFilter == status) recordingStatusAccent(status) else TextSecondary,
                    onClick = {
                        onStatusFilterChange(if (statusFilter == status) null else status)
                    }
                )
            }
        }
        RecordingBrowserSearchField(
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            isTelevisionDevice = isTelevisionDevice
        )
    }
}

@Composable
private fun RecordingBrowserSearchField(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isTelevisionDevice: Boolean
) {
    val searchFocusRequester = remember { FocusRequester() }
    val inputFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var acceptsInput by remember(isTelevisionDevice) { mutableStateOf(!isTelevisionDevice) }
    var hasFocus by remember { mutableStateOf(false) }
    val palette = BrowseColors.current
    val colors = remember(palette, hasFocus) { inputFieldColors(palette, hasFocus) }

    TvClickableSurface(
        onClick = {
            acceptsInput = true
            inputFocusRequester.requestFocus()
            keyboardController?.show()
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(searchFocusRequester)
            .onFocusChanged { hasFocus = it.hasFocus },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = colors.container,
            focusedContainerColor = colors.container
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_recording_search_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.placeholder
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.text),
                singleLine = true,
                cursorBrush = SolidColor(colors.cursor),
                readOnly = isTelevisionDevice && !acceptsInput,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    acceptsInput = false
                    keyboardController?.hide()
                    searchFocusRequester.requestFocus()
                }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(inputFocusRequester)
                    .onFocusChanged {
                        if (!it.isFocused && isTelevisionDevice) {
                            acceptsInput = false
                            keyboardController?.hide()
                        }
                    }
            )
        }
    }
}
