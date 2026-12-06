package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Result
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** Page size pinning and truncation reporting of the Stalker aggregate catalog reads. */
class OkHttpStalkerPagingEdgeCasesTest {

    // ── truncation sink ────────────────────────────────────────────

    @Test
    fun `truncation sink starts empty and keeps the latest report until cleared`() {
        val sink = StalkerCatalogTruncationSink()
        assertThat(sink.truncation).isNull()

        val first = StalkerCatalogTruncation(loadedPages = 200, loadedItems = 200, advertisedTotalPages = 300, pageLimit = 200)
        val second = first.copy(loadedItems = 400, advertisedTotalPages = null)
        sink.report(first)
        sink.report(second)
        assertThat(sink.truncation).isEqualTo(second)

        sink.clear()
        assertThat(sink.truncation).isNull()
    }

    @Test
    fun `truncation sink is found through the coroutine context`() = runTest {
        val sink = StalkerCatalogTruncationSink()

        withContext(sink) {
            assertThat(currentCoroutineContext()[StalkerCatalogTruncationSink]).isSameInstanceAs(sink)
        }
        assertThat(currentCoroutineContext()[StalkerCatalogTruncationSink]).isNull()
    }

    @Test
    fun `nested sinks report to the innermost one`() = runTest {
        val outer = StalkerCatalogTruncationSink()
        val inner = StalkerCatalogTruncationSink()
        val truncation = StalkerCatalogTruncation(1, 1, null, 200)

        withContext(outer) {
            withContext(inner) { currentCoroutineContext()[StalkerCatalogTruncationSink]!!.report(truncation) }
        }

        assertThat(inner.truncation).isEqualTo(truncation)
        assertThat(outer.truncation).isNull()
    }

    // ── page size pinning ──────────────────────────────────────────

