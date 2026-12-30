package com.streamvault.app.plugins

import androidx.annotation.StringRes
import android.util.Log
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.streamvault.app.BuildConfig
import com.streamvault.app.R
import com.streamvault.torrent.TorrentHold
import com.streamvault.torrent.TorrentPlaybackService
import com.streamvault.domain.manager.TorrentStorageFullException
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.app.tvinput.TvInputChannelSyncManager
import com.streamvault.data.local.dao.PluginProviderOwnershipDao
import com.streamvault.data.local.entity.PluginProviderOwnershipEntity
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.isCombinable
import com.streamvault.domain.provider.PluginProviderSource
import com.streamvault.domain.provider.PluginSourceIdentity
import com.streamvault.domain.provider.ProviderSource
import com.streamvault.domain.provider.ProviderSourceRegistry
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.PluginActionResult
import com.streamvault.feature.system.api.PluginConfigurationSchema
import com.streamvault.feature.system.api.PluginConfigurationSnapshot
import com.streamvault.feature.system.api.PluginDiscoveryState
import com.streamvault.feature.system.api.PluginDiscoveryStatus
import com.streamvault.feature.system.api.StreamVaultPluginComponent
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import com.streamvault.feature.system.api.StreamVaultPluginOwner
import com.streamvault.feature.system.api.owner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Singleton
class StreamVaultPluginManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val messengerClient: PluginMessengerClient,
    private val providerRepository: ProviderRepository,
    private val pluginProviderOwnershipDao: PluginProviderOwnershipDao,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val tvInputChannelSyncManager: TvInputChannelSyncManager,
    private val pluginWorkCoordinator: PluginWorkCoordinator,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) : ProviderSourceRegistry {
    private val playbackCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playbackSessions = PluginPlaybackSessions(playbackCleanupScope, ::sendStopPlayback)
    private val preparedTorrentOutputs = ConcurrentHashMap.newKeySet<String>()
    private val prefs = context.getSharedPreferences("streamvault_plugins", Context.MODE_PRIVATE)
    private val manifestStore = PluginManifestStore(prefs, json)
    private val discoveryLock = Any()
    private val pluginMutationMutex = Mutex()
    private val _discoveryStates =
        MutableStateFlow<Map<StreamVaultPluginComponent, PluginDiscoveryStatus>>(emptyMap())
    val discoveryStates: StateFlow<Map<StreamVaultPluginComponent, PluginDiscoveryStatus>> =
        _discoveryStates.asStateFlow()

    @Volatile
    private var cachedDiscovery: List<InstalledStreamVaultPlugin>? = null

    @Volatile
    private var discoveryExpiresAtMillis = 0L

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val changedPackage = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
            val installedPackage = changedPackage
                .takeIf { intent.action == Intent.ACTION_PACKAGE_ADDED || intent.action == Intent.ACTION_PACKAGE_REPLACED }
            // Package broadcasts fire for every app on the device. Do not hold the broadcast open
            // (no goAsync): reconcile can wait minutes on pluginMutationMutex and bind every
            // plugin, which would trip the broadcast ANR timeout. The registered receiver lives
            // in the running app process, and startup reconciliation remains the durable retry.
            pluginWorkCoordinator.launchReconciliation {
                if (installedPackage != null) {
                    withContext(Dispatchers.IO) { pruneStagedPluginApks(installedPackageName = installedPackage) }
                }
                val relevant = withContext(Dispatchers.IO) {
                    shouldReconcileForPackageChange(
                        resolvesPluginService = packageResolvesPluginService(changedPackage),
                        isOwnedPackage = pluginProviderOwnershipDao.getAll()
                            .any { it.packageName == changedPackage }
                    )
                }
                if (!relevant) return@launchReconciliation
                invalidateDiscovery()
                reconcilePluginProviders()
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            context.applicationContext,
            packageChangeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    suspend fun discoverPlugins(): List<InstalledStreamVaultPlugin> = withContext(Dispatchers.IO) {
        cachedDiscovery?.takeIf { System.currentTimeMillis() < discoveryExpiresAtMillis }?.let { return@withContext it }
        val resolveInfos = queryPluginServices()
        _discoveryStates.value = resolveInfos.mapNotNull(::componentOf)
            .associateWith { PluginDiscoveryStatus(PluginDiscoveryState.LOADING) }
        val plugins = supervisorScope {
            // Each service has its own bound, so one dead service cannot erase results from
            // services that already completed. Since all requests run concurrently, this is also
            // a bounded global discovery window independent of the number of installed plugins.
            val jobs = resolveInfos.map { resolveInfo ->
                async {
                    val component = componentOf(resolveInfo)
                    val attempt = withTimeoutOrNull(DISCOVERY_PLUGIN_TIMEOUT_MILLIS) {
                        runPluginCatching { resolvePlugin(resolveInfo) }
                    }
                    when {
                        attempt == null -> {
                            component?.let { key ->
                                _discoveryStates.update {
                                    it + (key to PluginDiscoveryStatus(
                                        PluginDiscoveryState.TIMED_OUT,
                                        context.getString(R.string.plugin_discovery_timeout)
                                    ))
                                }
                            }
                            metadataOnlyPlugin(
                                resolveInfo,
                                context.getString(R.string.plugin_discovery_timeout),
                                PluginDiscoveryState.TIMED_OUT
                            )
                        }
                        attempt.isFailure -> {
                            val error = attempt.exceptionOrNull()
                            component?.let { key ->
                                _discoveryStates.update {
                                    it + (key to PluginDiscoveryStatus(
                                        PluginDiscoveryState.ERROR,
                                        context.getString(R.string.plugin_error_operation_failed)
                                    ))
                                }
                            }
                            metadataOnlyPlugin(
                                resolveInfo,
                                failureText(error?.javaClass?.simpleName, R.string.plugin_error_operation_failed),
                                PluginDiscoveryState.ERROR
                            )
                        }
                        else -> attempt.getOrNull().also { plugin ->
                            if (component != null && plugin != null) {
                                _discoveryStates.update {
                                    it + (component to PluginDiscoveryStatus(
                                        plugin.discoveryState,
                                        plugin.lastMessage
                                    ))
                                }
                            }
                        }
                    }
                }
            }
            // The per-service timeout is also the global bound because all services are queried
            // concurrently. Most importantly, awaitAll preserves completed services when one
            // peer times out instead of replacing the whole result set.
            jobs.awaitAll().filterNotNull()
        }
            .sortedBy { it.displayName.lowercase() }
        migrateLegacyEnabledStates(plugins)
        plugins.map { plugin -> plugin.copy(enabled = isEnabled(plugin)) }.also { discovered ->
            synchronized(discoveryLock) {
                cachedDiscovery = discovered
                discoveryExpiresAtMillis = System.currentTimeMillis() + DISCOVERY_CACHE_TTL_MILLIS
            }
        }
    }

    /**
     * Removes only providers whose plugin app is uninstalled.
     *
     * Manifest retrieval and the service query are intentionally absent from this decision: an
     * unresponsive or disabled app, a malformed update, or a renamed service or manifest ID is not
     * proof that the user wants the provider and its favorites and history deleted.
     */
    suspend fun reconcilePluginProviders() = withContext(Dispatchers.IO) {
        pluginMutationMutex.withLock {
            val installedComponents = queryPluginServices().mapNotNull { resolveInfo ->
                componentOf(resolveInfo)
            }.toSet()
            orphanedPluginOwnerships(pluginProviderOwnershipDao.getAll(), ::isPackageInstalled)
                .forEach { ownership ->
                    if (removeOwnedProvider(ownership) == null) {
                        clearPendingMutation(
                            StreamVaultPluginOwner(
                                ownership.packageName,
                                ownership.serviceClassName,
                                ownership.manifestId
                            )
                        )
                    }
                }
            clearPendingMutationsForMissingComponents(installedComponents)

            // A mutation checkpoint is written before contacting a plugin. Replaying it here
            // closes process-death windows between remote enable/disable, provider import, and
            // ownership persistence. An enabled source with missing ownership is also repaired.
            discoverPlugins().forEach { plugin ->
                var pending = pendingMutation(plugin.owner)
                var desiredEnabled = pending ?: isEnabled(plugin)
                // The user deleted the plugin's provider: turn the plugin off, do not import again.
                if (desiredEnabled &&
                    plugin.manifest.hasCapability(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U) &&
                    isPluginProviderRemovedByUser(
                        pending = pending,
                        wasImported = prefs.getBoolean(importedKey(plugin.owner), false),
                        hasOwnership = hasAnyOwnership(plugin)
                    )
                ) {
                    prefs.edit { putBoolean(enabledKey(plugin.owner), false) }
                    if (!recordPendingMutation(plugin.owner, false)) return@forEach
                    pending = false
                    desiredEnabled = false
                }
                if (pending != null) {
                    val response = runPluginCatching {
                        sendEnabledCommand(plugin, desiredEnabled)
                    }.getOrNull() ?: return@forEach
                    if (!response.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)) {
                        clearPendingMutation(plugin.owner)
                        return@forEach
                    }
                    prefs.edit().putBoolean(enabledKey(plugin.owner), desiredEnabled).apply()
                }
                if (!plugin.manifest.supportsPluginProvider) {
                    if (pending != null) clearPendingMutation(plugin.owner)
                    return@forEach
                }
                if (desiredEnabled) {
                    if (pending != null || trackedOwnership(plugin) == null) {
                        if (syncPluginProvider(plugin, onProgress = {}) == null) {
                            prefs.edit().putBoolean(enabledKey(plugin.owner), true).apply()
                            clearPendingMutation(plugin.owner)
                        }
                    }
                } else if (pending != null) {
                    if (removePluginProvider(plugin) == null) {
                        prefs.edit().putBoolean(enabledKey(plugin.owner), false).apply()
                        clearPendingMutation(plugin.owner)
                    }
                }
            }
        }
    }

    suspend fun setPluginEnabled(
        plugin: InstalledStreamVaultPlugin,
        enabled: Boolean,
        onProgress: (String) -> Unit = {}
    ): PluginActionResult = withContext(Dispatchers.IO) {
        pluginMutationMutex.withLock mutation@{
        if (!recordPendingMutation(plugin.owner, enabled)) {
            return@mutation PluginActionResult(false, context.getString(R.string.plugin_error_operation_failed))
        }
        // Turning a plugin on asks for its provider again, also after the user deleted it.
        if (enabled) prefs.edit { remove(importedKey(plugin.owner)) }
        val response = runPluginCatching {
            sendEnabledCommand(plugin, enabled)
        }.getOrElse { error ->
            return@mutation PluginActionResult(false, failureText(error.javaClass.simpleName, R.string.plugin_error_operation_failed))
        }

        if (!response.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)) {
            clearPendingMutation(plugin.owner)
            return@mutation PluginActionResult(
                success = false,
                message = response.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                    .ifBlank { context.getString(R.string.plugin_error_operation_failed) }
            )
        }

        prefs.edit().putBoolean(enabledKey(plugin.owner), enabled).apply()
        if (enabled && plugin.manifest.supportsPluginProvider) {
            syncPluginProvider(plugin, onProgress)?.let { return@mutation it }
        } else if (!enabled) {
            removePluginProvider(plugin)?.let { return@mutation it }
        }

        clearPendingMutation(plugin.owner)
        invalidateDiscovery()
        PluginActionResult(
            success = true,
            message = response.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                .ifBlank { if (enabled) context.getString(R.string.plugin_activated) else context.getString(R.string.plugin_deactivated) }
        )
        }
    }

    suspend fun installApkFromUri(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        pruneStagedPluginApks()
        val target = pluginApkFile("local-${System.currentTimeMillis()}.apk")
        runPluginCatching {
            target.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot open selected APK" }
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }.onFailure { error ->
            return@withContext Result.error(context.getString(R.string.plugin_error_apk_unavailable), error)
        }
        launchPackageInstaller(target)
    }

    suspend fun installApkFromUrl(url: String): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedUrl = url.trim()
        if (!isHttpOrHttpsUrl(normalizedUrl)) {
            return@withContext Result.error(context.getString(R.string.plugin_error_url_scheme))
        }

        pruneStagedPluginApks()
        val target = pluginApkFile("plugin-${System.currentTimeMillis()}.apk")
        runPluginCatching {
            target.parentFile?.mkdirs()
            val request = Request.Builder().url(normalizedUrl).build()
            okHttpClient.newCall(request).useCancellableResponse { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                val body = response.body ?: error("Empty response")
                target.outputStream().use { output -> body.byteStream().copyTo(output) }
            }
        }.onFailure { error ->
            return@withContext Result.error(context.getString(R.string.plugin_error_apk_unavailable), error)
        }
        launchPackageInstaller(target)
    }

    fun openPluginConfiguration(plugin: InstalledStreamVaultPlugin): PluginActionResult {
        val action = plugin.manifest.configurationActivityAction?.takeIf { it.isNotBlank() }
            ?: return PluginActionResult(false, context.getString(R.string.plugin_no_config_screen))
        val intent = Intent(action).apply {
            setPackage(plugin.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            PluginActionResult(true, context.getString(R.string.plugin_opening_format, plugin.displayName))
        }.getOrElse { error ->
            PluginActionResult(false, failureText(error.javaClass.simpleName, R.string.plugin_error_open_settings))
        }
    }

    suspend fun loadPluginConfiguration(plugin: InstalledStreamVaultPlugin): Result<PluginConfigurationSnapshot> =
        withContext(Dispatchers.IO) {
            if (!plugin.manifest.supportsHostRenderedConfiguration) {
                return@withContext Result.error(context.getString(R.string.plugin_no_config_screen))
            }

            val schemaResponse = runPluginCatching {
                messengerClient.send(
                    packageName = plugin.packageName,
                    serviceClassName = plugin.serviceClassName,
                    what = StreamVaultPluginContract.MSG_GET_CONFIGURATION_SCHEMA,
                    timeoutMillis = 10_000L
                )
            }.getOrElse { error ->
                return@withContext Result.error(failureText(error.javaClass.simpleName, R.string.plugin_error_config_unavailable))
            }
            if (!schemaResponse.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)) {
                return@withContext Result.error(
                    schemaResponse.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                        .ifBlank { context.getString(R.string.plugin_error_config_unavailable) }
                )
            }

            val schemaJson = schemaResponse
                .getString(StreamVaultPluginContract.KEY_CONFIGURATION_SCHEMA_JSON)
                .orEmpty()
            val schema = runCatching { json.decodeFromString<PluginConfigurationSchema>(schemaJson) }
                .getOrElse { error ->
                    return@withContext Result.error(failureText(error.javaClass.simpleName, R.string.plugin_error_config_unavailable))
                }
            if (schema.sections.isEmpty() && schema.actions.isEmpty()) {
                return@withContext Result.error(context.getString(R.string.plugin_error_config_unavailable))
            }

            val values = loadPluginConfigurationValues(plugin).getOrNull() ?: JsonObject(emptyMap())
            Result.success(PluginConfigurationSnapshot(plugin, schema, values))
        }

    suspend fun loadPluginConfigurationValues(plugin: InstalledStreamVaultPlugin): Result<JsonObject> =
        withContext(Dispatchers.IO) {
            val valuesResponse = runPluginCatching {
                messengerClient.send(
                    packageName = plugin.packageName,
                    serviceClassName = plugin.serviceClassName,
                    what = StreamVaultPluginContract.MSG_GET_CONFIGURATION_VALUES,
                    timeoutMillis = 10_000L
                )
            }.getOrElse { error ->
                return@withContext Result.error(failureText(error.javaClass.simpleName, R.string.plugin_error_config_unavailable))
            }
            if (!valuesResponse.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)) {
                return@withContext Result.error(
                    valuesResponse.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                        .ifBlank { context.getString(R.string.plugin_error_config_unavailable) }
                )
            }

            val valuesJson = valuesResponse
                .getString(StreamVaultPluginContract.KEY_CONFIGURATION_VALUES_JSON)
                .orEmpty()
            val values = if (valuesJson.isBlank()) {
                JsonObject(emptyMap())
            } else {
                runCatching { json.decodeFromString<JsonObject>(valuesJson) }
                    .getOrElse { error ->
                        return@withContext Result.error(failureText(error.javaClass.simpleName, R.string.plugin_error_config_unavailable))
                    }
            }
            Result.success(values)
        }

    suspend fun savePluginConfiguration(
        plugin: InstalledStreamVaultPlugin,
        valuesJson: String
    ): PluginActionResult = withContext(Dispatchers.IO) {
        val response = runPluginCatching {
            messengerClient.send(
                packageName = plugin.packageName,
                serviceClassName = plugin.serviceClassName,
                what = StreamVaultPluginContract.MSG_SET_CONFIGURATION_VALUES,
                data = Bundle().apply {
                    putString(StreamVaultPluginContract.KEY_CONFIGURATION_VALUES_JSON, valuesJson)
                },
                timeoutMillis = 60_000L
            )
        }.getOrElse { error ->
            return@withContext PluginActionResult(false, failureText(error.javaClass.simpleName, R.string.plugin_error_operation_failed))
        }
        response.toPluginActionResult(context.getString(R.string.plugin_success), context.getString(R.string.plugin_error_operation_failed))
    }

    suspend fun runPluginConfigurationAction(
        plugin: InstalledStreamVaultPlugin,
        actionId: String
    ): PluginActionResult = withContext(Dispatchers.IO) {
        val response = runPluginCatching {
            messengerClient.send(
                packageName = plugin.packageName,
                serviceClassName = plugin.serviceClassName,
                what = StreamVaultPluginContract.MSG_RUN_CONFIGURATION_ACTION,
                data = Bundle().apply {
                    putString(StreamVaultPluginContract.KEY_CONFIGURATION_ACTION_ID, actionId)
                },
                timeoutMillis = 120_000L
            )
        }.getOrElse { error ->
            return@withContext PluginActionResult(false, failureText(error.javaClass.simpleName, R.string.plugin_error_operation_failed))
        }
        response.toPluginActionResult(context.getString(R.string.plugin_success), context.getString(R.string.plugin_error_operation_failed))
    }

    suspend fun preparePlaybackUrl(url: String): Result<Unit> =
        preparePlaybackStreamInfo(StreamInfo(url = url)).map { Unit }

    /** For previews and detail screens, which never release what they prepare. */
    suspend fun preparePlaybackStreamInfo(streamInfo: StreamInfo): Result<StreamInfo> =
        preparePlayback(streamInfo, TorrentHold.NONE)

    /** For the player: what this returns stays alive until [stopPreparedPlayback] releases it. */
    suspend fun preparePlayerStreamInfo(streamInfo: StreamInfo): Result<StreamInfo> =
        releasingIfCancelled({ TorrentPlaybackService.stopPlayback(it) }) { onTorrentHeld ->
            preparePlayback(streamInfo, TorrentHold.PLAYER, onTorrentHeld)
        }

    private suspend fun preparePlayback(
        streamInfo: StreamInfo,
        torrentHold: TorrentHold,
        onTorrentHeld: (String) -> Unit = {}
    ): Result<StreamInfo> =
        playbackSessions.prepare({ (it as? Result.Success)?.data?.url }) { pluginRequests ->
            prepareStream(streamInfo, torrentHold, onTorrentHeld, pluginRequests)
        }

    private suspend fun prepareStream(
        streamInfo: StreamInfo,
        torrentHold: TorrentHold,
        onTorrentHeld: (String) -> Unit,
        pluginRequests: PluginPlaybackSessions.Requests
    ): Result<StreamInfo> = withContext(Dispatchers.IO) {
        val url = streamInfo.url
        if (url.isBlank()) return@withContext Result.success(streamInfo)
        val isMagnet = isMagnetPlaybackUrl(url)
        if (isMagnet) {
            return@withContext runCatching {
                val prepared = TorrentPlaybackService.prepare(context, url, torrentHold)
                check(isSafeTorrentPlaybackOutputUrl(prepared.outputUrl)) {
                    "Built-in torrent engine returned an invalid local playback URL"
                }
                try {
                    // Fail here, with a clear reason, rather than after the player started reading.
                    TorrentPlaybackService.awaitPlayable(prepared.outputUrl)
                } catch (error: Throwable) {
                    TorrentPlaybackService.stopPlayback(prepared.outputUrl)
                    throw error
                }
                preparedTorrentOutputs += prepared.outputUrl
                onTorrentHeld(prepared.outputUrl)
                val extension = File(prepared.displayName).extension
                    .takeIf(String::isNotBlank)
                    ?.lowercase()
                    ?.takeIf { it in TORRENT_VIDEO_EXTENSIONS }
                streamInfo.copy(
                    url = prepared.outputUrl,
                    headers = emptyMap(),
                    userAgent = null,
                    playbackTransportPolicy = null,
                    allowInvalidSsl = false,
                    proxyHost = "",
                    proxyPort = null,
                    streamType = StreamType.PROGRESSIVE,
                    containerExtension = extension,
                    catchUpUrl = null,
                    expirationTime = null,
                    drmInfo = null,
                    requestHeadersOrigin = null
                )
            }.fold(
                onSuccess = Result.Companion::success,
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    Result.error(
                        (error as? TorrentStorageFullException)?.message
                            ?: context.getString(R.string.torrent_playback_start_failed)
                    )
                }
            )
        }
        val answer = askPlaybackPlugins(
            totalTimeoutMillis = PLAYBACK_PREPARE_TOTAL_TIMEOUT_MILLIS,
            findPlugins = {
                playbackCandidates(discoverPlugins(), url, StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE)
            },
            // One at a time: a plugin that is asked may open a session, and only the one whose
            // answer is used is ever told to stop it.
            handles = { it.getBoolean(StreamVaultPluginContract.KEY_HANDLED, false) },
            ask = { plugin ->
                try {
                    pluginRequests.ask(plugin, { answered: Bundle -> openedOutputUrl(url, answered) }) {
                        messengerClient.send(
                            packageName = plugin.packageName,
                            serviceClassName = plugin.serviceClassName,
                            what = StreamVaultPluginContract.MSG_PREPARE_PLAYBACK,
                            data = Bundle().apply { putString(StreamVaultPluginContract.KEY_INPUT_URL, url) },
                            timeoutMillis = PLAYBACK_PREPARE_TIMEOUT_MILLIS
                        )
                    }
                } catch (timeout: PluginTimeoutException) {
                    throw timeout
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        )
        when (answer) {
            PlaybackAnswer.NotHandled -> Result.success(streamInfo)
            is PlaybackAnswer.Unanswered ->
                Result.error(context.getString(R.string.plugin_error_no_answer, answer.plugin.displayName))
            is PlaybackAnswer.Handled -> {
                val (plugin, response) = answer
                if (response.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)) {
                    Result.success(applyPlaybackPreparationResponse(streamInfo, response))
                } else {
                    Result.error(response.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                        .ifBlank { "${plugin.displayName} could not prepare playback" })
                }
            }
        }
    }

    /**
     * For previews, which hold no torrent: ends only the plugin session behind [streamInfo].
     */
    fun stopPreviewPlayback(streamInfo: StreamInfo) {
        if (streamInfo.url !in preparedTorrentOutputs) stopPreparedPlayback(streamInfo)
    }

    /** Stops a plugin session previously associated with the prepared output URL. */
    fun stopPreparedPlayback(streamInfo: StreamInfo) {
        val outputUrl = streamInfo.url
        // Kept in the set: the engine counts the holds, and the same file can be held more than once.
        if (outputUrl in preparedTorrentOutputs) {
            TorrentPlaybackService.stopPlayback(outputUrl)
            return
        }
        val plugin = playbackSessions.release(outputUrl) ?: return
        playbackCleanupScope.launch { sendStopPlayback(plugin, outputUrl) }
    }

    private suspend fun sendStopPlayback(plugin: InstalledStreamVaultPlugin, outputUrl: String) {
        runPluginCatching {
            withPluginPlaybackDeadline(PLAYBACK_HANDLER_TIMEOUT_MILLIS) {
                messengerClient.send(
                    packageName = plugin.packageName,
                    serviceClassName = plugin.serviceClassName,
                    what = StreamVaultPluginContract.MSG_STOP_PLAYBACK,
                    data = Bundle().apply {
                        putString(StreamVaultPluginContract.KEY_OUTPUT_URL, outputUrl)
                    },
                    timeoutMillis = PLAYBACK_HANDLER_TIMEOUT_MILLIS
                )
            }
        }
    }

    suspend fun rewriteCastUrl(request: CastMediaRequest): String? = withContext(Dispatchers.IO) {
        val url = request.url
        if (url.isBlank()) return@withContext url
        val rewritten = withPluginPlaybackDeadline(PLAYBACK_TOTAL_TIMEOUT_MILLIS) {
            val plugins = playbackCandidates(
                discoverPlugins(), url, StreamVaultPluginContract.CAPABILITY_CAST_REWRITE_URL
            )
            coroutineScope {
                val requests = plugins.associateWith { plugin -> async {
                    runPluginCallOrNull {
                        messengerClient.send(
                    packageName = plugin.packageName,
                    serviceClassName = plugin.serviceClassName,
                    what = StreamVaultPluginContract.MSG_REWRITE_CAST_URL,
                    data = request.toCastRewriteBundle(),
                            timeoutMillis = PLAYBACK_HANDLER_TIMEOUT_MILLIS
                        )
                    }
                } }
                for (plugin in plugins) {
                    val response = requests.getValue(plugin).await() ?: continue
                    if (!response.getBoolean(StreamVaultPluginContract.KEY_HANDLED, false)) continue
                    requests.values.forEach { it.cancel() }
                    return@coroutineScope if (response.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)) {
                        response.getString(StreamVaultPluginContract.KEY_OUTPUT_URL).orEmpty().ifBlank { url }
                    } else null
                }
                url
            }
        }
        rewritten ?: url
    }

    suspend fun rewriteCastUrl(url: String): String? =
        rewriteCastUrl(CastMediaRequest(url = url, title = "StreamVault"))

    /** The address of the session [response] opened, or null if it opened none. */
    private fun openedOutputUrl(inputUrl: String, response: Bundle): String? {
        if (!response.getBoolean(StreamVaultPluginContract.KEY_HANDLED, false) ||
            !response.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)
        ) return null
        return response.getString(StreamVaultPluginContract.KEY_OUTPUT_URL).orEmpty().ifBlank { inputUrl }
    }

    private fun applyPlaybackPreparationResponse(
        streamInfo: StreamInfo,
        response: Bundle
    ): StreamInfo {
        val outputUrl = response.getString(StreamVaultPluginContract.KEY_OUTPUT_URL).orEmpty()
            .ifBlank { streamInfo.url }
        val responseHeaders = parseHeadersJson(response.getString(StreamVaultPluginContract.KEY_HEADERS_JSON).orEmpty())
        val responseUserAgent = response.getString(StreamVaultPluginContract.KEY_USER_AGENT)
            ?.takeIf { it.isNotBlank() }
        val streamType = parsePluginStreamType(response.getString(StreamVaultPluginContract.KEY_STREAM_TYPE))
            ?: streamInfo.streamType
        val drmInfo = parsePluginDrmInfo(response.getString(StreamVaultPluginContract.KEY_DRM_JSON))
            ?: streamInfo.drmInfo
        return streamInfo.copy(
            url = outputUrl,
            headers = streamInfo.headers + responseHeaders,
            userAgent = responseUserAgent ?: streamInfo.userAgent,
            streamType = streamType,
            containerExtension = streamInfo.containerExtension ?: streamType.defaultContainerExtension(),
            drmInfo = drmInfo
        )
    }

    private fun CastMediaRequest.toCastRewriteBundle(): Bundle = Bundle().apply {
        putString(StreamVaultPluginContract.KEY_INPUT_URL, url)
        putString(StreamVaultPluginContract.KEY_STREAM_TYPE, mimeType.orEmpty())
        putString(StreamVaultPluginContract.KEY_HEADERS_JSON, headers.toHeadersJson())
        putString(StreamVaultPluginContract.KEY_USER_AGENT, userAgent.orEmpty())
        putBoolean(StreamVaultPluginContract.KEY_ALLOW_INVALID_SSL, allowInvalidSsl)
        playbackTransportPolicy?.let { policy ->
            putString(StreamVaultPluginContract.KEY_TRANSPORT_MODE, policy.mode.name)
            putString(StreamVaultPluginContract.KEY_TRANSPORT_ORIGIN, policy.origin.authority)
            putString(
                StreamVaultPluginContract.KEY_TRANSPORT_SPKI_SHA256,
                policy.spkiSha256.orEmpty()
            )
        }
        putString(StreamVaultPluginContract.KEY_PROXY_HOST, proxyHost)
        proxyPort?.let { putInt(StreamVaultPluginContract.KEY_PROXY_PORT, it) }
        putString(StreamVaultPluginContract.KEY_CAST_REWRITE_REASON, rewriteRequiredReason?.name.orEmpty())
    }

    private fun Map<String, String>.toHeadersJson(): String {
        if (isEmpty()) return ""
        val jsonObject = JSONObject()
        forEach { (name, value) ->
            if (name.isNotBlank() && value.isNotBlank() && name.isSafeHttpHeaderName()) {
                jsonObject.put(name, value)
            }
        }
        return jsonObject.toString()
    }

    private fun parseHeadersJson(raw: String): Map<String, String> =
        runCatching {
            if (raw.isBlank()) return@runCatching emptyMap()
            val jsonObject = JSONObject(raw)
            val headers = linkedMapOf<String, String>()
            jsonObject.keys().forEach { key ->
                val value = jsonObject.optString(key).takeIf { it.isNotBlank() } ?: return@forEach
                if (key.isSafeHttpHeaderName()) headers[key] = value
            }
            headers
        }.getOrDefault(emptyMap())

    private fun parsePluginDrmInfo(raw: String?): DrmInfo? =
        runCatching {
            if (raw.isNullOrBlank()) return@runCatching null
            val jsonObject = JSONObject(raw)
            val scheme = parsePluginDrmScheme(jsonObject.optString("scheme")) ?: return@runCatching null
            val licenseUrl = jsonObject.optString("licenseUrl").ifBlank {
                jsonObject.optString("license_url")
            }
            if (licenseUrl.isBlank()) return@runCatching null
            DrmInfo(
                scheme = scheme,
                licenseUrl = licenseUrl,
                headers = parseHeadersJson(jsonObject.optJSONObject("headers")?.toString().orEmpty()),
                multiSession = jsonObject.optBoolean("multiSession", false),
                forceDefaultLicenseUrl = jsonObject.optBoolean("forceDefaultLicenseUrl", true),
                playClearContentWithoutKey = jsonObject.optBoolean("playClearContentWithoutKey", true)
            )
        }.getOrNull()

    private fun parsePluginDrmScheme(raw: String): DrmScheme? {
        val normalized = raw.trim().lowercase()
        return when {
            normalized == "widevine" || normalized == "com.widevine.alpha" -> DrmScheme.WIDEVINE
            normalized == "playready" || normalized == "com.microsoft.playready" -> DrmScheme.PLAYREADY
            normalized == "clearkey" || normalized == "org.w3.clearkey" -> DrmScheme.CLEARKEY
            else -> null
        }
    }

    private fun parsePluginStreamType(raw: String?): StreamType? {
        val normalized = raw.orEmpty().trim().lowercase()
        return when (normalized) {
            "dash", "mpd", "application/dash+xml" -> StreamType.DASH
            "smooth_streaming", "smoothstreaming", "smooth-streaming", "ss", "ism", "isml",
            "application/vnd.ms-sstr+xml" -> StreamType.SMOOTH_STREAMING
            "hls", "m3u8", "application/vnd.apple.mpegurl", "application/x-mpegurl" -> StreamType.HLS
            "mpeg_ts", "mpeg-ts", "ts" -> StreamType.MPEG_TS
            "progressive", "file" -> StreamType.PROGRESSIVE
            "rtsp", "rtsps" -> StreamType.RTSP
            else -> null
        }
    }

    private suspend fun syncPluginProvider(
        plugin: InstalledStreamVaultPlugin,
        onProgress: (String) -> Unit
    ): PluginActionResult? {
        val providerResponse = runPluginCatching {
            messengerClient.send(
                packageName = plugin.packageName,
                serviceClassName = plugin.serviceClassName,
                what = StreamVaultPluginContract.MSG_GET_PROVIDER_URL,
                timeoutMillis = 120_000L
            )
        }.getOrElse { error ->
            return PluginActionResult(false, failureText(error.javaClass.simpleName, R.string.plugin_error_provider_url))
        }
        if (!providerResponse.getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)) {
            return PluginActionResult(
                false,
                providerResponse.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
                    .ifBlank { context.getString(R.string.plugin_error_provider_url) }
            )
        }
        return when (plugin.manifest.preferredProviderKind()) {
            PluginProviderKind.XTREAM -> syncXtreamPluginProvider(plugin, providerResponse, onProgress)
            PluginProviderKind.M3U -> syncM3uPluginProvider(plugin, providerResponse, onProgress)
            null -> PluginActionResult(false, context.getString(R.string.plugin_error_provider_url))
        }
    }

    private suspend fun syncM3uPluginProvider(
        plugin: InstalledStreamVaultPlugin,
        providerResponse: Bundle,
        onProgress: (String) -> Unit
    ): PluginActionResult? {
        val providerUrl = providerResponse.getString(StreamVaultPluginContract.KEY_URL).orEmpty()
        if (providerUrl.isBlank()) {
            return PluginActionResult(false, context.getString(R.string.plugin_error_provider_url))
        }
        val providerName = resolvePluginProviderName(plugin, providerResponse)
        val existingProvider = trackedProvider(plugin)
        val activeSource = combinedM3uRepository.getActiveLiveSource().first()

        val provider = if (existingProvider != null) {
            val updatedProvider = existingProvider.copy(
                name = providerName,
                serverUrl = providerUrl,
                m3uUrl = providerUrl,
                epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
                m3uVodClassificationEnabled = false,
                isActive = true,
                lastSyncedAt = 0L
            )
            when (val updateResult = providerRepository.updateProvider(updatedProvider)) {
                is Result.Error -> return PluginActionResult(false, failureText("provider error", R.string.plugin_error_operation_failed))
                Result.Loading -> return PluginActionResult(false, context.getString(R.string.plugin_error_provider_busy))
                is Result.Success -> Unit
            }
            when (val refreshResult = providerRepository.refreshProviderData(
                providerId = updatedProvider.id,
                force = true,
                epgSyncModeOverride = ProviderEpgSyncMode.BACKGROUND,
                onProgress = onProgress
            )) {
                is Result.Error -> return PluginActionResult(false, failureText("provider error", R.string.plugin_error_operation_failed))
                Result.Loading -> return PluginActionResult(false, context.getString(R.string.plugin_error_provider_busy))
                is Result.Success -> Unit
            }
            updatedProvider
        } else {
            when (val createResult = providerRepository.setupProvider(
                request = ProviderSetupRequest.Configured(
                    name = providerName,
                    configuration = M3uConfig(
                        playlistUrl = providerUrl,
                        epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
                        vodClassificationEnabled = false
                    )
                ),
                onProgress = { progress -> onProgress(progress.englishText) }
            )) {
                is Result.Error -> return PluginActionResult(false, failureText("provider error", R.string.plugin_error_operation_failed))
                Result.Loading -> return PluginActionResult(false, context.getString(R.string.plugin_error_provider_busy))
                is Result.Success -> createResult.data
            }
        }

        recordPluginProviderOwnership(plugin, provider, activeSource)
        return null
    }

    private suspend fun syncXtreamPluginProvider(
        plugin: InstalledStreamVaultPlugin,
        providerResponse: Bundle,
        onProgress: (String) -> Unit
    ): PluginActionResult? {
        val serverUrl = providerResponse.getString(StreamVaultPluginContract.KEY_SERVER_URL)
            ?.takeIf { it.isNotBlank() }
            ?: providerResponse.getString(StreamVaultPluginContract.KEY_URL).orEmpty()
        if (serverUrl.isBlank()) {
            return PluginActionResult(false, context.getString(R.string.plugin_error_provider_url))
        }
        val username = providerResponse.getString(StreamVaultPluginContract.KEY_USERNAME).orEmpty()
        val password = providerResponse.getString(StreamVaultPluginContract.KEY_PASSWORD).orEmpty()
        if (username.isBlank() || password.isBlank()) {
            return PluginActionResult(false, context.getString(R.string.plugin_error_provider_credentials))
        }
        val providerName = resolvePluginProviderName(plugin, providerResponse)
        val existingProvider = trackedProvider(plugin)
        val activeSource = combinedM3uRepository.getActiveLiveSource().first()
        val configuration = xtreamConfigurationFor(
            serverUrl = serverUrl,
            username = username,
            password = password,
            existingProvider = existingProvider
        )

        val provider = when (val setupResult = providerRepository.setupProvider(
            request = ProviderSetupRequest.Configured(
                name = providerName,
                configuration = configuration,
                existingProviderId = existingProvider?.id
            ),
            onProgress = { progress -> onProgress(progress.englishText) }
        )) {
            is Result.Error -> return PluginActionResult(false, setupResult.message)
            Result.Loading -> return PluginActionResult(false, context.getString(R.string.plugin_error_provider_busy))
            is Result.Success -> setupResult.data
        }

        recordPluginProviderOwnership(plugin, provider, activeSource)
        return null
    }

    private fun resolvePluginProviderName(
        plugin: InstalledStreamVaultPlugin,
        providerResponse: Bundle
    ): String = providerResponse.getString(StreamVaultPluginContract.KEY_PROVIDER_NAME)
        ?.takeIf { it.isNotBlank() }
        ?: plugin.manifest.providerName?.takeIf { it.isNotBlank() }
        ?: "${plugin.displayName} Plugin"

    private fun xtreamConfigurationFor(
        serverUrl: String,
        username: String,
        password: String,
        existingProvider: Provider?
    ): XtreamConfig = if (existingProvider?.type == ProviderType.XTREAM_CODES) {
        XtreamConfig(
            serverUrl = serverUrl,
            username = username,
            password = password,
            httpUserAgent = existingProvider.httpUserAgent,
            httpHeaders = existingProvider.httpHeaders,
            epgSyncMode = existingProvider.epgSyncMode.takeUnless { it == ProviderEpgSyncMode.SKIP }
                ?: ProviderEpgSyncMode.BACKGROUND,
            guideSourcePolicy = existingProvider.guideSourcePolicy,
            channelLogoSourcePolicy = existingProvider.channelLogoSourcePolicy,
            liveSyncMode = existingProvider.xtreamLiveSyncMode,
            preferredLiveStreamFormat = existingProvider.preferredLiveStreamFormat,
            disabledContentSections = existingProvider.disabledContentSections
        )
    } else {
        XtreamConfig(
            serverUrl = serverUrl,
            username = username,
            password = password,
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND
        )
    }

    private suspend fun recordPluginProviderOwnership(
        plugin: InstalledStreamVaultPlugin,
        provider: Provider,
        activeSource: ActiveLiveSource?
    ) {
        pluginProviderOwnershipDao.upsert(
            PluginProviderOwnershipEntity(
                packageName = plugin.packageName,
                serviceClassName = plugin.serviceClassName,
                manifestId = plugin.manifest.id,
                providerId = provider.id
            )
        )
        prefs.edit { putBoolean(importedKey(plugin.owner), true) }
        providerRepository.setActiveProvider(provider.id)
        attachProviderToLiveSource(provider.id, activeSource)
        refreshTvInputCatalogInBackground()
    }

    private suspend fun sendEnabledCommand(
        plugin: InstalledStreamVaultPlugin,
        enabled: Boolean
    ): Bundle = messengerClient.send(
        packageName = plugin.packageName,
        serviceClassName = plugin.serviceClassName,
        what = StreamVaultPluginContract.MSG_SET_ENABLED,
        data = Bundle().apply {
            putBoolean(StreamVaultPluginContract.KEY_ENABLED, enabled)
        },
        timeoutMillis = 120_000L
    )

    private suspend fun removePluginProvider(plugin: InstalledStreamVaultPlugin): PluginActionResult? {
        val ownership = trackedOwnership(plugin) ?: return null
        return removeOwnedProvider(ownership)
    }

    private suspend fun attachProviderToLiveSource(providerId: Long, activeSource: ActiveLiveSource?) {
        val combinable = providerRepository.getProvider(providerId)?.type?.isCombinable == true
        when {
            activeSource is ActiveLiveSource.CombinedM3uSource && combinable -> {
                combinedM3uRepository.addProvider(activeSource.profileId, providerId)
                combinedM3uRepository.setActiveLiveSource(activeSource)
            }
            else -> combinedM3uRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(providerId))
        }
    }

    private suspend fun trackedProvider(plugin: InstalledStreamVaultPlugin): Provider? {
        val ownership = trackedOwnership(plugin) ?: return null
        return providerRepository.getProvider(ownership.providerId)
    }

    /**
     * Resolves an exact owner first. A sole mapping for the same installed component is an
     * unambiguous manifest-ID rename, and a sole mapping of the same package and manifest ID
     * whose service is gone is a renamed service; both are re-keyed atomically. Multiple legacy
     * mappings are never guessed between.
     */
    private suspend fun trackedOwnership(
        plugin: InstalledStreamVaultPlugin
    ): PluginProviderOwnershipEntity? {
        val owner = plugin.owner
        pluginProviderOwnershipDao.get(
            owner.packageName,
            owner.serviceClassName,
            owner.manifestId
        )?.let { return it }
        val componentOwnerships = pluginProviderOwnershipDao.getByComponent(
            owner.packageName,
            owner.serviceClassName
        )
        selectPluginOwnership(owner, componentOwnerships)?.let {
            return pluginProviderOwnershipDao.rekeyManifestId(it, owner.manifestId)
        }
        val renamed = renamedServiceOwnershipFor(owner) ?: return null
        return pluginProviderOwnershipDao.rekeyServiceClassName(renamed, owner.serviceClassName)
    }

    private suspend fun renamedServiceOwnershipFor(owner: StreamVaultPluginOwner): PluginProviderOwnershipEntity? =
        selectRenamedServiceOwnership(
            owner,
            pluginProviderOwnershipDao.getAll(),
            queryPluginServices().mapNotNull(::componentOf).toSet()
        )

    private suspend fun hasAnyOwnership(plugin: InstalledStreamVaultPlugin): Boolean =
        pluginProviderOwnershipDao.getByComponent(
            plugin.owner.packageName,
            plugin.owner.serviceClassName
        ).isNotEmpty() || renamedServiceOwnershipFor(plugin.owner) != null

    private fun refreshTvInputCatalogInBackground() {
        pluginWorkCoordinator.replaceCatalogRefresh(tvInputChannelSyncManager::refreshTvInputCatalog)
    }

    override suspend fun sources(): List<ProviderSource> = withContext(Dispatchers.IO) {
        val pluginsByComponent = discoverPlugins().associateBy { it.owner.component }
        pluginProviderOwnershipDao.getAll().mapNotNull { ownership ->
            val component = StreamVaultPluginComponent(ownership.packageName, ownership.serviceClassName)
            val plugin = pluginsByComponent[component] ?: return@mapNotNull null
            val backingProviderType = providerRepository.getProvider(ownership.providerId)?.type
                ?: if (plugin.manifest.supportsXtreamProvider) {
                    ProviderType.XTREAM_CODES
                } else {
                    ProviderType.M3U
                }
            PluginProviderSource(
                identity = PluginSourceIdentity(
                    packageName = plugin.packageName,
                    serviceClassName = plugin.serviceClassName,
                    manifestId = plugin.manifest.id
                ),
                providerId = ownership.providerId,
                enabled = plugin.enabled,
                capabilities = plugin.manifest.capabilities.toSet(),
                backingProviderType = backingProviderType
            )
        }
    }

    suspend fun pluginProviderSources(): List<PluginProviderSource> =
        sources().filterIsInstance<PluginProviderSource>()

    private suspend fun resolvePlugin(resolveInfo: ResolveInfo): InstalledStreamVaultPlugin? = coroutineScope {
        val serviceInfo = resolveInfo.serviceInfo ?: return@coroutineScope null
        val packageName = serviceInfo.packageName ?: return@coroutineScope null
        val serviceName = serviceInfo.name ?: return@coroutineScope null
        val appLabel = serviceInfo.loadLabel(context.packageManager)?.toString().orEmpty()
        val metadataManifest = readManifestFromMetadata(serviceInfo.metaData)
        val manifestResult = async { readManifestFromService(packageName, serviceName) }
        val statusResult = async {
            runPluginCallOrNull {
                messengerClient.send(
                    packageName = packageName,
                    serviceClassName = serviceName,
                    what = StreamVaultPluginContract.MSG_GET_STATUS,
                    timeoutMillis = DISCOVERY_REQUEST_TIMEOUT_MILLIS
                )
            }
        }
        val component = StreamVaultPluginComponent(packageName, serviceName)
        val manifest = manifestResult.await()
            ?.also { manifestStore.save(component, it) }
            ?: manifestStore.load(component)
            ?: metadataManifest
            ?: StreamVaultPluginManifest(
                id = packageName,
                name = appLabel.ifBlank { packageName },
                description = "StreamVault plugin"
            )
        val status = statusResult.await()
        InstalledStreamVaultPlugin(
            packageName = packageName,
            serviceClassName = serviceName,
            appLabel = appLabel,
            manifest = manifest,
            enabled = false,
            statusLabel = status?.getString(StreamVaultPluginContract.KEY_STATUS_LABEL).orEmpty(),
            lastMessage = status?.getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty(),
            discoveryState = if (status == null || manifestResult.await() == null) {
                PluginDiscoveryState.PARTIAL
            } else {
                PluginDiscoveryState.READY
            }
        )
    }

    private fun metadataOnlyPlugin(
        resolveInfo: ResolveInfo,
        errorMessage: String,
        discoveryState: PluginDiscoveryState = PluginDiscoveryState.TIMED_OUT
    ): InstalledStreamVaultPlugin? {
        val serviceInfo = resolveInfo.serviceInfo ?: return null
        val packageName = serviceInfo.packageName ?: return null
        val serviceName = serviceInfo.name ?: return null
        val appLabel = serviceInfo.loadLabel(context.packageManager)?.toString().orEmpty()
        val manifest = manifestStore.load(StreamVaultPluginComponent(packageName, serviceName))
            ?: readManifestFromMetadata(serviceInfo.metaData)
            ?: StreamVaultPluginManifest(
                id = packageName,
                name = appLabel.ifBlank { packageName },
                description = "StreamVault plugin"
            )
        return InstalledStreamVaultPlugin(
            packageName = packageName,
            serviceClassName = serviceName,
            appLabel = appLabel,
            manifest = manifest,
            enabled = false,
            lastMessage = errorMessage,
            discoveryState = discoveryState
        )
    }

    private suspend fun readManifestFromService(packageName: String, serviceName: String): StreamVaultPluginManifest? =
        runPluginCallOrNull {
            val response =
                messengerClient.send(
                    packageName = packageName,
                    serviceClassName = serviceName,
                    what = StreamVaultPluginContract.MSG_GET_MANIFEST,
                    timeoutMillis = DISCOVERY_REQUEST_TIMEOUT_MILLIS
                )
            val manifestJson = response.getString(StreamVaultPluginContract.KEY_MANIFEST_JSON).orEmpty()
            json.decodeFromString<StreamVaultPluginManifest>(manifestJson)
        }

    private fun readManifestFromMetadata(metaData: Bundle?): StreamVaultPluginManifest? {
        if (metaData == null) return null

        val manifestJson = metaData.metaString(StreamVaultPluginContract.META_MANIFEST_JSON)
        if (manifestJson.isNotBlank()) {
            runCatching { json.decodeFromString<StreamVaultPluginManifest>(manifestJson) }
                .getOrNull()
                ?.let { return it }
        }

        val id = metaData.metaString(StreamVaultPluginContract.META_ID).takeIf { it.isNotBlank() }
            ?: return null
        val name = metaData.metaString(StreamVaultPluginContract.META_NAME).ifBlank { id }
        return StreamVaultPluginManifest(
            id = id,
            name = name,
            versionName = metaData.metaString(StreamVaultPluginContract.META_VERSION_NAME),
            versionCode = metaData.metaLong(StreamVaultPluginContract.META_VERSION_CODE),
            description = metaData.metaString(StreamVaultPluginContract.META_DESCRIPTION),
            capabilities = metaData.metaCsv(StreamVaultPluginContract.META_CAPABILITIES),
            configurationMode = metaData.metaString(StreamVaultPluginContract.META_CONFIGURATION_MODE)
                .takeIf { it.isNotBlank() },
            configurationActivityAction = metaData
                .metaString(StreamVaultPluginContract.META_CONFIGURATION_ACTIVITY_ACTION)
                .takeIf { it.isNotBlank() },
            providerName = metaData.metaString(StreamVaultPluginContract.META_PROVIDER_NAME)
                .takeIf { it.isNotBlank() }
        )
    }

    private fun packageResolvesPluginService(packageName: String): Boolean = try {
        val intent = Intent(StreamVaultPluginContract.ACTION_PLUGIN_SERVICE).setPackage(packageName)
        val packageManager = context.packageManager
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(intent, 0)
        }
        services.isNotEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Unknown: be conservative and let reconciliation decide.
        true
    }

    /** Disabled apps count as installed. Anything but a definite "not found" keeps the user's data. */
    private fun isPackageInstalled(packageName: String): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        true
    }

    private fun queryPluginServices(): List<ResolveInfo> {
        val intent = Intent(StreamVaultPluginContract.ACTION_PLUGIN_SERVICE)
        val packageManager = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
    }

    private fun componentOf(resolveInfo: ResolveInfo): StreamVaultPluginComponent? {
        val serviceInfo = resolveInfo.serviceInfo ?: return null
        val packageName = serviceInfo.packageName ?: return null
        val serviceName = serviceInfo.name ?: return null
        return StreamVaultPluginComponent(packageName, serviceName)
    }

    private fun launchPackageInstaller(apkFile: File): Result<Unit> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // Many TV / Fire OS builds have no per-app unknown-sources screen; an unguarded
            // startActivity would crash the app, so fall back to the general security settings.
            val securityIntent = Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return when {
                tryStartSettingsActivity(settingsIntent) ->
                    Result.error(context.getString(R.string.plugin_error_allow_installs))
                tryStartSettingsActivity(securityIntent) ->
                    Result.error(context.getString(R.string.plugin_error_allow_installs))
                else ->
                    Result.error(context.getString(R.string.plugin_error_open_settings_allow))
            }
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return try {
            context.startActivity(installIntent)
            Result.success(Unit)
        } catch (error: ActivityNotFoundException) {
            Result.error(context.getString(R.string.update_error_installer_unavailable), error)
        } catch (error: SecurityException) {
            Result.error(context.getString(R.string.update_error_installer_unavailable), error)
        }
    }

    private fun tryStartSettingsActivity(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        false
    } catch (error: SecurityException) {
        false
    }

    /**
     * Deletes staged plugin installer APKs so they do not accumulate on storage-limited TVs.
     * With no arguments every staged file is superseded (a new install is starting). On a package
     * event the APK of the installed package goes, as does anything left over from earlier attempts.
     */
    private fun pruneStagedPluginApks(installedPackageName: String? = null) {
        runCatching {
            val files = pluginApkFile("").listFiles { file -> file.isFile && file.name.endsWith(".apk") }
                ?: return
            val staleBefore = System.currentTimeMillis() - STAGED_APK_MAX_AGE_MILLIS
            files.forEach { file ->
                val superseded = installedPackageName == null
                val installed = installedPackageName != null && runCatching {
                    context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)?.packageName == installedPackageName
                }.getOrDefault(false)
                if (superseded || installed || file.lastModified() < staleBefore) {
                    file.delete()
                }
            }
        }
    }

    private fun pluginApkFile(fileName: String): File {
        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.cacheDir, "downloads")
        return File(downloadsDir, "plugin-apks/$fileName")
    }

    private fun isHttpOrHttpsUrl(value: String): Boolean =
        runCatching {
            val parsed = URI(value)
            parsed.scheme.equals("http", ignoreCase = true) ||
                parsed.scheme.equals("https", ignoreCase = true)
        }.getOrDefault(false)

    private fun invalidateDiscovery() {
        synchronized(discoveryLock) {
            cachedDiscovery = null
            discoveryExpiresAtMillis = 0L
        }
    }

    private suspend fun <T> runPluginCallOrNull(block: suspend () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /** A translated message for the screen; [cause] (never an address) goes to the log. */
    private fun failureText(cause: String?, @StringRes message: Int): String {
        Log.w("StreamVaultPlugins", "Plugin operation failed: $cause")
        return context.getString(message)
    }

    private suspend inline fun <T> runPluginCatching(
        block: suspend () -> T
    ): kotlin.Result<T> = try {
        kotlin.Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        kotlin.Result.failure(error)
    }

    private suspend fun removeOwnedProvider(ownership: PluginProviderOwnershipEntity): PluginActionResult? {
        when (val result = providerRepository.deleteProvider(ownership.providerId)) {
            is Result.Error -> return PluginActionResult(false, failureText("provider error", R.string.plugin_error_operation_failed))
            Result.Loading -> return PluginActionResult(false, context.getString(R.string.plugin_error_provider_busy))
            is Result.Success -> Unit
        }
        val activeSource = combinedM3uRepository.getActiveLiveSource().first()
        if (activeSource is ActiveLiveSource.ProviderSource && activeSource.providerId == ownership.providerId) {
            combinedM3uRepository.setActiveLiveSource(null)
        }
        pluginProviderOwnershipDao.delete(ownership.packageName, ownership.serviceClassName, ownership.manifestId)
        refreshTvInputCatalogInBackground()
        return null
    }

    private fun isEnabled(plugin: InstalledStreamVaultPlugin): Boolean =
        prefs.getBoolean(enabledKey(plugin.owner), false)

    /** Legacy state is safe to migrate only when no installed service shares its manifest ID. */
    private fun migrateLegacyEnabledStates(plugins: List<InstalledStreamVaultPlugin>) {
        val uniqueManifestIds = plugins.groupingBy { it.manifest.id }.eachCount()
            .filterValues { it == 1 }
            .keys
        val editor = prefs.edit()
        plugins.filter { it.manifest.id in uniqueManifestIds }.forEach { plugin ->
            val newKey = enabledKey(plugin.owner)
            val legacyKey = legacyEnabledKey(plugin.manifest.id)
            if (!prefs.contains(newKey) && prefs.contains(legacyKey)) {
                editor.putBoolean(newKey, prefs.getBoolean(legacyKey, false))
            }
        }
        editor.apply()
    }

    private fun enabledKey(owner: StreamVaultPluginOwner): String =
        "enabled.${owner.packageName}.${owner.serviceClassName}.${owner.manifestId}"

    private fun importedKey(owner: StreamVaultPluginOwner): String =
        "imported.${owner.packageName}.${owner.serviceClassName}.${owner.manifestId}"

    private fun pendingMutationKey(owner: StreamVaultPluginOwner): String =
        "pending.${owner.packageName}|${owner.serviceClassName}|${owner.manifestId}"

    // This checkpoint must be durable, and its write failure must stop the remote mutation.
    @SuppressLint("ApplySharedPref")
    private fun recordPendingMutation(owner: StreamVaultPluginOwner, enabled: Boolean): Boolean =
        prefs.edit().putBoolean(pendingMutationKey(owner), enabled).commit()

    private fun pendingMutation(owner: StreamVaultPluginOwner): Boolean? =
        pendingMutationKey(owner).let { key ->
            if (prefs.contains(key)) prefs.getBoolean(key, false) else null
        }

    private fun clearPendingMutation(owner: StreamVaultPluginOwner) {
        prefs.edit().remove(pendingMutationKey(owner)).apply()
    }

    private fun clearPendingMutationsForMissingComponents(
        installedComponents: Set<StreamVaultPluginComponent>
    ) {
        val editor = prefs.edit()
        prefs.all.keys.asSequence()
            .filter { it.startsWith(PENDING_MUTATION_PREFIX) }
            .forEach { key ->
                val identity = key.removePrefix(PENDING_MUTATION_PREFIX).split('|', limit = 3)
                if (identity.size < 2 ||
                    StreamVaultPluginComponent(identity[0], identity[1]) !in installedComponents
                ) {
                    editor.remove(key)
                }
            }
        editor.apply()
    }

    private fun legacyEnabledKey(pluginId: String): String = "enabled.$pluginId"

    private companion object {
        val TORRENT_VIDEO_EXTENSIONS = setOf(
            "mkv", "mp4", "m4v", "webm", "avi", "mov", "mpg", "mpeg", "ts", "wmv"
        )
        const val STAGED_APK_MAX_AGE_MILLIS = 60 * 60 * 1000L
        const val DISCOVERY_CACHE_TTL_MILLIS = 30_000L
        const val DISCOVERY_REQUEST_TIMEOUT_MILLIS = 1_500L
        const val DISCOVERY_PLUGIN_TIMEOUT_MILLIS = 2_500L
        const val PLAYBACK_HANDLER_TIMEOUT_MILLIS = 5_000L
        const val PLAYBACK_TOTAL_TIMEOUT_MILLIS = 5_000L
        // Preparing can mean starting an engine or finding peers, so it gets longer than the rest.
        const val PLAYBACK_PREPARE_TIMEOUT_MILLIS = 15_000L
        const val PLAYBACK_PREPARE_TOTAL_TIMEOUT_MILLIS = 20_000L
        const val PENDING_MUTATION_PREFIX = "pending."
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchCatching(block: suspend () -> Unit) {
    launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best-effort catalog refresh; the next provider/plugin change retries it.
        }
    }
}

