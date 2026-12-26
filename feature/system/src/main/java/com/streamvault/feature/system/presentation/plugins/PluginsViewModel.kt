package com.streamvault.feature.system.presentation.plugins

import android.util.Log
import com.streamvault.domain.util.runSuspendCatching
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.feature.system.R
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.PluginActionResult
import com.streamvault.feature.system.api.PluginConfigurationAction
import com.streamvault.feature.system.api.PluginConfigurationField
import com.streamvault.feature.system.api.PluginConfigurationSchema
import com.streamvault.feature.system.api.StreamVaultPluginOwner
import com.streamvault.feature.system.api.owner
import com.streamvault.feature.system.api.SystemPluginManagementPort
import com.streamvault.domain.model.Result
import com.streamvault.domain.provider.ProviderSource
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class PluginsUiState(
    val plugins: List<InstalledStreamVaultPlugin> = emptyList(),
    val providerSources: List<ProviderSource> = emptyList(),
    val installUrl: String = "",
    val isLoading: Boolean = false,
    val isInstalling: Boolean = false,
    val isConfigurationLoading: Boolean = false,
    val activePluginOwner: StreamVaultPluginOwner? = null,
    val configuration: ActivePluginConfiguration? = null,
    val syncProgress: String? = null,
    val userMessage: String? = null
)

data class ActivePluginConfiguration(
    val plugin: InstalledStreamVaultPlugin,
    val schema: PluginConfigurationSchema,
    val values: JsonObject,
    val draftValues: Map<String, String>,
    val validationErrors: Map<String, String> = emptyMap(),
    val isSaving: Boolean = false,
    val runningActionId: String? = null
) {
    val isDirty: Boolean
        get() = draftValues != schema.toDraftValues(values)
}

