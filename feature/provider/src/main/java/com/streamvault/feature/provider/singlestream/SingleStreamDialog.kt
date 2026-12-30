package com.streamvault.feature.provider.singlestream

import com.streamvault.domain.model.DrmScheme
import com.streamvault.core.ui.components.AppFilterChip
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import android.graphics.Bitmap
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.streamvault.core.ui.design.requestFocusSafely
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.core.ui.components.TvOutlinedTextField
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.tvOutlinedFieldColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.focusDownTo
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.feature.provider.R
import java.util.UUID

/**
 * The Single stream dialog: type or pick a stream URL, then Play it or save it to a hand-made
 * playlist. With [addOnly] (opened from the player) it starts at the playlist picker for
 * [initialEntry] and never shows the URL page.
 *
 * With [onAddAsProvider], a link that looks like an IPTV provider's channel list (found when the
 * user chooses Add to playlist) can be handed to the host to set up as a provider instead. Without
 * it, that page only offers to save the link as one stream.
 *
 * Each time the dialog is shown it gets a fresh view model, so a previous session's input does
 * not reappear.
 */
@Composable
fun SingleStreamDialog(
    onPlay: (PlayerNavigationRequest) -> Unit,
    onDismiss: () -> Unit,
    initialEntry: ManagedPlaylistEntry? = null,
    addOnly: Boolean = false,
    onAddAsProvider: ((url: String) -> Unit)? = null,
) {
    val sessionKey = rememberSaveable { UUID.randomUUID().toString() }
    val viewModel: SingleStreamViewModel = hiltViewModel(key = "single_stream_$sessionKey")
    val state by viewModel.state.collectAsStateWithLifecycle()
    val event by viewModel.events.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val defaultPlaylistName = stringResource(R.string.single_stream_playlist_name_default)

    LaunchedEffect(viewModel) { viewModel.start(initialEntry, addOnly, defaultPlaylistName) }
    LaunchedEffect(event) {
        when (val current = event) {
            is SingleStreamEvent.Play -> {
                viewModel.onEventHandled()
                onPlay(current.request)
            }
            is SingleStreamEvent.Saved -> {
                viewModel.onEventHandled()
                Toast.makeText(
                    context,
                    context.getString(R.string.single_stream_saved, current.playlistName),
                    Toast.LENGTH_SHORT
                ).show()
                onDismiss()
            }
            null -> Unit
        }
    }

    val title = when (state.step) {
        SingleStreamStep.INPUT -> stringResource(R.string.single_stream_title)
        SingleStreamStep.LOOKS_LIKE_PROVIDER -> stringResource(R.string.single_stream_provider_title)
        SingleStreamStep.CHOOSE_PLAYLIST, SingleStreamStep.NAME -> stringResource(R.string.single_stream_add_to_playlist)
    }
    val subtitle = when (state.step) {
        SingleStreamStep.INPUT -> stringResource(R.string.single_stream_subtitle)
        SingleStreamStep.CHOOSE_PLAYLIST -> stringResource(R.string.single_stream_choose_playlist_subtitle)
        SingleStreamStep.LOOKS_LIKE_PROVIDER, SingleStreamStep.NAME -> null
    }
    val bodyFocus = remember(state.step) { FocusRequester() }
    val primaryFocus = remember(state.step) { FocusRequester() }
    // Rule 17: focus the primary action when there is something to act on; on an empty URL page
    // the field comes first, since Play cannot act yet. A link filled in for the user (on open,
    // from Recent or from the phone) is ready to play, so focus moves to Play then; typing does not
    // count, so focus never leaves the field mid-word. The view model fills the state a frame after
    // the dialog opens, so the body focus is decided from what the dialog was opened with.
    val openedWithUrl = remember { !addOnly && !initialEntry?.url.isNullOrBlank() }
    val focusPrimaryFirst = (state.step == SingleStreamStep.INPUT && openedWithUrl) ||
        state.step == SingleStreamStep.LOOKS_LIKE_PROVIDER
    val wantsPrimaryFocus = state.step == SingleStreamStep.LOOKS_LIKE_PROVIDER ||
        (state.step == SingleStreamStep.INPUT && state.urlFilledCount > 0 && state.canSubmitUrl)
    LaunchedEffect(state.step, state.urlFilledCount, wantsPrimaryFocus) {
        if (!wantsPrimaryFocus) return@LaunchedEffect
        // Play turns enabled, and the dialog window attaches, a few frames after the link is set.
        repeat(PRIMARY_FOCUS_ATTEMPTS) {
            if (primaryFocus.requestFocusSafely(tag = "SingleStreamDialog", target = "Primary action")) return@LaunchedEffect
            delay(PRIMARY_FOCUS_RETRY_MS)
        }
    }

    PremiumDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = { if (!viewModel.onBack()) onDismiss() },
        // The panel fits its page instead of a fixed height with empty space under the buttons.
        initialBodyFocusRequester = bodyFocus.takeUnless { focusPrimaryFirst },
        content = {
            when (state.step) {
                SingleStreamStep.INPUT -> InputPage(state, viewModel, bodyFocus, openedWithUrl, onGo = viewModel::onPlay)
                SingleStreamStep.LOOKS_LIKE_PROVIDER -> LooksLikeProviderPage(
                    state = state,
                    onAddAsProvider = onAddAsProvider?.let { add -> { add(state.url.trim()) } },
                    onSaveAsOneStream = viewModel::onSaveAsOneStream,
                    firstRowFocus = primaryFocus
                )
                SingleStreamStep.CHOOSE_PLAYLIST -> ChoosePlaylistPage(state, viewModel, bodyFocus)
                SingleStreamStep.NAME -> NamePage(state, viewModel, bodyFocus, primaryFocus)
            }
        },
        footer = {
            when (state.step) {
                SingleStreamStep.INPUT -> {
                    TvTertiaryButton(onClick = onDismiss) {
                        Text(stringResource(R.string.single_stream_cancel), maxLines = 1)
                    }
                    TvSecondaryButton(
                        onClick = viewModel::onAddToPlaylist,
                        enabled = state.canSubmitUrl && !state.checking
                    ) {
                        Text(stringResource(R.string.single_stream_add_to_playlist), maxLines = 1)
                    }
                    TvPrimaryButton(
                        onClick = viewModel::onPlay,
                        enabled = state.canSubmitUrl && !state.checking,
                        modifier = Modifier.focusRequester(primaryFocus)
                    ) {
                        Text(stringResource(R.string.single_stream_play), maxLines = 1)
                    }
                }
                SingleStreamStep.LOOKS_LIKE_PROVIDER -> {
                    // The two choices are rows in the body, as on the playlist page: three buttons in
                    // the footer clip their labels, more so in longer languages.
                    TvTertiaryButton(onClick = { if (!viewModel.onBack()) onDismiss() }) {
                        Text(stringResource(R.string.single_stream_back), maxLines = 1)
                    }
                }
                SingleStreamStep.CHOOSE_PLAYLIST -> {
                    TvTertiaryButton(onClick = { if (!viewModel.onBack()) onDismiss() }) {
                        Text(
                            stringResource(if (state.addOnly) R.string.single_stream_cancel else R.string.single_stream_back),
                            maxLines = 1
                        )
                    }
                }
                SingleStreamStep.NAME -> {
                    TvTertiaryButton(onClick = { if (!viewModel.onBack()) onDismiss() }, enabled = !state.saving) {
                        Text(stringResource(R.string.single_stream_back), maxLines = 1)
                    }
                    TvPrimaryButton(
                        onClick = viewModel::onSave,
                        enabled = !state.saving,
                        modifier = Modifier.focusRequester(primaryFocus)
                    ) {
                        Text(stringResource(R.string.single_stream_save), maxLines = 1)
                    }
                }
            }
        }
    )
}

