@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.system.presentation.welcome

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.layout.AdaptiveRow
import com.streamvault.core.ui.layout.currentAppLayout

import androidx.compose.foundation.layout.FlowRow

import com.streamvault.core.ui.layout.isPortraitLayout

import com.streamvault.core.ui.design.browseBackdrop
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.system.R
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.sync.Section
import com.streamvault.domain.usecase.M3uProviderSetupCommand
import com.streamvault.domain.usecase.ValidateAndAddProvider
import com.streamvault.domain.usecase.XtreamProviderSetupCommand
import com.streamvault.feature.system.api.SystemWelcomePort
import com.streamvault.feature.system.api.WelcomeSyncProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class WelcomeViewModel @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val validateAndAddProvider: ValidateAndAddProvider,
    private val welcomePort: SystemWelcomePort,
) : ViewModel() {

    private val _hasProviders = MutableStateFlow<Boolean?>(null)
    val hasProviders: StateFlow<Boolean?> = _hasProviders.asStateFlow()

    private val _isLoadingSlow = MutableStateFlow(false)

    /**
     * True once the provider list has not arrived after [SLOW_LOADING_THRESHOLD_MS]. A background refresh can hold
     * the database for minutes, and the screen then says so instead of repeating the same "preparing" line.
     */
    val isLoadingSlow: StateFlow<Boolean> = _isLoadingSlow.asStateFlow()

    private val _dontAskAgainAtStartup = MutableStateFlow<Boolean?>(null)
    val dontAskAgainAtStartup: StateFlow<Boolean?> = _dontAskAgainAtStartup.asStateFlow()

    private val _dontAskProviderSetupAgain = MutableStateFlow(false)
    val dontAskProviderSetupAgain: StateFlow<Boolean> = _dontAskProviderSetupAgain.asStateFlow()

    private val acceptingProgress = MutableStateFlow(true)

    val syncProgress: StateFlow<WelcomeSyncProgress?> =
        combine(welcomePort.syncProgress, acceptingProgress) { progress, accept ->
            if (accept) progress else null
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            val savedPreference = welcomePort.dontAskProviderSetupAgain.first()
            _dontAskProviderSetupAgain.value = savedPreference
            _dontAskAgainAtStartup.value = savedPreference
        }
        viewModelScope.launch {
            maybeSeedDevProvider()
            providerRepository.getProviders()
                .map { it.isNotEmpty() }
                .collect { _hasProviders.value = it }
        }
        viewModelScope.launch {
            delay(SLOW_LOADING_THRESHOLD_MS)
            if (_hasProviders.value == null) _isLoadingSlow.value = true
        }
        viewModelScope.launch {
            _hasProviders
                .filterNotNull()
                .first()
            acceptingProgress.value = false
        }
    }

    companion object {
        /** How long the provider list may stay unknown before the loading card explains the wait. */
        const val SLOW_LOADING_THRESHOLD_MS = 10_000L
    }

    fun setDontAskProviderSetupAgain(dontAskAgain: Boolean) {
        _dontAskProviderSetupAgain.value = dontAskAgain
        viewModelScope.launch {
            welcomePort.setDontAskProviderSetupAgain(dontAskAgain)
        }
    }

    fun continueAfterSaving(onContinue: () -> Unit) {
        viewModelScope.launch {
            welcomePort.setDontAskProviderSetupAgain(dontAskProviderSetupAgain.value)
            onContinue()
        }
    }

    private suspend fun maybeSeedDevProvider() {
        if (providerRepository.getProviders().first().isNotEmpty()) return

        val devConfig = welcomePort.devProviderConfig
        val xtreamServer = devConfig.xtreamServer
        val xtreamUser = devConfig.xtreamUsername
        val xtreamPass = devConfig.xtreamPassword
        if (xtreamServer.isNotBlank() && xtreamUser.isNotBlank() && xtreamPass.isNotBlank()) {
            validateAndAddProvider.loginXtream(
                XtreamProviderSetupCommand(
                    serverUrl = xtreamServer,
                    username = xtreamUser,
                    password = xtreamPass,
                    name = devConfig.xtreamName.ifBlank { "Dev (seeded)" }
                )
            )
            return
        }

        val m3uUrl = devConfig.m3uUrl
        if (m3uUrl.isNotBlank()) {
            validateAndAddProvider.addM3u(
                M3uProviderSetupCommand(
                    url = m3uUrl,
                    name = devConfig.m3uName.ifBlank { "Dev M3U (seeded)" }
                )
            )
        }
    }
}

