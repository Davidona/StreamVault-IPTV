package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import java.nio.file.Files
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class PlayerDataSourceHttpCacheTest {
    private val server = MockWebServer()
    private val cacheDir = Files.createTempDirectory("player-http-cache").toFile()
    private val cache = Cache(cacheDir, 16L * 1024 * 1024)

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        cache.close()
        cacheDir.deleteRecursively()
    }

    @Test
    fun `playback reads bypass the app HTTP disk cache`() {
        val body = ByteArray(64 * 1024) { it.toByte() }
        repeat(2) {
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "video/mp2t")
                    .setHeader("Cache-Control", "max-age=60")
                    .setBody(Buffer().write(body))
            )
        }
        val provider = PlayerDataSourceFactoryProvider(
            context = RuntimeEnvironment.getApplication(),
            baseClient = OkHttpClient.Builder().cache(cache).build()
        )
        val url = server.url("/hls/segment1.ts").toString()
        val (_, factory) = provider.createFactory(
            streamInfo = StreamInfo(url = url),
            resolvedStreamType = ResolvedStreamType.HLS
        )

        assertThat(readAll(factory.createDataSource(), url)).isEqualTo(body)
        assertThat(readAll(factory.createDataSource(), url)).isEqualTo(body)

        // A cacheable response read twice reaches the network both times and is never stored.
        assertThat(server.requestCount).isEqualTo(2)
        assertThat(cache.writeSuccessCount()).isEqualTo(0)
        assertThat(cache.size()).isEqualTo(0L)
    }

    private fun readAll(source: DataSource, url: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        source.open(DataSpec(Uri.parse(url)))
        try {
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = source.read(buffer, 0, buffer.size)
                if (read == C.RESULT_END_OF_INPUT) break
                out.write(buffer, 0, read)
            }
        } finally {
            source.close()
        }
        return out.toByteArray()
    }
}