@HiltViewModel
class PluginsViewModel @Inject constructor(
    private val pluginManagement: SystemPluginManagementPort,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    private val _uiState = MutableStateFlow(PluginsUiState(isLoading = true))
    val uiState: StateFlow<PluginsUiState> = _uiState.asStateFlow()

    init {
        refreshPlugins()
    }

    fun updateInstallUrl(value: String) {
        _uiState.update { it.copy(installUrl = value) }
    }

    fun refreshPlugins() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, syncProgress = null) }
            val result = runSuspendCatching { pluginManagement.discoverPlugins() }
            val sources = runSuspendCatching { pluginManagement.providerSources() }
            val failure = result.exceptionOrNull() ?: sources.exceptionOrNull()
            failure?.let { error ->
                runCatching { Log.w("PluginsViewModel", "Plugin check failed: ${error.javaClass.simpleName}") }
            }
            _uiState.update { state ->
                state.copy(
                    plugins = result.getOrDefault(emptyList()),
                    providerSources = sources.getOrElse { state.providerSources },
                    isLoading = false,
                    configuration = state.configuration?.let { configuration ->
                        val refreshedPlugin = result.getOrDefault(emptyList())
                            .firstOrNull { plugin -> plugin.owner == configuration.plugin.owner }
                            ?: configuration.plugin
                        configuration.copy(plugin = refreshedPlugin)
                    },
                    // Keep the message from the action that triggered this refresh (e.g. an install
                    // error); a successful refresh must not wipe it.
                    userMessage = failure?.let { appContext.getString(R.string.plugins_load_failed) }
                        ?: state.userMessage
                )
            }
        }
    }

    fun installFromUrl() {
        val url = _uiState.value.installUrl.trim()
        if (url.isBlank()) {
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.plugins_enter_apk_url)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isInstalling = true, userMessage = appContext.getString(R.string.plugins_preparing_installer)) }
            val result = pluginManagement.installApkFromUrl(url)
            _uiState.update {
                it.copy(
                    isInstalling = false,
                    userMessage = result.messageOr(appContext.getString(R.string.plugins_installer_opened))
                )
            }
            refreshPlugins()
        }
    }

    fun installFromLocalUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isInstalling = true, userMessage = appContext.getString(R.string.plugins_preparing_apk)) }
            val result = pluginManagement.installApkFromUri(uri)
            _uiState.update {
                it.copy(
                    isInstalling = false,
                    userMessage = result.messageOr(appContext.getString(R.string.plugins_installer_opened))
                )
            }
            refreshPlugins()
        }
    }

    fun setPluginEnabled(plugin: InstalledStreamVaultPlugin, enabled: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activePluginOwner = plugin.owner,
                    syncProgress = if (enabled) appContext.getString(R.string.plugins_activating, plugin.displayName) else appContext.getString(R.string.plugins_deactivating, plugin.displayName),
                    userMessage = null
                )
            }
            val result = pluginManagement.setPluginEnabled(plugin, enabled) { progress ->
                _uiState.update { it.copy(syncProgress = progress) }
            }
            val refreshed = runSuspendCatching { pluginManagement.discoverPlugins() }.getOrDefault(_uiState.value.plugins)
            val refreshedSources = runSuspendCatching { pluginManagement.providerSources() }
                .getOrDefault(_uiState.value.providerSources)
            _uiState.update {
                it.copy(
                    plugins = refreshed,
                    providerSources = refreshedSources,
                    activePluginOwner = null,
                    syncProgress = null,
                    userMessage = result.message
                )
            }
        }
    }

    fun openPluginConfiguration(plugin: InstalledStreamVaultPlugin) {
        if (plugin.manifest.usesActivityConfiguration || !plugin.manifest.supportsHostRenderedConfiguration) {
            val result = pluginManagement.openPluginConfiguration(plugin)
            _uiState.update { it.copy(userMessage = result.message) }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isConfigurationLoading = true,
                    activePluginOwner = plugin.owner,
                    userMessage = null
                )
            }
            when (val result = pluginManagement.loadPluginConfiguration(plugin)) {
                is Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isConfigurationLoading = false,
                            activePluginOwner = null,
                            userMessage = result.message
                        )
                    }
                }
                Result.Loading -> Unit
                is Result.Success -> {
                    val snapshot = result.data
                    _uiState.update {
                        it.copy(
                            isConfigurationLoading = false,
                            activePluginOwner = null,
                            configuration = ActivePluginConfiguration(
                                plugin = snapshot.plugin,
                                schema = snapshot.schema,
                                values = snapshot.values,
                                draftValues = snapshot.schema.toDraftValues(snapshot.values)
                            )
                        )
                    }
                }
            }
        }
    }

    fun closePluginConfiguration() {
        _uiState.update { it.copy(configuration = null, isConfigurationLoading = false) }
    }

    fun updateConfigurationValue(key: String, value: String) {
        _uiState.update { state ->
            val configuration = state.configuration ?: return@update state
            state.copy(
                configuration = configuration.copy(
                    draftValues = configuration.draftValues + (key to value),
                    validationErrors = configuration.validationErrors - key
                )
            )
        }
    }

    fun savePluginConfiguration() {
        val configuration = _uiState.value.configuration ?: return
        if (!checkDraft(configuration)) return

        viewModelScope.launch {
            val result = saveDraft(configuration)
            _uiState.update { it.copy(userMessage = result.message) }
        }
    }

    /** False, with the fields marked, when the draft cannot be saved. */
    private fun checkDraft(configuration: ActivePluginConfiguration): Boolean {
        val validationErrors = configuration.schema.validate(
            configuration.draftValues,
            requiredMessage = { label -> appContext.getString(R.string.plugins_field_required, label) },
            rangeMessage = { range -> appContext.getString(R.string.plugins_field_out_of_range, range) }
        )
        if (validationErrors.isEmpty()) return true
        _uiState.update {
            it.copy(
                configuration = configuration.copy(validationErrors = validationErrors),
                userMessage = appContext.getString(R.string.plugins_review_settings)
            )
        }
        return false
    }

    private suspend fun saveDraft(configuration: ActivePluginConfiguration): PluginActionResult {
        _uiState.updateConfiguration { it.copy(isSaving = true, validationErrors = emptyMap()) }
        val valuesJson = configuration.schema.toValuesJson(configuration.draftValues).toString()
        val result = pluginManagement.savePluginConfiguration(configuration.plugin, valuesJson)
        val refreshedValues = if (result.success) {
            pluginManagement.loadPluginConfigurationValues(configuration.plugin).getOrNull()
        } else {
            null
        }
        _uiState.updateConfiguration { current ->
            val values = refreshedValues ?: current.values
            current.copy(
                values = values,
                draftValues = if (refreshedValues != null) current.schema.toDraftValues(values) else current.draftValues,
                isSaving = false
            )
        }
        return result
    }

    fun refreshPluginConfiguration() {
        val configuration = _uiState.value.configuration ?: return
        viewModelScope.launch {
            _uiState.updateConfiguration { it.copy(isSaving = true, validationErrors = emptyMap()) }
            when (val result = pluginManagement.loadPluginConfiguration(configuration.plugin)) {
                is Result.Error -> {
                    _uiState.updateConfiguration { it.copy(isSaving = false) }
                    _uiState.update { it.copy(userMessage = result.message) }
                }
                Result.Loading -> Unit
                is Result.Success -> {
                    _uiState.update {
                        it.copy(
                            configuration = ActivePluginConfiguration(
                                plugin = result.data.plugin,
                                schema = result.data.schema,
                                values = result.data.values,
                                draftValues = result.data.schema.toDraftValues(result.data.values)
                            )
                        )
                    }
                }
            }
        }
    }

    fun runConfigurationAction(action: PluginConfigurationAction) {
        val configuration = _uiState.value.configuration ?: return
        val saveFirst = configuration.isDirty
        if (saveFirst && !checkDraft(configuration)) return
        viewModelScope.launch {
            _uiState.updateConfiguration { it.copy(runningActionId = action.id) }
            // The plugin runs the action with its saved values, so what was typed is saved first.
            if (saveFirst) {
                val saved = saveDraft(configuration)
                if (!saved.success) {
                    _uiState.updateConfiguration { it.copy(runningActionId = null) }
                    _uiState.update { it.copy(userMessage = saved.message) }
                    return@launch
                }
            }
            val result = pluginManagement.runPluginConfigurationAction(configuration.plugin, action.id)
            if (result.success && action.refreshAfterRun) {
                pluginManagement.loadPluginConfiguration(configuration.plugin).getOrNull()?.let { snapshot ->
                    _uiState.updateConfiguration { current ->
                        // Keep what was typed while the action ran.
                        val stored = current.schema.toDraftValues(current.values)
                        val typed = current.draftValues.filter { (key, value) -> stored[key] != value }
                        ActivePluginConfiguration(
                            plugin = snapshot.plugin,
                            schema = snapshot.schema,
                            values = snapshot.values,
                            draftValues = snapshot.schema.toDraftValues(snapshot.values) + typed
                        )
                    }
                }
            }
            _uiState.updateConfiguration { it.copy(runningActionId = null) }
            _uiState.update { it.copy(userMessage = result.message) }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }

    private fun Result<Unit>.messageOr(successMessage: String): String = when (this) {
        is Result.Error -> message
        Result.Loading -> appContext.getString(R.string.plugins_operation_running)
        is Result.Success -> successMessage
    }
}

