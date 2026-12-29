package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.M3uCategoryClassificationRuleEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.parser.M3uSourceIdentity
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

/** Automatic live-channel genre categorization through the real importer, staging and commit. */
@RunWith(RobolectricTestRunner::class)
class SyncManagerM3uAutoCategoriesTest {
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
    fun `category-less playlist assigns primary genre categories and shows channels in them`() = runBlocking<Unit> {
        import(
            entryNoGroup("BBC News", "bbc-news"),
            entryNoGroup("Sky Sports", "sky-sports"),
            entryNoGroup("Cartoon Network", "cartoon"),
            entryNoGroup("Discovery Channel", "discovery"),
            entryNoGroup("MTV", "mtv"),
            entryNoGroup("Comedy Central", "comedy"),
            entryNoGroup("Sky Sports News", "sky-sports-news")
        )

        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["BBC News"]!!.categoryName).isEqualTo("News")
        assertThat(channels["Sky Sports"]!!.categoryName).isEqualTo("Sport")
        assertThat(channels["Cartoon Network"]!!.categoryName).isEqualTo("Kids")
        assertThat(channels["Discovery Channel"]!!.categoryName).isEqualTo("Documentary")
        assertThat(channels["MTV"]!!.categoryName).isEqualTo("Music")
        assertThat(channels["Comedy Central"]!!.categoryName).isEqualTo("Entertainment")
        assertThat(channels["Sky Sports News"]!!.categoryName).isEqualTo("Sport")

        assertThat(categoryNames()).containsExactly(
            "News", "Sport", "Kids", "Documentary", "Music", "Entertainment"
        )
        assertThat(db.channelDao().getByCategory(P, categoryId("News")).first().map { it.name })
            .containsExactly("BBC News", "Sky Sports News")
        assertThat(db.channelDao().getByCategory(P, categoryId("Sport")).first().map { it.name })
            .containsExactly("Sky Sports", "Sky Sports News")
        assertThat(db.channelDao().getByCategory(P, categoryId("Kids")).first().map { it.name })
            .containsExactly("Cartoon Network")
        assertThat(db.channelDao().getByCategory(P, categoryId("Documentary")).first().map { it.name })
            .containsExactly("Discovery Channel")
        assertThat(db.channelDao().getByCategory(P, categoryId("Music")).first().map { it.name })
            .containsExactly("MTV")
        assertThat(db.channelDao().getByCategory(P, categoryId("Entertainment")).first().map { it.name })
            .containsExactly("Comedy Central")