@Composable
private fun ColumnScope.InputPage(
    state: SingleStreamUiState,
    viewModel: SingleStreamViewModel,
    urlFocus: FocusRequester,
    openedWithUrl: Boolean,
    onGo: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        LtrTextField(
            value = state.url,
            onValueChange = viewModel::onUrlChange,
            label = stringResource(R.string.single_stream_url_label),
            placeholder = stringResource(R.string.single_stream_url_placeholder),
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
            onIme = onGo,
            // Opening with a link fills the field a frame late; don't pop the keyboard up over it.
            autoActivate = !openedWithUrl && state.url.isEmpty(),
            error = if (state.inputError == SingleStreamInputError.INVALID_URL) {
                stringResource(R.string.single_stream_url_error)
            } else null,
            modifier = Modifier.focusRequester(urlFocus)
        )
        if (state.checking) {
            Text(
                text = stringResource(R.string.single_stream_checking),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        }
        TvTertiaryButton(onClick = viewModel::onToggleAdvanced) {
            Icon(
                imageVector = if (state.showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null
            )
            Text(
                text = stringResource(
                    if (state.showAdvanced) R.string.single_stream_advanced_hide else R.string.single_stream_advanced_show
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = spacing.xs)
            )
        }
        if (state.showAdvanced) {
            val headerError = if (state.inputError == SingleStreamInputError.INVALID_HEADER) {
                stringResource(R.string.single_stream_header_error)
            } else null
            LtrTextField(
                value = state.userAgent,
                onValueChange = viewModel::onUserAgentChange,
                label = stringResource(R.string.single_stream_user_agent_label),
                imeAction = ImeAction.Next,
                error = headerError.takeIf { !ManagedPlaylists.isValidHeaderValue(state.userAgent) }
            )
            LtrTextField(
                value = state.referer,
                onValueChange = viewModel::onRefererChange,
                label = stringResource(R.string.single_stream_referer_label),
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                error = headerError.takeIf { !ManagedPlaylists.isValidHeaderValue(state.referer) }
            )
            ExtraHeaderFields(
                fields = state.headerFields,
                onChange = viewModel::onHeaderFieldsChange,
                invalid = state.inputError == SingleStreamInputError.INVALID_HEADER,
                otherInvalid = state.inputError == SingleStreamInputError.INVALID_OTHER_HEADERS
            )
            DrmFields(
                scheme = state.drmScheme,
                license = state.drmLicense,
                onSchemeChange = viewModel::onDrmSchemeChange,
                onLicenseChange = viewModel::onDrmLicenseChange,
                invalid = state.inputError == SingleStreamInputError.INVALID_DRM
            )
        }
        // A phone is the device that sends the link, so it never shows the code.
        if (!com.streamvault.core.ui.layout.currentAppLayout().isPhone) {
            PhonePanel(state, onToggle = viewModel::onTogglePhone)
        }
        if (state.recent.isNotEmpty()) {
            Text(
                text = stringResource(R.string.single_stream_recent_title),
                style = MaterialTheme.typography.titleSmall,
                color = OnBackground,
                modifier = Modifier.padding(top = spacing.xs)
            )
            state.recent.forEach { entry ->
                RecentRow(
                    entry = entry,
                    onSelect = { viewModel.onRecentSelected(entry) },
                    onRemove = { viewModel.onRemoveRecent(entry) }
                )
            }
        }
    }
}

/** "Send from phone": a QR code a phone on the same Wi-Fi opens to type the link there. */
@Composable
private fun PhonePanel(state: SingleStreamUiState, onToggle: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val active = state.phoneStatus == SingleStreamPhoneStatus.STARTING || state.phoneStatus == SingleStreamPhoneStatus.READY
    TvTertiaryButton(onClick = onToggle) {
        Icon(Icons.Default.QrCode2, contentDescription = null)
        Text(
            text = stringResource(if (active) R.string.single_stream_phone_stop else R.string.single_stream_phone_start),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = spacing.xs)
        )
    }
    val status = when (state.phoneStatus) {
        SingleStreamPhoneStatus.OFF, SingleStreamPhoneStatus.STARTING -> null
        SingleStreamPhoneStatus.READY -> R.string.single_stream_phone_ready
        SingleStreamPhoneStatus.RECEIVED -> R.string.single_stream_phone_received
        SingleStreamPhoneStatus.EXPIRED -> R.string.single_stream_phone_expired
        SingleStreamPhoneStatus.ERROR -> R.string.single_stream_phone_error
    }
    if (state.phoneStatus == SingleStreamPhoneStatus.ERROR) {
        ErrorMessage(stringResource(R.string.single_stream_phone_error))
    } else if (status != null) {
        Text(
            text = stringResource(status),
            style = MaterialTheme.typography.bodyMedium,
            color = OnBackground
        )
    }
    val url = state.phoneUrl
    val qr = remember(url) { url?.let(::singleStreamQrBitmap) }
    if (url != null && qr != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                bitmap = qr.asImageBitmap(),
                contentDescription = stringResource(R.string.single_stream_phone_qr_description),
                modifier = Modifier.size(QrSize)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = stringResource(R.string.single_stream_phone_same_wifi),
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnBackground
                )
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Code size: large enough to scan from a sofa; a fixed asset size, not layout spacing. */
private val QrSize = 168.dp

/** Black modules on white with a quiet zone, drawn into the bitmap so no theme color is involved. */
private fun singleStreamQrBitmap(value: String): Bitmap? = runCatching {
    val size = 336
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
    Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).apply {
        for (y in 0 until size) for (x in 0 until size) {
            setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
}.getOrNull()

@Composable
private fun LooksLikeProviderPage(
    state: SingleStreamUiState,
    onAddAsProvider: (() -> Unit)?,
    onSaveAsOneStream: () -> Unit,
    firstRowFocus: FocusRequester,
) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Text(
            text = stringResource(R.string.single_stream_provider_message),
            style = MaterialTheme.typography.bodyMedium,
            color = OnBackground
        )
        if (onAddAsProvider != null) {
            Text(
                text = stringResource(R.string.single_stream_provider_question),
                style = MaterialTheme.typography.bodyMedium,
                color = OnBackground
            )
        }
        Text(
            text = state.url.trim(),
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
            color = TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            if (onAddAsProvider != null) {
                ChoiceRow(
                    title = stringResource(R.string.single_stream_provider_add),
                    icon = { Icon(Icons.Default.LiveTv, contentDescription = null, tint = it) },
                    onClick = onAddAsProvider,
                    modifier = Modifier.focusRequester(firstRowFocus)
                )
            }
            ChoiceRow(
                title = stringResource(R.string.single_stream_provider_save_as_stream),
                icon = { Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = it) },
                onClick = onSaveAsOneStream,
                modifier = if (onAddAsProvider == null) Modifier.focusRequester(firstRowFocus) else Modifier
            )
        }
    }
}

