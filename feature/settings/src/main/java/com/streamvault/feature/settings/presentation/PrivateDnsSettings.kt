package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.AppColors
import com.streamvault.domain.network.PrivateDnsController
import com.streamvault.domain.network.PrivateDnsEndpoints
import com.streamvault.domain.network.PrivateDnsMode
import com.streamvault.domain.network.PrivateDnsPreset
import com.streamvault.domain.network.PrivateDnsSettings
import com.streamvault.domain.network.PrivateDnsTestOutcome
import com.streamvault.domain.network.PrivateDnsTestResult
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import com.streamvault.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The choices shown on the page, in order. */
internal sealed interface PrivateDnsOption {
    data object Device : PrivateDnsOption
    data class Preset(val preset: PrivateDnsPreset) : PrivateDnsOption
    data object CustomDoh : PrivateDnsOption
    data object CustomDot : PrivateDnsOption

    companion object {
        val all: List<PrivateDnsOption> =
            listOf(Device) + PrivateDnsPreset.entries.map(::Preset) + listOf(CustomDoh, CustomDot)

        fun selectedIn(settings: PrivateDnsSettings): PrivateDnsOption = when (settings.mode) {
            PrivateDnsMode.SYSTEM_OS -> Device
            PrivateDnsMode.CUSTOM_DOT -> CustomDot
            PrivateDnsMode.CUSTOM_DOH -> PrivateDnsPreset.matchingDohUrl(settings.customDohUrl)?.let(::Preset) ?: CustomDoh
        }
    }
}

internal sealed interface PrivateDnsTestState {
    data object Idle : PrivateDnsTestState
    data object Running : PrivateDnsTestState
    data class Done(val result: PrivateDnsTestResult) : PrivateDnsTestState
}

@HiltViewModel
class PrivateDnsSettingsViewModel @Inject constructor(
    private val controller: PrivateDnsController
) : ViewModel() {
    val settings = controller.settings
    val systemSnapshot = controller.systemSnapshot
    private val _testState = MutableStateFlow<PrivateDnsTestState>(PrivateDnsTestState.Idle)
    internal val testState = _testState.asStateFlow()
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed = _saveFailed.asStateFlow()

    init {
        // Shows Android's Private DNS while the page is open; routing never depends on it.
        controller.startMonitoring()
    }

    internal fun select(option: PrivateDnsOption) = when (option) {
        PrivateDnsOption.Device -> save { it.copy(mode = PrivateDnsMode.SYSTEM_OS) }
        is PrivateDnsOption.Preset -> save { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = option.preset.dohUrl) }
        // Custom options are saved from their dialog.
        PrivateDnsOption.CustomDoh, PrivateDnsOption.CustomDot -> Unit
    }

    fun saveCustomDoh(url: String) = save { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = url.trim()) }

    fun saveCustomDot(hostname: String) =
        save { it.copy(mode = PrivateDnsMode.CUSTOM_DOT, customHostname = hostname.trim().trimEnd('.')) }

    fun setStrict(enabled: Boolean) = save { it.copy(strictFailClosed = enabled) }

    fun test() {
        if (_testState.value == PrivateDnsTestState.Running) return
        _testState.value = PrivateDnsTestState.Running
        viewModelScope.launch {
            _testState.value = PrivateDnsTestState.Done(controller.test(controller.settings.value))
        }
    }

    private fun save(transform: (PrivateDnsSettings) -> PrivateDnsSettings) {
        _testState.value = PrivateDnsTestState.Idle
        viewModelScope.launch {
            try {
                controller.updateSettings(transform)
                _saveFailed.value = false
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                _saveFailed.value = true
            }
        }
    }

    override fun onCleared() {
        controller.stopMonitoring()
    }
}

