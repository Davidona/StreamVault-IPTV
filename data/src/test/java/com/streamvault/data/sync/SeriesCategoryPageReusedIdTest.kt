package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SeriesCategoryPageReusedIdTest {
    @Test
    fun `a category page drops the loaded details when an id now names another show`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Fixture", type = ProviderType.STALKER_PORTAL))
            fun loaded(id: Long, name: String) = SeriesEntity(
                seriesId = id, name = name, providerId = 1L, plot = "Old plot", tmdbId = id + 100L,
                cacheState = "DETAIL_HYDRATED", detailHydratedAt = 5L
            )
            db.seriesDao().insertAll(listOf(loaded(1L, "Northern Lights"), loaded(2L, "Harbor Watch")))

            db.seriesDao().upsertCategoryPage(
                1L,
                listOf(
                    SeriesEntity(seriesId = 1L, name = "Desert Kings", providerId = 1L),
                    SeriesEntity(seriesId = 2L, name = "Harbor Watch HD", providerId = 1L)
                )
            )

            val rows = db.seriesDao().getByProviderSync(1L).associateBy { it.seriesId }
            assertThat(rows.getValue(1L).plot).isNull()
            assertThat(rows.getValue(1L).tmdbId).isNull()
            assertThat(rows.getValue(2L).plot).isEqualTo("Old plot")
            assertThat(rows.getValue(2L).tmdbId).isEqualTo(102L)
        } finally {
            db.close()
        }
    }
}
