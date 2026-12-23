package com.streamvault.app.plugins

import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The sessions plugins have opened for playback, by output address.
 *
 * A prepare request that was sent is read to the end, in [scope], also when nobody waits for it any
 * more. A session the answer opens and nobody takes over is stopped.
 */
internal class PluginPlaybackSessions(
    private val scope: CoroutineScope,
    private val stop: suspend (InstalledStreamVaultPlugin, String) -> Unit
) {
    private val owners = ConcurrentHashMap<String, InstalledStreamVaultPlugin>()

    /** Per plugin, the requests whose answer is not yet taken over or given up. */
    private val open = MutableStateFlow<Map<String, Int>>(emptyMap())

    /**
     * Runs [block], which asks plugins through [Requests.ask]. The session behind [usedOutputUrl] of
     * the result belongs to the caller until [release]; a caller that is cancelled gets none.
     */
    suspend fun <T> prepare(usedOutputUrl: (T) -> String?, block: suspend (Requests) -> T): T {
        val requests = Requests()
        var used: String? = null
        try {
            val result = block(requests)
            used = usedOutputUrl(result)
            return result
        } finally {
            requests.finish(used)
        }
    }

    /** The plugin to tell to stop [outputUrl], if one opened it. */
    fun release(outputUrl: String): InstalledStreamVaultPlugin? = owners.remove(outputUrl)

    inner class Requests {
        private val sent = mutableListOf<Request>()

        /** [outputUrlOf] is the address of the session an answer opened, or null if it opened none. */
        suspend fun <R> ask(
            plugin: InstalledStreamVaultPlugin,
            outputUrlOf: (R) -> String?,
            send: suspend () -> R
        ): R {
            val request = Request(plugin)
            open.update { it + (request.key to (it[request.key] ?: 0) + 1) }
            val answer: Deferred<R> = scope.async { send().also { request.outputUrl = outputUrlOf(it) } }
            request.answer = answer
            sent += request
            return answer.await()
        }

        fun finish(usedOutputUrl: String?) {
            val (used, unused) = sent.partition { usedOutputUrl != null && it.outputUrl == usedOutputUrl }
            used.forEach { request ->
                owners[requireNotNull(usedOutputUrl)] = request.plugin
                close(request)
            }
            unused.forEach { request ->
                scope.launch {
                    request.answer.join()
                    close(request)
                    val outputUrl = request.outputUrl ?: return@launch
                    // A plugin may answer a later request with the same address. Wait for the ones
                    // still open, so that a session in use is never stopped.
                    open.first { request.key !in it }
                    if (!owners.containsKey(outputUrl)) stop(request.plugin, outputUrl)
                }
            }
        }

        private fun close(request: Request) {
            open.update {
                val left = (it[request.key] ?: 0) - 1
                if (left > 0) it + (request.key to left) else it - request.key
            }
        }
    }

    private class Request(val plugin: InstalledStreamVaultPlugin) {
        val key = "${plugin.packageName}/${plugin.serviceClassName}"
        lateinit var answer: Deferred<*>

        @Volatile
        var outputUrl: String? = null
    }
}