private fun StreamType.defaultContainerExtension(): String? = when (this) {
    StreamType.DASH -> "mpd"
    StreamType.SMOOTH_STREAMING -> "ism"
    StreamType.HLS -> "m3u8"
    StreamType.MPEG_TS -> "ts"
    StreamType.PROGRESSIVE,
    StreamType.RTSP,
    StreamType.UNKNOWN -> null
}

private fun String.isSafeHttpHeaderName(): Boolean =
    isNotBlank() && all { char ->
        char.isLetterOrDigit() || char in setOf('!', '#', '$', '%', '&', '\'', '*', '+', '.', '^', '_', '`', '|', '~', '-')
    }

internal enum class PluginProviderKind {
    XTREAM,
    M3U
}

/**
 * A plugin that advertises both provider capabilities prefers Xtream because it carries the
 * complete server + credential tuple; M3U remains the fallback for existing companion plugins.
 */
internal fun StreamVaultPluginManifest.preferredProviderKind(): PluginProviderKind? = when {
    supportsXtreamProvider -> PluginProviderKind.XTREAM
    supportsM3uProvider -> PluginProviderKind.M3U
    else -> null
}

internal fun orphanedPluginOwnerships(
    ownerships: List<PluginProviderOwnershipEntity>,
    isPackageInstalled: (String) -> Boolean
): List<PluginProviderOwnershipEntity> = ownerships.filterNot { ownership ->
    isPackageInstalled(ownership.packageName)
}

