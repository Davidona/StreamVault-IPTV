package com.streamvault.feature.provider.singlestream

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.feature.provider.R

/**
 * Edits a hand-made playlist: rename it, add, edit, reorder or remove its streams, or delete it.
 * Shown by provider setup in place of the M3U form when the provider being edited is a managed
 * playlist, whose "playlist URL" is an app-owned file the user should never see or change.
 */
@Composable
fun ManagedPlaylistEditorScreen(
    providerId: Long,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    viewModel: ManagedPlaylistEditorViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = LocalAppSpacing.current
    val primaryFocus = remember { FocusRequester() }

    LaunchedEffect(providerId) { viewModel.load(providerId) }
    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    // Rule 17: the screen's primary action takes focus on entry.
    LaunchedEffect(state.loading) { if (!state.loading) runCatching { primaryFocus.requestFocus() } }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spacing.safeHoriz, vertical = spacing.safeTop),
        verticalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        Text(
            text = stringResource(R.string.managed_playlist_edit_title),
            style = MaterialTheme.typography.headlineMedium,
            color = OnBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            SingleStreamTextField(
                value = state.nameDraft,
                onValueChange = viewModel::onNameDraftChange,
                label = stringResource(R.string.single_stream_playlist_name_label),
                imeAction = ImeAction.Done,
                onIme = viewModel::onRename,
                modifier = Modifier.weight(1f)
            )
            TvSecondaryButton(onClick = viewModel::onRename, enabled = state.canRename) {
                Text(stringResource(R.string.managed_playlist_rename), maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            TvPrimaryButton(
                onClick = viewModel::onAddStream,
                enabled = !state.busy && !state.loading,
                modifier = Modifier.focusRequester(primaryFocus)
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Text(
                    stringResource(R.string.managed_playlist_add_stream),
                    maxLines = 1,
                    modifier = Modifier.padding(start = spacing.xs)
                )
            }
            TvSecondaryButton(onClick = viewModel::onRequestDelete, enabled = !state.busy && !state.loading) {
                Icon(Icons.Default.Delete, contentDescription = null)
                Text(
                    stringResource(R.string.managed_playlist_delete),
                    maxLines = 1,
                    modifier = Modifier.padding(start = spacing.xs)
                )
            }
        }
        // The stream dialog shows its own errors while it is open.
        state.error?.takeIf { state.draft == null }?.let { error -> ErrorMessage(stringResource(error.messageRes())) }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            itemsIndexed(state.entries, key = { index, entry -> "$index:${entry.url}" }) { index, entry ->
                EntryRow(
                    entry = entry,
                    canMoveUp = index > 0,
                    canMoveDown = index < state.entries.lastIndex,
                    enabled = !state.busy,
                    onEdit = { viewModel.onEditStream(index) },
                    onMoveUp = { viewModel.onMove(index, -1) },
                    onMoveDown = { viewModel.onMove(index, 1) },
                    onRemove = { viewModel.onRemove(index) }
                )
            }
        }
    }

    state.draft?.let { draft -> EntryDialog(draft, state.error, state.busy, viewModel) }
    if (state.confirmingDelete) {
        PremiumDialog(
            title = stringResource(R.string.managed_playlist_delete_confirm_title, state.playlistName),
            subtitle = stringResource(R.string.managed_playlist_delete_confirm_message),
            onDismissRequest = viewModel::onCancelDelete,
            heightFraction = null,
            content = {},
            footer = {
                TvTertiaryButton(onClick = viewModel::onCancelDelete) {
                    Text(stringResource(R.string.single_stream_cancel), maxLines = 1)
                }
                TvPrimaryButton(onClick = viewModel::onConfirmDelete) {
                    Text(stringResource(R.string.managed_playlist_delete_confirm), maxLines = 1)
                }
            }
        )
    }
}

