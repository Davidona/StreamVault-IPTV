package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelBrowseEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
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

/** Channels follow the playlist order, through the real importer and store. */
@RunWith(RobolectricTestRunner::class)
class SyncManagerM3uImporterOrderTest {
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
                "VALUES ($P, 'M3U', 1, 1, 'k', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 1)"
        )
        val store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            db.catalogSyncDao(), db.tmdbIdentityDao(), RoomDatabaseTransactionRunner(db)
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
            emitProgress = { _, _ -> }
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `a reordered playlist reorders the same rows and search keeps working`() = runBlocking<Unit> {
        importNames("Alpha", "Bravo", "Charlie")
        val ids = channels().associate { it.name to it.id }

        importNames("Charlie", "Alpha", "Bravo")

        assertThat(names()).containsExactly("Charlie", "Alpha", "Bravo").inOrder()
        assertThat(channels().associate { it.name to it.id }).isEqualTo(ids)
        assertThat(db.searchDao().countChannelFtsCandidates("charlie*", 10)).isEqualTo(1)
        // The search triggers are back after the position update.
        db.openHelper.writableDatabase.execSQL("UPDATE channels SET name = 'Delta' WHERE name = 'Charlie'")
        assertThat(db.searchDao().countChannelFtsCandidates("delta*", 10)).isEqualTo(1)
        assertThat(db.searchDao().countChannelFtsCandidates("charlie*", 10)).isEqualTo(0)
    }

    @Test
    fun `a new entry in the middle appears in the middle`() = runBlocking<Unit> {
        importNames("Alpha", "Charlie")

        importNames("Alpha", "Bravo", "Charlie")

        assertThat(names()).containsExactly("Alpha", "Bravo", "Charlie").inOrder()
    }

    @Test
    fun `rows without a position get one on the next refresh of an unchanged playlist`() = runBlocking<Unit> {
        importNames("Alpha", "Bravo")
        importNames("Bravo", "Alpha")
        db.openHelper.writableDatabase.execSQL("UPDATE channels SET sort_order = 0")
        assertThat(names()).containsExactly("Alpha", "Bravo").inOrder()

        importNames("Bravo", "Alpha")

        assertThat(names()).containsExactly("Bravo", "Alpha").inOrder()
    }

    @Test
    fun `channel numbers win and pages keep playlist order among equal numbers`() = runBlocking<Unit> {
        importNames("Alpha", "Bravo")
        playlist = "#EXTM3U\n" + listOf("Alpha" to 2, "Bravo" to 1, "Charlie" to 2, "Delta" to 1, "Echo" to 2)
            .joinToString("\n") { (name, number) -> entry(name, """ tvg-chno="$number"""") }
        importer.importPlaylist(provider(), onProgress = null)
        val expected = listOf("Bravo", "Delta", "Alpha", "Charlie", "Echo")

        assertThat(names()).containsExactlyElementsIn(expected).inOrder()
        val paged = (0 until 5 step 2).flatMap { offset ->
            db.channelDao().getByProviderBrowsePageOffset(P, 2, offset).map { it.name }
        }
        assertThat(paged).containsExactlyElementsIn(expected).inOrder()
    }

    private suspend fun importNames(vararg names: String) {
        playlist = "#EXTM3U\n" + names.joinToString("\n") { entry(it) }
        importer.importPlaylist(provider(), onProgress = null)
    }

    private fun entry(name: String, attributes: String = "") =
        "#EXTINF:-1$attributes group-title=\"News\",$name\nhttp://cdn.example.com/live/${name.lowercase()}.ts"

    private suspend fun channels(): List<ChannelBrowseEntity> = db.channelDao().getByProvider(P).first()

    private suspend fun names(): List<String> = channels().map { it.name }

    private fun provider() = Provider(id = P, name = "Playlist", type = ProviderType.M3U, serverUrl = URL, m3uUrl = URL)

    private companion object {
        const val P = 5L
        const val URL = "https://playlist.example.com/get.m3u"
    }
}
