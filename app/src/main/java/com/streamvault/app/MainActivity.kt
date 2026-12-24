package com.streamvault.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.streamvault.app.playback.ExternalPlaybackTracker
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.components.streamcheck.LocalStreamCheckColors
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.domain.model.AppTextSize
import com.streamvault.domain.util.runSuspendCatching
import android.content.Intent
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction
import com.streamvault.feature.playback.api.PlaybackPictureInPictureControl
import com.streamvault.feature.playback.api.ExternalPlaybackRecorder
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.StrictMode
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.doOnPreDraw
import com.streamvault.app.cast.CastRouteChooserActivity
import com.streamvault.app.device.isTelevisionDevice
import com.streamvault.core.ui.localization.resolveAppLocale
import com.streamvault.app.navigation.AppNavigation
import com.streamvault.app.navigation.AppNavigationCoordinator
import com.streamvault.app.navigation.ExternalNavigationRequestParser
import com.streamvault.app.navigation.shouldHandleLaunchIntent
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.playback.cast.CastManager
import com.streamvault.core.ui.interaction.ClearFocusWhenTouchModeStarts
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.LocalAppLayout
import com.streamvault.core.ui.layout.rememberAppLayout
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.app.ui.time.LocalAppTimeFormat
import com.streamvault.app.ui.time.toUiTimeFormat
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.core.ui.time.LocalUiTimeFormat
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.model.AppTheme
import dagger.hilt.android.AndroidEntryPoint

import javax.inject.Inject
import com.streamvault.data.preferences.PreferencesCorruptionRecovery
import com.streamvault.data.preferences.PreferencesRepository
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import android.content.res.Configuration
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.streamvault.app.diagnostics.CrashReportStore
import com.streamvault.app.backup.BackupFileBridge
import com.streamvault.app.navigation.playerNavigationRequest
import com.streamvault.app.settings.AppSettingsBackupFileAdapter
import com.streamvault.app.settings.AppSettingsPlatformHost
import com.streamvault.domain.model.Result
import com.streamvault.domain.util.rethrowIfCancellation
import kotlinx.coroutines.delay
import com.streamvault.feature.settings.api.SettingsPlatformHost
import com.streamvault.feature.settings.api.SettingsRecordingPlaybackRequest
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import android.view.WindowManager
import com.streamvault.core.ui.design.AppPalette

@AndroidEntryPoint
class MainActivity : ComponentActivity(), CatalogPlatformHost {

    companion object {
        const val EXTRA_PLAYER_REQUEST = "com.streamvault.app.extra.PLAYER_REQUEST"
        const val EXTRA_EXTERNAL_DESTINATION = "com.streamvault.app.extra.EXTERNAL_DESTINATION"
        const val EXTRA_EXTERNAL_ROUTE = "com.streamvault.app.extra.EXTERNAL_ROUTE"
        private const val PIP_ACTION_BROADCAST = "com.streamvault.app.action.PIP_CONTROL"
        private const val PIP_ACTION_EXTRA = "com.streamvault.app.extra.PIP_CONTROL_ACTION"
        private const val MAX_PIP_ASPECT_RATIO = 2.39f
        private const val MIN_PIP_ASPECT_RATIO = 1f / MAX_PIP_ASPECT_RATIO

        // Process-level cache of the last loaded values so activity recreation (rotation, locale or
        // theme config change) renders the right language/theme on its very first frame.
        @Volatile private var cachedStartupLanguage: String? = null
        @Volatile private var cachedStartupTheme: AppTheme? = null
    }

    private data class PlayerPictureInPictureState(
        val enabled: Boolean = false,
        val isPlaying: Boolean = false,
        val aspectRatio: Rational? = null,
        val controls: List<PlaybackPictureInPictureControl> = emptyList()
    )

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var providerRepository: ProviderRepository

    @Inject
    lateinit var preferencesRecovery: PreferencesCorruptionRecovery

    @Inject
    internal lateinit var appStartupCoordinator: AppStartupCoordinator

    @Inject
    lateinit var castManager: CastManager

    @Inject
    lateinit var externalPlaybackRecorder: ExternalPlaybackRecorder

    internal val externalPlaybackTracker by lazy {
        ExternalPlaybackTracker(activityResultRegistry) { subject, report ->
            // The write must not be cancelled with an activity that is closing again.
            lifecycleScope.launch {
                withContext(NonCancellable) {
                    runSuspendCatching { externalPlaybackRecorder.save(subject, report) }
                        .onFailure { android.util.Log.w("MainActivity", "External position not saved: ${it.javaClass.simpleName}") }
                }
            }
        }
    }