    @Test
    fun `short last page does not change the page count when the portal omits max page items`() = runTest {
        val service = service { page ->
            val ids = when (page) {
                1 -> listOf(1, 2)
                2 -> listOf(3, 4)
                3 -> listOf(5)
                else -> emptyList()
            }
            vodPage(totalItems = 5, maxPageItems = null, ids = ids)
        }

        val result = service.getVodStreams(session(), profile(), categoryId = "42")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.map { it.id }).containsExactly("1", "2", "3", "4", "5").inOrder()
    }

    @Test
    fun `streamed live reads also pin the page size`() = runTest {
        val service = service { page ->
            val ids = when (page) {
                1 -> listOf(1, 2)
                2 -> listOf(3)
                else -> emptyList()
            }
            livePage(totalItems = 3, maxPageItems = null, ids = ids)
        }
        val emitted = mutableListOf<String>()
        val sink = StalkerCatalogTruncationSink()

        val result = withContext(sink) {
            service.streamLiveStreamsByCategory(session(), profile(), categoryId = "7") { emitted += it.id }
        }

        assertThat(result).isEqualTo(Result.success(3))
        assertThat(emitted).containsExactly("1", "2", "3").inOrder()
        assertThat(sink.truncation).isNull()
    }

    @Test
    fun `a portal without a total ends the category at the first empty page`() = runTest {
        val service = service { page ->
            vodPage(totalItems = null, maxPageItems = null, ids = if (page <= 2) listOf(page) else emptyList())
        }
        val sink = StalkerCatalogTruncationSink()

        val result = withContext(sink) { service.getVodStreams(session(), profile(), categoryId = "42") }

        assertThat((result as Result.Success).data.map { it.id }).containsExactly("1", "2").inOrder()
        assertThat(sink.truncation).isNull()
    }

    // ── truncation without a sink or without a known total ─────────

    @Test
    fun `a capped read succeeds with the first pages when nobody listens for truncation`() = runTest {
        val service = service { page -> vodPage(totalItems = 201, maxPageItems = 1, ids = listOf(page)) }

        val result = service.getVodStreams(session(), profile(), categoryId = "42")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data).hasSize(200)
    }

    @Test
    fun `a capped read of a portal without a total reports an unknown page count`() = runTest {
        val service = service { page -> vodPage(totalItems = null, maxPageItems = null, ids = listOf(page)) }
        val sink = StalkerCatalogTruncationSink()

        val result = withContext(sink) { service.getVodStreams(session(), profile(), categoryId = "42") }

        assertThat((result as Result.Success).data).hasSize(200)
        val truncation = requireNotNull(sink.truncation)
        assertThat(truncation.advertisedTotalPages).isNull()
        assertThat(truncation.loadedItems).isEqualTo(200)
        assertThat(truncation.loadedPages).isEqualTo(200)
        assertThat(truncation.pageLimit).isEqualTo(200)
    }

    @Test
    fun `exactly the page limit is not a truncation`() = runTest {
        val service = service { page -> vodPage(totalItems = 200, maxPageItems = 1, ids = listOf(page)) }
        val sink = StalkerCatalogTruncationSink()

        val result = withContext(sink) { service.getVodStreams(session(), profile(), categoryId = "42") }

        assertThat((result as Result.Success).data).hasSize(200)
        assertThat(sink.truncation).isNull()
    }

    @Test
    fun `streamed read keeps emitted items and reports truncation when a page repeats`() = runTest {
        val service = service { _ -> livePage(totalItems = 5, maxPageItems = 1, ids = listOf(1)) }
        val emitted = mutableListOf<String>()
        val sink = StalkerCatalogTruncationSink()

        val result = withContext(sink) {
            service.streamLiveStreamsByCategory(session(), profile(), categoryId = "7") { emitted += it.id }
        }

        assertThat(result).isEqualTo(Result.success(1))
        assertThat(emitted).containsExactly("1")
        assertThat(sink.truncation).isNotNull()
    }

    @Test
    fun `streamed read continues past a page count change and dedupes by id`() = runTest {
        val service = service { page ->
            val ids = when (page) { 1 -> listOf(1, 2); 2 -> listOf(2, 3); 3 -> listOf(4); else -> emptyList() }
            livePage(totalItems = if (page == 1) 4 else 6, maxPageItems = 2, ids = ids)
        }
        val emitted = mutableListOf<String>()

        val result = service.streamLiveStreamsByCategory(session(), profile(), categoryId = "7") { emitted += it.id }

        assertThat(result).isEqualTo(Result.success(4))
        assertThat(emitted).containsExactly("1", "2", "3", "4").inOrder()
    }

    // ── helpers ────────────────────────────────────────────────────

    private fun service(body: (page: Int) -> String) = OkHttpStalkerApiService(
        okHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val page = chain.request().url.queryParameter("p")?.toIntOrNull() ?: 1
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body(page).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build(),
        json = Json { ignoreUnknownKeys = true }
    )

    private fun vodPage(totalItems: Int?, maxPageItems: Int?, ids: List<Int>): String {
        val data = ids.joinToString(",") { id ->
            """{"id":"$id","name":"Movie $id","category_id":"42","cmd":"ffmpeg http://example.com/$id.mp4"}"""
        }
        return envelope(totalItems, maxPageItems, data)
    }

    private fun livePage(totalItems: Int?, maxPageItems: Int?, ids: List<Int>): String {
        val data = ids.joinToString(",") { id ->
            """{"id":"$id","name":"Channel $id","tv_genre_id":"7","cmd":"ffmpeg http://example.com/$id.ts"}"""
        }
        return envelope(totalItems, maxPageItems, data)
    }

    private fun envelope(totalItems: Int?, maxPageItems: Int?, data: String): String {
        val fields = buildList {
            if (totalItems != null) add(""""total_items":$totalItems""")
            if (maxPageItems != null) add(""""max_page_items":$maxPageItems""")
            add(""""data":[$data]""")
        }
        return """{"js":{${fields.joinToString(",")}}}"""
    }

    private fun session() = StalkerSession(
        loadUrl = "https://portal.example.com/server/load.php",
        portalReferer = "https://portal.example.com/c/",
        token = "token-123"
    )

    private fun profile() = buildStalkerDeviceProfile(
        portalUrl = "https://portal.example.com/c",
        macAddress = "00:1A:79:12:34:56",
        deviceProfile = "MAG250",
        timezone = "UTC",
        locale = "en"
    )
}
