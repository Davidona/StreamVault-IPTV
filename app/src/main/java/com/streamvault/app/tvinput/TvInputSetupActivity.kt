package com.streamvault.app.tvinput

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.media.tv.TvInputInfo
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import com.streamvault.app.AppLanguage
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.streamvault.app.R
import com.streamvault.app.MainActivity
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.AppTheme
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.data.preferences.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@AndroidEntryPoint
class TvInputSetupActivity : ComponentActivity() {
    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    private val viewModel: TvInputSetupViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        // Follow the in-app language chosen in Settings, not only the system language.
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val inputId = intent.getStringExtra(TvInputInfo.EXTRA_INPUT_ID)
            ?: ComponentName(this, StreamVaultTvInputService::class.java).flattenToShortString()
        viewModel.startSetup(inputId)
        setContent {
            val appTheme by preferencesRepository.appTheme.collectAsStateWithLifecycle(initialValue = AppTheme.DEFAULT)
            StreamVaultTheme(themeId = appTheme.storageValue) {
                TvInputSetupRoute(
                    onOpenProviderSetup = {
                        startActivity(
                            Intent(this, MainActivity::class.java)
                                .putExtra(
                                    MainActivity.EXTRA_EXTERNAL_DESTINATION,
                                    AppDestination.ProviderSetup()
                                )
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        )
                    },
                    onRetry = { viewModel.retry() },
                    onFinishSuccess = { resolvedInputId ->
                        setResult(
                            Activity.RESULT_OK,
                            Intent().putExtra(TvInputInfo.EXTRA_INPUT_ID, resolvedInputId)
                        )
                        finish()
                    },
                    onFinishCanceled = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.resumeIfAwaitingProvider()
    }
}

@Composable
private fun TvInputSetupRoute(
    onOpenProviderSetup: () -> Unit,
    onRetry: () -> Unit,
    onFinishSuccess: (String) -> Unit,
    onFinishCanceled: () -> Unit,
    viewModel: TvInputSetupViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.status, uiState.inputId) {
        val resolvedInputId = uiState.inputId
        if (uiState.status == TvInputSetupStatus.SUCCESS && resolvedInputId != null) {
            delay(350)
            onFinishSuccess(resolvedInputId)
        }
    }

    TvInputSetupScreen(
        uiState = uiState,
        onOpenProviderSetup = onOpenProviderSetup,
        onRetry = onRetry,
        onCancel = onFinishCanceled
    )
}

@Composable
private fun TvInputSetupScreen(
    uiState: TvInputSetupUiState,
    onOpenProviderSetup: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }
    LaunchedEffect(uiState.status) {
        // Initial focus goes to the primary CTA of the state that has one.
        if (uiState.status == TvInputSetupStatus.NO_PROVIDER || uiState.status == TvInputSetupStatus.ERROR) {
            primaryFocusRequester.requestFocus()
        }
    }
    BrowseVisualStyle {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Canvas),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AppColors.Surface,
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .padding(24.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = when (uiState.status) {
                        TvInputSetupStatus.SCANNING -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_scanning_title)
                        TvInputSetupStatus.SUCCESS -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_success_title)
                        TvInputSetupStatus.NO_PROVIDER -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_no_provider_title)
                        TvInputSetupStatus.ERROR -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_error_title)
                        TvInputSetupStatus.IDLE -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_idle_title)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = AppColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = when (uiState.status) {
                        TvInputSetupStatus.SCANNING -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_scanning_body)
                        TvInputSetupStatus.SUCCESS -> uiState.providerName
                        ?.let { androidx.compose.ui.res.stringResource(R.string.tv_input_setup_synced_format, it) }
                        ?: androidx.compose.ui.res.stringResource(R.string.tv_input_setup_success_body)
                        TvInputSetupStatus.NO_PROVIDER -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_no_provider_body)
                        TvInputSetupStatus.ERROR -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_error_body)
                        TvInputSetupStatus.IDLE -> androidx.compose.ui.res.stringResource(R.string.tv_input_setup_idle_body)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = AppColors.TextSecondary,
                    textAlign = TextAlign.Center
                )

                if (uiState.status == TvInputSetupStatus.SCANNING) {
                    CircularProgressIndicator(color = AppColors.Brand)
                }

                if (uiState.providerName != null && uiState.status != TvInputSetupStatus.NO_PROVIDER) {
                    Text(
                        text = androidx.compose.ui.res.stringResource(
                            R.string.tv_input_setup_source_format,
                            uiState.providerName
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.Brand
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                when (uiState.status) {
                    TvInputSetupStatus.NO_PROVIDER -> {
                        TvPrimaryButton(
                            onClick = onOpenProviderSetup,
                            modifier = Modifier.focusRequester(primaryFocusRequester)
                        ) {
                            SetupButtonLabel(androidx.compose.ui.res.stringResource(R.string.tv_input_setup_open_setup))
                        }
                        TvSecondaryButton(onClick = onRetry) {
                            SetupButtonLabel(androidx.compose.ui.res.stringResource(R.string.tv_input_setup_try_scan_again))
                        }
                        TvTertiaryButton(onClick = onCancel) {
                            SetupButtonLabel(androidx.compose.ui.res.stringResource(R.string.settings_cancel))
                        }
                    }
                    TvInputSetupStatus.ERROR -> {
                        TvPrimaryButton(
                            onClick = onRetry,
                            modifier = Modifier.focusRequester(primaryFocusRequester)
                        ) {
                            SetupButtonLabel(androidx.compose.ui.res.stringResource(R.string.tv_input_setup_retry_scan))
                        }
                        TvTertiaryButton(onClick = onCancel) {
                            SetupButtonLabel(androidx.compose.ui.res.stringResource(R.string.settings_cancel))
                        }
                    }
                    TvInputSetupStatus.SUCCESS -> {
                        Text(
                            text = androidx.compose.ui.res.stringResource(R.string.tv_input_setup_success_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
    }
}

@Composable
private fun SetupButtonLabel(text: String) {
    androidx.tv.material3.Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@HiltViewModel
class TvInputSetupViewModel @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val tvInputChannelSyncManager: TvInputChannelSyncManager
) : ViewModel() {
    private val _uiState = MutableStateFlow(TvInputSetupUiState())
    val uiState: StateFlow<TvInputSetupUiState> = _uiState.asStateFlow()

    fun startSetup(inputId: String) {
        if (_uiState.value.status == TvInputSetupStatus.SCANNING) return
        scan(inputId)
    }

    fun retry() {
        val inputId = _uiState.value.inputId ?: return
        scan(inputId)
    }

    fun resumeIfAwaitingProvider() {
        val state = _uiState.value
        if (state.status == TvInputSetupStatus.NO_PROVIDER && state.inputId != null) {
            scan(state.inputId)
        }
    }

    private fun scan(inputId: String) {
        viewModelScope.launch {
            _uiState.value = TvInputSetupUiState(
                inputId = inputId,
                status = TvInputSetupStatus.SCANNING
            )

            val providers = providerRepository.getProviders().first()
            if (providers.isEmpty()) {
                _uiState.value = TvInputSetupUiState(
                    inputId = inputId,
                    status = TvInputSetupStatus.NO_PROVIDER
                )
                return@launch
            }

            // The TV input gets its own provider when the app has none active; the app's active
            // provider is never switched behind the user's back.
            val choice = chooseTvInputSetupProvider(
                activeProvider = providerRepository.getActiveProvider().first(),
                tvInputProviderId = tvInputChannelSyncManager.tvInputProviderId(),
                providers = providers
            ) ?: return@launch
            if (choice.pinForTvInput) {
                tvInputChannelSyncManager.setTvInputProvider(choice.provider.id)
            }
            val tvInputProvider = choice.provider

            val syncResult = tvInputChannelSyncManager.refreshTvInputCatalogResult()
            syncResult.onSuccess {
                _uiState.value = TvInputSetupUiState(
                    inputId = inputId,
                    status = TvInputSetupStatus.SUCCESS,
                    providerName = tvInputProvider.name
                )
            }.onFailure {
                // The UI shows a localized generic message; raw exception text is not user-facing.
                _uiState.value = TvInputSetupUiState(
                    inputId = inputId,
                    status = TvInputSetupStatus.ERROR,
                    providerName = tvInputProvider.name
                )
            }
        }
    }
}

data class TvInputSetupUiState(
    val inputId: String? = null,
    val status: TvInputSetupStatus = TvInputSetupStatus.IDLE,
    val providerName: String? = null
)

enum class TvInputSetupStatus {
    IDLE,
    SCANNING,
    SUCCESS,
    NO_PROVIDER,
    ERROR
}
