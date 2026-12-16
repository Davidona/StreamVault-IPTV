package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.StalkerIndexJobEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerIndexState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The cancel, mark-DISABLED, purge, resume sequence after a committed config turned sections off. */
@RunWith(RobolectricTestRunner::class)
class ProviderSectionTransitionsTest {
    private lateinit var db: StreamVaultDatabase
    private val purger: ProviderSectionDataPurger = mock()
    private val commands: ProviderSyncCommands = mock()
    private lateinit var transitions: ProviderSectionTransitions

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = XTREAM, name = "Xtream", type = ProviderType.XTREAM_CODES))
        db.providerDao().insert(ProviderEntity(id = STALKER, name = "Stalker", type = ProviderType.STALKER_PORTAL))
        transitions = ProviderSectionTransitions(
            purger = purger,
            syncCommands = commands,
            xtreamIndexJobDao = db.xtreamIndexJobDao(),
            stalkerIndexJobDao = db.stalkerIndexJobDao(),
            snapshots = mock()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `Xtream movies off marks only the movie job disabled, resets its progress and restarts the others`() =
        runBlocking<Unit> {
            seedXtreamJob("LIVE", "SUCCESS")
            seedXtreamJob("MOVIE", "RUNNING", completed = 12, rows = 900, priority = 7L)
            seedXtreamJob("SERIES", "QUEUED")

            val purged = transitions.apply(
                XTREAM, xtream(), xtream(ProviderContentSection.MOVIES), now = 55L
            )

            assertThat(purged).containsExactly(PurgedSection.MOVIES)
            verify(commands).cancelXtreamIndexSync(XTREAM)
            verify(purger).purge(XTREAM, setOf(PurgedSection.MOVIES))
            val movie = db.xtreamIndexJobDao().get(XTREAM, "MOVIE")!!
            assertThat(movie.state).isEqualTo("DISABLED")
            assertThat(movie.completedCategories).isEqualTo(0)
            assertThat(movie.indexedRows).isEqualTo(0)
            assertThat(movie.priorityCategoryId).isNull()
            assertThat(movie.lastSuccessAt).isEqualTo(0L)
            assertThat(movie.updatedAt).isEqualTo(55L)
            assertThat(db.xtreamIndexJobDao().get(XTREAM, "LIVE")!!.state).isEqualTo("SUCCESS")
            assertThat(db.xtreamIndexJobDao().get(XTREAM, "SERIES")!!.state).isEqualTo("QUEUED")
            // Cancelling the unique chain also stopped Series, which still has work queued.
            verify(commands).scheduleXtreamIndexSync(XTREAM)
        }

    @Test
    fun `Xtream index work is not restarted when no remaining section has any`() = runBlocking<Unit> {
        seedXtreamJob("MOVIE", "RUNNING")
        seedXtreamJob("SERIES", "SUCCESS")

        transitions.apply(XTREAM, xtream(), xtream(ProviderContentSection.MOVIES))

        verify(commands).cancelXtreamIndexSync(XTREAM)
        verify(commands, never()).scheduleXtreamIndexSync(any(), anyOrNull(), any())
    }

    @Test
    fun `Stalker series off marks only the series job disabled`() = runBlocking<Unit> {
        seedStalkerJob(ContentType.MOVIE, StalkerIndexState.QUEUED)
        seedStalkerJob(ContentType.SERIES, StalkerIndexState.PARTIAL, completed = 4)

        transitions.apply(
            STALKER,
            stalker(),
            stalker(ProviderContentSection.SERIES)
        )

        verify(commands).cancelStalkerIndexSync(STALKER)
        verify(purger).purge(STALKER, setOf(PurgedSection.SERIES))
        val series = db.stalkerIndexJobDao().get(STALKER, "SERIES")!!
        assertThat(series.state).isEqualTo(StalkerIndexState.DISABLED)
        assertThat(series.completedCategories).isEqualTo(0)
        assertThat(db.stalkerIndexJobDao().get(STALKER, "MOVIE")!!.state).isEqualTo(StalkerIndexState.QUEUED)
        verify(commands).scheduleStalkerIndexSync(eq(STALKER), anyOrNull(), any(), any(), any())
    }

    @Test
    fun `unified VOD off disables both Stalker VOD jobs`() = runBlocking<Unit> {
        seedStalkerJob(ContentType.MOVIE, StalkerIndexState.QUEUED)
        seedStalkerJob(ContentType.SERIES, StalkerIndexState.QUEUED)
        val unified = stalker(layout = CatalogLayout.UNIFIED_VOD)
        val unifiedOff = stalker(
            ProviderContentSection.MOVIES, ProviderContentSection.SERIES, layout = CatalogLayout.UNIFIED_VOD
        )

        transitions.apply(STALKER, unified, unifiedOff)

        verify(purger).purge(STALKER, setOf(PurgedSection.UNIFIED_VOD))
        assertThat(db.stalkerIndexJobDao().get(STALKER, "MOVIE")!!.state).isEqualTo(StalkerIndexState.DISABLED)
        assertThat(db.stalkerIndexJobDao().get(STALKER, "SERIES")!!.state).isEqualTo(StalkerIndexState.DISABLED)
        verify(commands, never()).scheduleStalkerIndexSync(any(), anyOrNull(), any(), any(), any())
    }

    @Test
    fun `guide off cancels background guide work and leaves index work alone`() = runBlocking<Unit> {
        seedXtreamJob("MOVIE", "QUEUED")

        transitions.apply(XTREAM, xtream(), xtream(guide = GuideSourcePolicy.DISABLED))

        verify(commands).cancelBackgroundEpgSync(XTREAM)
        verify(purger).purge(XTREAM, setOf(PurgedSection.GUIDE))
        verify(commands, never()).cancelXtreamIndexSync(any())
        assertThat(db.xtreamIndexJobDao().get(XTREAM, "MOVIE")!!.state).isEqualTo("QUEUED")
    }

    @Test
    fun `Live off cancels guide work too`() = runBlocking<Unit> {
        transitions.apply(XTREAM, xtream(), xtream(ProviderContentSection.LIVE))

        verify(commands).cancelBackgroundEpgSync(XTREAM)
        verify(purger).purge(XTREAM, setOf(PurgedSection.LIVE))
    }

    @Test
    fun `nothing turned off does nothing at all`() = runBlocking<Unit> {
        seedXtreamJob("MOVIE", "QUEUED")

        assertThat(transitions.apply(XTREAM, xtream(), xtream())).isEmpty()
        // Turning sections on, a new provider, and a guide switch that does not disable it.
        assertThat(transitions.apply(XTREAM, xtream(ProviderContentSection.MOVIES), xtream())).isEmpty()
        assertThat(transitions.apply(XTREAM, null, xtream(ProviderContentSection.MOVIES))).isEmpty()
        assertThat(transitions.apply(XTREAM, xtream(), xtream(guide = GuideSourcePolicy.EXTERNAL_ONLY))).isEmpty()

        verify(purger, never()).purge(any(), any())
        verify(commands, never()).cancelXtreamIndexSync(any())
        verify(commands, never()).cancelBackgroundEpgSync(any())
        assertThat(db.xtreamIndexJobDao().get(XTREAM, "MOVIE")!!.state).isEqualTo("QUEUED")
    }

    @Test
    fun `a failing purge does not fail the edit`() = runBlocking<Unit> {
        whenever(purger.purge(any(), any())).thenThrow(IllegalStateException("disk full"))

        val purged = transitions.apply(XTREAM, xtream(), xtream(ProviderContentSection.MOVIES))

        assertThat(purged).containsExactly(PurgedSection.MOVIES)
    }

    private fun xtream(
        vararg disabled: ProviderContentSection,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO
    ) = ProviderContentPolicy(ProviderType.XTREAM_CODES, CatalogLayout.SPLIT, disabled.toSet(), guide)

    private fun stalker(
        vararg disabled: ProviderContentSection,
        layout: CatalogLayout = CatalogLayout.SPLIT
    ) = ProviderContentPolicy(ProviderType.STALKER_PORTAL, layout, disabled.toSet(), GuideSourcePolicy.AUTO)

    private suspend fun seedXtreamJob(
        section: String,
        state: String,
        completed: Int = 0,
        rows: Int = 0,
        priority: Long? = null
    ) {
        db.xtreamIndexJobDao().upsert(
            XtreamIndexJobEntity(
                providerId = XTREAM, section = section, state = state, totalCategories = 20,
                completedCategories = completed, indexedRows = rows, priorityCategoryId = priority,
                priorityRequestedAt = if (priority != null) 3L else 0L, lastSuccessAt = 9L, updatedAt = 1L
            )
        )
    }

    private suspend fun seedStalkerJob(section: ContentType, state: StalkerIndexState, completed: Int = 0) {
        db.stalkerIndexJobDao().upsert(
            StalkerIndexJobEntity(
                providerId = STALKER, section = section, state = state, totalCategories = 20,
                completedCategories = completed, lastSuccessAt = 9L, updatedAt = 1L
            )
        )
    }

    private companion object {
        const val XTREAM = 1L
        const val STALKER = 2L
    }
}
