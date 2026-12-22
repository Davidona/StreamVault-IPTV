package com.streamvault.data.local.dao

import androidx.room.Room
import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.StalkerLiveCategoryRetryEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StalkerLiveCategoryRetryDaoTest {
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
    fun `first failure inserts and a repeated one updates and counts the attempt`() = runTest {
        insertProvider()
        val dao = database.stalkerLiveCategoryRetryDao()

        dao.recordFailure(1L, 7L, "News", 1L, 100L, "timeout")
        dao.recordFailure(1L, 8L, "Sport", 1L, 100L, "timeout")
        dao.recordFailure(1L, 7L, "World news", 2L, 200L, null)

        assertThat(dao.getForProvider(1L, 2L)).containsExactly(
            StalkerLiveCategoryRetryEntity(1L, 7L, "World news", 2L, 2, 200L, null)
        )
        assertThat(dao.getForProvider(1L, 1L)).containsExactly(
            StalkerLiveCategoryRetryEntity(1L, 8L, "Sport", 1L, 1, 100L, "timeout")
        )
    }

    @Test
    fun `failures are recorded inside an outer transaction`() = runTest {
        insertProvider()
        val dao = database.stalkerLiveCategoryRetryDao()

        database.withTransaction {
            dao.recordFailure(1L, 7L, "News", 1L, 100L, "timeout")
            dao.recordFailure(1L, 7L, "News", 1L, 200L, "timeout")
        }

        assertThat(dao.getForProvider(1L, 1L).single().attemptCount).isEqualTo(2)
    }

    private suspend fun insertProvider() {
        database.providerDao().insert(
            ProviderEntity(
                id = 1L,
                name = "Portal",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "https://example.com"
            )
        )
    }
}