/**
 * Whether an enabled plugin's provider is gone because the user deleted it. A missing provider is
 * only imported again while turning the plugin on is unfinished: a pending mutation that never got
 * as far as importing.
 */
internal fun isPluginProviderRemovedByUser(
    pending: Boolean?,
    wasImported: Boolean,
    hasOwnership: Boolean
): Boolean = !hasOwnership && (pending == null || wasImported)

/** The provider of [owner]'s plugin from before an update renamed its service. */
internal fun selectRenamedServiceOwnership(
    owner: StreamVaultPluginOwner,
    ownerships: List<PluginProviderOwnershipEntity>,
    installedServices: Set<StreamVaultPluginComponent>
): PluginProviderOwnershipEntity? = ownerships
    .filter { ownership ->
        ownership.packageName == owner.packageName &&
            ownership.manifestId == owner.manifestId &&
            StreamVaultPluginComponent(ownership.packageName, ownership.serviceClassName) !in installedServices
    }
    .singleOrNull()

internal fun selectPluginOwnership(
    owner: StreamVaultPluginOwner,
    componentOwnerships: List<PluginProviderOwnershipEntity>
): PluginProviderOwnershipEntity? {
    componentOwnerships.firstOrNull { ownership ->
        ownership.packageName == owner.packageName &&
            ownership.serviceClassName == owner.serviceClassName &&
            ownership.manifestId == owner.manifestId
    }?.let { return it }
    return componentOwnerships
        .filter { ownership ->
            ownership.packageName == owner.packageName &&
                ownership.serviceClassName == owner.serviceClassName
        }
        .singleOrNull()
}

