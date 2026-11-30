package com.streamvault.data.trakt

import com.streamvault.domain.trakt.TraktMediaIdentity
import com.streamvault.domain.trakt.TraktScrobbleAction
import com.streamvault.domain.trakt.TraktScrobbleEvent
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Boundaries of the single STOP retry after a Trakt 429. */
class TraktScrobbleStopRetryEdgeCasesTest {

    private fun api(server: MockWebServer) =
        TraktApiClient(TraktConfig("client", "https://example.com/oauth/trakt"), OkHttpClient(), server.url("/"))

    private fun event(action: TraktScrobbleAction) =
        TraktScrobbleEvent(TraktMediaIdentity.MovieId(603), action, 95.0)

    private fun assertScrobbleFails(api: TraktApiClient, action: TraktScrobbleAction, expectedStatus: Int) {
        try {
            runBlocking { api.scrobble("access", event(action)) }
            fail("Expected HTTP $expectedStatus")
        } catch (failure: TraktApiException) {
            assertEquals(expectedStatus, failure.status)
        }
    }

    @Test
    fun `a long cooldown is not waited out for a stop`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "91"))
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            assertScrobbleFails(api(server), TraktScrobbleAction.STOP, 429)

            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `a rate limit without a Retry-After header is not retried`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429))
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            assertScrobbleFails(api(server), TraktScrobbleAction.STOP, 429)

            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `a second rate limit after the retry is reported`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            assertScrobbleFails(api(server), TraktScrobbleAction.STOP, 429)

            // One retry only: the third queued response is never consumed.
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `server errors and auth failures on a stop are not retried`() {
        listOf(500, 401, 403, 404).forEach { status ->
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Retry-After", "0"))
                server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

                assertScrobbleFails(api(server), TraktScrobbleAction.STOP, status)

                assertEquals("status $status", 1, server.requestCount)
            }
        }
    }

    @Test
    fun `pause is not retried after a rate limit`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            assertScrobbleFails(api(server), TraktScrobbleAction.PAUSE, 429)

            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `the cooldown boundary of ninety seconds is not retried when exceeded by one`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "1000000"))

            assertScrobbleFails(api(server), TraktScrobbleAction.STOP, 429)

            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `a stop retried after a past HTTP date Retry-After succeeds`() {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "Wed, 21 Oct 2015 07:28:00 GMT")
            )
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            val ok = runBlocking { api(server).scrobble("access", event(TraktScrobbleAction.STOP)) }

            assertTrue(ok)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `the retried stop sends the same payload`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

            runBlocking { api(server).scrobble("access", event(TraktScrobbleAction.STOP)) }

            val first = server.takeRequest()
            val second = server.takeRequest()
            assertEquals("/scrobble/stop", first.path)
            assertEquals(first.path, second.path)
            assertEquals(first.body.readUtf8(), second.body.readUtf8())
        }
    }
}