@Composable
fun WelcomeScreen(
    onNavigateToHome: () -> Unit,
    startupReady: Boolean = true,
    onNavigateToSetup: () -> Unit,
    viewModel: WelcomeViewModel = hiltViewModel()
) {
    val hasProviders by viewModel.hasProviders.collectAsStateWithLifecycle()
    val syncProgress by viewModel.syncProgress.collectAsStateWithLifecycle()
    val isLoadingSlow by viewModel.isLoadingSlow.collectAsStateWithLifecycle()
    val dontAskAgainAtStartup by viewModel.dontAskAgainAtStartup.collectAsStateWithLifecycle()
    val dontAskProviderSetupAgain by viewModel.dontAskProviderSetupAgain.collectAsStateWithLifecycle()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(hasProviders, startupReady, dontAskAgainAtStartup, lifecycle) {
        // Coming back from setup, the answer can arrive during the transition, when navigation is ignored.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            when (hasProviders) {
                true -> if (startupReady) onNavigateToHome()
                false -> if (startupReady && dontAskAgainAtStartup == true) onNavigateToHome()
                null -> Unit
            }
        }
    }

    val displayedProviderState = if (
        dontAskAgainAtStartup == null ||
        (hasProviders == false && dontAskAgainAtStartup == true)
    ) null else hasProviders

    WelcomeContent(
        hasProviders = displayedProviderState,
        syncProgress = syncProgress,
        isLoadingSlow = isLoadingSlow,
        onNavigateToHome = { viewModel.continueAfterSaving(onNavigateToHome) },
        onNavigateToSetup = { viewModel.continueAfterSaving(onNavigateToSetup) },
        dontAskAgain = dontAskProviderSetupAgain,
        onDontAskAgainChanged = viewModel::setDontAskProviderSetupAgain,
    )
}

@Composable
internal fun WelcomeContent(
    hasProviders: Boolean?,
    syncProgress: WelcomeSyncProgress?,
    onNavigateToHome: () -> Unit,
    onNavigateToSetup: () -> Unit,
    dontAskAgain: Boolean = false,
    onDontAskAgainChanged: (Boolean) -> Unit = {},
    isLoadingSlow: Boolean = false,
) {
    if (currentAppLayout().isPhone) {
        WelcomeContentPhone(
            hasProviders = hasProviders,
            syncProgress = syncProgress,
            onNavigateToHome = onNavigateToHome,
            onNavigateToSetup = onNavigateToSetup,
            dontAskAgain = dontAskAgain,
            onDontAskAgainChanged = onDontAskAgainChanged,
            isLoadingSlow = isLoadingSlow,
        )
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .browseBackdrop()
        )

        when (hasProviders) {
            false -> WelcomeStartCard(
                dontAskAgain = dontAskAgain,
                onDontAskAgainChanged = onDontAskAgainChanged,
                onNavigateToHome = onNavigateToHome,
                onNavigateToSetup = onNavigateToSetup,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp)
            )

            else -> WelcomeLoadingCard(
                syncProgress = syncProgress,
                isLoadingSlow = isLoadingSlow,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp)
            )
        }
    }
}

