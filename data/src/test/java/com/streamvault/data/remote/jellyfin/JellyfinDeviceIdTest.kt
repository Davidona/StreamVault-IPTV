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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JellyfinDeviceIdTest {
    @get:Rule val folder = TemporaryFolder()

    private fun deviceId(header: String) = Regex("DeviceId=\"([^\"]+)\"").find(header)!!.groupValues[1]

    @Test
    fun `device id is stable across calls and across store restarts`() {
        val dir = folder.newFolder()
        val first = FileJellyfinInstallIdProvider(dir)
        val restarted = FileJellyfinInstallIdProvider(dir)

        assertThat(first.installId()).isNotEmpty()
        assertThat(first.installId()).isEqualTo(first.installId())
        assertThat(restarted.installId()).isEqualTo(first.installId())
        val headerA = buildJellyfinAuthorizationHeader(first.installId(), "https://s.example", "alice")
        val headerB = buildJellyfinAuthorizationHeader(restarted.installId(), "https://s.example", "alice")
        assertThat(deviceId(headerA)).isEqualTo(deviceId(headerB))
    }

    @Test
    fun `two installs of the same account get different device ids`() {
        val installA = FileJellyfinInstallIdProvider(folder.newFolder())
        val installB = FileJellyfinInstallIdProvider(folder.newFolder())

        assertThat(installA.installId()).isNotEqualTo(installB.installId())
        val a = buildJellyfinDeviceId(installA.installId(), "https://s.example", "alice")
        val b = buildJellyfinDeviceId(installB.installId(), "https://s.example", "alice")
        assertThat(a).isNotEqualTo(b)
        assertThat(buildJellyfinDeviceId(installA.installId(), "https://s.example", "bob")).isNotEqualTo(a)
    }

    @Test
    fun `provider requests carry the install scoped device id`() = runTest {
        val seen = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seen += chain.request().header("Authorization").orEmpty()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"TotalRecordCount":0,"Items":[]}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val account = Provider(name = "J", type = ProviderType.JELLYFIN, serverUrl = "https://s.example", username = "alice", password = "t")

        JellyfinProvider(client, Gson(), JellyfinInstallIdProvider { "install-a" }).fetchMoviesPage(account, 0)
        JellyfinProvider(client, Gson(), JellyfinInstallIdProvider { "install-b" }).fetchMoviesPage(account, 0)

        assertThat(seen).hasSize(2)
        assertThat(deviceId(seen[0])).isNotEqualTo(deviceId(seen[1]))
        assertThat(deviceId(seen[0])).isEqualTo(buildJellyfinDeviceId("install-a", "https://s.example", "alice"))
    }
}
