package com.streamvault.app.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.DriveAuthState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchProgressSyncTriggerTest {
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val active = MutableStateFlow(false)
    private val applied = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val calls = mutableListOf<String>()
    private var refreshes = 0
    private val periodic = mutableListOf<Boolean>()

    private fun TestScope.trigger() = WatchProgressSyncTrigger(
        historyChanges = changes,
        active = active,
        remoteChangesApplied = applied,
        requestPush = { calls += if (it) "push-now" else "push-later" },
        requestPull = { calls += "pull" },
        setPeriodicPull = { periodic += it },
        refreshSurfaces = { refreshes++ },
        scope = this.backgroundScope,
    ).also { it.start() }

    @Test
    fun `becoming active pulls then pushes now`() = runTest(UnconfinedTestDispatcher()) {
        trigger()
        active.value = true
        assertThat(calls).containsExactly("pull", "push-now").inOrder()
    }

    @Test
    fun `the background catch-up is scheduled only while active`() = runTest(UnconfinedTestDispatcher()) {
        trigger()
        assertThat(periodic).containsExactly(false)
        active.value = true
        active.value = false
        assertThat(periodic).containsExactly(false, true, false).inOrder()
    }

    @Test
    fun `history changes schedule a delayed push only while active`() = runTest(UnconfinedTestDispatcher()) {
        trigger()
        changes.emit(Unit)
        assertThat(calls).isEmpty()
        active.value = true
        calls.clear()
        changes.emit(Unit)
        assertThat(calls).containsExactly("push-later")
    }

    @Test
    fun `remote changes refresh the tv surfaces`() = runTest(UnconfinedTestDispatcher()) {
        trigger()
        applied.emit(Unit)
        assertThat(refreshes).isEqualTo(1)
    }

    @Test
    fun `active needs the switch and a signed in account`() = runTest {
        val enabled = MutableStateFlow(true)
        val auth = MutableStateFlow<DriveAuthState>(DriveAuthState.SignedOut)
        val flow = WatchProgressSyncTrigger.isActive(enabled, auth)
        assertThat(flow.first()).isFalse()
        auth.value = DriveAuthState.NeedsConsent()
        assertThat(flow.first()).isFalse()
    }

    @Test
    fun `coming to the front pulls and leaving uploads at once`() {
        val calls = mutableListOf<String>()
        val observer = WatchProgressForegroundObserver(
            requestPull = { calls += "pull" },
            requestImmediatePush = { calls += "push" },
        )
        val owner = org.mockito.kotlin.mock<androidx.lifecycle.LifecycleOwner>()
        observer.onStart(owner)
        observer.onStop(owner)
        assertThat(calls).containsExactly("pull", "push").inOrder()
    }
}
