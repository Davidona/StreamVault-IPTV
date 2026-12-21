package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A catalog write is checked against the provider's policy inside its commit transaction, so a
 * worker that started before a section was turned off cannot bring rows back after the purge.
 */
@RunWith(RobolectricTestRunner::class)
class SyncCatalogStoreSectionGateTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var store: SyncCatalogStore
    private lateinit var purger: ProviderSectionDataPurger
    private var policy: ProviderContentPolicy? = allOn()

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES))
        val runner = RoomDatabaseTransactionRunner(db)
        store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            db.catalogSyncDao(), db.tmdbIdentityDao(), runner,
            sectionPolicy = { policy }
        )
        purger = ProviderSectionDataPurger(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(), db.programDao(),
            db.channelEpgMappingDao(), db.catalogSyncDao(), db.xtreamContentIndexDao(),
            db.xtreamLiveOnboardingDao(), db.stalkerLiveCategoryRetryDao(), db.movieCategoryHydrationDao(),
            db.seriesCategoryHydrationDao(), db.vodCategoryHydrationDao(), db.vodCatalogEntryDao(),
            db.vodGroupIndexDao(), db.syncMetadataDao(), runner
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `a worker that staged before Live was turned off cannot write channels after the purge`() = runBlocking<Unit> {
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1), channel(2)))
        val sessionId = store.newSessionId()
        // The worker stages its page while Live is still on ...
        store.stageChannelBatch(PROVIDER, sessionId, listOf(channel(1), channel(2), channel(3)))

        // ... then the user turns Live off and the purge runs ...
        policy = allOn(ProviderContentSection.LIVE)
        purger.purge(PROVIDER, setOf(PurgedSection.LIVE))
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).isEmpty()

        // ... and the worker's commit finds the section closed.
        store.applyStagedLiveCatalog(PROVIDER, sessionId, null)
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).isEmpty()
    }

    @Test
    fun `every live commit path drops its rows while Live is off`() = runBlocking<Unit> {
        policy = allOn(ProviderContentSection.LIVE)
        val categories = listOf(CategoryEntity(categoryId = 10, name = "Live", type = ContentType.LIVE, providerId = PROVIDER))

        store.replaceLiveCatalog(PROVIDER, categories, listOf(channel(1)))
        store.upsertLiveCatalog(PROVIDER, categories, listOf(channel(2)))
        val sessionId = store.newSessionId()
        store.stageChannelBatch(PROVIDER, sessionId, listOf(channel(3)))
        store.applyStagedLiveCatalogUpsertOnly(PROVIDER, sessionId, categories)
        val coverageSession = store.newSessionId()
        store.stageChannelBatch(PROVIDER, coverageSession, listOf(channel(4)))
        store.applyStagedLiveCatalogWithCoverage(PROVIDER, coverageSession, categories, setOf(10L), pruneCategories = true)

        assertThat(db.channelDao().getByProviderSync(PROVIDER)).isEmpty()
        assertThat(db.categoryDao().getByProviderAndTypeSync(PROVIDER, "LIVE")).isEmpty()
    }

    @Test
    fun `a dropped live commit still runs the caller's after-commit hook`() = runBlocking<Unit> {
        // An edit promotes its configuration from this hook; dropping the rows must not strand the edit.
        policy = allOn(ProviderContentSection.LIVE)
        var hookRan = false
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1))) { hookRan = true }
        assertThat(hookRan).isTrue()
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).isEmpty()
    }

    @Test
    fun `movie and series commits are dropped while their section is off and other sections still write`() =
        runBlocking<Unit> {
            policy = allOn(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)

            store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(1)))
            store.upsertMovieCatalog(PROVIDER, null, sequenceOf(movie(2)))
            store.replaceSeriesCatalog(PROVIDER, null, sequenceOf(series(1)))
            store.upsertSeriesCatalog(PROVIDER, null, sequenceOf(series(2)))
            store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1)))

            assertThat(db.movieDao().getByProviderSync(PROVIDER)).isEmpty()
            assertThat(db.seriesDao().getByProviderSync(PROVIDER)).isEmpty()
            // Live was not turned off, so its write goes through.
            assertThat(db.channelDao().getByProviderSync(PROVIDER)).hasSize(1)
        }

    @Test
    fun `a dropped commit does not prune the section's existing rows`() = runBlocking<Unit> {
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(1), movie(2)))
        policy = allOn(ProviderContentSection.MOVIES)

        // An empty snapshot would normally delete both movies; the closed section ignores it entirely.
        store.replaceMovieCatalog(PROVIDER, null, emptySequence())

        assertThat(db.movieDao().getByProviderSync(PROVIDER)).hasSize(2)
    }

    @Test
    fun `the unified catalogue is dropped only when both Movies and Series are off`() = runBlocking<Unit> {
        policy = allOn(ProviderContentSection.MOVIES, layout = CatalogLayout.UNIFIED_VOD)
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(1)))
        store.replaceSeriesCatalog(PROVIDER, null, sequenceOf(series(1)))
        // Series is still on, so the one VOD catalogue keeps working.
        assertThat(db.movieDao().getByProviderSync(PROVIDER)).hasSize(1)
        assertThat(db.seriesDao().getByProviderSync(PROVIDER)).hasSize(1)

        policy = allOn(ProviderContentSection.MOVIES, ProviderContentSection.SERIES, layout = CatalogLayout.UNIFIED_VOD)
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(1), movie(2)))
        store.replaceSeriesCatalog(PROVIDER, null, sequenceOf(series(1), series(2)))
        assertThat(db.movieDao().getByProviderSync(PROVIDER)).hasSize(1)
        assertThat(db.seriesDao().getByProviderSync(PROVIDER)).hasSize(1)
    }

    @Test
    fun `a section that is on writes normally`() = runBlocking<Unit> {
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1)))
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(1)))
        store.replaceSeriesCatalog(PROVIDER, null, sequenceOf(series(1)))
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).hasSize(1)
        assertThat(db.movieDao().getByProviderSync(PROVIDER)).hasSize(1)
        assertThat(db.seriesDao().getByProviderSync(PROVIDER)).hasSize(1)
    }

    @Test
    fun `an unknown provider policy keeps the existing behaviour`() = runBlocking<Unit> {
        policy = null
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1)))
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).hasSize(1)
    }

    @Test
    fun `an edit sync judges sections by its candidate policy, not the stored one`() = runBlocking<Unit> {
        // Stored config still has Live off; the edit being committed turns it back on.
        policy = allOn(ProviderContentSection.LIVE)
        val enabling = CandidatePolicyContext(PROVIDER, allOn())
        withContext(enabling) { store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1))) }
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).hasSize(1)

        // And the reverse: stored config has Live on, the edit being committed turns it off.
        policy = allOn()
        val disabling = CandidatePolicyContext(PROVIDER, allOn(ProviderContentSection.LIVE))
        withContext(disabling) { store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1), channel(2))) }
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).hasSize(1)
    }

    @Test
    fun `a candidate policy for another provider is ignored`() = runBlocking<Unit> {
        policy = allOn(ProviderContentSection.LIVE)
        withContext(CandidatePolicyContext(PROVIDER + 1, allOn())) {
            store.replaceLiveCatalog(PROVIDER, null, listOf(channel(1)))
        }
        assertThat(db.channelDao().getByProviderSync(PROVIDER)).isEmpty()
    }

    private fun allOn(
        vararg disabled: ProviderContentSection,
        layout: CatalogLayout = CatalogLayout.SPLIT
    ) = ProviderContentPolicy(ProviderType.XTREAM_CODES, layout, disabled.toSet(), GuideSourcePolicy.AUTO)

    private fun channel(streamId: Long) = ChannelEntity(
        name = "Channel $streamId", streamId = streamId, streamUrl = "http://fixture.invalid/live/$streamId.ts",
        providerId = PROVIDER
    )

    private fun movie(streamId: Long) = MovieEntity(
        name = "Film $streamId", streamId = streamId, streamUrl = "http://fixture.invalid/movie/$streamId.mp4",
        providerId = PROVIDER
    )

    private fun series(seriesId: Long) = SeriesEntity(name = "Show $seriesId", seriesId = seriesId, providerId = PROVIDER)

    private companion object {
        const val PROVIDER = 1L
    }
}
