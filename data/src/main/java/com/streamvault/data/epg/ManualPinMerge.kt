package com.streamvault.data.epg

import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgSourceType

/**
 * A pin whose source is disabled or unassigned cannot be shown, but must return with the source.
 * There is one row per channel, so meanwhile that row holds the automatic match and remembers the
 * pin in its `source` column, as `pin:<epgSourceId>:<xmltvChannelId>`, followed by the pinned stream
 * behind a separator no guide id contains.
 */
internal const val DORMANT_PIN_PREFIX = "pin:"

private const val DORMANT_STREAM_SEPARATOR = '\u001F'

/**
 * The `source` of a pinned row: `override:<streamId>`, so the pin can follow its channel when the
 * provider drops it and lists it again under a new row id, plus `:<time>` while it is gone.
 */
private const val PIN_SOURCE = "override"

internal fun pinSource(streamId: Long, missingSince: Long? = null): String = when {
    streamId <= 0L -> PIN_SOURCE
    missingSince == null -> "$PIN_SOURCE:$streamId"
    else -> "$PIN_SOURCE:$streamId:$missingSince"
}

internal fun ChannelEpgMappingEntity.pinnedStreamId(): Long? = pinSourcePart(1)

internal fun ChannelEpgMappingEntity.pinMissingSince(): Long? = pinSourcePart(2)

private fun ChannelEpgMappingEntity.pinSourcePart(index: Int): Long? =
    source?.split(':')?.takeIf { it.first() == PIN_SOURCE }?.getOrNull(index)?.toLongOrNull()

/** The user's pin of this row, whether it is in use or waiting for its source; null without one. */
internal fun ChannelEpgMappingEntity.storedPin(): ChannelEpgMappingEntity? {
    if (isManualOverride) return this
    val encoded = source?.takeIf { it.startsWith(DORMANT_PIN_PREFIX) }
        ?.removePrefix(DORMANT_PIN_PREFIX) ?: return null
    val sourceId = encoded.substringBefore(':').toLongOrNull() ?: return null
    val target = encoded.substringAfter(':', "")
    val xmltvId = target.substringBefore(DORMANT_STREAM_SEPARATOR).takeIf(String::isNotEmpty) ?: return null
    val stream = target.substringAfter(DORMANT_STREAM_SEPARATOR, "")
    return copy(
        sourceType = EpgSourceType.EXTERNAL.name,
        epgSourceId = sourceId,
        xmltvChannelId = xmltvId,
        matchType = EpgMatchType.MANUAL.name,
        confidence = 1.0f,
        failedAttempts = 0,
        source = if (stream.isEmpty()) PIN_SOURCE else "$PIN_SOURCE:$stream",
        isManualOverride = true
    )
}

/** This automatic row, remembering [pin] until its source is back. */
internal fun ChannelEpgMappingEntity.withDormantPin(pin: ChannelEpgMappingEntity): ChannelEpgMappingEntity {
    val stream = if (pin.pinnedStreamId() == null) {
        ""
    } else {
        DORMANT_STREAM_SEPARATOR + pin.source.orEmpty().substringAfter(':')
    }
    return copy(source = "$DORMANT_PIN_PREFIX${pin.epgSourceId}:${pin.xmltvChannelId}$stream")
}

/** This row with its pin, in use or set aside, recorded as belonging to [streamId]. */
internal fun ChannelEpgMappingEntity.withPinnedStream(
    streamId: Long,
    missingSince: Long? = null
): ChannelEpgMappingEntity {
    val pin = storedPin()
    if (pin == null || streamId <= 0L) return this
    val source = pinSource(streamId, missingSince)
    return if (isManualOverride) copy(source = source) else withDormantPin(pin.copy(source = source))
}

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
        val storedPin = stored?.storedPin()
        val rowPin = row.storedPin()
        val samePin = rowPin != null && storedPin != null && rowPin.hasSameTarget(storedPin)
        when {
            // The pass may keep the pin in use or set it aside; anything else is older than the pin.
            stored?.isManualOverride == true -> if (samePin) row else stored
            rowPin == null || samePin -> row
            row.isManualOverride -> stored
            // The pin this row remembers was removed while the pass ran.
            else -> row.copy(source = null)
        }
    }
}

private fun ChannelEpgMappingEntity.hasSameTarget(other: ChannelEpgMappingEntity): Boolean =
    sourceType == other.sourceType && epgSourceId == other.epgSourceId && xmltvChannelId == other.xmltvChannelId