@Composable
private fun EntryRow(
    entry: ManagedPlaylistEntry,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val title = entry.name.ifBlank { ManagedPlaylists.hostOf(entry.url) }
    val moveUp = stringResource(R.string.managed_playlist_move_up, title)
    val moveDown = stringResource(R.string.managed_playlist_move_down, title)
    val remove = stringResource(R.string.managed_playlist_remove, title)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
        ChoiceRow(title = title, subtitle = entry.url, onClick = onEdit, modifier = Modifier.weight(1f))
        TvIconButton(
            onClick = onMoveUp,
            enabled = enabled && canMoveUp,
            modifier = Modifier.semantics { contentDescription = moveUp }
        ) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = null) }
        TvIconButton(
            onClick = onMoveDown,
            enabled = enabled && canMoveDown,
            modifier = Modifier.semantics { contentDescription = moveDown }
        ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) }
        TvIconButton(
            onClick = onRemove,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = remove }
        ) { Icon(Icons.Default.Delete, contentDescription = null) }
    }
}

@Composable
private fun EntryDialog(
    draft: ManagedPlaylistEntryDraft,
    error: ManagedPlaylistEditorError?,
    busy: Boolean,
    viewModel: ManagedPlaylistEditorViewModel
) {
    val spacing = LocalAppSpacing.current
    val firstField = remember { FocusRequester() }
    PremiumDialog(
        title = stringResource(
            if (draft.index == null) R.string.managed_playlist_add_stream else R.string.managed_playlist_edit_stream
        ),
        onDismissRequest = viewModel::onDraftDismiss,
        initialBodyFocusRequester = firstField,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                LtrTextField(
                    value = draft.url,
                    onValueChange = { value -> viewModel.onDraftChange { it.copy(url = value) } },
                    label = stringResource(R.string.single_stream_url_label),
                    placeholder = stringResource(R.string.single_stream_url_placeholder),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                    autoActivate = draft.index == null,
                    error = if (draft.urlInvalid) stringResource(R.string.single_stream_url_error) else null,
                    modifier = Modifier.focusRequester(firstField)
                )
                SingleStreamTextField(
                    value = draft.name,
                    onValueChange = { value -> viewModel.onDraftChange { it.copy(name = value) } },
                    label = stringResource(R.string.single_stream_stream_name_label),
                    imeAction = ImeAction.Next
                )
                TvTertiaryButton(onClick = { viewModel.onDraftChange { it.copy(showAdvanced = !it.showAdvanced) } }) {
                    Icon(
                        imageVector = if (draft.showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null
                    )
                    Text(
                        text = stringResource(
                            if (draft.showAdvanced) R.string.single_stream_advanced_hide else R.string.single_stream_advanced_show
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = spacing.xs)
                    )
                }
                if (draft.showAdvanced) {
                    val headerError = if (draft.headerInvalid) stringResource(R.string.single_stream_header_error) else null
                    LtrTextField(
                        value = draft.userAgent,
                        onValueChange = { value -> viewModel.onDraftChange { it.copy(userAgent = value) } },
                        label = stringResource(R.string.single_stream_user_agent_label),
                        imeAction = ImeAction.Next,
                        error = headerError.takeIf { !ManagedPlaylists.isValidHeaderValue(draft.userAgent) }
                    )
                    LtrTextField(
                        value = draft.referer,
                        onValueChange = { value -> viewModel.onDraftChange { it.copy(referer = value) } },
                        label = stringResource(R.string.single_stream_referer_label),
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        error = headerError.takeIf { !ManagedPlaylists.isValidHeaderValue(draft.referer) }
                    )
                }
                error?.let { ErrorMessage(stringResource(it.messageRes())) }
            }
        },
        footer = {
            TvTertiaryButton(onClick = viewModel::onDraftDismiss) {
                Text(stringResource(R.string.single_stream_cancel), maxLines = 1)
            }
            TvPrimaryButton(onClick = viewModel::onDraftSave, enabled = !busy) {
                Text(stringResource(R.string.single_stream_save), maxLines = 1)
            }
        }
    )
}

private fun ManagedPlaylistEditorError.messageRes(): Int = when (this) {
    ManagedPlaylistEditorError.LAST_ENTRY -> R.string.managed_playlist_error_last_entry
    ManagedPlaylistEditorError.DUPLICATE -> R.string.single_stream_error_duplicate
    ManagedPlaylistEditorError.INVALID -> R.string.single_stream_url_error
    ManagedPlaylistEditorError.NOT_FOUND -> R.string.managed_playlist_error_not_found
    ManagedPlaylistEditorError.FAILED -> R.string.single_stream_error_save_failed
}