@Composable
internal fun PrivateDnsSettingsPage(
    modifier: Modifier = Modifier,
    viewModel: PrivateDnsSettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snapshot by viewModel.systemSnapshot.collectAsStateWithLifecycle()
    val testState by viewModel.testState.collectAsStateWithLifecycle()
    val saveFailed by viewModel.saveFailed.collectAsStateWithLifecycle()
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val selected = PrivateDnsOption.selectedIn(settings)
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // "doh" or "dot"
    // Initial focus is owned by SettingsContentPane (page header, then Down to the first option),
    // like every other settings page. A second request here raced it and landed on a random row.

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)) {
        Text(
            text = stringResource(R.string.private_dns_help),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondaryText,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().settingsDetailPanel()
                .padding(horizontal = SettingsDesignTokens.space16, vertical = SettingsDesignTokens.space12)
        )
        SettingsRow(stringResource(R.string.private_dns_device_status), deviceStatusLabel(snapshot))
        if (saveFailed) SettingsRow(stringResource(R.string.private_dns_title), stringResource(R.string.private_dns_save_failed))

        PrivateDnsOption.all.forEach { option ->
            val summary = optionSummary(option, settings)
            ClickableSettingsRow(
                label = optionLabel(option),
                value = if (option == selected) stringResource(R.string.private_dns_selected_value, summary) else summary,
                onClick = {
                    when (option) {
                        PrivateDnsOption.CustomDoh -> editing = "doh"
                        PrivateDnsOption.CustomDot -> editing = "dot"
                        else -> viewModel.select(option)
                    }
                }
            )
        }

        val customActive = settings.mode != PrivateDnsMode.SYSTEM_OS
        SwitchSettingsRow(
            label = stringResource(R.string.private_dns_strict),
            value = stringResource(if (customActive) R.string.private_dns_strict_summary else R.string.private_dns_strict_unavailable),
            checked = settings.strictFailClosed && customActive,
            onCheckedChange = viewModel::setStrict,
            enabled = customActive
        )
        ClickableSettingsRow(
            label = stringResource(R.string.private_dns_test),
            value = testLabel(testState),
            onClick = viewModel::test,
            enabled = testState != PrivateDnsTestState.Running
        )
    }

    when (editing) {
        "doh" -> PrivateDnsAddressDialog(
            title = stringResource(R.string.private_dns_option_custom_doh),
            subtitle = stringResource(R.string.private_dns_doh_dialog_subtitle),
            placeholder = stringResource(R.string.private_dns_doh_placeholder),
            initialValue = settings.customDohUrl.takeIf { PrivateDnsPreset.matchingDohUrl(it) == null }.orEmpty(),
            keyboardType = KeyboardType.Uri,
            isValid = PrivateDnsEndpoints::isValidDohUrl,
            invalidMessage = stringResource(R.string.private_dns_invalid_doh),
            suggestion = null,
            onDismiss = { editing = null },
            onSave = { value -> viewModel.saveCustomDoh(value); editing = null }
        )
        "dot" -> PrivateDnsAddressDialog(
            title = stringResource(R.string.private_dns_option_custom_dot),
            subtitle = stringResource(R.string.private_dns_dot_dialog_subtitle),
            placeholder = stringResource(R.string.private_dns_dot_placeholder),
            initialValue = settings.customHostname,
            keyboardType = KeyboardType.Uri,
            isValid = PrivateDnsEndpoints::isValidHostname,
            invalidMessage = stringResource(R.string.private_dns_invalid_dot),
            suggestion = snapshot.hostname?.takeIf(PrivateDnsEndpoints::isValidHostname),
            onDismiss = { editing = null },
            onSave = { value -> viewModel.saveCustomDot(value); editing = null }
        )
    }
}