@Suppress("DEPRECATION")
private fun Bundle.metaString(key: String): String = when (val value = get(key)) {
    is String -> value
    is CharSequence -> value.toString()
    is Number -> value.toString()
    is Boolean -> value.toString()
    else -> ""
}

@Suppress("DEPRECATION")
private fun Bundle.metaLong(key: String): Long = when (val value = get(key)) {
    is Long -> value
    is Int -> value.toLong()
    is Short -> value.toLong()
    is Byte -> value.toLong()
    is String -> value.toLongOrNull() ?: 0L
    else -> 0L
}

private fun Bundle.metaCsv(key: String): List<String> =
    metaString(key)
        .split(',')
        .map { it.trim() }
        .filter { it.isNotBlank() }

private fun Bundle.toPluginActionResult(successMessage: String, failureMessage: String): PluginActionResult {
    val success = getBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)
    return PluginActionResult(
        success = success,
        message = getString(StreamVaultPluginContract.KEY_MESSAGE).orEmpty()
            .ifBlank { if (success) successMessage else failureMessage }
    )
}

/**
 * Package broadcasts arrive for every app on the device. Only plugin packages (those exposing the
 * plugin service action) and packages that own a provider (needed for uninstall, when the service
 * can no longer be resolved) warrant a reconcile.
 */
internal fun shouldReconcileForPackageChange(
    resolvesPluginService: Boolean,
    isOwnedPackage: Boolean
): Boolean = resolvesPluginService || isOwnedPackage