    @Inject
    lateinit var databaseStartupCoordinator: DatabaseStartupCoordinator

    @Inject
    lateinit var appVisibleBackgroundWork: com.streamvault.app.service.AppVisibleBackgroundWork

    private val _pictureInPictureModeFlow = MutableStateFlow(false)
    val pictureInPictureModeFlow: StateFlow<Boolean> = _pictureInPictureModeFlow.asStateFlow()

    private val appNavigationCoordinator: AppNavigationCoordinator by viewModels()

    private val pendingExternalNavigationRequests = ArrayDeque<ExternalNavigationRequest>()

    @Inject
    lateinit var externalNavigationRequestParser: ExternalNavigationRequestParser

    @Inject
    lateinit var settingsBackupFileAdapter: AppSettingsBackupFileAdapter

    private val settingsPlatformHost: SettingsPlatformHost by lazy {
        AppSettingsPlatformHost(
            context = this,
            backupFiles = settingsBackupFileAdapter,
            playRecordingOperation = { request: SettingsRecordingPlaybackRequest ->
                openPlayer(
                    playerNavigationRequest(
                        streamUrl = request.streamUrl,
                        title = request.title,
                        internalId = request.internalId ?: -1L,
                        providerId = request.providerId,
                        contentType = request.contentType ?: "MOVIE",
                        returnDestination = AppDestination.Settings()
                    )
                )
            },
            shareBackupOperation = { uri ->
                runCatching {
                    startActivity(BackupFileBridge.buildShareIntent(uri))
                    Result.success(Unit)
                }.getOrElse { error ->
                    Result.error(getString(R.string.settings_backup_share_failed), error)
                }
            },
            shareCrashReportOperation = {
                val file = CrashReportStore.latestReportFile(this)
                if (!file.isFile || file.length() <= 0L) {
                    Result.error(getString(R.string.settings_crash_report_missing))
                } else {
                    runCatching {
                        val uri = CrashReportStore.providerUriForFile(this, file)
                        startActivity(CrashReportStore.buildShareIntent(uri))
                        Result.success(Unit)
                    }.getOrElse { error ->
                        Result.error(getString(R.string.settings_crash_report_share_failed), error)
                    }
                }
            }
        )
    }

    private var playerPictureInPictureState = PlayerPictureInPictureState()

