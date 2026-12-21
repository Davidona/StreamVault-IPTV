package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SyncMetadataEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.mockito.kotlin.doAnswer
import org.robolectric.RuntimeEnvironment

/** Grace-period purge of orphaned user rows (docs/review/PLAN-stable-content-identity.md §4). */
@RunWith(RobolectricTestRunner::class)
class DatabaseMaintenanceManagerTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var manager: DatabaseMaintenanceManager
    private var searchCleanupDone = false
    private val preferences = org.mockito.kotlin.mock<com.streamvault.data.preferences.PreferencesRepository> {
        onBlocking { isSearchIndexCleanupDone() } doAnswer { searchCleanupDone }
        onBlocking { markSearchIndexCleanupDone() } doAnswer { searchCleanupDone = true }
    }

    private val now = 100L * DAY
    private val binderStamp = now - 31L * DAY

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES))
        manager = DatabaseMaintenanceManager(
            database = db,
            channelDao = db.channelDao(),
            programDao = db.programDao(),
            epgProgrammeDao = db.epgProgrammeDao(),
            episodeDao = db.episodeDao(),
            userContentBindingDao = db.userContentBindingDao(),
            programReminderDao = db.programReminderDao(),
            searchHistoryDao = db.searchHistoryDao(),
            epgSourceDao = db.epgSourceDao(),
            epgSourceRepository = org.mockito.kotlin.mock<com.streamvault.domain.repository.EpgSourceRepository>(),
            providerWorkLocks = ProviderWorkLockRegistry(),
            preferencesRepository = preferences
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `retention deletes only expired rows per provider and per source`() = runBlocking<Unit> {
        val other = PROVIDER + 1
        db.providerDao().insert(ProviderEntity(id = other, name = "Other", type = ProviderType.XTREAM_CODES))
        val expired = 1L
        val alive = now + DAY
        listOf(PROVIDER, other).forEach { p ->
            db.programDao().insertAll(
                (0 until 7).map { programEntity(p, "c$it", end = expired) } +
                    (0 until 3).map { programEntity(p, "k$it", end = alive) }
            )
        }
        val s1 = db.epgSourceDao().insert(com.streamvault.data.local.entity.EpgSourceEntity(name = "s1", url = "http://s1"))
        val s2 = db.epgSourceDao().insert(com.streamvault.data.local.entity.EpgSourceEntity(name = "s2", url = "http://s2"))
        listOf(s1, s2).forEach { s ->
            db.epgProgrammeDao().insertAll(
                (0 until 6).map { epgProgramme(s, "c$it", end = expired) } +
                    (0 until 2).map { epgProgramme(s, "k$it", end = alive) }
            )
        }

        val report = completedReport()

        assertThat(report.deletedPrograms).isEqualTo(14)
        assertThat(report.deletedExternalProgrammes).isEqualTo(12)
        assertThat(db.programDao().countByProvider(PROVIDER)).isEqualTo(3)
        assertThat(db.programDao().countByProvider(other)).isEqualTo(3)
        assertThat(db.epgProgrammeDao().countBySource(s1)).isEqualTo(2)
        assertThat(db.epgProgrammeDao().countBySource(s2)).isEqualTo(2)
    }

    @Test
    fun `chunk delete statements loop until nothing expired is left`() = runBlocking<Unit> {
        db.programDao().insertAll((0 until 5).map { programEntity(PROVIDER, "c$it", end = 1L) } + programEntity(PROVIDER, "keep", end = now))
        var total = 0
        while (true) {
            val deleted = db.programDao().deleteOldForProviderChunk(PROVIDER, now - 1, 2)
            total += deleted
            if (deleted < 2) break
        }
        assertThat(total).isEqualTo(5)
        assertThat(db.programDao().countByProvider(PROVIDER)).isEqualTo(1)
    }

    @Test
    fun `search indexes are rebuilt once per install and the stale entries go`() = runBlocking<Unit> {
        db.movieDao().insert(MovieEntity(name = "Real Movie", streamId = 1, providerId = PROVIDER))
        val sql = db.openHelper.writableDatabase
        fun matches(table: String, term: String): Int =
            sql.query("SELECT COUNT(*) FROM $table WHERE $table MATCH '$term'").use { it.moveToFirst(); it.getInt(0) }
        // An entry for a row that does not exist, as older versions could leave behind.
        sql.execSQL("INSERT INTO movies_fts(docid, name) VALUES (9999, 'Ghost Movie')")
        assertThat(matches("movies_fts", "ghost*")).isEqualTo(1)

        assertThat(manager.rebuildSearchIndexesOnce()).containsExactly("channels_fts", "movies_fts", "series_fts")
        assertThat(searchCleanupDone).isTrue()
        assertThat(matches("movies_fts", "ghost*")).isEqualTo(0)
        assertThat(matches("movies_fts", "real*")).isEqualTo(1)

        // Done: later runs leave the indexes alone.
        sql.execSQL("INSERT INTO movies_fts(docid, name) VALUES (9999, 'Ghost Movie')")
        assertThat(manager.rebuildSearchIndexesOnce()).isEmpty()
        assertThat(matches("movies_fts", "ghost*")).isEqualTo(1)
    }

    @Test
    fun `retention also expires staging rows and rows of deleted providers`() = runBlocking<Unit> {
        val deletedProvider = PROVIDER + 50
        db.programDao().insertAll(
            (0 until 3).map { programEntity(-PROVIDER, "s$it", end = 1L) } +
                (0 until 2).map { programEntity(deletedProvider, "d$it", end = 1L) } +
                programEntity(-PROVIDER, "keep", end = now + DAY)
        )

        val report = completedReport()

        assertThat(report.deletedPrograms).isEqualTo(5)
        assertThat(db.programDao().countByProvider(-PROVIDER)).isEqualTo(1)
        assertThat(db.programDao().countByProvider(deletedProvider)).isEqualTo(0)
    }

    @Test
    fun `maintenance re-keys legacy ascii-lowercased sort names to the catalog sort key`() = runBlocking<Unit> {
        val movieId = db.movieDao().insert(MovieEntity(name = "Élite Movie", streamId = 1, providerId = PROVIDER))
        val plainId = db.movieDao().insert(MovieEntity(name = "Plain Movie", streamId = 2, providerId = PROVIDER))
        val seriesId = db.seriesDao().insert(com.streamvault.data.local.entity.SeriesEntity(name = "Élite Series", seriesId = 1, providerId = PROVIDER))
        val sql = db.openHelper.writableDatabase
        // What migration 98->99 wrote on a device: SQLite lower() is ASCII-only, so a name with an
        // accented capital keeps it (Robolectric's SQLite lowercases Unicode, so spell that out).
        for (table in listOf("movies", "series")) {
            sql.execSQL("UPDATE $table SET sort_name = CASE WHEN name GLOB '*[^ -~]*' THEN name ELSE lower(name) END")
        }
        fun sortName(table: String, id: Long): String =
            sql.query("SELECT sort_name FROM $table WHERE id = $id").use { it.moveToFirst(); it.getString(0) }
        assertThat(sortName("movies", movieId)).isEqualTo("Élite Movie")

        completedReport()

        assertThat(sortName("movies", movieId)).isEqualTo("elite movie")
        assertThat(sortName("movies", plainId)).isEqualTo("plain movie")
        assertThat(sortName("series", seriesId)).isEqualTo("elite series")
    }

    private fun programEntity(provider: Long, channel: String, end: Long) =
        com.streamvault.data.local.entity.ProgramEntity(providerId = provider, channelId = channel, title = "t", startTime = end - 1, endTime = end)

    private fun epgProgramme(source: Long, channel: String, end: Long) =
        com.streamvault.data.local.entity.EpgProgrammeEntity(epgSourceId = source, xmltvChannelId = channel, title = "t", startTime = end - 1, endTime = end)

    @Test
    fun `orphan missing for less than 30 days is kept`() = runBlocking<Unit> {
        insertOrphans(stamp = now - 10L * DAY)
        recordSuccess(live = now - DAY, movie = now - DAY)

        val report = completedReport()

        assertThat(report.deletedStaleFavorites).isEqualTo(0)
        assertThat(report.deletedOrphanHistory).isEqualTo(0)
        assertThat(report.deletedOrphanChannelPreferences).isEqualTo(0)
        assertThat(rowCounts()).isEqualTo(Triple(1, 1, 1))
    }

    @Test
    fun `orphan missing for 30 days without a later successful sync is kept`() = runBlocking<Unit> {
        insertOrphans(stamp = binderStamp)
        recordSuccess(live = binderStamp - DAY, movie = binderStamp - DAY)

        completedReport()

        assertThat(rowCounts()).isEqualTo(Triple(1, 1, 1))
    }

    @Test
    fun `orphan is purged when missing for 30 days and a sync after the grace period succeeded`() = runBlocking<Unit> {
        insertOrphans(stamp = binderStamp)
        recordSuccess(live = binderStamp + 30L * DAY + 1L, movie = binderStamp + 30L * DAY + 1L)

        val report = completedReport()

        assertThat(report.deletedStaleFavorites).isEqualTo(1)
        assertThat(report.deletedOrphanHistory).isEqualTo(1)
        assertThat(report.deletedOrphanChannelPreferences).isEqualTo(1)
        assertThat(rowCounts()).isEqualTo(Triple(0, 0, 0))
    }

    @Test
    fun `orphan is kept when the only successful sync is the one that stamped it`() = runBlocking<Unit> {
        // The box synced (and stamped the rows) 31 days ago, then went offline: nothing confirms the
        // items are still gone, so nothing is purged.
        insertOrphans(stamp = binderStamp)
        recordSuccess(live = binderStamp + DAY, movie = binderStamp + DAY)

        val report = completedReport()

        assertThat(report.deletedStaleFavorites).isEqualTo(0)
        assertThat(report.deletedOrphanHistory).isEqualTo(0)
        assertThat(report.deletedOrphanChannelPreferences).isEqualTo(0)
        assertThat(rowCounts()).isEqualTo(Triple(1, 1, 1))
    }

    @Test
    fun `a stamped row that is bound again is never purged`() = runBlocking<Unit> {
        val channelId = db.channelDao().insert(ChannelEntity(name = "Alive", streamId = 5, providerId = PROVIDER))
        db.favoriteDao().insert(
            FavoriteEntity(providerId = PROVIDER, contentId = channelId, contentType = ContentType.LIVE, catalogMissingSince = binderStamp)
        )
        recordSuccess(live = now, movie = now)

        completedReport()

        assertThat(rowCounts().first).isEqualTo(1)
    }

    @Test
    fun `stamped row without a key follows the same rule`() = runBlocking<Unit> {
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = 4_242L, contentType = ContentType.MOVIE, providerId = PROVIDER,
                title = "Legacy orphan", lastWatchedAt = 1L, catalogMissingSince = binderStamp
            )
        )
        assertThat(db.playbackHistoryDao().getAllSync().single().remoteContentId).isNull()
        recordSuccess(live = 0L, movie = binderStamp + 30L * DAY + 1L)

        assertThat(completedReport().deletedOrphanHistory).isEqualTo(1)
    }

    @Test
    fun `provider deletion still cascades to user rows`() = runBlocking<Unit> {
        insertOrphans(stamp = now)
        val channelId = db.channelDao().insert(ChannelEntity(name = "Bound", streamId = 9, providerId = PROVIDER))
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = channelId, contentType = ContentType.LIVE))

        db.providerDao().delete(PROVIDER)

        assertThat(rowCounts()).isEqualTo(Triple(0, 0, 0))
    }

    private suspend fun completedReport(): DatabaseMaintenanceManager.MaintenanceReport {
        val result = manager.runDailyMaintenance(now)
        return (result as DatabaseMaintenanceManager.MaintenanceRunResult.Completed).report
    }

    /** One orphan per user table: its catalog row is gone, the stamp is set as the binder would. */
    private suspend fun insertOrphans(stamp: Long) {
        val channelId = db.channelDao().insert(ChannelEntity(name = "Gone", streamId = 1, providerId = PROVIDER))
        val movieId = db.movieDao().insert(MovieEntity(name = "Gone film", streamId = 2, providerId = PROVIDER))
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = channelId, contentType = ContentType.LIVE))
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(contentId = movieId, contentType = ContentType.MOVIE, providerId = PROVIDER, title = "Gone film", lastWatchedAt = 1L)
        )
        db.channelPreferenceDao().upsert(
            ChannelPreferenceEntity(providerId = PROVIDER, channelId = channelId, aspectRatio = "16:9", updatedAt = 1L)
        )
        db.channelDao().deleteById(channelId)
        db.movieDao().deleteById(movieId)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("UPDATE favorites SET catalog_missing_since = $stamp")
        sql.execSQL("UPDATE playback_history SET catalog_missing_since = $stamp")
        sql.execSQL("UPDATE channel_preferences SET catalog_missing_since = $stamp")
    }

    private suspend fun recordSuccess(live: Long, movie: Long) {
        db.syncMetadataDao().insertOrUpdate(
            SyncMetadataEntity(providerId = PROVIDER, lastLiveSuccess = live, lastMovieSuccess = movie)
        )
    }

    private fun rowCounts(): Triple<Int, Int, Int> {
        val sql = db.openHelper.readableDatabase
        fun count(table: String) = sql.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
        return Triple(count("favorites"), count("playback_history"), count("channel_preferences"))
    }

    private companion object {
        const val PROVIDER = 1L
        const val DAY = 24L * 60 * 60 * 1000
    }
}