@Composable
private fun ChoosePlaylistPage(
    state: SingleStreamUiState,
    viewModel: SingleStreamViewModel,
    firstRowFocus: FocusRequester,
) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        state.playlists.forEachIndexed { index, playlist ->
            ChoiceRow(
                title = playlist.name,
                icon = { Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = it) },
                onClick = { viewModel.onPlaylistChosen(playlist.providerId) },
                modifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier
            )
        }
        ChoiceRow(
            title = stringResource(R.string.single_stream_new_playlist),
            icon = { Icon(Icons.Default.Add, contentDescription = null, tint = it) },
            onClick = { viewModel.onPlaylistChosen(null) },
            modifier = if (state.playlists.isEmpty()) Modifier.focusRequester(firstRowFocus) else Modifier
        )
    }
}

@Composable
private fun NamePage(
    state: SingleStreamUiState,
    viewModel: SingleStreamViewModel,
    firstFieldFocus: FocusRequester,
    saveFocus: FocusRequester,
) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        if (state.isNewPlaylist) {
            SingleStreamTextField(
                value = state.newPlaylistName,
                onValueChange = viewModel::onNewPlaylistNameChange,
                label = stringResource(R.string.single_stream_playlist_name_label),
                imeAction = ImeAction.Next,
                error = if (state.saveError == SingleStreamSaveError.NAME_REQUIRED) {
                    stringResource(R.string.single_stream_error_name_required)
                } else null,
                modifier = Modifier.focusRequester(firstFieldFocus)
            )
        }
        SingleStreamTextField(
            value = state.streamName,
            onValueChange = viewModel::onStreamNameChange,
            label = stringResource(R.string.single_stream_stream_name_label),
            imeAction = ImeAction.Done,
            onIme = viewModel::onSave,
            // Down from the last field goes to Save, the primary action, not to Back on its start side. Handled as a
            // key, because a focusProperties redirect does not reach the inner field that has focus while typing.
            modifier = (if (state.isNewPlaylist) Modifier else Modifier.focusRequester(firstFieldFocus))
                .focusDownTo(saveFocus)
        )
        Text(
            text = state.url.trim(),
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
            color = TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        when (state.saveError) {
            SingleStreamSaveError.DUPLICATE -> ErrorMessage(stringResource(R.string.single_stream_error_duplicate))
            SingleStreamSaveError.FAILED -> ErrorMessage(stringResource(R.string.single_stream_error_save_failed))
            SingleStreamSaveError.NAME_REQUIRED, null -> Unit
        }
        if (state.saving) {
            Text(
                text = stringResource(R.string.single_stream_saving),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun RecentRow(
    entry: ManagedPlaylistEntry,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val title = entry.name.ifBlank { ManagedPlaylists.hostOf(entry.url) }
    val removeDescription = stringResource(R.string.single_stream_recent_remove, title)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        ChoiceRow(
            title = title,
            subtitle = entry.url,
            onClick = onSelect,
            modifier = Modifier.weight(1f)
        )
        TvIconButton(
            onClick = onRemove,
            modifier = Modifier.semantics { contentDescription = removeDescription }
        ) {
            Icon(Icons.Default.Close, contentDescription = null)
        }
    }
}

/** A full-width list row with the shared selectable treatment: no rest stroke, ring and tonal fill on focus. */
@Composable
internal fun ChoiceRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: (@Composable (androidx.compose.ui.graphics.Color) -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val requester = remember { FocusRequester() }
    val rowShape = RoundedCornerShape(spacing.xxs)
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(requester)
            .mouseClickable(focusRequester = requester, onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(rowShape),
        colors = selectableSurfaceColors(selected = false),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = selectableFocusBorder(rowShape)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon?.invoke(OnBackground)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        // TextSecondary in every state: TextTertiary drops below 4.5:1 on the dialog's tinted top.
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun ErrorMessage(text: String) {
    val spacing = LocalAppSpacing.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
        // Icon plus text, never color alone (rule 10).
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = BrowseColors.current.live,
            modifier = Modifier.size(spacing.md + spacing.xxs)
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = OnBackground)
    }
}

/**
 * Cookie, Origin and any other request headers under Advanced. [invalid] marks a Cookie or Origin
 * value that cannot be sent; [otherInvalid] a malformed Other headers list.
 */
@Composable
internal fun ExtraHeaderFields(
    fields: HeaderFields,
    onChange: ((HeaderFields) -> HeaderFields) -> Unit,
    invalid: Boolean,
    otherInvalid: Boolean,
) {
    val headerError = if (invalid) stringResource(R.string.single_stream_header_error) else null
    LtrTextField(
        value = fields.cookie,
        onValueChange = { value -> onChange { it.copy(cookie = value) } },
        label = stringResource(R.string.single_stream_cookie_label),
        imeAction = ImeAction.Next,
        error = headerError.takeIf { !fields.cookieValid }
    )
    LtrTextField(
        value = fields.origin,
        onValueChange = { value -> onChange { it.copy(origin = value) } },
        label = stringResource(R.string.single_stream_origin_label),
        keyboardType = KeyboardType.Uri,
        imeAction = ImeAction.Next,
        error = headerError.takeIf { !fields.originValid }
    )
    LtrTextField(
        value = fields.other,
        onValueChange = { value -> onChange { it.copy(other = value) } },
        label = stringResource(R.string.single_stream_other_headers_label),
        placeholder = stringResource(R.string.single_stream_other_headers_placeholder),
        imeAction = ImeAction.Next,
        error = if (otherInvalid) stringResource(R.string.single_stream_other_headers_error) else null
    )
}

/**
 * DRM under Advanced: a scheme chip row (None first) and, once a scheme is chosen, the license
 * field. The selected chip shows a check, so selection never relies on color alone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DrmFields(
    scheme: DrmScheme?,
    license: String,
    onSchemeChange: (DrmScheme?) -> Unit,
    onLicenseChange: (String) -> Unit,
    invalid: Boolean,
) {
    val spacing = LocalAppSpacing.current
    Text(
        text = stringResource(R.string.single_stream_drm_label),
        style = MaterialTheme.typography.titleSmall,
        color = TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    // Wraps for long translations of "None"; the gap is wider than the focus ring's outset.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
        modifier = Modifier.focusGroup()
    ) {
        val options = listOf<Pair<DrmScheme?, Int>>(
            null to R.string.single_stream_drm_none,
            DrmScheme.CLEARKEY to R.string.single_stream_drm_clearkey,
            DrmScheme.WIDEVINE to R.string.single_stream_drm_widevine,
            DrmScheme.PLAYREADY to R.string.single_stream_drm_playready
        )
        options.forEach { (option, label) ->
            AppFilterChip(
                label = stringResource(label),
                selected = scheme == option,
                onClick = { onSchemeChange(option) }
            )
        }
    }
    if (scheme != null) {
        LtrTextField(
            value = license,
            onValueChange = onLicenseChange,
            label = stringResource(
                if (scheme == DrmScheme.CLEARKEY) R.string.single_stream_drm_keys_label
                else R.string.single_stream_drm_license_label
            ),
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
            error = if (invalid) stringResource(R.string.single_stream_drm_error) else null
        )
    }
}

/** URL and header fields: content is always left-to-right, even in RTL locales. */
@Composable
internal fun LtrTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
    onIme: (() -> Unit)? = null,
    autoActivate: Boolean = false,
    error: String? = null,
) = SingleStreamTextField(
    value = value,
    onValueChange = onValueChange,
    label = label,
    modifier = modifier,
    placeholder = placeholder,
    keyboardType = keyboardType,
    imeAction = imeAction,
    onIme = onIme,
    autoActivate = autoActivate,
    error = error,
    forceLtr = true
)

@Composable
internal fun SingleStreamTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
    onIme: (() -> Unit)? = null,
    autoActivate: Boolean = false,
    error: String? = null,
    forceLtr: Boolean = false,
) {
    val baseStyle = MaterialTheme.typography.bodyLarge
    TvOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        autoActivate = autoActivate,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        textStyle = if (forceLtr) baseStyle.copy(textDirection = TextDirection.Ltr) else baseStyle,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message, style = MaterialTheme.typography.bodySmall) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onAny = { onIme?.invoke() }),
        colors = { containerFocused -> tvOutlinedFieldColors(containerFocused) }
    )
}

private const val PRIMARY_FOCUS_ATTEMPTS = 20
private const val PRIMARY_FOCUS_RETRY_MS = 50L