    private var pictureInPictureActionHandler: ((PlaybackPictureInPictureAction) -> Unit)? = null
    private var playerStopKeyHandler: (() -> Unit)? = null
    private var pictureInPictureReceiverRegistered = false
    private val pictureInPictureActionReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != PIP_ACTION_BROADCAST) return
            val action = PlaybackPictureInPictureAction.entries
                .firstOrNull { it.name == intent.getStringExtra(PIP_ACTION_EXTRA) } ?: return
            pictureInPictureActionHandler?.invoke(action)
        }
    }

    private val startupLanguage = MutableStateFlow(cachedStartupLanguage)
    private val startupTheme = MutableStateFlow(cachedStartupTheme)
    private val startupTimedOut = MutableStateFlow(false)

    // Set from a SideEffect once the composition has applied the loaded language and theme.
    @Volatile private var startupUiComposed = false

    private val isTvDevice by lazy { isTelevisionDevice() }

    // Touch devices only: whether the current screen hides the system bars, and whether the bar icons are dark.
    private var touchImmersive = false
    private var touchLightSystemBars = false

    override fun onCreate(savedInstanceState: Bundle?) {
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build()
            )
        }
        super.onCreate(savedInstanceState)
        // Disable legacy window-fitting so Compose receives IME insets directly.
        // This fixes keyboard-covers-input-field on API 30+ where adjustResize is
        // ignored when the theme sets windowFullscreen=true.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyImmersiveSystemUi()
        externalPlaybackTracker.restore(savedInstanceState)
        _pictureInPictureModeFlow.value = isInPictureInPictureMode
        if (supportsPictureInPicture()) {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                pictureInPictureActionReceiver,
                android.content.IntentFilter(PIP_ACTION_BROADCAST),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            pictureInPictureReceiverRegistered = true
        }
        if (shouldHandleLaunchIntent(savedInstanceState != null, intent?.flags ?: 0)) {
            handleExternalIntent(intent)
        }
        if (isTelevisionDevice()) {
            // Lock TVs to landscape — the manifest uses "unspecified" so phones/tablets
            // can freely rotate, but TV UI is designed for landscape only.
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        holdFirstDrawUntilStartupPreferencesApplied()
        loadStartupPreferences()
        setContent {
            val loadedLanguage by startupLanguage.collectAsState()
            val loadedTheme by startupTheme.collectAsState()
            val startupTimedOutState by startupTimedOut.collectAsState()
            val startupReady = isStartupReady(
                languageLoaded = loadedLanguage != null,
                themeLoaded = loadedTheme != null,
                timedOut = startupTimedOutState
            )
            SideEffect { if (startupReady) startupUiComposed = true }
            // Nothing is drawn before the saved language and theme are known (the first draw is
            // held too), so the UI never flashes in the system language or the default theme.
            if (!startupReady) return@setContent
            val appLanguage by preferencesRepository.appLanguage.collectAsState(initial = loadedLanguage ?: "system")
            val appTimeFormat by preferencesRepository.appTimeFormat.collectAsState(initial = com.streamvault.domain.model.AppTimeFormat.SYSTEM)
            val appTheme by preferencesRepository.appTheme.collectAsState(initial = loadedTheme ?: AppTheme.DEFAULT)
            val databaseStartupState by databaseStartupCoordinator.state.collectAsState()
            val streamCheckColors by preferencesRepository.streamCheckColors.collectAsState(initial = true)
            val showCloseButton by preferencesRepository.showCloseButton.collectAsState(initial = false)
            // Checked once after the first frame, so loading the Cast framework stays off the startup path.
            var castAvailable by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { castAvailable = castManager.isSupported() }
            val currentContext = LocalContext.current
            
            val appTextSize by preferencesRepository.appTextSize.collectAsState(
                initial = AppTextSize()
            )
            val systemDensity = androidx.compose.ui.platform.LocalDensity.current
            val textDensity = remember(systemDensity, appTextSize) {
                androidx.compose.ui.unit.Density(
                    systemDensity.density,
                    appTextSize.resolvedScale(systemDensity.fontScale)
                )
            }
            val deviceConfiguration = LocalConfiguration.current
            val configuration = remember(appLanguage, deviceConfiguration, appTextSize, systemDensity) {
                val locale = resolveAppLocale(
                    preferredLanguageTag = appLanguage,
                    baseConfiguration = AppLanguage.baseConfiguration(appLanguage, deviceConfiguration)
                )
                val conf = Configuration(deviceConfiguration)
                conf.fontScale = appTextSize.resolvedScale(systemDensity.fontScale)
                conf.setLocale(locale)
                conf.setLayoutDirection(locale)
                conf
            }
            val localizedContext = remember(configuration, currentContext) {
                val configurationContext = currentContext.createConfigurationContext(configuration)
                object : ContextWrapper(currentContext) {
                    override fun getResources(): Resources = configurationContext.resources
                    override fun getAssets(): AssetManager = configurationContext.assets
                    override fun getSystemService(name: String): Any? {
                        return if (name == Context.LAYOUT_INFLATER_SERVICE) {
                            configurationContext.getSystemService(name)
                        } else {
                            super.getSystemService(name)
                        }
                    }
                }
            }

            val layoutDirection = remember(configuration) {
                if (TextUtils.getLayoutDirectionFromLocale(configuration.locales[0]) == View.LAYOUT_DIRECTION_RTL) {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                }
            }

            // Resolved from the device configuration, not the text-scaled one, so the device class is the
            // same at every text size.
            val appLayout = rememberAppLayout()

            CompositionLocalProvider(
                LocalAppLayout provides appLayout,
                androidx.compose.ui.platform.LocalDensity provides textDensity,
                LocalContext provides localizedContext,
                LocalResources provides localizedContext.resources,
                LocalConfiguration provides configuration,
                LocalLayoutDirection provides layoutDirection,
                LocalAppTimeFormat provides appTimeFormat,
                LocalLiveTimeFormat provides appTimeFormat,
                LocalUiTimeFormat provides appTimeFormat.toUiTimeFormat(),
                LocalCastAvailable provides castAvailable,
                LocalStreamCheckColors provides streamCheckColors
            ) {
                StreamVaultTheme(themeId = appTheme.storageValue) {
                    if (appLayout != AppLayout.Tv) {
                        ClearFocusWhenTouchModeStarts()
                        val lightBars = AppPalette.forTheme(appTheme.storageValue).isLight
                        SideEffect { setTouchLightSystemBars(lightBars) }
                    }
                    when (val state = databaseStartupState) {
                        DatabaseStartupState.Opening -> DatabaseStartupScreen(state = state)
                        is DatabaseStartupState.Failed -> DatabaseStartupScreen(
                            state = state,
                            onRetry = {
                                lifecycleScope.launch { databaseStartupCoordinator.open() }
                            },
                            onShareReport = ::shareLatestFailureReport
                        )
                        DatabaseStartupState.Ready -> {
                            AppNavigation(
                                coordinator = appNavigationCoordinator,
                                settingsPlatformHost = settingsPlatformHost,
                                catalogPlatformHost = this@MainActivity,
                                onCloseApp = ::closeApp,
                                showCloseButton = showCloseButton,
                                onImmersiveRouteChanged = ::setTouchImmersive
                            )
                            DamagedDatabaseNotice()
                            SettingsResetNotice(preferencesRecovery)
                            LaunchedEffect(Unit) {
                                dispatchPendingExternalNavigationRequests()
                                window.decorView.doOnPreDraw {
                                    window.decorView.post {
                                        appStartupCoordinator.onFirstUiFrameDrawn(isTelevisionDevice())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        databaseStartupCoordinator.start()
    }

    /** Keeps the system starting window up until the first frame has the saved language and theme. */
    private fun holdFirstDrawUntilStartupPreferencesApplied() {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!startupUiComposed) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    private fun loadStartupPreferences() {
        lifecycleScope.launch {
            try {
                preferencesRepository.appLanguage.collect { language ->
                    cachedStartupLanguage = language
                    startupLanguage.value = language
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation() // a failed read falls back to the timeout below
            }
        }
        lifecycleScope.launch {
            try {
                preferencesRepository.appTheme.collect { theme ->
                    cachedStartupTheme = theme
                    startupTheme.value = theme
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
            }
        }
        lifecycleScope.launch {
            delay(STARTUP_PREFERENCES_TIMEOUT_MS)
            startupTimedOut.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveSystemUi()
        appStartupCoordinator.onAppForegrounded()
        lifecycleScope.launch { appVisibleBackgroundWork.resetDataSyncAllowance() }
        lifecycleScope.launch {
            databaseStartupCoordinator.state.first { it == DatabaseStartupState.Ready }
            appVisibleBackgroundWork.hostPendingDownloads {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            }
        }
    }

    private fun closeApp() {
        // OAuth runs in a separate browser task. Bring the launcher forward before
        // finishing this task so the browser's authorization page is not revealed.
        startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        finishAffinity()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveSystemUi()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        enterPlayerPictureInPictureModeIfEligible()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        _pictureInPictureModeFlow.value = isInPictureInPictureMode
    }

    fun updatePlayerPictureInPictureState(
        enabled: Boolean,
        isPlaying: Boolean,
        videoWidth: Int,
        videoHeight: Int,
        pixelWidthHeightRatio: Float = 1f,
        controls: List<PlaybackPictureInPictureControl> = emptyList()
    ) {
        if (!supportsPictureInPicture()) return
        playerPictureInPictureState = PlayerPictureInPictureState(
            enabled = enabled,
            isPlaying = isPlaying,
            aspectRatio = videoAspectRatioOrNull(videoWidth, videoHeight, pixelWidthHeightRatio),
            controls = controls
        )
        applyPlayerPictureInPictureParams()
    }

    fun setPlayerPictureInPictureActionHandler(handler: ((PlaybackPictureInPictureAction) -> Unit)?) {
        pictureInPictureActionHandler = handler
    }

    fun setPlayerStopKeyHandler(handler: (() -> Unit)?) {
        playerStopKeyHandler = handler
    }

    // Reached when no view took the key, for example after a touch. Android would hand it to the
    // media session, which can only pause. Headsets and the notification talk to the session directly.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handler = playerStopKeyHandler
        if (keyCode != KeyEvent.KEYCODE_MEDIA_STOP || handler == null) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) handler()
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        externalPlaybackTracker.save(outState)
    }

    override fun onDestroy() {
        if (pictureInPictureReceiverRegistered) {
            pictureInPictureReceiverRegistered = false
            runCatching { unregisterReceiver(pictureInPictureActionReceiver) }
        }
        super.onDestroy()
    }

    fun clearPlayerPictureInPictureState() {
        if (!supportsPictureInPicture()) return
        playerPictureInPictureState = PlayerPictureInPictureState()
        applyPlayerPictureInPictureParams()
    }

    fun openPlayer(request: PlayerNavigationRequest) {
        appNavigationCoordinator.submitExternalRequest(
            ExternalNavigationRequest.Player(request)
        )
    }

    fun enterPlayerPictureInPictureModeFromPlayer(): Boolean {
        return enterPlayerPictureInPictureModeIfEligible(requirePlaying = false)
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveSystemUi() {
        if (!isTvDevice) {
            applyTouchSystemBars()
            return
        }
        val decorView = window.decorView
        decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        WindowCompat.getInsetsController(window, decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * Phones and tablets: the status and navigation bars stay visible while browsing and the app draws behind
     * them. Only the player and multi-view hide them, and a swipe brings them back for a moment.
     */
    @Suppress("DEPRECATION")
    private fun applyTouchSystemBars() {
        // The window theme is fullscreen for TV; on a touch device the bars are part of the screen.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // The legacy window theme does not let the app paint behind the bars; without this they stay black.
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attributes = window.attributes
            val shortEdges = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (attributes.layoutInDisplayCutoutMode != shortEdges) {
                attributes.layoutInDisplayCutoutMode = shortEdges
                window.attributes = attributes
            }
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (touchImmersive || isInPictureInPictureMode) {
                hide(WindowInsetsCompat.Type.systemBars())
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
            isAppearanceLightStatusBars = touchLightSystemBars
            isAppearanceLightNavigationBars = touchLightSystemBars
        }
    }

    private fun setTouchImmersive(immersive: Boolean) {
        if (touchImmersive == immersive) return
        touchImmersive = immersive
        applyTouchSystemBars()
    }

    private fun setTouchLightSystemBars(light: Boolean) {
        if (touchLightSystemBars == light) return
        touchLightSystemBars = light
        applyTouchSystemBars()
    }

    override fun openCastRouteChooser() {
        startActivity(Intent(this, CastRouteChooserActivity::class.java))
    }

    private fun enterPlayerPictureInPictureModeIfEligible(requirePlaying: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!supportsPictureInPicture() || isInPictureInPictureMode) {
            return false
        }
        val state = playerPictureInPictureState
        if (!state.enabled || (requirePlaying && !state.isPlaying)) {
            return false
        }
        return runCatching {
            PictureInPictureCompat.enter(this, state)
        }.getOrDefault(false)
    }

    private fun applyPlayerPictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!supportsPictureInPicture()) return
        runCatching {
            PictureInPictureCompat.apply(this, playerPictureInPictureState)
        }
    }

    private fun videoAspectRatioOrNull(
        videoWidth: Int,
        videoHeight: Int,
        pixelWidthHeightRatio: Float = 1f
    ): Rational? {
        if (videoWidth <= 0 || videoHeight <= 0) return null
        val safePixelRatio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        val rawAspectRatio = (videoWidth * safePixelRatio) / videoHeight.toFloat()
        val clampedAspectRatio = rawAspectRatio
            .coerceIn(MIN_PIP_ASPECT_RATIO, MAX_PIP_ASPECT_RATIO)
        val numerator = (clampedAspectRatio * 10_000).toInt().coerceAtLeast(1)
        return Rational(numerator, 10_000)
    }

    private fun supportsPictureInPicture(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private object PictureInPictureCompat {
        fun enter(activity: MainActivity, state: PlayerPictureInPictureState): Boolean {
            val params = build(activity, state)
            activity.setPictureInPictureParams(params)
            return activity.enterPictureInPictureMode(params)
        }

        fun apply(activity: MainActivity, state: PlayerPictureInPictureState) {
            activity.setPictureInPictureParams(build(activity, state))
        }

        private fun build(
            activity: MainActivity,
            state: PlayerPictureInPictureState
        ): android.app.PictureInPictureParams {
            val builder = android.app.PictureInPictureParams.Builder()
            state.aspectRatio?.let { builder.setAspectRatio(it) }
            builder.setActions(buildActions(activity, state.controls))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(state.enabled && state.isPlaying)
            }
            return builder.build()
        }

        private fun buildActions(
            activity: MainActivity,
            controls: List<PlaybackPictureInPictureControl>
        ): List<android.app.RemoteAction> {
            return controls.take(activity.maxNumPictureInPictureActions.coerceAtLeast(0)).map { control ->
                val iconRes = when (control.action) {
                    PlaybackPictureInPictureAction.REWIND -> android.R.drawable.ic_media_rew
                    PlaybackPictureInPictureAction.PLAY -> android.R.drawable.ic_media_play
                    PlaybackPictureInPictureAction.PAUSE -> android.R.drawable.ic_media_pause
                    PlaybackPictureInPictureAction.FORWARD -> android.R.drawable.ic_media_ff
                    PlaybackPictureInPictureAction.PREVIOUS -> android.R.drawable.ic_media_previous
                    PlaybackPictureInPictureAction.NEXT -> android.R.drawable.ic_media_next
                }
                val intent = Intent(PIP_ACTION_BROADCAST)
                    .setPackage(activity.packageName)
                    .putExtra(PIP_ACTION_EXTRA, control.action.name)
                val pendingIntent = android.app.PendingIntent.getBroadcast(
                    activity,
                    control.action.ordinal,
                    intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
                android.app.RemoteAction(
                    android.graphics.drawable.Icon.createWithResource(activity, iconRes),
                    control.label,
                    control.label,
                    pendingIntent
                )
            }
        }
    }

    private fun handleExternalIntent(intent: Intent?) {
        intent ?: return
        // Parsing can copy an imported backup file (up to 16 MiB), so it runs off the main thread.
        // Each parse waits for the previous one so requests are still submitted in arrival order.
        val previous = externalIntentParseJob
        externalIntentParseJob = lifecycleScope.launch {
            previous?.join()
            val request = externalNavigationRequestParser.parseOffMainThread(intent) ?: return@launch
            if (request == ExternalNavigationRequest.UnsupportedFile) {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    R.string.external_file_unsupported,
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            pendingExternalNavigationRequests += request
            dispatchPendingExternalNavigationRequests()
        }
    }

    private var externalIntentParseJob: Job? = null

    private fun dispatchPendingExternalNavigationRequests() {
        if (databaseStartupCoordinator.state.value != DatabaseStartupState.Ready) return
        while (pendingExternalNavigationRequests.isNotEmpty()) {
            appNavigationCoordinator.submitExternalRequest(
                pendingExternalNavigationRequests.removeFirst()
            )
        }
    }

    private fun shareLatestFailureReport() {
        val file = CrashReportStore.latestReportFile(this)
        if (!file.isFile || file.length() <= 0L) return
        runCatching {
            val uri = CrashReportStore.providerUriForFile(this, file)
            startActivity(CrashReportStore.buildShareIntent(uri))
        }
    }
}

@Composable
private fun DatabaseStartupScreen(
    state: DatabaseStartupState,
    onRetry: () -> Unit = {},
    onShareReport: () -> Unit = {}
) {
    val spacing = LocalAppSpacing.current
    val retryFocusRequester = remember { FocusRequester() }
    val isFailed = state is DatabaseStartupState.Failed
    LaunchedEffect(isFailed) {
        // Rule 17: initial focus goes to the primary CTA via an explicit requester.
        if (isFailed) retryFocusRequester.requestFocusSafely()
    }
    BrowseVisualStyle {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(spacing.xxl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // The artwork carries its own navy ground, so the white wordmark stays legible in every theme.
            Image(
                painter = painterResource(R.drawable.startup_logo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier
                    .width(StartupLogoWidth)
                    .padding(bottom = spacing.xl)
                    .clip(RoundedCornerShape(16.dp))
            )
            when (state) {
                DatabaseStartupState.Opening -> {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(R.string.db_startup_preparing),
                        modifier = Modifier.padding(top = spacing.lg),
                        style = MaterialTheme.typography.titleLarge,
                        color = AppColors.TextPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                is DatabaseStartupState.Failed -> {
                    Text(
                        text = stringResource(R.string.db_startup_failed_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = AppColors.TextPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.db_startup_failed_message),
                        modifier = Modifier.padding(top = spacing.md),
                        style = MaterialTheme.typography.bodyLarge,
                        color = AppColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.padding(top = spacing.xl),
                        horizontalArrangement = Arrangement.spacedBy(spacing.md)
                    ) {
                        TvPrimaryButton(
                            onClick = onRetry,
                            modifier = Modifier.focusRequester(retryFocusRequester)
                        ) {
                            androidx.tv.material3.Text(
                                text = stringResource(R.string.db_startup_retry),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TvSecondaryButton(onClick = onShareReport) {
                            androidx.tv.material3.Text(
                                text = stringResource(R.string.db_startup_share_report),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                DatabaseStartupState.Ready -> Unit
            }
        }
    }
    }
}

private val StartupLogoWidth = 300.dp
