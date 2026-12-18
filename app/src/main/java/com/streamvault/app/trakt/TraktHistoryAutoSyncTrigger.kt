package com.streamvault.app.trakt

import android.content.Context
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktFeaturePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Starts a history import as soon as a Trakt account is connected (or History import and upload
 * is switched back on) if this account has never completed an import on this device, instead of
 * waiting up to 12 hours for the periodic run.
 */
@Singleton
class TraktHistoryAutoSyncTrigger internal constructor(
    private val account: TraktAccount,
    private val preferences: TraktFeaturePreferences,
    private val hasImported: (String) -> Boolean,
    private val enqueueNow: () -> Unit,
    private val scope: CoroutineScope
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        account: TraktAccount,
        preferences: TraktFeaturePreferences
    ) : this(
        account = account,
        preferences = preferences,
        hasImported = { username -> TraktHistoryAutoSyncWorker.hasImported(context, username) },
        enqueueNow = { TraktHistoryAutoSyncWorker.enqueueNow(context) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    )

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            combine(account.state, preferences.historySyncEnabled) { state, enabled ->
                importCandidate(state, enabled)
            }
                .distinctUntilChanged()
                .collect { username ->
                    if (username != null && !hasImported(username)) enqueueNow()
                }
        }
    }

    internal companion object {
        /** The signed-in username when an automatic import may run, otherwise null. */
        fun importCandidate(state: TraktAccountState, enabled: Boolean): String? =
            state.username?.takeIf { enabled && state.connected && it.isNotBlank() }
    }
}
