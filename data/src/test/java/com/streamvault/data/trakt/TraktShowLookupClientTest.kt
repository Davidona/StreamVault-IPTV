package com.streamvault.data.trakt

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktShowLookupClientTest {
    private fun client(server: MockWebServer) = TraktShowLookupClient(
        TraktConfig("client", "https://example.org/callback"), OkHttpClient(), server.url("/"))

    @Test fun `imdb id resolves a single show without a token`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[{"type":"show","show":{"title":"X","year":2008,"ids":{"tmdb":1396}}}]"""))
            assertEquals(1396L, client(server).findShowTmdbId("tt0903747", "Whatever", null))
            val request = server.takeRequest()
            assertEquals("/search/imdb/tt0903747?type=show", request.path)
            assertEquals("client", request.getHeader("trakt-api-key"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun `title fallback requires exact title and matching year`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[
                {"type":"show","show":{"title":"Breaking Bad: Origins","year":2008,"ids":{"tmdb":5}}},
                {"type":"show","show":{"title":"Breaking Bad","year":2008,"ids":{"tmdb":1396}}},
                {"type":"show","show":{"title":"Breaking Bad","year":1999,"ids":{"tmdb":7}}}
            ]"""))
            assertEquals(1396L, client(server).findShowTmdbId(null, "breaking  bad", 2008))
            assertEquals("/search/show?query=breaking%20%20bad&years=2008", server.takeRequest().path)
        }
    }

    @Test fun `tracking lookup accepts only one show with that title and year`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[
                {"type":"show","show":{"title":"Dark","year":2017,"ids":{"tmdb":70523}}},
                {"type":"show","show":{"title":"Dark","year":2017,"ids":{"tmdb":null}}}
            ]"""))
            server.enqueue(MockResponse().setBody("""[
                {"type":"show","show":{"title":"Severance","year":2022,"ids":{"tmdb":95396}}}
            ]"""))
            val api = client(server)
            assertNull(api.findShowForTracking("Dark", 2017))
            assertEquals(95396L, api.findShowForTracking("Severance", 2022))
        }
    }

    @Test fun `a failed tracking lookup throws and is not remembered`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""[
                {"type":"show","show":{"title":"Severance","year":2022,"ids":{"tmdb":95396}}}
            ]"""))
            val api = client(server)
            assertTrue(runCatching { api.findShowForTracking("Severance", 2022) }.isFailure)
            assertEquals(95396L, api.findShowForTracking("Severance", 2022))
        }
    }

    @Test fun `a year at the end of the title is searched as the year`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("[]"))
            client(server).findShowTmdbId(null, "Dark (2017)", null)
            assertEquals("/search/show?query=Dark&years=2017", server.takeRequest().path)
        }
    }

    @Test fun `ambiguous or failed lookups return null`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[
                {"type":"show","show":{"title":"Dark","year":2017,"ids":{"tmdb":70523}}},
                {"type":"show","show":{"title":"Dark","year":2017,"ids":{"tmdb":99}}}
            ]"""))
            server.enqueue(MockResponse().setResponseCode(500))
            val api = client(server)
            assertNull(api.findShowTmdbId(null, "Dark", 2017))
            assertNull(api.findShowTmdbId(null, "Other", null))
        }
    }
}
