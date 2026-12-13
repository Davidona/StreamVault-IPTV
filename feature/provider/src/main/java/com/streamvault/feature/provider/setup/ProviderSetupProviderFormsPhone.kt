package com.streamvault.feature.provider.setup

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.design.MoreContentFadeHeight
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import com.streamvault.core.ui.components.phone.PhoneScrollColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerProtocolPreference
import com.streamvault.feature.provider.R

/**
 * The form of the provider setup screen on a phone: the same fields as the television panel, in one scrolling column
 * of at most [ProviderPhoneContentMaxWidth], centred. It has no panel frame, no "Add from phone" card (the phone is
 * the device that card pairs with) and no inline primary button: the primary action is pinned below this area by
 * [ProviderSetupPhoneLayout]. The keyboard inset is applied once by that layout, not here. Validation errors stay at
 * the end of the column, just above the pinned bar, and the column scrolls to them when one appears.
 */
private const val ScrollToEndDistancePx = 100_000f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProviderFormPhoneBody(
    sourceType: SourceType,
    isTelevisionDevice: Boolean,
    firstFieldFocusRequester: FocusRequester,
    uiState: ProviderSetupState,
    name: String,
    onNameChange: (String) -> Unit,
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    m3uUrl: String,
    onM3uUrlChange: (String) -> Unit,
    stalkerMacAddress: String,
    onStalkerMacAddressChange: (String) -> Unit,
    stalkerAuthMode: StalkerAuthMode,
    fileImportError: String?,
    onFilePick: () -> Unit,
    onRepairStalker: () -> Unit,
    quickConnectCode: String,
    onQuickConnectRequest: () -> Unit,
    onSelectStalkerProtocolPreference: (StalkerProtocolPreference) -> Unit,
    onSelectStalkerProfile: (String) -> Unit,
    options: ProviderAdvancedOptions,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val listState = rememberLazyListState()

    // A different source is a different form: start at its first field.
    LaunchedEffect(sourceType) { listState.scrollToItem(0) }

    // The pinned button sits outside this column, so a failure shown at the end of the form may be off screen.
    LaunchedEffect(uiState.validationError, uiState.error, uiState.stalkerTransportChallenge) {
        val hasError = uiState.validationError != null ||
            uiState.error != null ||
            uiState.stalkerTransportChallenge != null
        if (hasError) {
            // Wait for the error text to be measured so the scroll range includes it.
            withFrameNanos { }
            // The form is one list item, so "the end" is a scroll distance no form reaches.
            listState.animateScrollBy(ScrollToEndDistancePx)
        }
    }

    // On its side with the keyboard open the form shows about one field: no fade, so that field is fully visible.
    val oneFieldViewport = currentAppLayout() == AppLayout.PhoneLandscape && WindowInsets.isImeVisible
    PhoneScrollColumn(
        modifier = modifier,
        state = listState,
        fadeHeight = if (oneFieldViewport) 0.dp else MoreContentFadeHeight,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ProviderPhoneContentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = spacing.screenGutter, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            ProviderTextField(
                modifier = Modifier.focusRequester(firstFieldFocusRequester),
                value = name,
                onValueChange = onNameChange,
                placeholder = stringResource(R.string.setup_name_hint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
            )

            when (sourceType) {
                SourceType.XTREAM -> XtreamProviderForm(
                    uiState = uiState,
                    isTelevisionDevice = isTelevisionDevice,
                    serverUrl = serverUrl,
                    onServerUrlChange = onServerUrlChange,
                    username = username,
                    onUsernameChange = onUsernameChange,
                    password = password,
                    onPasswordChange = onPasswordChange,
                    options = options,
                    onLogin = {},
                    showPrimaryAction = false
                )
                SourceType.STALKER -> StalkerProviderForm(
                    uiState = uiState,
                    isTelevisionDevice = isTelevisionDevice,
                    serverUrl = serverUrl,
                    onServerUrlChange = onServerUrlChange,
                    stalkerMacAddress = stalkerMacAddress,
                    onStalkerMacAddressChange = onStalkerMacAddressChange,
                    stalkerAuthMode = stalkerAuthMode,
                    options = options,
                    onLogin = {},
                    onRepair = onRepairStalker,
                    onSelectProtocol = onSelectStalkerProtocolPreference,
                    onSelectProfile = onSelectStalkerProfile,
                    showPrimaryAction = false
                )
                SourceType.M3U_URL, SourceType.M3U_FILE -> M3uProviderForm(
                    uiState = uiState,
                    m3uUrl = m3uUrl,
                    onM3uUrlChange = onM3uUrlChange,
                    fileImportError = fileImportError,
                    isFile = sourceType == SourceType.M3U_FILE,
                    onFilePick = onFilePick,
                    options = options,
                    onAdd = {},
                    showPrimaryAction = false
                )
                SourceType.JELLYFIN -> JellyfinProviderSetupForm(
                    uiState = uiState,
                    serverUrl = serverUrl,
                    onServerUrlChange = onServerUrlChange,
                    username = username,
                    onUsernameChange = onUsernameChange,
                    password = password,
                    onPasswordChange = onPasswordChange,
                    quickConnectCode = quickConnectCode,
                    onQuickConnectRequest = onQuickConnectRequest,
                    onLogin = {},
                    showPrimaryAction = false
                )
            }
        }
    }
}
