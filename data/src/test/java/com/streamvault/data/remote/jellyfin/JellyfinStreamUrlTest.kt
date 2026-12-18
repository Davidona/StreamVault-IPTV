package com.streamvault.data.remote.jellyfin

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** Direct-play stream URLs built for Jellyfin movies and episodes. */
class JellyfinStreamUrlTest {

    private fun account(serverUrl: String = "https://demo.example") = Provider(
        name = "Jellyfin",
        type = ProviderType.JELLYFIN,
        serverUrl = serverUrl,
        username = "alice",
        password = "token"
    )

    private fun providerServing(body: String): JellyfinProvider {
        return JellyfinProvider(
            okHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            }.build(),
            gson = Gson(),
            installIds = JellyfinInstallIdProvider { "test-install" }
        )
    }

    private suspend fun movieUrl(itemJson: String, serverUrl: String = "https://demo.example"): String {
        val body = """{"TotalRecordCount":1,"Items":[$itemJson]}"""
        val result = providerServing(body).fetchMoviesPage(account(serverUrl), 0)
        return (result as Result.Success).data.items.single().streamUrl
    }

    @Test
    fun `movie without media sources asks for direct play only`() = runTest {
        assertThat(movieUrl("""{"Id":"movie-1","Name":"One"}"""))
            .isEqualTo("https://demo.example/Videos/movie-1/stream?static=true")
    }

    @Test
    fun `blank media source id is not added`() = runTest {
        assertThat(movieUrl("""{"Id":"movie-1","Name":"One","MediaSources":[{"Id":"  ","Container":"mkv"}]}"""))
            .isEqualTo("https://demo.example/Videos/movie-1/stream?static=true")
    }

    @Test
    fun `the first media source selects the version`() = runTest {
        val item = """{"Id":"movie-1","Name":"One","MediaSources":[{"Id":"first","Container":"mkv"},{"Id":"second","Container":"mp4"}]}"""

        assertThat(movieUrl(item))
            .isEqualTo("https://demo.example/Videos/movie-1/stream?static=true&MediaSourceId=first")
    }

    @Test
    fun `trailing slash on the server url does not double up`() = runTest {
        assertThat(movieUrl("""{"Id":"movie-1","Name":"One"}""", serverUrl = "https://demo.example/"))
            .isEqualTo("https://demo.example/Videos/movie-1/stream?static=true")
    }

    @Test
    fun `server path prefix is preserved`() = runTest {
        assertThat(movieUrl("""{"Id":"movie-1","Name":"One"}""", serverUrl = "https://demo.example/jellyfin/"))
            .isEqualTo("https://demo.example/jellyfin/Videos/movie-1/stream?static=true")
    }

    @Test
    fun `stream url never carries the access token`() = runTest {
        val url = movieUrl("""{"Id":"movie-1","Name":"One","MediaSources":[{"Id":"a1b2c3"}]}""")

        assertThat(url).doesNotContain("token")
        assertThat(url).doesNotContain("api_key")
    }

    @Test
    fun `episodes use the same direct play url with their own media source`() = runTest {
        val body = """{"StartIndex":0,"TotalRecordCount":1,"Items":[{"Id":"ep-1","Name":"Pilot","IndexNumber":1,"ParentIndexNumber":1,"MediaSources":[{"Id":"src-9","Container":"mp4"}]}]}"""

        val result = providerServing(body).fetchEpisodes(account(), "series-1", 99L)

        val episode = (result as Result.Success).data.single()
        assertThat(episode.streamUrl).isEqualTo("https://demo.example/Videos/ep-1/stream?static=true&MediaSourceId=src-9")
        assertThat(episode.containerExtension).isEqualTo("mp4")
    }
}