@Composable
private fun PrivateDnsAddressDialog(
    title: String,
    subtitle: String,
    placeholder: String,
    initialValue: String,
    keyboardType: KeyboardType,
    isValid: (String) -> Boolean,
    invalidMessage: String,
    suggestion: String?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by rememberSaveable { mutableStateOf(initialValue) }
    val valid = isValid(value)
    // Decided once, when the dialog opens: re-deciding on every keystroke would pull focus to
    // Save the moment a half-typed address becomes valid.
    val openedValid = rememberSaveable { isValid(initialValue) }
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val fieldFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    PremiumDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        widthFraction = 0.5f,
        // Rule 17: the primary takes focus when it can act; otherwise the field that unlocks it.
        initialBodyFocusRequester = if (openedValid) null else fieldFocus,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)) {
                Text(
                    text = stringResource(R.string.private_dns_address_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primaryText
                )
                EpgSourceTextField(
                    value = value,
                    onValueChange = { value = it.take(512) },
                    placeholder = placeholder,
                    keyboardType = keyboardType,
                    modifier = Modifier.focusRequester(fieldFocus)
                )
                if (value.isNotBlank() && !valid) {
                    // Error state is stated in text, not by color alone (rule 10).
                    Text(
                        text = invalidMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primaryText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (suggestion != null && suggestion != value.trim()) {
                    ClickableSettingsRow(
                        label = stringResource(R.string.private_dns_use_device_hostname, suggestion),
                        value = "",
                        onClick = { value = suggestion }
                    )
                }
            }
        },
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12, Alignment.End)
            ) {
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_cancel),
                    onClick = onDismiss
                )
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_save),
                    onClick = { if (valid) onSave(value) },
                    enabled = valid,
                    emphasized = true,
                    modifier = Modifier.focusRequester(saveFocus)
                )
            }
        }
    )
    if (openedValid) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { saveFocus.requestFocus() }
        }
    }
}

@Composable
private fun deviceStatusLabel(snapshot: SystemPrivateDnsSnapshot): String = when {
    !snapshot.hostname.isNullOrBlank() -> snapshot.hostname.orEmpty()
    snapshot.modeRaw == "off" -> stringResource(R.string.private_dns_device_off)
    snapshot.modeRaw == "opportunistic" || snapshot.isActive -> stringResource(R.string.private_dns_device_automatic)
    else -> stringResource(R.string.private_dns_device_unknown)
}

@Composable
private fun optionLabel(option: PrivateDnsOption): String = when (option) {
    PrivateDnsOption.Device -> stringResource(R.string.private_dns_option_device)
    PrivateDnsOption.CustomDoh -> stringResource(R.string.private_dns_option_custom_doh)
    PrivateDnsOption.CustomDot -> stringResource(R.string.private_dns_option_custom_dot)
    is PrivateDnsOption.Preset -> stringResource(
        when (option.preset) {
            PrivateDnsPreset.CLOUDFLARE -> R.string.private_dns_preset_cloudflare
            PrivateDnsPreset.GOOGLE -> R.string.private_dns_preset_google
            PrivateDnsPreset.QUAD9 -> R.string.private_dns_preset_quad9
            PrivateDnsPreset.ADGUARD -> R.string.private_dns_preset_adguard
        }
    )
}

@Composable
private fun optionSummary(option: PrivateDnsOption, settings: PrivateDnsSettings): String = when (option) {
    PrivateDnsOption.Device -> stringResource(R.string.private_dns_option_device_summary)
    is PrivateDnsOption.Preset -> stringResource(R.string.private_dns_option_preset_summary)
    PrivateDnsOption.CustomDoh -> settings.customDohUrl.takeIf {
        it.isNotBlank() && PrivateDnsPreset.matchingDohUrl(it) == null
    } ?: stringResource(R.string.private_dns_not_set)
    PrivateDnsOption.CustomDot -> settings.customHostname.ifBlank { stringResource(R.string.private_dns_not_set) }
}

@Composable
private fun testLabel(state: PrivateDnsTestState): String = when (state) {
    PrivateDnsTestState.Idle -> stringResource(R.string.private_dns_test_idle)
    PrivateDnsTestState.Running -> stringResource(R.string.private_dns_test_running)
    is PrivateDnsTestState.Done -> when (state.result.outcome) {
        PrivateDnsTestOutcome.WORKING -> stringResource(R.string.private_dns_test_working, state.result.elapsedMs.toInt())
        PrivateDnsTestOutcome.UNREACHABLE -> stringResource(R.string.private_dns_test_unreachable)
        PrivateDnsTestOutcome.INVALID_ENDPOINT -> stringResource(R.string.private_dns_test_invalid)
    }
}
