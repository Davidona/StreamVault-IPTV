package com.streamvault.app.tvinput

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.presentation.model.guideLookupKey
import kotlinx.coroutines.CancellationException

/** Provider-native lookup keys, in the same order the in-app Live guide uses for its fallback query. */
internal fun Channel.tvProviderProgramLookupKeys(): List<String> = buildList {
    epgChannelId?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    streamId.takeIf { it > 0L }?.toString()?.let(::add)
}.distinct()

/**
 * Resolves the guide the app itself shows for each channel, so Live Channels matches the in-app
 * guide: first the multi-source resolution (external EPG sources, mappings and provider EPG),
 * keyed by [guideLookupKey]; channels it does not cover fall back to the provider-native guide
 * rows, exactly as the Live guide does. Returns programmes per internal channel id.
 *
 * A failing resolved lookup is treated as "not covered" (the native fallback still runs);
 * a failing native lookup propagates so the caller never mistakes it for an empty guide and
 * deletes the programmes it already published.
 */
internal suspend fun resolveTvChannelPrograms(
    channels: List<Channel>,
    loadResolved: suspend (internalChannelIds: List<Long>) -> Map<String, List<Program>>,
    loadProviderNative: suspend (providerKeys: List<String>) -> Map<String, List<Program>>
): Map<Long, List<Program>> {
    if (channels.isEmpty()) return emptyMap()
    val resolved = try {
        loadResolved(channels.map { it.id })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyMap()
    }

    val result = LinkedHashMap<Long, List<Program>>()
    val unresolved = ArrayList<Channel>()
    channels.forEach { channel ->
        val programs = channel.guideLookupKey()?.let(resolved::get).orEmpty()
        if (programs.isNotEmpty()) result[channel.id] = programs else unresolved += channel
    }
    if (unresolved.isEmpty()) return result

    val nativeKeys = unresolved.flatMap { it.tvProviderProgramLookupKeys() }.distinct()
    if (nativeKeys.isEmpty()) return result
    val native = loadProviderNative(nativeKeys)
    unresolved.forEach { channel ->
        val programs = channel.tvProviderProgramLookupKeys()
            .flatMap { native[it].orEmpty() }
            .distinctBy { Triple(it.id, it.startTime, it.endTime) }
        if (programs.isNotEmpty()) result[channel.id] = programs
    }
    return result
}
