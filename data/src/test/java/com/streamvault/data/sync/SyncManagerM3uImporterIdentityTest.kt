package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.M3uClassificationOverrideEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SyncMetadataEntity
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

/** Identity v2 through the real importer, store, binder and re-key (plan section 5 / 8). */
@RunWith(RobolectricTestRunner::class)
class SyncManagerM3uImporterIdentityTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var importer: SyncManagerM3uImporter
    private var playlist: String = ""

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Playlist", type = ProviderType.M3U))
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
    fun `rotating token and expires keep stream ids and a favorite survives two refreshes`() = runBlocking<Unit> {
        playlist = playlist("News", "token=aaa&expires=1767225600")
        importer.importPlaylist(provider(), onProgress = null)
        val first = news()
        db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = first.id, contentType = ContentType.LIVE, position = 2))
        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(2)

        playlist = playlist("News HD", "expires=1767229200&token=bbb")
        importer.importPlaylist(provider(), onProgress = null)
        playlist = playlist("News", "token=ccc&expires=1767232800")
        importer.importPlaylist(provider(), onProgress = null)

        val last = news()
        assertThat(last.streamId).isEqualTo(first.streamId)
        assertThat(last.id).isEqualTo(first.id)
        val favorite = db.favoriteDao().getAllByType(P, ContentType.LIVE.name).first().single()
        assertThat(favorite.contentId).isEqualTo(first.id)
        assertThat(favorite.position).isEqualTo(2)
        assertThat(favorite.remoteContentId).isEqualTo("${first.streamId}")
    }

    @Test
    fun `a v1 catalog is re-keyed in place on the first import after the upgrade`() = runBlocking<Unit> {
        val oldUrl = "$NEWS_BASE?token=aaa"
        val v1 = M3uSourceIdentity.legacyStableLongId(P, null, oldUrl, "News")
        val rowId = db.channelDao().insert(ChannelEntity(streamId = v1, name = "News", streamUrl = oldUrl, providerId = P))
        db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = rowId, contentType = ContentType.LIVE, remoteContentId = "$v1"))
        db.syncMetadataDao().insertOrUpdate(SyncMetadataEntity(providerId = P))

        playlist = playlist("News", "token=zzz")
        importer.importPlaylist(provider(), onProgress = null)

        val news = news()
        assertThat(news.id).isEqualTo(rowId)
        assertThat(news.streamId).isEqualTo(M3uSourceIdentity.stableLongIdOf(P, null, oldUrl))
        val favorite = db.favoriteDao().getAllByType(P, ContentType.LIVE.name).first().single()
        assertThat(favorite.contentId).isEqualTo(rowId)
        assertThat(favorite.remoteContentId).isEqualTo("${news.streamId}")
        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(2)
    }

    @Test
    fun `an override found only under its v1 source key is applied and rewritten`() = runBlocking<Unit> {
        // Version 2 already, so the re-key does not touch the override: the importer's legacy lookup must.
        db.syncMetadataDao().insertOrUpdate(SyncMetadataEntity(providerId = P))
        M3uIdentityRekeyer(db.m3uClassificationDao(), RoomDatabaseTransactionRunner(db)).rekeyIfNeeded(P)
        val url = "$NEWS_BASE?token=aaa"
        val legacyKey = M3uSourceIdentity.legacySourceKey(P, null, url, "News")
        db.m3uClassificationDao().upsertOverride(
            M3uClassificationOverrideEntity(providerId = P, sourceKey = legacyKey, streamId = 4242L, targetType = "LIVE")
        )

        playlist = playlist("News", "token=aaa")
        importer.importPlaylist(provider(), onProgress = null)

        assertThat(news().streamId).isEqualTo(4242L)
        val override = db.m3uClassificationDao().getOverrides(P).single()
        assertThat(override.sourceKey).isEqualTo(M3uSourceIdentity.sourceKeyOf(P, null, url))
        assertThat(override.streamId).isEqualTo(4242L)
    }

    private suspend fun news(): ChannelEntity =
        db.channelDao().getByProviderSync(P).single { it.streamUrl.startsWith(NEWS_BASE) }

    private fun playlist(newsTitle: String, query: String): String = """
        #EXTM3U
        #EXTINF:-1 group-title="News",$newsTitle
        $NEWS_BASE?$query
        #EXTINF:-1 group-title="Sport",Sport
        http://cdn.example.com/live/sport.ts
    """.trimIndent()

    private fun provider() = Provider(id = P, name = "Playlist", type = ProviderType.M3U, serverUrl = URL, m3uUrl = URL)

    private companion object {
        const val P = 5L
        const val URL = "https://playlist.example.com/get.m3u"
        const val NEWS_BASE = "http://cdn.example.com/live/news.ts"
    }
}
