package com.streamvault.app.tvinput

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.overlapsWindow
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.model.storedGuideWindow
import com.streamvault.feature.live.presentation.model.guideLookupKey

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
 * A failing resolved or native lookup propagates, so the caller never mistakes it for an empty
 * guide and deletes the programmes it already published (channels without an EPG id would
 * otherwise look "empty" and be wiped when only the resolved lookup failed).
 *
 * Channels carry a per-channel guide offset ([Channel.epgShiftMinutes], M3U `tvg-shift`). The resolved
 * lookup applies it itself; the provider-native fallback only sees shared XMLTV ids, so it is applied
 * here: [loadProviderNative] receives a stored-time window widened by the channels' offsets, and the
 * shifted programmes are cut back to `[windowStart, windowEnd)`.
 */
internal suspend fun resolveTvChannelPrograms(
    channels: List<Channel>,
    windowStart: Long,
    windowEnd: Long,
    loadResolved: suspend (internalChannelIds: List<Long>) -> Map<String, List<Program>>,
    loadProviderNative: suspend (providerKeys: List<String>, fetchStart: Long, fetchEnd: Long) -> Map<String, List<Program>>
): Map<Long, List<Program>> {
    if (channels.isEmpty()) return emptyMap()
    val resolved = loadResolved(channels.map { it.id })

    val result = LinkedHashMap<Long, List<Program>>()
    val unresolved = ArrayList<Channel>()
    channels.forEach { channel ->
        val programs = channel.guideLookupKey()?.let(resolved::get).orEmpty()
        if (programs.isNotEmpty()) result[channel.id] = programs else unresolved += channel
    }
    if (unresolved.isEmpty()) return result

    val nativeKeys = unresolved.flatMap { it.tvProviderProgramLookupKeys() }.distinct()
    if (nativeKeys.isEmpty()) return result
    val (fetchStart, fetchEnd) = storedGuideWindow(
        windowStart,
        windowEnd,
        unresolved.map(Channel::epgShiftMinutes).distinct()
    )
    val native = loadProviderNative(nativeKeys, fetchStart, fetchEnd)
    unresolved.forEach { channel ->
        val programs = channel.tvProviderProgramLookupKeys()
            .flatMap { native[it].orEmpty() }
            .distinctBy { Triple(it.id, it.startTime, it.endTime) }
            .map { it.shiftedByMinutes(channel.epgShiftMinutes) }
            .filter { it.overlapsWindow(windowStart, windowEnd) }
        if (programs.isNotEmpty()) result[channel.id] = programs
    }
    return result
}
