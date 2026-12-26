package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.StremioAddonEntity
import com.streamvault.data.local.entity.StremioPlaybackHistoryEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.stremioLibraryKey
import com.streamvault.domain.model.stremio.stremioWatchedKey
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ClearStremioHistoryTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = database.close()

    private suspend fun clear(incognito: Boolean): PreferencesRepository {
        val preferences = mock<PreferencesRepository>()
        whenever(preferences.isIncognitoMode).thenReturn(flowOf(incognito))
        val repository = PlaybackHistoryRepositoryImpl(
            database.playbackHistoryDao(), preferences, database.movieDao(), database.episodeDao(),
            RoomDatabaseTransactionRunner(database), stremioAddonDao = database.stremioAddonDao()
        )
        assertThat(repository.clearAllHistory().isSuccess).isTrue()
        return preferences
    }

    @Test
    fun `clearing the history forgets watched stremio titles and keeps the library`() = runBlocking<Unit> {
        val library = stremioLibraryKey(StremioMediaType.MOVIE, "tt1")
        val watched = stremioWatchedKey(StremioMediaType.MOVIE, "tt1")
        val addons = database.stremioAddonDao()
        addons.insert(
            StremioAddonEntity(
                installUrl = "https://addon.test/manifest.json", manifestId = "addon", name = "Addon", version = "1",
                manifestJson = "{}", enabled = true, sortOrder = 0, createdAt = 1L, updatedAt = 2L,
                catalogSettingsJson = StremioCatalogSettingsCodec.encode(mapOf(library to true, watched to true, "top" to false))
            )
        )
        val before = addons.getAll().single()
        database.stremioPlaybackHistoryDao().upsert(
            StremioPlaybackHistoryEntity(
                contentKey = "key", mediaType = "movie", exactVideoId = "tt1", parentSeriesId = null, title = "Film", posterUrl = null,
                resumePositionMs = 5_000L, totalDurationMs = 60_000L, isWatched = false, lastWatchedAt = 1L,
                catalogOriginKey = "origin", streamOriginKeyHint = null
            )
        )

        clear(incognito = false)

        assertThat(database.stremioPlaybackHistoryDao().getAll()).isEmpty()
        val after = addons.getAll().single()
        assertThat(StremioCatalogSettingsCodec.decode(after.catalogSettingsJson))
            .isEqualTo(mapOf(library to true, "top" to false))
        assertThat(after.copy(catalogSettingsJson = before.catalogSettingsJson)).isEqualTo(before)
    }

    @Test
    fun `the time of the clear is kept in incognito mode too`() = runBlocking<Unit> {
        verify(clear(incognito = true)).setHistoryClearedAtMs(any())
    }
}
