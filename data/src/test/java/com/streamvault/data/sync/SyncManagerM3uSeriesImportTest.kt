package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.repository.M3uClassificationRepositoryImpl
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Auto-classification of plain M3U VOD series and plot metadata through the real database. */
@RunWith(RobolectricTestRunner::class)
class SyncManagerM3uSeriesImportTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var importer: SyncManagerM3uImporter
    private var playlist: String = ""

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Playlist", type = ProviderType.M3U))
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) " +
                "VALUES ($P, 'M3U', 1, 1, 'fixture', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 0)"
        )
        val runner = RoomDatabaseTransactionRunner(db)
        val store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            db.catalogSyncDao(), db.tmdbIdentityDao(), runner
        )
        val classificationRepository = M3uClassificationRepositoryImpl(
            providerDao = db.providerDao(),
            channelDao = db.channelDao(),
            movieDao = db.movieDao(),
            seriesDao = db.seriesDao(),
            episodeDao = db.episodeDao(),
            favoriteDao = db.favoriteDao(),
            playbackHistoryDao = db.playbackHistoryDao(),
            categoryDao = db.categoryDao(),
            classificationDao = db.m3uClassificationDao(),
            transactionRunner = runner
        )
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(playlist.toResponseBody("audio/x-mpegurl".toMediaType()))
                    .build()
            }
            .build()
        importer = SyncManagerM3uImporter(
            m3uParser = M3uParser(),
            okHttpClient = client,
            syncCatalogStore = store,
            retryTransient = { block -> block() },
            progress = { _, _, _ -> },
            emitProgress = { _, _ -> },
            classificationDao = db.m3uClassificationDao(),
            classificationRepository = classificationRepository,
            identityRekeyer = M3uIdentityRekeyer(db.m3uClassificationDao(), runner)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `series group episodes become one series while movies keep their plot`() = runBlocking<Unit> {
        playlist = """
            #EXTM3U
            #EXTINF:-1 plot="A silent film." group-title="Movies" year="1922" genre="Horror" rating="7.5",Nosferatu (1922)
            https://example.com/nosferatu.mp4
            #EXTINF:-1 plot="Bonanza episode nineteen plot." group-title="Series" year="1959",Bonanza - S01E19 - The Gunmen
            https://example.com/bonanza-s01e19.mp4
            #EXTINF:-1 description="Bonanza episode twenty plot." group-title="Series",Bonanza - S01E20 - The Ponderosa
            https://example.com/bonanza-s01e20.mp4
        """.trimIndent()

        val stats = importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.movieCount).isEqualTo(1)
        val movies = db.movieDao().getByProviderSync(P)
        assertThat(movies.map { it.name }).containsExactly("Nosferatu (1922)")
        assertThat(movies.single().plot).isEqualTo("A silent film.")

        val series = db.seriesDao().getByProviderSync(P).single()
        assertThat(series.name).isEqualTo("Bonanza")
        assertThat(series.plot).isEqualTo("Bonanza episode nineteen plot.")
        val episodes = db.episodeDao().getEntitiesBySeriesSync(series.id)
        assertThat(episodes.map { it.seasonNumber to it.episodeNumber })
            .containsExactly(1 to 19, 1 to 20)
            .inOrder()
        assertThat(episodes.map { it.plot }).containsExactly(
            "Bonanza episode nineteen plot.",
            "Bonanza episode twenty plot."
        ).inOrder()
        assertThat(db.channelDao().getByProviderSync(P)).isEmpty()

        // A later refresh reuses the persisted overrides and keeps the same series/episodes.
        val secondStats = importer.importPlaylist(provider(), onProgress = null)

        assertThat(secondStats.movieCount).isEqualTo(1)
        assertThat(db.movieDao().getByProviderSync(P).single().plot).isEqualTo("A silent film.")
        val refreshedSeries = db.seriesDao().getByProviderSync(P).single()
        assertThat(refreshedSeries.id).isEqualTo(series.id)
        val refreshedEpisodes = db.episodeDao().getEntitiesBySeriesSync(refreshedSeries.id)
        assertThat(refreshedEpisodes.map { it.seasonNumber to it.episodeNumber })
            .containsExactly(1 to 19, 1 to 20)
            .inOrder()
        assertThat(refreshedEpisodes.map { it.plot }).containsExactly(
            "Bonanza episode nineteen plot.",
            "Bonanza episode twenty plot."
        ).inOrder()
    }

    @Test
    fun `episode title pattern outside a series group still imports as series`() = runBlocking<Unit> {
        playlist = """
            #EXTM3U
            #EXTINF:-1 plot="Episode plot" group-title="Movies",Another Show 1x02 - Episode Title
            https://example.com/another-1x02.mp4
        """.trimIndent()

        importer.importPlaylist(provider(), onProgress = null)

        assertThat(db.movieDao().getByProviderSync(P)).isEmpty()
        val series = db.seriesDao().getByProviderSync(P).single()
        assertThat(series.name).isEqualTo("Another Show")
        val episode = db.episodeDao().getEntitiesBySeriesSync(series.id).single()
        assertThat(episode.seasonNumber).isEqualTo(1)
        assertThat(episode.episodeNumber).isEqualTo(2)
        assertThat(episode.plot).isEqualTo("Episode plot")
    }

    @Test
    fun `live stream in a Series group stays live while a VOD episode in the same group becomes series`() =
        runBlocking<Unit> {
            playlist = """
                #EXTM3U
                #EXTINF:-1 group-title="Series",Bonanza Live Channel
                https://example.com/live/bonanza.m3u8
                #EXTINF:-1 plot="Episode plot" group-title="Series",Bonanza - S01E01 - Pilot
                https://example.com/bonanza-s01e01.mp4
            """.trimIndent()

            importer.importPlaylist(provider(), onProgress = null)

            val channels = db.channelDao().getByProviderSync(P)
            assertThat(channels.map { it.name }).containsExactly("Bonanza Live Channel")
            assertThat(channels.single().groupTitle).isEqualTo("Series")
            val series = db.seriesDao().getByProviderSync(P).single()
            assertThat(series.name).isEqualTo("Bonanza")
            val episodes = db.episodeDao().getEntitiesBySeriesSync(series.id)
            assertThat(episodes.map { it.episodeNumber }).containsExactly(1)
        }

    @Test
    fun `auto series entries are skipped when the movies section is not selected`() = runBlocking<Unit> {
        playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="Series",Bonanza - S01E01 - Pilot
            https://example.com/bonanza-s01e01.mp4
        """.trimIndent()

        val liveOnly = importer.importPlaylist(provider(), onProgress = null, includeLive = true, includeMovies = false)
        assertThat(liveOnly.liveCount).isEqualTo(0)
        assertThat(db.movieDao().getByProviderSync(P)).isEmpty()
        assertThat(db.seriesDao().getByProviderSync(P)).isEmpty()
        assertThat(db.channelDao().getByProviderSync(P)).isEmpty()

        val moviesOnly = importer.importPlaylist(provider(), onProgress = null, includeLive = false, includeMovies = true)
        assertThat(moviesOnly.movieCount).isEqualTo(0)
        assertThat(db.movieDao().getByProviderSync(P)).isEmpty()
        assertThat(db.seriesDao().getByProviderSync(P)).isEmpty()
        assertThat(db.channelDao().getByProviderSync(P)).isEmpty()
    }

    private fun provider() = Provider(
        id = P,
        name = "Playlist",
        type = ProviderType.M3U,
        serverUrl = URL,
        m3uUrl = URL,
        m3uVodClassificationEnabled = true
    )

    private companion object {
        const val P = 5L
        const val URL = "https://playlist.example.com/get.m3u"
    }
}
