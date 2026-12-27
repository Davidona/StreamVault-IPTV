package com.streamvault.app

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.streamvault.app.diagnostics.CrashReportStore
import com.streamvault.app.diagnostics.RuntimeDiagnosticsManager
import com.streamvault.core.ui.accessibility.isReducedMotionEnabled
import com.streamvault.data.local.DamagedDatabaseStore
import androidx.lifecycle.ProcessLifecycleOwner
import com.streamvault.data.network.dns.UniversalPrivateDnsResolver
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.data.remote.jellyfin.JellyfinImageAuthInterceptor
import com.streamvault.data.util.ProviderUrlProtocolResolver
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import okio.Path.Companion.toOkioPath

import androidx.work.Constraints
import javax.inject.Inject
import javax.inject.Provider
import okhttp3.OkHttpClient

@HiltAndroidApp
class StreamVaultApp : Application(), SingletonImageLoader.Factory {
    private val runtimeDiagnosticsManager by lazy { RuntimeDiagnosticsManager(this) }
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val languageSync by lazy { AppLanguageSync.create(this) }
    private var storedLanguage: String? = null

    @Inject
    lateinit var okHttpClient: Provider<OkHttpClient>

    @Inject
    lateinit var jellyfinImageAuthInterceptor: Provider<JellyfinImageAuthInterceptor>

    @Inject
    internal lateinit var appStartupCoordinator: AppStartupCoordinator

    @Inject
    lateinit var databaseStartupCoordinator: DatabaseStartupCoordinator

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    // Lazy: constructing the manager reads the unlock session through EncryptedSharedPreferences
    // (Keystore/Tink), which must not run on the main thread during Application.onCreate.
    @Inject
    lateinit var parentalControlManager: dagger.Lazy<ParentalControlManager>

    @Inject
    lateinit var watchProgressSync: dagger.Lazy<com.streamvault.domain.sync.progress.WatchProgressSync>

    @Inject
    lateinit var downloadManager: dagger.Lazy<com.streamvault.domain.repository.DownloadManager>

    @Inject
    lateinit var universalPrivateDnsResolver: UniversalPrivateDnsResolver

    private val imageOkHttpClient: OkHttpClient by lazy {
        okHttpClient.get().newBuilder()
            .addInterceptor(jellyfinImageAuthInterceptor.get())
            .build()
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Capture the pristine system configuration before the in-app language is applied.
        val (system, perApp) = deviceLocales(base, base.resources.configuration)
        AppLanguage.captureSystemConfiguration(system, perApp)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (system, perApp) = deviceLocales(this, newConfig)
        AppLanguage.onSystemConfigurationChanged(resources, system, perApp)
        // Android's per-app language may be what changed.
        storedLanguage?.let(::applyAppLanguage)
    }

    /**
     * The device configuration without the per-app language, and that language separately. From
     * Android 13 on, [current] has the per-app language mixed into its locales.
     */
    private fun deviceLocales(context: Context, current: Configuration): Pair<Configuration, LocaleList?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return current to null
        val localeManager = context.getSystemService(LocaleManager::class.java) ?: return current to null
        val system = Configuration(current).apply { setLocales(localeManager.systemLocales) }
        return system to localeManager.applicationLocales
    }

    private fun applyAppLanguage(languageTag: String) {
        val fromAndroid = languageSync?.reconcile(languageTag)
        val effective = fromAndroid ?: languageTag
        storedLanguage = effective
        AppLanguage.apply(resources, effective)
        if (fromAndroid != null) {
            mainScope.launch { preferencesRepository.setAppLanguage(fromAndroid) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        CrashReportStore.install(this)
        com.streamvault.core.ui.time.UiTimeFormatEnvironment.install(this)
        ProviderUrlProtocolResolver.configureDns(universalPrivateDnsResolver)
        universalPrivateDnsResolver.loadSettings()
        // Keep Application resources (view models, services, notifications, TV rows) on the
        // language chosen in Settings, not just the Compose tree.
        mainScope.launch {
            preferencesRepository.appLanguage
                .distinctUntilChanged()
                .collect { applyAppLanguage(it) }
        }
        // Unlocked parental categories re-lock when the whole app leaves the foreground.
        ProcessLifecycleOwner.get().lifecycle.addObserver(ParentalRelockObserver { parentalControlManager.get() })
        // Returning to the app pulls watch progress other devices uploaded (throttled by the sync layer);
        // leaving it uploads this device's changes at once.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            com.streamvault.app.sync.WatchProgressForegroundObserver(
                requestPull = { watchProgressSync.get().requestPull() },
                requestImmediatePush = { watchProgressSync.get().requestPush(immediate = true) }
            )
        )
        runtimeDiagnosticsManager.start()
        // Open Room once the process has completed lightweight setup, then admit
        // database-backed maintenance through the Phase 5 startup coordinator.
        databaseStartupCoordinator.start()
        applicationScope.launch { DamagedDatabaseStore(this@StreamVaultApp).deleteExpiredCopy() }
        applicationScope.launch {
            databaseStartupCoordinator.state
                .filterIsInstance<DatabaseStartupState.Ready>()
                .first()
            // Watched for the life of the process, whichever host is running the transfers.
            applicationScope.launch {
                com.streamvault.app.service.announceDownloadResults(this@StreamVaultApp, downloadManager.get())
            }
            appStartupCoordinator.startProcessMaintenance()
        }
    }

    override fun onTerminate() {
        universalPrivateDnsResolver.stopMonitoring()
        runtimeDiagnosticsManager.stop()
        super.onTerminate()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { imageOkHttpClient }
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.15) // Conservative TV memory cache
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(1024L * 1024L * 100L) // 100MB disk cache
                    .build()
            }
            // Limit concurrent decoding and fetching to 6 for TV hardware constraints
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(6))
            .decoderCoroutineContext(Dispatchers.Default.limitedParallelism(4))
            .crossfade(!isReducedMotionEnabled(context))
            .build()
    }
}

internal fun dataMaintenanceConstraints(): Constraints = Constraints.Builder()
    // TV boxes rarely report device-idle while awake, so the idle constraint would starve maintenance.
    .setRequiresBatteryNotLow(true)
    .build()