@Composable
private fun WelcomeLoadingCard(
    syncProgress: WelcomeSyncProgress?,
    isLoadingSlow: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = BrowseShapes.Hero,
        colors = SurfaceDefaults.colors(containerColor = AppColors.Surface.copy(alpha = 0.9f))
    ) {
        Column(
        modifier = Modifier.padding(horizontal = 36.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
            val representativeProgress = syncProgress
            val pillLabel = if (representativeProgress != null) {
                stringResource(sectionLabelRes(representativeProgress.section))
            } else {
                stringResource(R.string.app_name)
            }
            val pillColor = if (representativeProgress != null) {
                sectionColor(representativeProgress.section)
            } else {
                AppColors.BrandMuted
            }
            StatusPill(
                label = pillLabel,
                containerColor = pillColor
            )
            Spacer(modifier = Modifier.height(18.dp))
            if (representativeProgress == null) {
                CircularProgressIndicator(color = AppColors.Brand)
                Spacer(modifier = Modifier.height(18.dp))
            }
            Text(
                text = stringResource(R.string.welcome_loading_title),
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            val subtitle = if (representativeProgress != null && representativeProgress.currentLabel.isNotBlank()) {
                representativeProgress.currentLabel
            } else {
                stringResource(welcomeLoadingSubtitleRes(isLoadingSlow))
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary
            )
            if (representativeProgress != null) {
                Spacer(modifier = Modifier.height(14.dp))
                if (representativeProgress.total > 0) {
                    LinearProgressIndicator(
                        progress = { representativeProgress.current.toFloat() / representativeProgress.total.toFloat() },
                        modifier = Modifier.width(260.dp),
                        color = AppColors.Brand,
                        trackColor = AppColors.BrandMuted
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.width(260.dp),
                        color = AppColors.Brand,
                        trackColor = AppColors.BrandMuted
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = pluralStringResource(
                        R.plurals.sync_items_indexed_format,
                        representativeProgress.itemsIndexed,
                        representativeProgress.itemsIndexed
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = AppColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun WelcomeStartCard(
    dontAskAgain: Boolean,
    onDontAskAgainChanged: (Boolean) -> Unit,
    onNavigateToHome: () -> Unit,
    onNavigateToSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .widthIn(max = 720.dp)
            .fillMaxWidth(),
        shape = BrowseShapes.Hero,
        colors = SurfaceDefaults.colors(containerColor = AppColors.Surface.copy(alpha = 0.9f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = if (isPortraitLayout()) 20.dp else 40.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            StatusPill(
                label = stringResource(R.string.app_name),
                containerColor = AppColors.BrandMuted
            )
            Text(
                text = stringResource(R.string.welcome_tagline),
                style = MaterialTheme.typography.headlineMedium,
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.welcome_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            AdaptiveRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TvButton(
                    onClick = onNavigateToSetup,
                    modifier = if (isPortraitLayout()) Modifier.fillMaxWidth() else Modifier.weight(1f)
                ) {
                    Text(text = stringResource(R.string.welcome_setup_provider))
                }
                TvButton(
                    onClick = onNavigateToHome,
                    modifier = if (isPortraitLayout()) Modifier.fillMaxWidth() else Modifier.weight(1f),
                    colors = ButtonDefaults.colors(
                        containerColor = AppColors.SurfaceElevated,
                        focusedContainerColor = Color.White,
                        contentColor = AppColors.TextPrimary
                    )
                ) {
                    Text(text = stringResource(R.string.welcome_setup_later))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = dontAskAgain,
                        role = Role.Checkbox,
                        onValueChange = onDontAskAgainChanged,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = dontAskAgain,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = AppColors.Brand,
                        uncheckedColor = AppColors.TextSecondary,
                        checkmarkColor = Color.White,
                    ),
                )
                Text(
                    text = stringResource(R.string.welcome_dont_ask_again),
                    style = MaterialTheme.typography.bodyLarge,
                    color = AppColors.TextSecondary,
                )
            }
        }
    }
}

internal fun sectionColor(section: Section): Color = when (section) {
    Section.LIVE -> AppColors.Brand
    Section.VOD -> AppColors.Success
    Section.SERIES -> AppColors.Warning
}

internal fun sectionLabelRes(section: Section): Int = when (section) {
    Section.LIVE -> R.string.sync_section_live
    Section.VOD -> R.string.sync_section_vod
    Section.SERIES -> R.string.sync_section_series
}

/** The loading card's default subtitle: the plain line at first, the refresh explanation once the wait is long. */
internal fun welcomeLoadingSubtitleRes(isLoadingSlow: Boolean): Int =
    if (isLoadingSlow) R.string.welcome_loading_subtitle_slow else R.string.welcome_loading_subtitle
