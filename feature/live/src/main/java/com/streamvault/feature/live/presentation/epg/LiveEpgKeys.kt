package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.Channel

/**
 * Stable LazyColumn keys for guide rows. The key does not include the row index or any
 * guide metadata, so inserting rows, paging in, or applying an EPG override keeps the
 * focused row's key and LazyColumn keeps its scroll anchor. A channel listed more than
 * once gets an occurrence suffix so keys stay unique.
 */
fun liveEpgChannelKeys(channels: List<Channel>): List<String> {
    val occurrences = HashMap<String, Int>(channels.size)
    return channels.map { channel ->
        val base = "channel:${channel.providerId}:${channel.id}"
        val seen = occurrences[base] ?: 0
        occurrences[base] = seen + 1
        if (seen == 0) base else "$base:dup$seen"
    }
}
