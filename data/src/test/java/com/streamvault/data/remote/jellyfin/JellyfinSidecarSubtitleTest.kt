package com.streamvault.data.remote.jellyfin

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.io.IOException

class JellyfinSidecarSubtitleTest {
    private val account = Provider(
        name = "Jellyfin",
        type = ProviderType.JELLYFIN,
        serverUrl = "https://demo.example",
        username = "alice",
        password = "token"
    )

    private fun providerReturning(code: Int, body: String, onRequest: (okhttp3.Request) -> Unit = {}) =
        JellyfinProvider(
            OkHttpClient.Builder().addInterceptor { chain ->
                onRequest(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            }.build(),
            Gson(),
            JellyfinInstallIdProvider { "test-install" }
        )

    @Test
    fun `only external text subtitles become sidecar tracks`() = runTest {
        val body = """
            {"Items":[{"MediaSources":[{"Id":"src1","MediaStreams":[
              {"Type":"Video","Index":0,"IsExternal":false,"Codec":"hevc"},
              {"Type":"Subtitle","Index":2,"IsExternal":false,"Codec":"subrip","Language":"eng"},
              {"Type":"Subtitle","Index":3,"IsExternal":true,"Codec":"srt","Language":"eng","Title":"English SDH"},
              {"Type":"Subtitle","Index":4,"IsExternal":true,"Codec":"ass","Language":"und"},
              {"Type":"Subtitle","Index":5,"IsExternal":true,"Codec":"pgssub","Language":"fra"}
            ]}]}]}
        """.trimIndent()
        var requested: okhttp3.Request? = null
        val provider = providerReturning(200, body) { requested = it }

        val result = provider.fetchSidecarSubtitles(account, "item1")

        assertThat(result).hasSize(2)
        assertThat(result[0].url).isEqualTo("https://demo.example/Videos/item1/src1/Subtitles/3/Stream.srt")
        assertThat(result[0].mimeType).isEqualTo("application/x-subrip")
        assertThat(result[0].language).isEqualTo("eng")
        assertThat(result[0].label).isEqualTo("English SDH")
        assertThat(result[1].url).isEqualTo("https://demo.example/Videos/item1/src1/Subtitles/4/Stream.ass")
        assertThat(result[1].language).isNull()
        assertThat(requested?.url?.queryParameter("Ids")).isEqualTo("item1")
        assertThat(requested?.header("Authorization")).contains("Token=\"token\"")
    }

    @Test
    fun `playback header carries the access token and the per-install device id`() {
        val provider = providerReturning(200, "{}")

        val header = provider.playbackAuthorizationHeader(account)

        assertThat(header).contains("Token=\"token\"")
        assertThat(header).contains("DeviceId=\"${buildJellyfinDeviceId("test-install", account.serverUrl, account.username)}\"")
    }

    @Test
    fun `server error yields no sidecar tracks`() = runTest {
        assertThat(providerReturning(500, "{}").fetchSidecarSubtitles(account, "item1")).isEmpty()
    }

    @Test
    fun `network failure yields no sidecar tracks`() = runTest {
        val provider = JellyfinProvider(
            OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build(),
            Gson(),
            JellyfinInstallIdProvider { "test-install" }
        )

        assertThat(provider.fetchSidecarSubtitles(account, "item1")).isEmpty()
    }

    @Test
    fun `item id is read from a stream url only`() {
        assertThat(jellyfinItemIdOfStreamUrl("https://demo.example/Videos/abc/stream?static=true")).isEqualTo("abc")
        assertThat(jellyfinItemIdOfStreamUrl("https://demo.example/jellyfin/Videos/abc/stream")).isEqualTo("abc")
        assertThat(jellyfinItemIdOfStreamUrl("https://demo.example/Items/abc/Images/Primary")).isNull()
        assertThat(jellyfinItemIdOfStreamUrl("not a url")).isNull()
    }
}