        val news = categoryId("News")
        val secondary = db.channelDao().getSecondaryMembershipsSync(P)
        assertThat(secondary.map { it.channelId to it.categoryId })
            .containsExactly(channels["Sky Sports News"]!!.id to news)
    }

    @Test
    fun `blank group-title behaves like a category-less playlist and unknown channels stay Uncategorized`() = runBlocking<Unit> {
        import(
            entry("", "BBC News", "bbc-news"),
            entry("Uncategorized", "Sky Sports", "sky-sports"),
            entry("Uncategorized", "MBC 1", "mbc1")
        )

        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["BBC News"]!!.categoryName).isEqualTo("News")
        assertThat(channels["Sky Sports"]!!.categoryName).isEqualTo("Sport")
        assertThat(channels["MBC 1"]!!.categoryName).isEqualTo("Uncategorized")
        assertThat(categoryNames()).containsExactly("News", "Sport", "Uncategorized")
    }

    @Test
    fun `generic single bucket leaves only auto category rows for classified channels`() = runBlocking<Unit> {
        import(
            entry("Live", "BBC News", "bbc-news"),
            entry("Live", "Sky Sports", "sky-sports"),
            entry("Live", "Cartoon Network", "cartoon")
        )

        assertThat(db.channelDao().getByProviderSync(P).map { it.categoryName })
            .containsExactly("News", "Sport", "Kids")
        assertThat(categoryNames()).containsExactly("News", "Sport", "Kids")
    }

    @Test
    fun `language and country buckets stay primary and gain additive genre secondaries`() = runBlocking<Unit> {
        import(
            entry("English", "BBC News", "bbc-news"),
            entry("English", "Sky Sports", "sky-sports"),
            entry("English", "MBC 1", "mbc1"),
            entry("France", "France 24", "france24"),
            entry("Algérie", "الجزيرة", "jazeera"),
            entry("Arabe", "Al Arabiya", "arabiya")
        )

        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["BBC News"]!!.categoryName).isEqualTo("English")
        assertThat(channels["Sky Sports"]!!.categoryName).isEqualTo("English")
        assertThat(channels["MBC 1"]!!.categoryName).isEqualTo("English")
        assertThat(channels["France 24"]!!.categoryName).isEqualTo("France")
        assertThat(channels["الجزيرة"]!!.categoryName).isEqualTo("Algérie")
        assertThat(channels["Al Arabiya"]!!.categoryName).isEqualTo("Arabe")
        assertThat(categoryNames()).containsExactly("English", "France", "Algérie", "Arabe", "News", "Sport")
        assertThat(db.channelDao().getByCategory(P, categoryId("English")).first().map { it.name })
            .containsExactly("BBC News", "Sky Sports", "MBC 1")
        assertThat(db.channelDao().getByCategory(P, categoryId("News")).first().map { it.name })
            .containsExactly("BBC News", "France 24", "الجزيرة", "Al Arabiya")
        assertThat(db.channelDao().getByCategory(P, categoryId("Sport")).first().map { it.name })
            .containsExactly("Sky Sports")
        val secondaries = db.channelDao().getBySecondaryMembershipsSync(P)
            .map { it.channelId to it.categoryId }
            .toSet()
        val news = categoryId("News")
        val sport = categoryId("Sport")
        assertThat(secondaries).containsExactly(
            channels["BBC News"]!!.id to news,
            channels["Sky Sports"]!!.id to sport,
            channels["France 24"]!!.id to news,
            channels["الجزيرة"]!!.id to news,
            channels["Al Arabiya"]!!.id to news
        )
    }

    @Test
    fun `quality only buckets are generic while unknown channels fall back to the bucket`() = runBlocking<Unit> {
        import(
            entry("FHD", "BBC News", "bbc-news"),
            entry("4K", "Sky Sports", "sky-sports"),
            entry("HD Channels", "Cartoon Network", "cartoon"),
            entry("FHD", "MBC 1", "mbc1")
        )

        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["BBC News"]!!.categoryName).isEqualTo("News")
        assertThat(channels["Sky Sports"]!!.categoryName).isEqualTo("Sport")
        assertThat(channels["Cartoon Network"]!!.categoryName).isEqualTo("Kids")
        assertThat(channels["MBC 1"]!!.categoryName).isEqualTo("FHD")
        assertThat(categoryNames()).containsExactly("News", "Sport", "Kids", "FHD")
        assertThat(db.channelDao().getByCategory(P, categoryId("FHD")).first().map { it.name })
            .containsExactly("MBC 1")
    }

    @Test
    fun `meaningful provider group stays primary and gains an auto genre secondary`() = runBlocking<Unit> {
        import(
            entry("beIN", "beIN SPORTS 1", "bein1"),
            entry("MBC", "MBC 1", "mbc1")
        )

        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["beIN SPORTS 1"]!!.categoryName).isEqualTo("beIN")
        assertThat(channels["MBC 1"]!!.categoryName).isEqualTo("MBC")
        assertThat(categoryNames()).containsExactly("beIN", "MBC", "Sport")

        val beIn = channels["beIN SPORTS 1"]!!
        assertThat(db.channelDao().getByCategory(P, categoryId("beIN")).first().map { it.name })
            .containsExactly("beIN SPORTS 1")
        assertThat(db.channelDao().getByCategory(P, categoryId("Sport")).first().map { it.name })
            .containsExactly("beIN SPORTS 1")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P).map { it.channelId to it.categoryId })
            .containsExactly(beIn.id to categoryId("Sport"))
    }

    @Test
    fun `auto category reuses an existing category name case-insensitively`() = runBlocking<Unit> {
        import(
            entry("news", "BBC News", "bbc-news"),
            entry("", "Sky News", "sky-news")
        )

        assertThat(categoryNames()).containsExactly("news")
        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        val news = categoryId("news")
        assertThat(channels["BBC News"]!!.categoryId).isEqualTo(news)
        assertThat(channels["Sky News"]!!.categoryId).isEqualTo(news)
        assertThat(channels["Sky News"]!!.categoryName).isEqualTo("news")
        assertThat(db.channelDao().getByCategory(P, news).first().map { it.name })
            .containsExactly("BBC News", "Sky News")
        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
    }

    @Test
    fun `auto category created before an explicit group with different case still deduplicates`() = runBlocking<Unit> {
        import(
            entry("", "BBC News", "bbc-news"),
            entry("news", "CNN", "cnn")
        )

        assertThat(categoryNames()).containsExactly("News")
        val channels = db.channelDao().getByProviderSync(P).associateBy { it.name }
        assertThat(channels["BBC News"]!!.categoryId).isEqualTo(categoryId("News"))
        assertThat(channels["CNN"]!!.categoryId).isEqualTo(categoryId("News"))
        assertThat(channels["CNN"]!!.categoryName).isEqualTo("News")
        assertThat(channels["CNN"]!!.groupTitle).isEqualTo("News")
        assertThat(db.channelDao().getByCategory(P, categoryId("News")).first().map { it.name })
            .containsExactly("BBC News", "CNN")
    }

    @Test
    fun `genre already present as a secondary group is not duplicated`() = runBlocking<Unit> {
        import(entry("English;News", "BBC News", "bbc-news"))

        val channel = db.channelDao().getByProviderSync(P).single()
        assertThat(channel.categoryName).isEqualTo("English")
        assertThat(categoryNames()).containsExactly("English", "News")
        val memberships = db.channelDao().getSecondaryMembershipsSync(P)
        assertThat(memberships.map { it.channelId to it.categoryId })
            .containsExactly(channel.id to categoryId("News"))
    }

    @Test
    fun `adult channels do not receive auto categories`() = runBlocking<Unit> {
        import(entry("English;XXX Adult", "BBC News", "bbc-news"))

        val channel = db.channelDao().getByProviderSync(P).single()
        assertThat(channel.isAdult).isTrue()
        assertThat(channel.categoryName).isEqualTo("English")
        assertThat(categoryNames()).containsExactly("English", "XXX Adult")
        assertThat(db.channelDao().getByCategory(P, categoryId("English")).first().map { it.name })
            .containsExactly("BBC News")
    }

    @Test
    fun `manual category classification rule still wins over auto categorization`() = runBlocking<Unit> {
        db.m3uClassificationDao().upsertCategoryRule(
            M3uCategoryClassificationRuleEntity(
                providerId = P,
                groupKey = M3uSourceIdentity.groupKey("English"),
                targetType = "MOVIE"
            )
        )
        import(entry("English", "BBC News", "movie"))

        assertThat(db.channelDao().getByProviderSync(P)).isEmpty()
        assertThat(db.movieDao().getByProviderSync(P).map { it.name }).containsExactly("BBC News")
    }

    @Test
    fun `playlist genre attribute supplies an EPG category hint for generic groups`() = runBlocking<Unit> {
        import("#EXTINF:-1 group-title=\"Live\" genre=\"Movies\",MBC 1\nhttp://cdn.example.com/live/mbc1.ts\n")

        val channel = db.channelDao().getByProviderSync(P).single()
        assertThat(channel.categoryName).isEqualTo("Movies")
        assertThat(categoryNames()).containsExactly("Movies")
    }

    @Test
    fun `tvg hints categorize a category-less channel with an ambiguous name`() = runBlocking<Unit> {
        playlist = "#EXTM3U\n" +
            "#EXTINF:-1 tvg-id=\"SkySportsF1.uk\",Channel 5\nhttp://cdn.example.com/live/ch5.ts\n"
        importer.importPlaylist(provider(), onProgress = null)

        val channel = db.channelDao().getByProviderSync(P).single()
        assertThat(channel.categoryName).isEqualTo("Sport")
        assertThat(categoryNames()).containsExactly("Sport")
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

    private fun entryNoGroup(name: String, slug: String): String =
        "#EXTINF:-1,$name\nhttp://cdn.example.com/live/$slug.ts\n"

    private fun provider() = Provider(id = P, name = "Playlist", type = ProviderType.M3U, serverUrl = URL, m3uUrl = URL)

    private companion object {
        const val P = 7L
        const val URL = "https://playlist.example.com/get.m3u"
    }
}
