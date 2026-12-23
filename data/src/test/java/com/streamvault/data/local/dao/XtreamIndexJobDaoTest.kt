package com.streamvault.data.local.dao

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class XtreamIndexJobDaoTest {
    @Test
    fun `only jobs left running by an earlier process are queued again`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Fixture", type = ProviderType.XTREAM_CODES))
            val dao = db.xtreamIndexJobDao()
            dao.upsert(XtreamIndexJobEntity(providerId = 1L, section = "LIVE", state = "RUNNING", updatedAt = 10L))
            dao.upsert(XtreamIndexJobEntity(providerId = 1L, section = "MOVIE", state = "RUNNING", updatedAt = 30L))
            dao.upsert(XtreamIndexJobEntity(providerId = 1L, section = "SERIES", state = "PARTIAL", updatedAt = 10L))

            dao.requeueInterrupted(startedAt = 20L)

            assertThat(listOf("LIVE", "MOVIE", "SERIES").map { dao.get(1L, it)?.state })
                .containsExactly("QUEUED", "RUNNING", "PARTIAL").inOrder()
        } finally {
            db.close()
        }
    }
}
