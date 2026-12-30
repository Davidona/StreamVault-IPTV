package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.PhoneAddQrPanel
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.MoreContentFadeHeight
import com.streamvault.core.ui.design.ProvideClearOfFadeBringIntoView
import com.streamvault.core.ui.design.fadeWhenMoreContentVertically
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.domain.model.stremio.StremioAccount
import com.streamvault.domain.model.stremio.StremioAccountError
import com.streamvault.feature.stremio.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal const val LINK_POLL_INTERVAL_MS = 5_000L
internal const val LINK_POLL_MAX_INTERVAL_MS = 60_000L
internal const val LINK_POLL_MAX_FAILURES = 5

/** Delay before the next link poll: the base interval, doubled for every consecutive failure. */
internal fun linkPollDelayMs(consecutiveFailures: Int): Long =
    (LINK_POLL_INTERVAL_MS shl consecutiveFailures.coerceIn(0, 10)).coerceAtMost(LINK_POLL_MAX_INTERVAL_MS)

@HiltViewModel
class StremioAccountViewModel @Inject constructor(private val account: StremioAccount): ViewModel() {
    val state=account.state
    init {
        account.start()
        viewModelScope.launch { account.load() }
        // One poll loop per link code: collectLatest cancels it when the code clears or changes,
        // and viewModelScope cancels it when the screen is left.
        viewModelScope.launch {
            account.state.map { it.linkCode }.distinctUntilChanged().collectLatest { code ->
                if(code!=null) pollLink()
            }
        }
    }
    /** Polls until cancelled; backs off after errors and gives up (error stays in the state) after repeated ones. */
    private suspend fun pollLink() {
        var failures=0
        while(true) {
            delay(linkPollDelayMs(failures))
            if(account.pollLink()) failures=0 else if(++failures>=LINK_POLL_MAX_FAILURES) return
        }
    }
    fun connect()=action { account.beginLink() }
    fun cancel()=action { account.cancelLink() }
    fun disconnect()=action { account.disconnect() }
    fun sync()=action { account.sync() }
    private fun action(block:suspend () -> Any?) { viewModelScope.launch {
        try { block() } catch(cancel:CancellationException) { throw cancel }
    } }
}

@Composable
internal fun StremioAccountContent(onBack:()->Unit,viewModel:StremioAccountViewModel=hiltViewModel()) {
    androidx.activity.compose.BackHandler(onBack=onBack)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uri=LocalUriHandler.current
    val scrollState=rememberScrollState()
    if (com.streamvault.core.ui.layout.currentAppLayout().isPhone) {
        // No QR panel on a phone: the sign-in link is a public address, offered as an Open in browser button.
        StremioAccountPhone(state, viewModel, onBack)
        return
    }
    // Mixed text and buttons, so the column keeps its own scroll; the fade marks the cut edge and the focused control
    // is scrolled clear of it.
    ProvideClearOfFadeBringIntoView(MoreContentFadeHeight) {
    Column(Modifier.fillMaxSize().fadeWhenMoreContentVertically(scrollState,MoreContentFadeHeight).verticalScroll(scrollState).padding(horizontal=FocusOverflowPadding,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        TvButton(onClick=onBack) { Text(stringResource(R.string.stremio_manage_addons)) }
        Text(stringResource(R.string.stremio_account))
        if(state.connected) {
            Text(state.displayName.orEmpty())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                TvButton(onClick=viewModel::sync,enabled=!state.busy) { Text(stringResource(R.string.stremio_sync_now)) }
                TvButton(onClick=viewModel::disconnect,enabled=!state.busy) { Text(stringResource(R.string.stremio_disconnect)) }
            }
        } else if(state.linkUrl!=null) {
            PhoneAddQrPanel(url=state.linkUrl,title=stringResource(R.string.stremio_account_link),
                description=stringResource(R.string.stremio_account_link),status=state.linkCode,
                startLabel=stringResource(R.string.stremio_connect),stopLabel=stringResource(R.string.stremio_cancel),
                onStart={ state.linkUrl?.let { runCatching { uri.openUri(it) } } },onStop=viewModel::cancel)
        } else {
            Text(stringResource(R.string.stremio_account_sync_description))
            TvButton(onClick=viewModel::connect,enabled=state.ready && !state.busy) { Text(stringResource(R.string.stremio_connect)) }
        }
        if(state.busy) Text(stringResource(R.string.stremio_syncing))
        if(state.failedAddons.isNotEmpty()) Text(stringResource(R.string.stremio_sync_addons_failed,state.failedAddons.joinToString()))
        state.error?.let { error -> Text(stringResource(when(error) {
            StremioAccountError.EXPIRED -> R.string.stremio_link_expired
            StremioAccountError.INCOGNITO -> R.string.stremio_sync_incognito
            else -> R.string.stremio_error_generic
        })) }
        if(state.error==StremioAccountError.STORAGE) {
            TvButton(onClick=viewModel::cancel) { Text(stringResource(R.string.stremio_cancel)) }
        }
        StremioStreamingServiceContent()
    }
    }
}
