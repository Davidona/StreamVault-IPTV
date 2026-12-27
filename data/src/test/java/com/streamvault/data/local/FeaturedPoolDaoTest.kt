package com.streamvault.data.local

import androidx.room.Room
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The featured card picks from a bounded pool, not from the whole library. */
@RunWith(RobolectricTestRunner::class)
class FeaturedPoolDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = 1L, name = "Synthetic", type = ProviderType.M3U, serverUrl = "https://example.org")
            )
            database.movieDao().insertAll(
                listOf(
                    movie(1, "Old", addedAt = 10, release = "2024-05-01"),
                    movie(2, "New", addedAt = 30, release = "2001-01-01"),
                    movie(3, "Hidden", addedAt = 50, release = "2025-01-01", category = 9),
                    movie(4, "Adult", addedAt = 60, release = "2025-02-01", adult = true),
                    movie(5, "Odd date", addedAt = 20, release = "31-12-2023")
                )
            )
        }
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `newest and latest release are limited and leave out hidden and adult titles`() = runBlocking {
        assertEquals(listOf("New", "Odd date"), pool("NEWEST", limit = 2))
        assertEquals(listOf("Old", "New"), pool("LATEST_RELEASE", limit = 2))
    }

    @Test
    fun `a sample is the same for the same multiplier`() = runBlocking {
        assertEquals(pool("SAMPLE", limit = 2), pool("SAMPLE", limit = 2))
    }

    private suspend fun pool(orderBy: String, limit: Int): List<String> =
        database.movieDao().getFeaturedPool(1L, orderBy, listOf(9L), true, 7_919L, limit).first().map { it.name }

    private fun movie(id: Long, name: String, addedAt: Long, release: String, category: Long? = null, adult: Boolean = false) =
        MovieEntity(
            id = id, providerId = 1L, streamId = id, name = name, addedAt = addedAt,
            releaseDate = release, categoryId = category, isAdult = adult
        )
}
