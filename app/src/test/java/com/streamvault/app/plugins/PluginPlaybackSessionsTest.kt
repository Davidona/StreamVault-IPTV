package com.streamvault.app.plugins

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginPlaybackSessionsTest {

    private val stopped = mutableListOf<String>()
    private val plugin = InstalledStreamVaultPlugin(
        packageName = "com.example.plugin",
        serviceClassName = "Service",
        appLabel = "Plugin",
        manifest = StreamVaultPluginManifest(id = "plugin", name = "Plugin"),
        enabled = true
    )

    private fun TestScope.sessions() = PluginPlaybackSessions(
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
    ) { _, outputUrl -> stopped += outputUrl }

    /** One caller; [answer] is the output address the plugin replies with, null for a refusal. */
    private fun TestScope.prepare(
        sessions: PluginPlaybackSessions,
        answer: CompletableDeferred<String?>
    ) = launch {
        sessions.prepare<String?>({ it }) { requests ->
            requests.ask(plugin, { url: String? -> url }) { answer.await() }
        }
    }

    @Test
    fun `an answer that is waited for is kept until released`() = runTest {
        val sessions = sessions()
        prepare(sessions, CompletableDeferred("out"))
        advanceUntilIdle()

        assertThat(stopped).isEmpty()
        assertThat(sessions.release("out")).isEqualTo(plugin)
    }

    @Test
    fun `a session answered after the caller was cancelled is stopped`() = runTest {
        val sessions = sessions()
        val answer = CompletableDeferred<String?>()
        val caller = prepare(sessions, answer)
        advanceUntilIdle()

        caller.cancel()
        advanceUntilIdle()
        assertThat(stopped).isEmpty()

        answer.complete("out")
        advanceUntilIdle()

        assertThat(stopped).containsExactly("out")
        assertThat(sessions.release("out")).isNull()
    }

    @Test
    fun `an answer that arrived before the cancelled caller could take it is stopped`() = runTest {
        val sessions = sessions()
        val answer = CompletableDeferred<String?>()
        val caller = launch {
            sessions.prepare<String?>({ it }) { requests ->
                requests.ask(plugin, { url: String? -> url }) { answer.await() }
                CompletableDeferred<String?>().await()
            }
        }
        answer.complete("out")
        advanceUntilIdle()

        caller.cancel()
        advanceUntilIdle()

        assertThat(stopped).containsExactly("out")
    }

    @Test
    fun `a late refusal or failure stops nothing and does not hold back later stops`() = runTest {
        val sessions = sessions()
        val refused = CompletableDeferred<String?>()
        val failed = CompletableDeferred<String?>()
        val first = prepare(sessions, refused)
        val second = prepare(sessions, failed)
        advanceUntilIdle()
        first.cancel()
        second.cancel()

        refused.complete(null)
        failed.completeExceptionally(PluginTimeoutException())
        advanceUntilIdle()
        assertThat(stopped).isEmpty()

        val last = CompletableDeferred<String?>()
        val caller = prepare(sessions, last)
        advanceUntilIdle()
        caller.cancel()
        last.complete("last")
        advanceUntilIdle()

        assertThat(stopped).containsExactly("last")
    }

    @Test
    fun `a late answer does not stop the same address prepared again`() = runTest {
        val sessions = sessions()
        val old = CompletableDeferred<String?>()
        val new = CompletableDeferred<String?>()
        val oldCaller = prepare(sessions, old)
        advanceUntilIdle()
        oldCaller.cancel()
        prepare(sessions, new)
        advanceUntilIdle()

        old.complete("out")
        advanceUntilIdle()
        // The newer request may get the same address, so nothing is stopped yet.
        assertThat(stopped).isEmpty()

        new.complete("out")
        advanceUntilIdle()

        assertThat(stopped).isEmpty()
        assertThat(sessions.release("out")).isEqualTo(plugin)
    }

    @Test
    fun `a late session is stopped once a newer request got another address`() = runTest {
        val sessions = sessions()
        val old = CompletableDeferred<String?>()
        val new = CompletableDeferred<String?>()
        val oldCaller = prepare(sessions, old)
        advanceUntilIdle()
        oldCaller.cancel()
        prepare(sessions, new)
        advanceUntilIdle()

        old.complete("old")
        new.complete("new")
        advanceUntilIdle()

        assertThat(stopped).containsExactly("old")
    }
}
