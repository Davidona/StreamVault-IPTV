package com.streamvault.app.trakt

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktFeaturePreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class TraktHistoryAutoSyncTriggerTest {
    private val state = MutableStateFlow(TraktAccountState())
    private val enabled = MutableStateFlow(true)
    private val imported = mutableSetOf<String>()
    private var enqueued = 0
    private val scope = TestScope(UnconfinedTestDispatcher())

    private fun trigger(): TraktHistoryAutoSyncTrigger {
        val account = mock<TraktAccount>()
        whenever(account.state).thenReturn(state)
        val preferences = mock<TraktFeaturePreferences>()
        whenever(preferences.historySyncEnabled).thenReturn(enabled)
        return TraktHistoryAutoSyncTrigger(
            account = account,
            preferences = preferences,
            hasImported = { it in imported },
            enqueueNow = { enqueued++ },
            scope = scope
        )
    }

    private fun signedIn(username: String) =
        TraktAccountState(configured = true, connected = true, username = username)

    @Test
    fun `connecting an account that never imported starts one import`() {
        trigger().start()
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(0)

        state.value = TraktAccountState(configured = true, connected = true)
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(0)

        state.value = signedIn("viewer")
        state.value = signedIn("viewer").copy(connecting = false, message = null)
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(1)
    }

    @Test
    fun `an account that already imported waits for the periodic run`() {
        imported += "viewer"
        trigger().start()
        state.value = signedIn("viewer")
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(0)
    }

    @Test
    fun `switching history sync back on starts the pending import`() {
        enabled.value = false
        trigger().start()
        state.value = signedIn("viewer")
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(0)

        enabled.value = true
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(1)
    }

    @Test
    fun `start is idempotent`() {
        val trigger = trigger()
        trigger.start()
        trigger.start()
        state.value = signedIn("viewer")
        scope.runCurrent()
        assertThat(enqueued).isEqualTo(1)
    }

    @Test
    fun `candidate needs a connected account, a username and the switch on`() {
        assertThat(TraktHistoryAutoSyncTrigger.importCandidate(signedIn("viewer"), enabled = true)).isEqualTo("viewer")
        assertThat(TraktHistoryAutoSyncTrigger.importCandidate(signedIn("viewer"), enabled = false)).isNull()
        assertThat(TraktHistoryAutoSyncTrigger.importCandidate(TraktAccountState(username = "viewer"), enabled = true)).isNull()
        assertThat(TraktHistoryAutoSyncTrigger.importCandidate(signedIn(" "), enabled = true)).isNull()
    }
}
