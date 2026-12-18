package com.streamvault.data.stremio.account

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StremioAccountApiTest {
    @Test fun pendingLinkDoesNotExposeAnAuthenticationFailure()=runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"error":{"code":101,"message":"Invalid or expired token"}}"""))
            val api=StremioAccountApi(OkHttpClient(),server.url("/api/").toString(),server.url("/link/").toString())
            assertNull(api.readLink("pending"))
            assertEquals("/link/read?type=Read&code=pending",server.takeRequest().path)
        }
    }
    @Test fun invalidSessionIsRecognizedOnAuthenticatedRequests()=runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"error":{"code":1,"message":"Session does not exist"}}"""))
            val api=StremioAccountApi(OkHttpClient(),server.url("/api/").toString())
            try { api.call("datastoreGet",jsonObject("authKey" to "private")); fail("Expected failure") }
            catch(error:StremioAccountApiException) { assertTrue(error.authentication) }
        }
    }
    @Test fun stringErrorEnvelopeBecomesTypedApiException()=runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"error":"boom"}"""))
            val api=StremioAccountApi(OkHttpClient(),server.url("/api/").toString())
            try { api.call("getUser",jsonObject("authKey" to "k")); fail("Expected failure") }
            catch(error:StremioAccountApiException) { assertFalse(error.authentication) }
        }
    }
    @Test fun nonNumericCodeOnPendingLinkIsTypedAndCode101StillPending()=runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"error":{"code":"abc"}}"""))
            server.enqueue(MockResponse().setBody("""{"error":{"code":"101"}}"""))
            val api=StremioAccountApi(OkHttpClient(),server.url("/api/").toString(),server.url("/link/").toString())
            try { api.readLink("c"); fail("Expected failure") } catch(_:StremioAccountApiException) {}
            assertNull(api.readLink("c"))
        }
    }
    @Test fun inheritedInterceptorsNeverSeeAccountCredentialsAndRedirectsAreNotFollowed()=runBlocking {
        MockWebServer().use { server ->
            var intercepted=false
            val client=OkHttpClient.Builder().addInterceptor { intercepted=true;it.proceed(it.request()) }.build()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location",server.url("/unexpected")))
            val api=StremioAccountApi(client,server.url("/api/").toString())
            try { api.call("getUser",jsonObject("authKey" to "private"));fail("Redirect must fail") }
            catch(error:StremioAccountApiException) { assertFalse(error.toString().contains("private")) }
            assertFalse(intercepted);assertEquals(1,server.requestCount)
        }
    }
}
