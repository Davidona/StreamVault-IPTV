package com.streamvault.data.local

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on the device's own SQLite, which has no upsert before Android 11. */
@RunWith(AndroidJUnit4::class)
class StalkerLiveCategoryRetryIntegrationTest {
    @Test
    fun repeatedFailureIsRecordedOnTheSystemSqlite() = runTest {
        val database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            StreamVaultDatabase::class.java
        ).build()
        try {
            database.providerDao().insert(
                ProviderEntity(id = 1L, name = "Portal", type = ProviderType.STALKER_PORTAL)
            )
            val dao = database.stalkerLiveCategoryRetryDao()

            database.withTransaction {
                dao.recordFailure(1L, 7L, "News", 1L, 100L, "timeout")
                dao.recordFailure(1L, 7L, "News", 1L, 200L, "timeout")
            }

            assertThat(dao.getForProvider(1L, 1L).single().attemptCount).isEqualTo(2)
        } finally {
            database.close()
        }
    }
}