private fun MutableStateFlow<PluginsUiState>.updateConfiguration(
    transform: (ActivePluginConfiguration) -> ActivePluginConfiguration
) {
    update { state ->
        val configuration = state.configuration ?: return@update state
        state.copy(configuration = transform(configuration))
    }
}

private fun PluginConfigurationSchema.fields(): List<PluginConfigurationField> =
    sections.flatMap { it.fields }

private fun PluginConfigurationSchema.toDraftValues(values: JsonObject): Map<String, String> =
    fields().associate { field ->
        field.key to (values[field.key] ?: field.defaultValue).toUiString()
    }

private fun PluginConfigurationSchema.validate(
    draftValues: Map<String, String>,
    requiredMessage: (label: String) -> String,
    rangeMessage: (range: String) -> String
): Map<String, String> =
    fields()
        .filter { !it.readOnly && it.type != PluginConfigurationField.TYPE_INFO }
        .mapNotNull { field ->
            val value = draftValues[field.key].orEmpty()
            when {
                value.isBlank() -> if (field.required) field.key to requiredMessage(field.label) else null
                field.isOutOfRange(value) -> field.key to rangeMessage(field.rangeText())
                else -> null
            }
        }
        .toMap()

private fun PluginConfigurationField.isOutOfRange(value: String): Boolean {
    if (type != PluginConfigurationField.TYPE_NUMBER || (min == null && max == null)) return false
    val number = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: return true
    return (min != null && number < min) || (max != null && number > max)
}

/** The bounds in digits and signs only, kept left to right inside right-to-left text. */
private fun PluginConfigurationField.rangeText(): String {
    fun Double.text(): String = java.math.BigDecimal.valueOf(this).stripTrailingZeros().toPlainString()
    val bounds = when {
        min == null -> "\u2264 ${max?.text()}"
        max == null -> "\u2265 ${min.text()}"
        else -> "${min.text()} \u2013 ${max.text()}"
    }
    return "\u2066$bounds\u2069"
}

private fun PluginConfigurationSchema.toValuesJson(draftValues: Map<String, String>): JsonObject =
    buildJsonObject {
        fields()
            .filter { !it.readOnly && it.type != PluginConfigurationField.TYPE_INFO }
            .forEach { field ->
                val value = draftValues[field.key].orEmpty()
                when (field.type) {
                    PluginConfigurationField.TYPE_BOOLEAN -> put(field.key, value.equals("true", ignoreCase = true))
                    PluginConfigurationField.TYPE_NUMBER -> {
                        val longValue = value.toLongOrNull()
                        val doubleValue = value.toDoubleOrNull()
                        when {
                            longValue != null -> put(field.key, longValue)
                            doubleValue != null -> put(field.key, doubleValue)
                            else -> put(field.key, value)
                        }
                    }
                    else -> put(field.key, value)
                }
            }
    }

private fun JsonElement?.toUiString(): String {
    val primitive = this as? JsonPrimitive ?: return ""
    return primitive.booleanOrNull?.toString()
        ?: primitive.longOrNull?.toString()
        ?: primitive.doubleOrNull?.toString()
        ?: primitive.contentOrNull.orEmpty()
}
