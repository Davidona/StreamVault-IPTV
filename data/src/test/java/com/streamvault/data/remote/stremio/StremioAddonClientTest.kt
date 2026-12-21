package com.streamvault.data.remote.stremio

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.stremio.StremioCatalogQuery
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioResourceKind
import com.streamvault.domain.model.stremio.StremioStreamKind
import java.io.InputStreamReader
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class StremioAddonClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: StremioAddonClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = StremioAddonClient(
            okHttpClient = OkHttpClient(),
            json = Json {
                ignoreUnknownKeys = true
                isLenient = true
                explicitNulls = false
                coerceInputValues = true
            }
        )
    }

    @Test
    fun malformedGenresCastLinksAndItemsDoNotFailTheWholeResponse() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"metas":[{"id":"a","type":"movie","name":"A","genres":"Drama"},
            {"id":"b","type":"movie","name":"B","genres":[{"name":"Action"},5,null,"Comedy"]},
            "garbage",{"id":"c","type":"movie","name":"C","poster":{"x":1}}]}
        """.trimIndent()))
        val page = client.fetchCatalog(baseUrl(), StremioMediaType.MOVIE, "top").getOrNull()!!
        assertThat(page.metas.map { it.id }).containsAtLeast("a", "b")
        assertThat(page.metas.first { it.id == "a" }.genres).containsExactly("Drama")
        assertThat(page.metas.first { it.id == "b" }.genres).containsExactly("Action", "5", "Comedy").inOrder()

        server.enqueue(MockResponse().setBody("""
            {"meta":{"id":"m","type":"movie","name":"M","genres":"Drama","cast":[{"name":"X"},"Y"],
            "links":[{"name":"L","category":"genre","url":"https://x"},"bad"]}}
        """.trimIndent()))
        val meta = client.fetchMeta(baseUrl(), StremioMediaType.MOVIE, "m").getOrNull()!!
        assertThat(meta.cast).containsExactly("X", "Y").inOrder()
        assertThat(meta.genres).containsExactly("Drama")

        server.enqueue(MockResponse().setBody("""
            {"streams":[{"url":"https://a.example/v.mp4","name":"ok"},42,{"url":"https://b.example/v.mp4","fileIdx":"x"}]}
        """.trimIndent()))
        val streams = client.fetchStreams(baseUrl(), StremioMediaType.MOVIE, "m")
        assertThat(streams.getOrNull()).isNotNull()
        assertThat(streams.getOrNull()!!.any { it.url == "https://a.example/v.mp4" }).isTrue()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun nativeGuideResponsePreservesDetailedSchedulesAndInfersMissingMediaTypes() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"metas":[],"metasDetailed":[{"id":"news","name":"News","posterShape":"square",
            "behaviorHints":{"hasScheduledVideos":true},
            "videos":[{"id":"programme:1","title":"Morning News",
            "startTime":"2026-11-01T10:00:00Z","endTime":"2026-11-01T11:00:00Z"}]}]}
        """.trimIndent()))
        val page = client.fetchCatalog(baseUrl(), StremioMediaType.TV, "guide",
            StremioCatalogQuery(extraValues = mapOf("date" to "2026-11-01"))).getOrNull()!!
        assertThat(page.rawItemCount).isEqualTo(1)
        assertThat(page.metas.single().type).isEqualTo(StremioMediaType.TV)
        assertThat(page.metas.single().posterShape).isEqualTo("square")
        assertThat(page.detailedMetas.single().isLive).isTrue()
        assertThat(page.detailedMetas.single().videos.single().startTime).isEqualTo("2026-11-01T10:00:00Z")
    }

    @Test
    fun directoryEntriesValidateTransportAndRetainConfigurationHints() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"addons":[
            {"transportName":"http","transportUrl":"https://addon.example/config/manifest.json",
             "manifest":{"id":"one","name":"One","version":"1","behaviorHints":{"configurationRequired":true}}},
            {"transportName":"http","transportUrl":"javascript:bad","manifest":{"id":"bad"}},
            {"transportName":"ipfs","transportUrl":"ipfs://unsupported","manifest":{"id":"ipfs"}}]}
        """.trimIndent()))
        val entries = client.fetchDirectory(baseUrl(),
            com.streamvault.domain.model.stremio.StremioCatalogRef(StremioMediaType.fromTypeName("all"), "official")).getOrNull()!!
        assertThat(entries).hasSize(1)
        assertThat(entries.single().manifest.behaviorHints.configurationRequired).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/addon_catalog/all/official.json")
    }

    @Test
    fun customTypesArtworkLinksAndSubtitleLabelsSurviveParsing() = runTest {
        val manifest = client.parseManifest("""
            {"id":"custom","types":["anime"],"resources":["catalog","meta","player","library","addon_catalog"],
            "catalogs":[{"type":"anime","id":"top"}],"addonCatalogs":[{"type":"all","id":"community"}],
            "behaviorHints":{"epgProvider":true}}
        """.trimIndent())!!
        assertThat(manifest.catalogs.single().type.typeName).isEqualTo("anime")
        assertThat(manifest.addonCatalogs.single().type.typeName).isEqualTo("all")
        assertThat(manifest.resources.map { it.kind.resourceName }).containsAtLeast("player", "library", "addon_catalog")
        server.enqueue(MockResponse().setBody("""
            {"meta":{"id":"anime:1","type":"anime","name":"Example","logo":"https://images.example/logo.png",
            "links":[{"name":"Actor","category":"actor","url":"https://example.test/actor"},
            {"name":"Bad","url":"javascript:alert(1)"}],
            "videos":[{"id":"video:1","streams":[{"androidTvUrl":"netflix://movie/1",
            "subtitles":[{"url":"https://subs.example/en.srt","lang":"eng","label":"English CC"}]}]}]}}
        """.trimIndent()))
        val meta = client.fetchMeta(baseUrl(), manifest.catalogs.single().type, "anime:1").getOrNull()!!
        assertThat(meta.links.single().name).isEqualTo("Actor")
        assertThat(meta.poster).isEqualTo("https://images.example/logo.png")
        val stream = meta.videos.single().streams!!.single()
        assertThat(stream.kind).isEqualTo(StremioStreamKind.EXTERNAL)
        assertThat(stream.subtitles.single().label).isEqualTo("English CC")
    }

    @Test
    fun `custom extras serialize safely and preserve multi selection limit`() = runTest {
        val manifest = requireNotNull(client.parseManifest("""
            {"id":"custom","catalogs":[{"type":"movie","id":"top",
            "extra":[{"name":"region","options":["US","GB"],"optionsLimit":2}]}]}
        """.trimIndent()))
        assertThat(manifest.catalogs.single().extras.single().optionsLimit).isEqualTo(2)
        server.enqueue(MockResponse().setBody("""{"metas":[]}"""))
        client.fetchCatalog(baseUrl(), StremioMediaType.MOVIE, "top",
            StremioCatalogQuery(extraValues = mapOf("region" to "US,GB", "sort&admin" to "new/old")))
        val path = server.takeRequest().path!!
        assertThat(path).contains("region=US%2CGB")
        assertThat(path).contains("sort%26admin=new%2Fold")
    }

    @Test
    fun `legacy catalog extras preserve required input and genre options`() {
        val manifest = requireNotNull(client.parseManifest("""
            {"id":"legacy","catalogs":[{"type":"movie","id":"search",
            "genres":["Drama"],"extraSupported":["search","genre","skip"],
            "extraRequired":["search"]}]}
        """.trimIndent()))
        val catalog = manifest.catalogs.single()
        assertThat(catalog.supportsSearch).isTrue()
        assertThat(catalog.supportsSkip).isTrue()
        assertThat(catalog.extras.single { it.name == "search" }.isRequired).isTrue()
        assertThat(catalog.extras.single { it.name == "genre" }.options).containsExactly("Drama")
    }

    @Test
    fun `metadata preserves default video and distinguishes omitted from empty embedded streams`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"meta":{"id":"movie:1","type":"movie","name":"Example",
            "behaviorHints":{"defaultVideoId":"video:1"},
            "videos":[
            {"id":"video:1","streams":[{"url":"https://media.example/video.mp4"}]},
            {"id":"video:2","streams":[]},
            {"id":"video:3"}]}}
        """.trimIndent()))
        val meta = requireNotNull(client.fetchMeta(baseUrl(), StremioMediaType.MOVIE, "movie:1").getOrNull())
        assertThat(meta.defaultVideoId).isEqualTo("video:1")
        assertThat(meta.videos[0].streams!!.single().url).isEqualTo("https://media.example/video.mp4")
        assertThat(meta.videos[1].streams).isEmpty()
        assertThat(meta.videos[2].streams).isNull()
    }

    @Test
    fun `manifest parses resources catalogs and behavior hints`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/cinemeta_manifest.json")))

        val result = client.fetchManifest(baseUrl())

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/manifest.json")
        val manifest = result.getOrNull()!!
        assertThat(manifest.id).isEqualTo("com.linvo.cinemeta")
        assertThat(manifest.name).isEqualTo("Cinemeta")
        assertThat(manifest.version).isEqualTo("3.0.14")
        assertThat(manifest.types)
            .containsExactly(StremioMediaType.MOVIE, StremioMediaType.SERIES)
            .inOrder()
        assertThat(manifest.resources.map { it.kind }).containsExactly(
            StremioResourceKind.CATALOG,
            StremioResourceKind.META,
            StremioResourceKind.STREAM,
            StremioResourceKind.SUBTITLES
        ).inOrder()
        val metaResource = manifest.resources.first { it.kind == StremioResourceKind.META }
        assertThat(metaResource.idPrefixes).containsExactly("tt")
        assertThat(metaResource.types)
            .containsExactly(StremioMediaType.MOVIE, StremioMediaType.SERIES)
        val catalogResource = manifest.resources.first { it.kind == StremioResourceKind.CATALOG }
        assertThat(catalogResource.types).isNull()
        assertThat(manifest.supportsResource(StremioResourceKind.STREAM, StremioMediaType.SERIES)).isTrue()
        assertThat(manifest.supportsResource(StremioResourceKind.STREAM, StremioMediaType.CHANNEL)).isFalse()
        assertThat(manifest.idPrefixes).containsExactly("tt")
        assertThat(manifest.behaviorHints.configurable).isFalse()
        assertThat(manifest.catalogs).hasSize(2)
        val movieCatalog = manifest.catalogs.first { it.type == StremioMediaType.MOVIE }
        assertThat(movieCatalog.id).isEqualTo("top")
        assertThat(movieCatalog.name).isEqualTo("Popular")
        assertThat(movieCatalog.genres).containsExactly("Action", "Comedy")
        assertThat(movieCatalog.supportsSearch).isTrue()
        assertThat(movieCatalog.supportsSkip).isTrue()
        assertThat(movieCatalog.supportsGenre).isTrue()
        assertThat(movieCatalog.extras.first { it.name == "search" }.isRequired).isFalse()
        assertThat(movieCatalog.extras.first { it.name == "genre" }.options)
            .containsExactly("Action", "Comedy", "Drama")
            .inOrder()
        val skipExtra = movieCatalog.extras.first { it.name == "skip" }
        assertThat(skipExtra.isRequired).isFalse()
        assertThat(skipExtra.options).isEmpty()
        val seriesCatalog = manifest.catalogs.first { it.type == StremioMediaType.SERIES }
        assertThat(seriesCatalog.extras.map { it.name }).containsExactly("search", "skip").inOrder()
    }

    @Test
    fun `addon requests do not inherit app logging or cookies`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/cinemeta_manifest.json")))
        val inheritedRequests = mutableListOf<String>()
        val appClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                inheritedRequests += chain.request().url.toString()
                chain.proceed(chain.request())
            })
            .cookieJar(object : CookieJar {
                override fun loadForRequest(url: okhttp3.HttpUrl): List<Cookie> = listOf(
                    Cookie.Builder().name("session").value("provider-secret")
                        .domain(url.host).path("/").build()
                )

                override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<Cookie>) = Unit
            })
            .build()
        val addonClient = StremioAddonClient(
            okHttpClient = appClient,
            json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
        )

        val result = addonClient.fetchManifest(baseUrl())

        assertThat(result.isSuccess).isTrue()
        assertThat(inheritedRequests).isEmpty()
        assertThat(server.takeRequest().getHeader("Cookie")).isNull()
    }

    @Test
    fun `manifest preserves omitted and explicitly empty resource filters`() {
        val manifest = client.parseManifest(
            """
            {
              "id":"filter-fixture",
              "types":["movie"],
              "idPrefixes":[],
              "resources":[
                "stream",
                {"name":"meta","types":[],"idPrefixes":[]},
                {"name":"subtitles","types":["series"],"idPrefixes":["custom:"]}
              ]
            }
            """.trimIndent()
        )!!

        val stringResource = manifest.resources.first { it.kind == StremioResourceKind.STREAM }
        val emptyResource = manifest.resources.first { it.kind == StremioResourceKind.META }
        val overriddenResource = manifest.resources.first { it.kind == StremioResourceKind.SUBTITLES }
        assertThat(stringResource.types).isNull()
        assertThat(stringResource.idPrefixes).isNull()
        assertThat(emptyResource.types).isEmpty()
        assertThat(emptyResource.idPrefixes).isEmpty()
        assertThat(overriddenResource.types).containsExactly(StremioMediaType.SERIES)
        assertThat(overriddenResource.idPrefixes).containsExactly("custom:")
        assertThat(manifest.idPrefixes).isEmpty()
        assertThat(manifest.supportsResource(StremioResourceKind.STREAM, StremioMediaType.MOVIE, "custom:1"))
            .isFalse()
        assertThat(manifest.supportsResource(StremioResourceKind.META, StremioMediaType.MOVIE, "tt123"))
            .isFalse()
        assertThat(manifest.supportsResource(StremioResourceKind.SUBTITLES, StremioMediaType.SERIES, "custom:1"))
            .isTrue()
    }

    @Test
    fun `object resource uses its own omitted prefix filter`() {
        val manifest = client.parseManifest(
            """
            {
              "id":"object-filter-fixture",
              "types":["movie"],
              "idPrefixes":["tt"],
              "resources":[{"name":"meta","types":["movie"]}]
            }
            """.trimIndent()
        )!!

        assertThat(manifest.supportsResource(StremioResourceKind.META, StremioMediaType.MOVIE, "custom:1"))
            .isTrue()
    }

    @Test
    fun `unknown stream rows remain available for disabled picker presentation`() = runTest {
        server.enqueue(MockResponse().setBody("""{"streams":[{"name":"Unsupported"}]}"""))

        val result = client.fetchStreams(baseUrl(), StremioMediaType.MOVIE, "custom:1")

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()).hasSize(1)
        assertThat(result.getOrNull()!!.single().kind).isEqualTo(StremioStreamKind.UNKNOWN)
    }

    @Test
    fun `catalog page parses metas and hasMore`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/catalog_movies_top.json")))

        val result = client.fetchCatalog(baseUrl(), StremioMediaType.MOVIE, "top")

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/catalog/movie/top.json")
        val page = result.getOrNull()!!
        assertThat(page.hasMore).isTrue()
        assertThat(page.rawItemCount).isEqualTo(3)
        assertThat(page.metas).hasSize(2)
        val first = page.metas.first()
        assertThat(first.id).isEqualTo("tt0111161")
        assertThat(first.name).isEqualTo("The Shawshank Redemption")
        assertThat(first.poster).isEqualTo("https://images.metahub.space/poster/medium/tt0111161/img")
        assertThat(first.releaseInfo).isEqualTo("1994")
        assertThat(first.imdbRating).isEqualTo("9.3")
        assertThat(first.genres).containsExactly("Drama")
    }

    @Test
    fun `catalog page preserves omitted hasMore and raw item count`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"metas":[{"id":"tt001","type":"movie"},{"type":"movie"}]}
        """.trimIndent()))

        val page = client.fetchCatalog(baseUrl(), StremioMediaType.MOVIE, "top").getOrNull()!!

        assertThat(page.hasMore).isNull()
        assertThat(page.rawItemCount).isEqualTo(2)
        assertThat(page.metas).hasSize(1)
    }

    @Test
    fun `catalog request encodes search genre and skip extras`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/catalog_search.json")))

        val result = client.fetchCatalog(
            baseUrl(),
            StremioMediaType.MOVIE,
            "top",
            StremioCatalogQuery(search = "guardians of the galaxy", genre = "Sci-Fi & Fantasy", skip = 100)
        )

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo(
            "/catalog/movie/top/search=guardians%20of%20the%20galaxy&genre=Sci-Fi%20%26%20Fantasy&skip=100.json"
        )
        assertThat(result.getOrNull()!!.metas.single().name).isEqualTo("Guardians of the Galaxy Vol. 2")
    }

    @Test
    fun `meta parses movie details`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/meta_movie.json")))

        val result = client.fetchMeta(baseUrl(), StremioMediaType.MOVIE, "tt0111161")

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/meta/movie/tt0111161.json")
        val meta = result.getOrNull()!!
        assertThat(meta.name).isEqualTo("The Shawshank Redemption")
        assertThat(meta.director).containsExactly("Frank Darabont")
        assertThat(meta.cast).hasSize(3)
        assertThat(meta.genres).containsExactly("Drama", "Crime").inOrder()
        assertThat(meta.videos).isEmpty()
    }

    @Test
    fun `meta parses series videos`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/meta_series.json")))

        val result = client.fetchMeta(baseUrl(), StremioMediaType.SERIES, "tt0903747")

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/meta/series/tt0903747.json")
        val meta = result.getOrNull()!!
        assertThat(meta.videos).hasSize(3)
        assertThat(meta.seasons()).containsExactly(1, 2).inOrder()
        assertThat(meta.episodes(1)).hasSize(2)
        assertThat(meta.episodes(1)[1].title).isEqualTo("Cat's in the Bag...")
        assertThat(meta.episodeVideoId(1, 2)).isEqualTo("tt0903747:1:2")
        assertThat(meta.director).containsExactly("Vince Gilligan")
    }

    @Test
    fun `streams parse direct torrent youtube and external kinds`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/streams_movie.json")))

        val result = client.fetchStreams(baseUrl(), StremioMediaType.MOVIE, "tt0111161")

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/stream/movie/tt0111161.json")
        val streams = result.getOrNull()!!
        assertThat(streams).hasSize(5)
        assertThat(streams.map { it.kind }).containsExactly(
            StremioStreamKind.TORRENT,
            StremioStreamKind.DIRECT,
            StremioStreamKind.YOUTUBE,
            StremioStreamKind.EXTERNAL,
            StremioStreamKind.UNKNOWN
        ).inOrder()
        val torrent = streams[0]
        assertThat(torrent.infoHash).isEqualTo("abcdef1234567890abcdef1234567890abcdef12")
        assertThat(torrent.fileIdx).isEqualTo(3)
        assertThat(torrent.sources).hasSize(2)
        assertThat(torrent.behaviorHints?.filename)
            .isEqualTo("The.Shawshank.Redemption.1994.1080p.BluRay.x264.mkv")
        assertThat(torrent.behaviorHints?.videoSize).isEqualTo(2198453013L)
        assertThat(torrent.behaviorHints?.bingeGroup).isEqualTo("torrentio-1080p")
        val direct = streams[1]
        assertThat(direct.url).isEqualTo("https://cdn.example.test/movies/shawshank/1080p.mp4")
        assertThat(direct.subtitles).containsExactly(
            com.streamvault.domain.model.stremio.StremioSubtitle(
                id = "inline-eng",
                url = "https://cdn.example.test/subtitles/eng.srt",
                lang = "eng"
            )
        )
        assertThat(direct.behaviorHints?.proxyHeaders?.request?.get("Authorization"))
            .isEqualTo("Bearer token123")
        assertThat(streams[2].ytId).isEqualTo("6hB3S9bIaco")
        assertThat(streams[3].externalUrl).isEqualTo("https://example.test/watch/tt0111161")
    }

    @Test
    fun `episode stream requests keep colon ids`() = runTest {
        server.enqueue(MockResponse().setBody("""{"streams":[]}"""))

        val result = client.fetchStreams(baseUrl(), StremioMediaType.SERIES, "tt0903747:1:2")

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/stream/series/tt0903747:1:2.json")
        assertThat(result.getOrNull()).isEmpty()
    }

    @Test
    fun `subtitles parse and request extras`() = runTest {
        server.enqueue(MockResponse().setBody(fixture("stremio/fixtures/subtitles.json")))

        val result = client.fetchSubtitles(
            baseUrl(),
            StremioMediaType.MOVIE,
            "tt0111161",
            videoHash = "abc123",
            videoSize = 1234L,
            filename = "The Shawshank Redemption.mkv"
        )

        assertThat(result.isSuccess).isTrue()
        assertThat(server.takeRequest().path).isEqualTo(
            "/subtitles/movie/tt0111161/videoHash=abc123&videoSize=1234&filename=The%20Shawshank%20Redemption.mkv.json"
        )
        val subtitles = result.getOrNull()!!
        assertThat(subtitles).hasSize(2)
        assertThat(subtitles.map { it.lang }).containsExactly("eng", "ger").inOrder()
    }

    @Test
    fun `http errors surface the status code`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))

        val result = client.fetchManifest(baseUrl())

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("503")
    }

    @Test
    fun `unparseable responses surface a parse error`() = runTest {
        server.enqueue(MockResponse().setBody("{ not json"))

        val result = client.fetchManifest(baseUrl())

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("parsed")
    }

    @Test
    fun `manifest without an id is rejected`() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"version":"1.0.0","name":"No Id Addon","resources":["catalog"]}""")
        )

        val result = client.fetchManifest(baseUrl())

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("id")
    }

    @Test
    fun `oversized responses are rejected`() = runTest {
        server.enqueue(
            MockResponse().setBody("x".repeat((StremioAddonClient.MAX_RESPONSE_BYTES + 1).toInt()))
        )

        val result = client.fetchManifest(baseUrl())

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("too large")
    }

    @Test
    fun `invalid addon urls are rejected before any request`() = runTest {
        val result = client.fetchManifest("not a url")

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("not a valid")
        assertThat(server.requestCount).isEqualTo(0)
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun fixture(path: String): String {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) {
            "Missing fixture $path"
        }
        return stream.use { InputStreamReader(it).readText() }
    }
}
