package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ProviderConfigRevisionDao
import com.streamvault.data.local.entity.ProviderConfigRevisionEntity
import com.streamvault.data.local.entity.ProviderConfigRevisionState
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Retirement of failed provider edits and the heartbeat that keeps an in-flight edit alive. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderSyncWorkerEditRecoveryTest {

    private class SetupFailure(
        override val kind: ProviderSetupFailureKind,
        override val statusCode: Int? = null,
        cause: Throwable? = null
    ) : Exception("failure $kind $statusCode", cause), ProviderSetupFailure

    private fun revision(
        state: ProviderConfigRevisionState = ProviderConfigRevisionState.SYNCING,
        updatedAt: Long = 1_000_000L
    ) = ProviderConfigRevisionEntity(
        providerId = 7L,
        revision = 3L,
        configJson = "{}",
        state = state,
        createdAt = 1L,
        updatedAt = updatedAt
    )

    // ── failure classification ─────────────────────────────────────

    @Test
    fun `rejected or unreadable credentials are definitive`() {
        assertThat(ProviderEditFailureClassifier.isDefinitive(SetupFailure(ProviderSetupFailureKind.AUTHENTICATION))).isTrue()
        assertThat(ProviderEditFailureClassifier.isDefinitive(SetupFailure(ProviderSetupFailureKind.CREDENTIALS_UNREADABLE))).isTrue()
    }

    @Test
    fun `transient failure kinds are not definitive`() {
        listOf(
            ProviderSetupFailureKind.NETWORK,
            ProviderSetupFailureKind.PARSING,
            ProviderSetupFailureKind.RESPONSE_TOO_LARGE
        ).forEach { kind ->
            assertThat(ProviderEditFailureClassifier.isDefinitive(SetupFailure(kind, statusCode = 404))).isFalse()
        }
    }

    @Test
    fun `request failures are definitive only for permanent client errors`() {
        listOf(400, 401, 403, 404, 410, 499).forEach { status ->
            assertThat(ProviderEditFailureClassifier.isDefinitive(SetupFailure(ProviderSetupFailureKind.REQUEST, status)))
                .isTrue()
        }
        listOf(null, 200, 399, 408, 429, 500, 503, 599).forEach { status ->
            assertThat(ProviderEditFailureClassifier.isDefinitive(SetupFailure(ProviderSetupFailureKind.REQUEST, status)))
                .isFalse()
        }
    }

    @Test
    fun `illegal argument subclasses are definitive`() {
        assertThat(ProviderEditFailureClassifier.isDefinitive(NumberFormatException("port"))).isTrue()
    }

    @Test
    fun `other exceptions are not definitive`() {
        assertThat(ProviderEditFailureClassifier.isDefinitive(RuntimeException("boom"))).isFalse()
        assertThat(ProviderEditFailureClassifier.isDefinitive(IllegalStateException("state"))).isFalse()
        assertThat(ProviderEditFailureClassifier.isDefinitive(java.net.SocketTimeoutException("slow"))).isFalse()
    }

    @Test
    fun `the cause chain is searched up to sixteen levels`() {
        fun chainWithFailureAt(position: Int): Throwable {
            var error: Throwable = SetupFailure(ProviderSetupFailureKind.AUTHENTICATION)
            repeat(position) { error = RuntimeException("wrapper", error) }
            return error
        }

        assertThat(ProviderEditFailureClassifier.isDefinitive(chainWithFailureAt(15))).isTrue()
        assertThat(ProviderEditFailureClassifier.isDefinitive(chainWithFailureAt(16))).isFalse()
    }

    @Test
    fun `a self referencing cause does not loop`() {
        val selfCause = object : Exception("self") {
            override val cause: Throwable? get() = this
        }

        assertThat(ProviderEditFailureClassifier.isDefinitive(selfCause)).isFalse()
    }

    @Test
    fun `a cause cycle is cut by the depth limit`() {
        lateinit var first: Exception
        val second = object : Exception("second") {
            override val cause: Throwable? get() = first
        }
        first = object : Exception("first") {
            override val cause: Throwable? get() = second
        }

        assertThat(ProviderEditFailureClassifier.isDefinitive(first)).isFalse()
    }

    // ── revision state helpers ─────────────────────────────────────

    @Test
    fun `pending and failed revisions are not obsolete`() {
        listOf(ProviderConfigRevisionState.PENDING, ProviderConfigRevisionState.FAILED).forEach { state ->
            assertThat(isObsoleteProviderConfigRevision(revision(state), providerExists = true)).isFalse()
        }
    }

    @Test
    fun `sync progress needs a plausible heartbeat time`() {
        val now = 10_000_000L

        assertThat(isProviderConfigRevisionSyncInProgress(null, now)).isFalse()
        assertThat(isProviderConfigRevisionSyncInProgress(revision(updatedAt = now), now)).isTrue()
        assertThat(isProviderConfigRevisionSyncInProgress(revision(updatedAt = 0L), now)).isFalse()
        assertThat(isProviderConfigRevisionSyncInProgress(revision(updatedAt = -5L), now)).isFalse()
        assertThat(
            isProviderConfigRevisionSyncInProgress(revision(updatedAt = now - PROVIDER_EDIT_STALE_SYNC_MILLIS + 1), now)
        ).isTrue()
        assertThat(
            isProviderConfigRevisionSyncInProgress(revision(updatedAt = now - PROVIDER_EDIT_STALE_SYNC_MILLIS), now)
        ).isFalse()
    }

    @Test
    fun `only a syncing revision can be in progress`() {
        val now = 10_000_000L
        listOf(
            ProviderConfigRevisionState.PENDING,
            ProviderConfigRevisionState.FAILED,
            ProviderConfigRevisionState.COMMITTED,
            ProviderConfigRevisionState.SUPERSEDED
        ).forEach { state ->
            assertThat(isProviderConfigRevisionSyncInProgress(revision(state, updatedAt = now), now)).isFalse()
        }
    }

    // ── heartbeat ──────────────────────────────────────────────────

    @Test
    fun `a quick edit sync never heartbeats and returns the block result`() = runTest {
        val dao: ProviderConfigRevisionDao = mock()

        val result = withProviderConfigRevisionHeartbeat(dao, 7L, 3L) { "done" }

        assertThat(result).isEqualTo("done")
        verify(dao, never()).heartbeatSyncing(any(), any(), any())
    }

    @Test
    fun `a long edit sync heartbeats every interval and stops when it finishes`() = runTest {
        val dao: ProviderConfigRevisionDao = mock()

        withProviderConfigRevisionHeartbeat(dao, 7L, 3L) { delay(PROVIDER_EDIT_HEARTBEAT_MILLIS * 3 + 5_000L) }
        advanceTimeBy(PROVIDER_EDIT_HEARTBEAT_MILLIS * 10)

        val updatedAt = argumentCaptor<Long>()
        verify(dao, times(3)).heartbeatSyncing(eq(7L), eq(3L), updatedAt.capture())
        assertThat(updatedAt.allValues.all { it > 0L }).isTrue()
    }

    @Test
    fun `a sync that ends just after the first interval heartbeats once`() = runTest {
        val dao: ProviderConfigRevisionDao = mock()

        withProviderConfigRevisionHeartbeat(dao, 7L, 3L) { delay(PROVIDER_EDIT_HEARTBEAT_MILLIS + 1L) }

        verify(dao, times(1)).heartbeatSyncing(eq(7L), eq(3L), any())
    }

    @Test
    fun `a failing heartbeat write is ignored and later heartbeats continue`() = runTest {
        val dao: ProviderConfigRevisionDao = mock()
        whenever(dao.heartbeatSyncing(any(), any(), any())).thenThrow(IllegalStateException("database locked"))

        val result = withProviderConfigRevisionHeartbeat(dao, 7L, 3L) {
            delay(PROVIDER_EDIT_HEARTBEAT_MILLIS * 2 + 1L)
            42
        }

        assertThat(result).isEqualTo(42)
        verify(dao, times(2)).heartbeatSyncing(any(), any(), any())
    }

    @Test
    fun `a failing sync propagates its error and stops the heartbeat`() = runTest {
        val dao: ProviderConfigRevisionDao = mock()

        val failure = runCatching {
            withProviderConfigRevisionHeartbeat(dao, 7L, 3L) {
                delay(PROVIDER_EDIT_HEARTBEAT_MILLIS + 1L)
                throw IllegalArgumentException("rejected edit")
            }
        }.exceptionOrNull()
        advanceTimeBy(PROVIDER_EDIT_HEARTBEAT_MILLIS * 10)

        assertThat(failure).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo("rejected edit")
        verify(dao, times(1)).heartbeatSyncing(any(), any(), any())
    }

    @Test
    fun `heartbeat constants keep the stale window well above the heartbeat interval`() {
        assertThat(PROVIDER_EDIT_HEARTBEAT_MILLIS).isEqualTo(30_000L)
        assertThat(PROVIDER_EDIT_STALE_SYNC_MILLIS).isEqualTo(5 * 60 * 1000L)
    }
}
