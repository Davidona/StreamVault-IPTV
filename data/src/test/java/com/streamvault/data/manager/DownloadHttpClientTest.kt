package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import java.io.File
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.Test

class DownloadHttpClientTest {

    @Test
    fun `download client drops the shared http cache`() {
        val dir = File.createTempFile("dl-cache", "").apply { delete(); mkdirs() }
        try {
            val appClient = OkHttpClient.Builder().cache(Cache(dir, 1024L * 1024L)).build()
            val downloadClient = appClient.uncachedForDownloads()

            assertThat(appClient.cache).isNotNull()
            assertThat(downloadClient.cache).isNull()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `download requests are marked no-store`() {
        val request = buildDownloadHttpRequest("https://example.com/movie.mkv", emptyMap(), null, 0L)

        assertThat(request.header("Cache-Control")).isEqualTo("no-store")
    }
}
