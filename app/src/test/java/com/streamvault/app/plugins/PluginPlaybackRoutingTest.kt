package com.streamvault.app.plugins

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PluginPlaybackRoutingTest {

    @Test
    fun `a hold is released when the caller is cancelled before getting the result`() = runTest {
        val released = mutableListOf<String>()

        val outcome = runCatching {
            releasingIfCancelled<Unit>(released::add) { onHeld ->
                onHeld("http://127.0.0.1:1/stream/a")
                throw CancellationException()
            }
        }

        assertThat(outcome.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
        assertThat(released).containsExactly("http://127.0.0.1:1/stream/a")
    }

    @Test
    fun `only explicitly matching handlers are routed and priority is deterministic`() {
        val generic = plugin("generic", schemes = listOf("*"), hosts = listOf("*"), priority = 1)
        val matching = plugin("match", schemes = listOf("https"), hosts = listOf("video.example"), priority = 10)
        val wrongHost = plugin("wrong", schemes = listOf("https"), hosts = listOf("other.example"), priority = 20)
        val legacyUnscoped = plugin("legacy")

        val candidates = playbackCandidates(
            listOf(generic, wrongHost, legacyUnscoped, matching),
            "https://video.example/live.m3u8",
            StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE
        )

        assertThat(candidates.map { it.manifest.id }).containsExactly("match", "generic").inOrder()
    }

    @Test
    fun `plugins are asked in turn and none after the one that handles the request`() = runTest {
        val asked = mutableListOf<String>()

        val answer = askPlaybackPlugins(
            totalTimeoutMillis = 20_000L,
            findPlugins = { listOf("slow", "other", "owner", "never") },
            handles = { it: Boolean -> it },
            ask = { name ->
                asked += name
                when (name) {
                    "slow" -> throw PluginTimeoutException()
                    "other" -> false
                    else -> true
                }
            }
        )

        assertThat(answer).isEqualTo(PlaybackAnswer.Handled("owner", true))
        assertThat(asked).containsExactly("slow", "other", "owner").inOrder()
    }

    @Test
    fun `a plugin that does not answer in time is named`() = runTest {
        suspend fun answerWhen(ask: suspend (String) -> Boolean?) = askPlaybackPlugins(
            totalTimeoutMillis = 20_000L,
            findPlugins = { listOf("first", "second") },
            handles = { it: Boolean -> it },
            ask = ask
        )

        assertThat(answerWhen { if (it == "first") throw PluginTimeoutException() else false })
            .isEqualTo(PlaybackAnswer.Unanswered("first"))
        assertThat(answerWhen { delay(30_000L); true }).isEqualTo(PlaybackAnswer.Unanswered("first"))
        assertThat(answerWhen { null }).isEqualTo(PlaybackAnswer.NotHandled)
    }

    @Test
    fun `invalid or unowned URLs have no playback handler`() {
        val plugin = plugin("scoped", schemes = listOf("https"), hosts = listOf("video.example"))

        assertThat(playbackCandidates(listOf(plugin), "not a url", StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE)).isEmpty()
        assertThat(playbackCandidates(listOf(plugin), "https://other.example/live", StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE)).isEmpty()
    }

    @Test
    fun `plugin candidates can own a custom magnet scheme`() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef"
        val torrentPlugin = plugin("torrent", schemes = listOf("magnet"))

        assertThat(playbackCandidates(emptyList(), magnet, StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE))
            .isEmpty()
        assertThat(
            playbackCandidates(
                listOf(torrentPlugin.copy(enabled = false)),
                magnet,
                StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE
            )
        ).isEmpty()
        assertThat(playbackCandidates(listOf(torrentPlugin), magnet, StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE))
            .containsExactly(torrentPlugin)
    }

    @Test
    fun `built in torrent output accepts only the loopback stream endpoint`() {
        val path = "/stream/0123456789abcdef0123456789abcdef"
        assertThat(isSafeTorrentPlaybackOutputUrl("http://127.0.0.1:6878$path")).isTrue()
        assertThat(isSafeTorrentPlaybackOutputUrl("http://localhost:6878$path")).isFalse()
        assertThat(isSafeTorrentPlaybackOutputUrl("https://127.0.0.1:6878$path")).isFalse()
        assertThat(isSafeTorrentPlaybackOutputUrl("http://127.0.0.1$path")).isFalse()
        assertThat(isSafeTorrentPlaybackOutputUrl("http://user@127.0.0.1:6878$path")).isFalse()
        assertThat(isSafeTorrentPlaybackOutputUrl("http://127.0.0.1:6878/stream/other")).isFalse()
        assertThat(isSafeTorrentPlaybackOutputUrl("http://127.0.0.1:6878$path?redirect=elsewhere")).isFalse()
    }

    @Test
    fun `playback deadline bounds discovery and handler work together`() = runTest {
        val result = withPluginPlaybackDeadline(5_000L) {
            delay(3_000L) // discovery
            delay(3_000L) // handler
            "handled"
        }

        assertThat(result).isNull()
        assertThat(currentTime).isEqualTo(5_000L)
        assertThat(currentCoroutineContext().isActive).isTrue()
    }

    private fun plugin(
        id: String,
        schemes: List<String> = emptyList(),
        hosts: List<String> = emptyList(),
        priority: Int = 0
    ) = InstalledStreamVaultPlugin(
        packageName = "com.example.$id",
        serviceClassName = "$id.Service",
        appLabel = id,
        manifest = StreamVaultPluginManifest(
            id = id,
            name = id,
            capabilities = listOf(StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE),
            playbackUrlSchemes = schemes,
            playbackUrlHosts = hosts,
            playbackPriority = priority
        ),
        enabled = true
    )
}
