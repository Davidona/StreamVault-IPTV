package com.streamvault.data.remote.xtream

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.remote.dto.XtreamAuthResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** Response sniffing, charset and auth-DTO edge cases of the Xtream HTTP layer. */
class XtreamResponseDecodingEdgeCasesTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val categoriesUrl = "https://example.test/player_api.php?action=get_live_categories"

    private fun service(body: ByteArray, contentType: String) =
        OkHttpXtreamApiService(clientReturningBytes(body, contentType), json)

    private suspend fun categoriesFailure(body: ByteArray, contentType: String = "application/json"): Throwable? =
        runCatching { service(body, contentType).getLiveCategories(categoriesUrl) }.exceptionOrNull()

    // ── authentication DTO ─────────────────────────────────────────

    @Test
    fun `rejected credentials without server info still decode`() {
        val response = json.decodeFromString<XtreamAuthResponse>("""{"user_info":{"auth":0}}""")

        assertThat(response.userInfo.auth).isEqualTo(0)
        assertThat(response.serverInfo.url).isEmpty()
        assertThat(response.serverInfo.timezone).isEmpty()
        assertThat(response.serverInfo.serverProtocol).isEqualTo("http")
    }

    @Test
    fun `authenticate returns the default server info when the panel omits it`() = runTest {
        val response = service("""{"user_info":{"auth":"0","message":"Expired"}}""".toByteArray(), "application/json")
            .authenticate("https://example.test/player_api.php")

        assertThat(response.userInfo.auth).isEqualTo(0)
        assertThat(response.userInfo.message).isEqualTo("Expired")
        assertThat(response.serverInfo.timestampNow).isEqualTo(0L)
    }

    @Test
    fun `auth flag accepts numbers and numeric strings`() {
        assertThat(json.decodeFromString<XtreamAuthResponse>("""{"user_info":{"auth":1}}""").userInfo.auth).isEqualTo(1)
        assertThat(json.decodeFromString<XtreamAuthResponse>("""{"user_info":{"auth":"1"}}""").userInfo.auth).isEqualTo(1)
    }

    @Test
    fun `server timezone and timestamp are decoded when present`() {
        val response = json.decodeFromString<XtreamAuthResponse>(
            """{"user_info":{"auth":1},"server_info":{"timezone":"Europe/Berlin","timestamp_now":"1767225600"}}"""
        )

        assertThat(response.serverInfo.timezone).isEqualTo("Europe/Berlin")
        assertThat(response.serverInfo.timestampNow).isEqualTo(1_767_225_600L)
    }

    // ── charset ────────────────────────────────────────────────────

    @Test
    fun `declared latin-1 charset is honored for object responses`() = runTest {
        val body = ("[{\"category_id\":\"1\",\"category_name\":\"Café Películas\"}]").toByteArray(Charsets.ISO_8859_1)

        val categories = service(body, "application/json; charset=ISO-8859-1").getLiveCategories(categoriesUrl)

        assertThat(categories.single().categoryName).isEqualTo("Café Películas")
    }

    @Test
    fun `declared latin-1 charset is honored for streamed rows`() = runTest {
        val body = ("[{\"stream_id\":\"7\",\"name\":\"Película\",\"container_extension\":\"mp4\"}]").toByteArray(Charsets.ISO_8859_1)
        val names = mutableListOf<String>()

        val count = service(body, "application/json; charset=ISO-8859-1")
            .streamVodStreams("https://example.test/player_api.php?action=get_vod_streams") { names += it.name }

        assertThat(count).isEqualTo(1)
        assertThat(names).containsExactly("Película")
    }

    @Test
    fun `utf-8 is the default charset`() = runTest {
        val body = ("[{\"category_id\":\"1\",\"category_name\":\"Café 日本\"}]").toByteArray(Charsets.UTF_8)

        val categories = service(body, "application/json").getLiveCategories(categoriesUrl)

        assertThat(categories.single().categoryName).isEqualTo("Café 日本")
    }

    @Test
    fun `utf-8 byte order mark is stripped when the charset is declared explicitly`() = runTest {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val body = bom + """[{"category_id":"1","category_name":"News"}]""".toByteArray()

        val categories = service(body, "application/json; charset=utf-8").getLiveCategories(categoriesUrl)

        assertThat(categories.map { it.categoryName }).containsExactly("News")
    }

    // ── body shape ─────────────────────────────────────────────────

    @Test
    fun `leading whitespace before the json is accepted`() = runTest {
        val categories = service("\n \t [{\"category_id\":\"1\",\"category_name\":\"News\"}]".toByteArray(), "application/json")
            .getLiveCategories(categoriesUrl)

        assertThat(categories).hasSize(1)
    }

    @Test
    fun `plain text error under a json content type is a parsing error`() {
        val failure = kotlinx.coroutines.runBlocking { categoriesFailure("Account expired".toByteArray()) }

        assertThat(failure).isInstanceOf(XtreamParsingException::class.java)
        assertThat(failure).hasMessageThat().contains("Non-JSON text response")
    }

    @Test
    fun `literal null or false bodies are an empty list for list endpoints`() = runTest {
        listOf("null", " false\n", "﻿null").forEach { literal ->
            val svc = service(literal.toByteArray(), "application/json")
            assertThat(svc.getLiveCategories(categoriesUrl)).isEmpty()
            assertThat(svc.getVodStreams("https://example.test/player_api.php?action=get_vod_streams")).isEmpty()
            assertThat(svc.getSeriesList("https://example.test/player_api.php?action=get_series")).isEmpty()
        }
    }

    @Test
    fun `literal null or false bodies are an empty stream for streamed catalog endpoints`() = runTest {
        listOf("null", " false\n", "﻿null").forEach { literal ->
            val names = mutableListOf<String>()
            val count = service(literal.toByteArray(), "application/json")
                .streamVodStreams("https://example.test/player_api.php?action=get_vod_streams") { names += it.name }
            assertThat(count).isEqualTo(0)
            assertThat(names).isEmpty()
            assertThat(
                service(literal.toByteArray(), "text/html")
                    .streamSeriesList("https://example.test/player_api.php?action=get_series") { names += it.name }
            ).isEqualTo(0)
        }
    }

    @Test
    fun `literal null or false bodies are an empty epg for epg endpoints`() = runTest {
        val svc = service("null".toByteArray(), "application/json")

        assertThat(svc.getShortEpg("https://example.test/player_api.php?action=get_short_epg&stream_id=1").epgListings).isEmpty()
        assertThat(
            service("false".toByteArray(), "application/json")
                .getFullEpg("https://example.test/player_api.php?action=get_simple_data_table&stream_id=1").epgListings
        ).isEmpty()
    }

    @Test
    fun `literal null body is still an error for info endpoints`() {
        val failure = kotlinx.coroutines.runBlocking {
            runCatching {
                service("null".toByteArray(), "application/json")
                    .getVodInfo("https://example.test/player_api.php?action=get_vod_info&vod_id=1")
            }.exceptionOrNull()
        }

        assertThat(failure).isInstanceOf(XtreamParsingException::class.java)
    }

    @Test
    fun `xml error under a json content type is reported as markup`() {
        val failure = kotlinx.coroutines.runBlocking {
            categoriesFailure("<?xml version=\"1.0\"?><error>denied</error>".toByteArray(), "application/xml")
        }

        assertThat(failure).isInstanceOf(XtreamParsingException::class.java)
        assertThat(failure).hasMessageThat().contains("Markup/non-JSON")
    }

    @Test
    fun `html under an html content type is rejected even without a doctype`() {
        val failure = kotlinx.coroutines.runBlocking {
            categoriesFailure("<div>Blocked</div>".toByteArray(), "text/html")
        }

        assertThat(failure).isInstanceOf(XtreamParsingException::class.java)
        assertThat(failure).hasMessageThat().contains("HTML error page")
    }

    @Test
    fun `empty and blank bodies are parsing errors`() {
        val empty = kotlinx.coroutines.runBlocking { categoriesFailure(ByteArray(0)) }
        val blank = kotlinx.coroutines.runBlocking { categoriesFailure("   \n  ".toByteArray()) }

        assertThat(empty).isInstanceOf(XtreamParsingException::class.java)
        assertThat(blank).isInstanceOf(XtreamParsingException::class.java)
    }

    @Test
    fun `a bom only body is an empty response`() {
        val failure = kotlinx.coroutines.runBlocking {
            categoriesFailure(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        }

        assertThat(failure).isInstanceOf(XtreamParsingException::class.java)
        assertThat(failure).hasMessageThat().contains("Empty response")
    }

    @Test
    fun `5xx and 429 are network errors and 401 is always an authentication error`() {
        listOf(500, 502, 503, 599, 429).forEach { code ->
            val failure = failureForStatus(code, categoriesUrl)
            assertThat(failure).isInstanceOf(XtreamNetworkException::class.java)
            assertThat((failure as XtreamNetworkException).statusCode).isEqualTo(code)
        }
        assertThat(failureForStatus(401, categoriesUrl)).isInstanceOf(XtreamAuthenticationException::class.java)
    }

    @Test
    fun `403 is an authentication error only on the action-less login endpoint`() {
        assertThat(failureForStatus(403, "https://example.test/player_api.php"))
            .isInstanceOf(XtreamAuthenticationException::class.java)
        assertThat(failureForStatus(403, categoriesUrl)).isInstanceOf(XtreamRequestException::class.java)
    }

    @Test
    fun `other client errors are request errors that keep the status code`() {
        listOf(400, 404, 410).forEach { code ->
            val failure = failureForStatus(code, categoriesUrl)
            assertThat(failure).isInstanceOf(XtreamRequestException::class.java)
            assertThat((failure as XtreamRequestException).statusCode).isEqualTo(code)
        }
    }

    private fun failureForStatus(code: Int, url: String): Throwable? {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("status")
                .body("<html>down</html>".toResponseBody("text/html".toMediaType())).build()
        }.build()
        return kotlinx.coroutines.runBlocking {
            runCatching { OkHttpXtreamApiService(client, json).getLiveCategories(url) }.exceptionOrNull()
        }
    }

    private fun clientReturningBytes(body: ByteArray, contentType: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(Request.Builder().url(chain.request().url).build())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("test")
                    .header("Content-Type", contentType)
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()
}
