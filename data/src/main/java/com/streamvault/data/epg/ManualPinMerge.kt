package com.streamvault.data.epg

import com.streamvault.data.local.entity.ChannelEpgMappingEntity

/**
 * Combines the rows of a finished resolution pass with the rows stored at the moment they are
 * written. Matching takes long enough for the user to pin or unpin a channel meanwhile, and the
 * pass must not undo that:
 * - a channel pinned now keeps that pin;
 * - a pin that was removed now is not written back.
 */
internal fun mergeWithCurrentPins(
    current: List<ChannelEpgMappingEntity>,
    resolved: List<ChannelEpgMappingEntity>
): List<ChannelEpgMappingEntity> {
    val currentByChannel = current.associateBy { it.providerChannelId }
    return resolved.mapNotNull { row ->
        val stored = currentByChannel[row.providerChannelId]
        val pin = stored?.takeIf { it.isManualOverride }
        when {
            pin != null -> if (row.isManualOverride && row.hasSameTarget(pin)) row else pin
            row.isManualOverride -> stored
            else -> row
        }
    }
}

private fun ChannelEpgMappingEntity.hasSameTarget(other: ChannelEpgMappingEntity): Boolean =
    sourceType == other.sourceType && epgSourceId == other.epgSourceId && xmltvChannelId == other.xmltvChannelId
