package com.streamvault.app.plugins

import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun <T> withPluginPlaybackDeadline(
    timeoutMillis: Long,
    block: suspend () -> T
): T? = withTimeoutOrNull(timeoutMillis) { block() }

/**
 * Runs [block], which reports what it takes hold of. A caller cancelled before the result reaches it
 * can never release that, so it is released here.
 */
internal suspend fun <T> releasingIfCancelled(
    release: (String) -> Unit,
    block: suspend (onHeld: (String) -> Unit) -> T
): T {
    var held: String? = null
    return try {
        block { held = it }
    } catch (cancelled: CancellationException) {
        held?.let(release)
        throw cancelled
    }
}

internal sealed interface PlaybackAnswer<out P, out R> {
    data class Handled<P, R>(val plugin: P, val response: R) : PlaybackAnswer<P, R>
    /** Nobody handled the request, and [plugin] did not answer in time. */
    data class Unanswered<P>(val plugin: P) : PlaybackAnswer<P, Nothing>
    data object NotHandled : PlaybackAnswer<Nothing, Nothing>
}

/**
 * Asks the plugins [findPlugins] returns, in turn, until one says it handles the request; the rest
 * are not asked. All of it, finding included, is over after [totalTimeoutMillis].
 */
internal suspend fun <P, R : Any> askPlaybackPlugins(
    totalTimeoutMillis: Long,
    findPlugins: suspend () -> List<P>,
    handles: (R) -> Boolean,
    ask: suspend (P) -> R?
): PlaybackAnswer<P, R> {
    var asking: P? = null
    var unanswered: P? = null
    val answer = withPluginPlaybackDeadline<PlaybackAnswer<P, R>?>(totalTimeoutMillis) {
        for (plugin in findPlugins()) {
            asking = plugin
            val response = try {
                ask(plugin)
            } catch (_: PluginTimeoutException) {
                if (unanswered == null) unanswered = plugin
                null
            }
            asking = null
            if (response != null && handles(response)) {
                return@withPluginPlaybackDeadline PlaybackAnswer.Handled(plugin, response)
            }
        }
        null
    }
    return answer
        ?: (unanswered ?: asking)?.let { PlaybackAnswer.Unanswered(it) }
        ?: PlaybackAnswer.NotHandled
}

/**
 * Selects only plugins that explicitly own the URL.  Empty routing metadata is
 * deliberately not a wildcard: old generic handlers must not capture traffic.
 */
internal fun playbackCandidates(
    plugins: List<InstalledStreamVaultPlugin>,
    url: String,
    capability: String
): List<InstalledStreamVaultPlugin> {
    val parsed = runCatching { URI(url) }.getOrNull() ?: return emptyList()
    val scheme = parsed.scheme?.lowercase() ?: return emptyList()
    val host = parsed.host?.lowercase()
    return plugins.asSequence()
        .filter { it.enabled && it.manifest.hasCapability(capability) }
        .filter { plugin -> plugin.manifest.ownsPlaybackUrl(scheme, host) }
        .sortedWith(
            compareByDescending<InstalledStreamVaultPlugin> { it.manifest.playbackPriority }
                .thenBy { it.packageName }
                .thenBy { it.serviceClassName }
                .thenBy { it.manifest.id }
        )
        .toList()
}

private fun StreamVaultPluginManifest.ownsPlaybackUrl(scheme: String, host: String?): Boolean {
    val schemeOwned = playbackUrlSchemes.any { it.equals("*", true) || it.equals(scheme, true) }
    if (!schemeOwned) return false
    // Hostless schemes (for example, a custom URI) can be owned by scheme alone.
    return host == null || playbackUrlHosts.any { it.equals("*", true) || it.equals(host, true) }
}

internal fun isMagnetPlaybackUrl(url: String): Boolean =
    url.trimStart().startsWith("magnet:", ignoreCase = true)

internal fun isSafeTorrentPlaybackOutputUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme.equals("http", ignoreCase = true) &&
        uri.host.equals("127.0.0.1", ignoreCase = true) &&
        uri.port in 1..65535 &&
        uri.rawUserInfo == null &&
        uri.rawQuery == null &&
        uri.rawPath.matches(Regex("/stream/[A-Za-z0-9]{32}")) &&
        uri.rawFragment == null
}.getOrDefault(false)
