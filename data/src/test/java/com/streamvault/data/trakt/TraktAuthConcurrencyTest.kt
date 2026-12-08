package com.streamvault.data.trakt

import com.streamvault.domain.trakt.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class TraktAuthConcurrencyTest {
    private class Store(var session: TraktStoredSession) : TraktTokenStore {
        override fun read() = session
        override fun write(session: TraktStoredSession) { this.session = session }
    }

    private class Api : TraktApi, TraktPlaybackApi, TraktHistoryApi {
        @Volatile var refreshes = 0
        val writes = java.util.Collections.synchronizedList(mutableListOf<String>())
        var rejectOld = false
        var refreshGate: CompletableDeferred<Unit>? = null
        var refreshFailure: Exception? = null
        val refreshStarted = CompletableDeferred<Unit>()
        val historyStarted = CompletableDeferred<Unit>()
        var historyGate: CompletableDeferred<Unit>? = null
        var stopGate: CompletableDeferred<Unit>? = null
        val stopStarted = CompletableDeferred<Unit>()

        override suspend fun exchange(code: String, verifier: String) = error("Not used")
        override suspend fun refresh(refreshToken: String): TraktTokens {
            refreshes++
            refreshStarted.complete(Unit)
            refreshGate?.await()
            delay(20)
            refreshFailure?.let { throw it }
            return TraktTokens("new-access", "new-refresh", 1000, 1000)
        }
        override suspend fun username(accessToken: String) = "viewer"
        override suspend fun scrobble(accessToken: String, event: TraktScrobbleEvent): Boolean {
            if (event.action == TraktScrobbleAction.STOP && stopGate != null) {
                stopStarted.complete(Unit)
                stopGate!!.await() // stands in for the 429 Retry-After sleep
            }
            writes += accessToken
            if (rejectOld && accessToken == "old-access") throw TraktApiException(401)
            return true
        }
        override suspend fun upload(accessToken: String, events: List<TraktHistoryUpload>): TraktHistoryUploadResult =
            TraktHistoryUploadResult.Success(uploaded = 0)
        override suspend fun history(accessToken: String, page: Int): TraktHistoryPage {
            historyStarted.complete(Unit)
            historyGate?.await()
            return TraktHistoryPage(emptyList(), page, false)
        }
    }

    private fun event(action: TraktScrobbleAction = TraktScrobbleAction.START) =
        TraktScrobbleEvent(TraktMediaIdentity.MovieId(603), action, 20.0)
    private fun service(store: Store, api: Api) = TraktAuthService(
        TraktConfig("client", "https://example.org/callback"), store, api, now = { 1000 })
    private fun tokens(expired: Boolean = false) =
        TraktTokens("old-access", "old-refresh", if (expired) 1 else 1000, 1000)

    @Test fun `scrobble is not blocked by an in-progress sync`() = runBlocking {
        val api = Api().apply { historyGate = CompletableDeferred() }
        val service = service(Store(TraktStoredSession(tokens())), api)
        val sync = async { service.history(1) }
        api.historyStarted.await()
        val outcome = withTimeout(5_000) { service.send(event()) }
        assertEquals(TraktScrobbleOutcome.SENT, outcome)
        assertFalse(sync.isCompleted)
        api.historyGate!!.complete(Unit)
        assertTrue(sync.await() is TraktHistoryResult.Success)
    }

    @Test fun `scrobble is not blocked while a stop waits out a rate limit sleep`() = runBlocking {
        val api = Api().apply { stopGate = CompletableDeferred() }
        val service = service(Store(TraktStoredSession(tokens())), api)
        val stop = async { service.send(event(TraktScrobbleAction.STOP)) }
        api.stopStarted.await()
        assertEquals(TraktScrobbleOutcome.SENT, withTimeout(5_000) { service.send(event()) })
        // A sync is also free to run while the stop is asleep.
        assertTrue(withTimeout(5_000) { service.history(1) } is TraktHistoryResult.Success)
        api.stopGate!!.complete(Unit)
        assertEquals(TraktScrobbleOutcome.SENT, stop.await())
    }

    @Test fun `two concurrent unauthorized responses trigger one refresh`() = runBlocking {
        val store = Store(TraktStoredSession(tokens()))
        val api = Api().apply { rejectOld = true }
        val service = service(store, api)
        val outcomes = coroutineScope { List(2) { async { service.send(event()) } }.awaitAll() }
        assertEquals(listOf(TraktScrobbleOutcome.SENT, TraktScrobbleOutcome.SENT), outcomes)
        assertEquals(1, api.refreshes)
        assertEquals("new-refresh", store.read().tokens?.refreshToken)
    }

    @Test fun `refresh interrupted before persisting keeps the session and next start recovers`() = runBlocking {
        val store = Store(TraktStoredSession(tokens(expired = true)))
        val api = Api().apply { refreshGate = CompletableDeferred() }
        val first = service(store, api)
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { first.send(event()) }
        api.refreshStarted.await()
        // Simulate process death mid-refresh: the stored session must still hold the old token.
        assertEquals("old-refresh", store.read().tokens?.refreshToken)
        job.cancelAndJoin()
        assertEquals("old-refresh", store.read().tokens?.refreshToken)

        // Next start: Trakt never saw the request, so the single retry with the old token works.
        val api2 = Api()
        val second = service(store, api2)
        assertEquals(TraktScrobbleOutcome.SENT, second.send(event()))
        assertEquals(1, api2.refreshes)
        assertEquals("new-refresh", store.read().tokens?.refreshToken)
    }

    @Test fun `interrupted refresh that Trakt had accepted signs out only on invalid_grant`() = runBlocking {
        val store = Store(TraktStoredSession(tokens(expired = true)))
        val api = Api().apply { refreshFailure = TraktApiException(400, "invalid_grant") }
        val service = service(store, api)
        service.load()
        assertEquals(1, api.refreshes)
        assertNull(store.read().tokens)
        assertEquals(TraktMessage.RECONNECT_REQUIRED, service.state.value.message)
        assertFalse(service.state.value.connected)
    }

    @Test fun `transient refresh failure after restart keeps the session`() = runBlocking {
        val store = Store(TraktStoredSession(tokens(expired = true)))
        val api = Api().apply { refreshFailure = java.io.IOException("offline") }
        val service = service(store, api)
        assertEquals(TraktScrobbleOutcome.FAILED, service.send(event()))
        assertEquals("old-refresh", store.read().tokens?.refreshToken)
    }
}
