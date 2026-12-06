package com.streamvault.data.remote.xtream

import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class OkHttpXtreamApiServiceCacheTest {
    @Test
    fun `catalog and api requests bypass the shared http disk cache`() = runTest {
        val dir = Files.createTempDirectory("xtream-cache-test").toFile()
        val cache = Cache(dir, 16L * 1024 * 1024)
        MockWebServer().use { server ->
            repeat(4) {
                server.enqueue(
                    MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setHeader("Cache-Control", "max-age=600")
                        .setBody("[]")
                )
            }
            val service = OkHttpXtreamApiService(
                OkHttpClient.Builder().cache(cache).build(),
                Json { ignoreUnknownKeys = true }
            )
            val categories = server.url("/player_api.php?action=get_vod_categories").toString()
            val streams = server.url("/player_api.php?action=get_vod_streams").toString()

            service.getVodCategories(categories)
            service.getVodCategories(categories)
            service.getVodStreams(streams)
            service.getVodStreams(streams)

            assertThat(server.requestCount).isEqualTo(4)
            assertThat(cache.writeSuccessCount()).isEqualTo(0)
            assertThat(cache.size()).isEqualTo(0L)
        }
        cache.close()
        dir.deleteRecursively()
    }
}
