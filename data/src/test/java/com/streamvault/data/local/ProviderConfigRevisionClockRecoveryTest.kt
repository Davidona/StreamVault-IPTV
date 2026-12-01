package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ProviderConfigRevisionEntity
import com.streamvault.data.local.entity.ProviderConfigRevisionState
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ProviderConfigRevisionClockRecoveryTest {

    private lateinit var database: StreamVaultDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StreamVaultDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `process restart recovers future stale and invalid syncing revisions but not live owner`() = runTest {
        val providerDao = database.providerDao()
        val revisionDao = database.providerConfigRevisionDao()
        val now = 10_000L
        val staleBefore = 9_000L

        listOf(
            1L to 10_001L,
            2L to staleBefore,
            3L to 0L,
            4L to 9_999L
        ).forEach { (providerId, updatedAt) ->
            providerDao.insert(
                ProviderEntity(
                    id = providerId,
                    name = "Provider $providerId",
                    type = ProviderType.M3U,
                    serverUrl = "https://example.com/$providerId"
                )
            )
            revisionDao.upsert(
                ProviderConfigRevisionEntity(
                    providerId = providerId,
                    revision = 1L,
                    configJson = "{}",
                    state = ProviderConfigRevisionState.SYNCING,
                    createdAt = 1L,
                    updatedAt = updatedAt
                )
            )
        }

        val candidates = revisionDao.getRecoveryCandidates(now, staleBefore)

        assertThat(candidates.map { it.providerId }).containsExactly(1L, 2L, 3L)
        assertThat(candidates.map { it.providerId }).doesNotContain(4L)
    }

    @Test
    fun `newer edit fences older revision promotion and provider deletion removes stale work`() = runTest {
        val providerDao = database.providerDao()
        val revisionDao = database.providerConfigRevisionDao()
        providerDao.insert(
            ProviderEntity(
                id = 11L,
                name = "Provider",
                type = ProviderType.M3U,
                serverUrl = "https://example.com"
            )
        )
        revisionDao.upsert(
            ProviderConfigRevisionEntity(
                providerId = 11L,
                revision = 1L,
                configJson = "old",
                state = ProviderConfigRevisionState.SYNCING,
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        revisionDao.upsert(
            ProviderConfigRevisionEntity(
                providerId = 11L,
                revision = 2L,
                configJson = "new",
                state = ProviderConfigRevisionState.PENDING,
                createdAt = 2L,
                updatedAt = 2L
            )
        )

        assertThat(revisionDao.markCommitted(11L, 1L, 3L)).isEqualTo(0)
        assertThat(revisionDao.getState(11L, 1L)).isEqualTo(ProviderConfigRevisionState.SYNCING)
        assertThat(revisionDao.claimForSync(11L, 2L, 4L)).isEqualTo(1)
        assertThat(revisionDao.markCommitted(11L, 2L, 5L)).isEqualTo(1)

        providerDao.delete(11L)
        assertThat(revisionDao.get(11L, 1L)).isNull()
        assertThat(revisionDao.get(11L, 2L)).isNull()
    }

    @Test
    fun `rejected or exhausted edits stop blocking recovery while retryable failures stay recoverable`() = runTest {
        val providerDao = database.providerDao()
        val revisionDao = database.providerConfigRevisionDao()
        listOf(21L, 22L, 23L).forEach { providerId ->
            providerDao.insert(
                ProviderEntity(
                    id = providerId,
                    name = "Provider $providerId",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = "https://example.com/$providerId"
                )
            )
        }
        // 21: wrong password, retired as rejected.
        revisionDao.upsert(revision(21L, ProviderConfigRevisionState.SYNCING))
        assertThat(revisionDao.markRejected(21L, 1L, "Invalid credentials", 5L)).isEqualTo(1)
        // 22: transient failure, still recoverable.
        revisionDao.upsert(revision(22L, ProviderConfigRevisionState.SYNCING))
        assertThat(revisionDao.markFailed(22L, 1L, "offline", 5L)).isEqualTo(1)
        // 23: failed too many times.
        revisionDao.upsert(
            revision(23L, ProviderConfigRevisionState.FAILED)
                .copy(attemptCount = com.streamvault.data.local.dao.MAX_PROVIDER_EDIT_RECOVERY_ATTEMPTS)
        )

        assertThat(revisionDao.getRecoverable().map { it.providerId }).containsExactly(22L)
        assertThat(revisionDao.getRecoveryCandidates(10_000L, 9_000L).map { it.providerId })
            .containsExactly(22L)
        assertThat(revisionDao.claimForSync(21L, 1L, 6L)).isEqualTo(0)
        assertThat(revisionDao.claimForSync(23L, 1L, 6L)).isEqualTo(0)
        val rejected = revisionDao.get(21L, 1L)
        assertThat(rejected?.state).isEqualTo(ProviderConfigRevisionState.SUPERSEDED)
        assertThat(rejected?.lastError).isEqualTo("Invalid credentials")
    }

    @Test
    fun `heartbeat keeps a long foreground edit sync out of recovery candidates`() = runTest {
        val providerDao = database.providerDao()
        val revisionDao = database.providerConfigRevisionDao()
        providerDao.insert(
            ProviderEntity(id = 31L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.com")
        )
        revisionDao.upsert(revision(31L, ProviderConfigRevisionState.SYNCING).copy(updatedAt = 1_000L))

        assertThat(revisionDao.heartbeatSyncing(31L, 1L, 9_500L)).isEqualTo(1)

        assertThat(revisionDao.getRecoveryCandidates(10_000L, 9_000L)).isEmpty()
        assertThat(revisionDao.getRecoverable().map { it.providerId }).containsExactly(31L)
    }

    private fun revision(providerId: Long, state: ProviderConfigRevisionState) = ProviderConfigRevisionEntity(
        providerId = providerId,
        revision = 1L,
        configJson = "{}",
        state = state,
        createdAt = 1L,
        updatedAt = 1L
    )
}
