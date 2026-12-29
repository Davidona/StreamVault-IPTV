package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.domain.model.ContentType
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

/** `group-title="A;B"` through the real importer, staging, commit and queries. */
@RunWith(RobolectricTestRunner::class)
class SyncManagerM3uMultiGroupTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var importer: SyncManagerM3uImporter
    private var playlist: String = ""

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Playlist", type = ProviderType.M3U))
        // The browse queries read the provider's guide and logo policies from its config row.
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
            identityRekeyer = M3uIdentityRekeyer(db.m3uClassificationDao(), runner)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `two groups give one channel row under its first group and a membership in the second`() = runBlocking<Unit> {
        import(entry("Entertainment;HD Channels", "Movie Channel", "movie"), entry("News", "News One", "news"))

        val channels = db.channelDao().getByProviderSync(P)
        assertThat(channels.map { it.name }).containsExactly("Movie Channel", "News One")
        val movie = channels.single { it.name == "Movie Channel" }
        assertThat(movie.categoryName).isEqualTo("Entertainment")
        assertThat(movie.groupTitle).isEqualTo("Entertainment")
        // The explicit multi-group memberships are preserved; the classifier adds "Movies"
        // as an extra secondary category without changing the provider primary group.
        assertThat(categoryNames()).containsExactly("Entertainment", "HD Channels", "News", "Movies")

        val hd = categoryId("HD Channels")
        val movies = categoryId("Movies")
        val memberships = db.channelDao().getSecondaryMembershipsSync(P)
        assertThat(memberships.map { it.channelId to it.categoryId })
            .containsExactly(movie.id to hd, movie.id to movies)

        assertThat(db.channelDao().getByCategory(P, hd).first().map { it.name }).containsExactly("Movie Channel")
        assertThat(db.channelDao().getByCategory(P, movies).first().map { it.name }).containsExactly("Movie Channel")
        assertThat(db.channelDao().getByCategory(P, categoryId("Entertainment")).first().map { it.name })
            .containsExactly("Movie Channel")
        assertThat(db.channelDao().getByProvider(P).first()).hasSize(2)
    }

    @Test
    fun `groups are trimmed and de-duplicated case-insensitively keeping the first spelling`() = runBlocking<Unit> {
        import(entry("A; B ;a", "Chan", "chan"))

        assertThat(categoryNames()).containsExactly("A", "B")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).hasSize(1)
        assertThat(db.channelDao().getByProviderSync(P).single().categoryName).isEqualTo("A")
    }

    @Test
    fun `a blank group title becomes Uncategorized without memberships`() = runBlocking<Unit> {
        import(entry("", "Chan", "chan"), entry(" ; ", "Other", "other"))

        assertThat(categoryNames()).containsExactly("Uncategorized")
        assertThat(db.channelDao().getByProviderSync(P).map { it.categoryName }).containsExactly("Uncategorized", "Uncategorized")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
    }

    @Test
    fun `a category with only secondary members survives and a resync without it removes the membership`() = runBlocking<Unit> {
        import(entry("A;B", "Chan", "chan"))
        assertThat(categoryNames()).containsExactly("A", "B")
        val hd = categoryId("B")
        assertThat(db.channelDao().getByCategory(P, hd).first()).hasSize(1)

        import(entry("A;B", "Chan", "chan"))
        assertThat(categoryNames()).containsExactly("A", "B")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).hasSize(1)

        import(entry("A", "Chan", "chan"))
        assertThat(categoryNames()).containsExactly("A")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
        assertThat(db.channelDao().getByCategory(P, hd).first()).isEmpty()
        assertThat(db.channelDao().getByProviderSync(P)).hasSize(1)
    }

    @Test
    fun `a stream repeated in its secondary group is listed once there`() = runBlocking<Unit> {
        import(entry("A;B", "Chan", "chan"), entry("B", "Chan", "chan"))

        val inB = db.channelDao().getByCategory(P, categoryId("B")).first()
        assertThat(inB).hasSize(1)
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
        assertThat(db.channelDao().getByCategory(P, categoryId("A")).first()).hasSize(1)
    }

    @Test
    fun `a stream first listed in a group and later as a secondary of another group is listed once there`() = runBlocking<Unit> {
        import(entry("B", "Chan", "chan"), entry("A;B", "Chan", "chan"))

        assertThat(db.channelDao().getByCategory(P, categoryId("B")).first()).hasSize(1)
        assertThat(db.channelDao().getByCategory(P, categoryId("A")).first()).hasSize(1)
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
    }

    @Test
    fun `any adult group makes the channel adult`() = runBlocking<Unit> {
        import(entry("Entertainment;XXX Adult", "Chan", "chan"))

        assertThat(db.channelDao().getByProviderSync(P).single().isAdult).isTrue()
    }

    private suspend fun import(vararg entries: String) {
        playlist = "#EXTM3U\n" + entries.joinToString("")
        importer.importPlaylist(provider(), onProgress = null)
    }

    private suspend fun categoryNames(): List<String> =
        db.categoryDao().getByProviderAndTypeSync(P, ContentType.LIVE.name).map { it.name }

    private suspend fun categoryId(name: String): Long =
        db.categoryDao().getByProviderAndTypeSync(P, ContentType.LIVE.name).single { it.name == name }.categoryId

    private fun entry(group: String, name: String, slug: String): String =
        "#EXTINF:-1 group-title=\"$group\",$name\nhttp://cdn.example.com/live/$slug.ts\n"

    private fun provider() = Provider(id = P, name = "Playlist", type = ProviderType.M3U, serverUrl = URL, m3uUrl = URL)

    private companion object {
        const val P = 5L
        const val URL = "https://playlist.example.com/get.m3u"
    }
}
