package com.streamvault.data.manager.reminder

import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.domain.model.Program
import com.streamvault.domain.repository.EpgRepository
import dagger.Lazy
import javax.inject.Inject

/**
 * Reads the guide programmes a reminder was set from, keyed by the reminder's stored
 * guide channel id. Times are in the same (time-shifted) frame the guide shows, which is
 * the frame reminders store their start time in.
 */
interface ProgramReminderGuideLookup {
    suspend fun programmesByChannel(
        providerId: Long,
        channelIds: Set<String>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>>
}

/**
 * Mirrors the guide's lookup order: multi-source resolved programmes first (external XMLTV
 * or provider mappings whose XMLTV id equals the reminder channel id), then provider-native
 * programmes for the same id. [EpgRepository] is lazy because the EPG refresh path calls back
 * into the reminder manager.
 *
 * Channels with a per-channel guide offset (M3U `tvg-shift`, e.g. "Eurosport +1") share their XMLTV id
 * with the unshifted channel and reminders are keyed by that id alone, so a reminder cannot tell the
 * two apart. The resolved lookup returns each channel's own shifted copy; matching stays by start time
 * and title, which selects the copy the reminder was set from. Intentionally not redesigned here.
 */
class EpgProgramReminderGuideLookup @Inject constructor(
    private val epgRepository: Lazy<EpgRepository>,
    private val channelEpgMappingDao: ChannelEpgMappingDao
) : ProgramReminderGuideLookup {
    override suspend fun programmesByChannel(
        providerId: Long,
        channelIds: Set<String>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>> {
        if (channelIds.isEmpty()) return emptyMap()
        val repository = epgRepository.get()
        val internalIdsByGuideId = channelEpgMappingDao.getForProvider(providerId)
            .mapNotNull { mapping ->
                val guideId = mapping.xmltvChannelId?.trim()?.takeIf { it in channelIds }
                    ?: mapping.xmltvChannelId?.takeIf { it in channelIds }
                guideId?.let { it to mapping.providerChannelId }
            }
            .groupBy({ it.first }, { it.second })

        val result = mutableMapOf<String, List<Program>>()
        val mappedInternalIds = internalIdsByGuideId.values.flatten().distinct()
        if (mappedInternalIds.isNotEmpty()) {
            val resolved = repository.getResolvedProgramsForChannels(providerId, mappedInternalIds, startTime, endTime)
                .values
                .flatten()
            channelIds.forEach { guideId ->
                val programmes = resolved
                    .filter { it.channelId == guideId || it.channelId.trim() == guideId }
                    .distinctBy { it.startTime to it.title }
                    .sortedBy { it.startTime }
                if (programmes.isNotEmpty()) result[guideId] = programmes
            }
        }

        val unresolved = channelIds.filterNot(result::containsKey)
        if (unresolved.isNotEmpty()) {
            repository.getProgramsForChannelsSnapshot(providerId, unresolved, startTime, endTime)
                .forEach { (guideId, programmes) ->
                    if (guideId in channelIds && programmes.isNotEmpty()) {
                        result[guideId] = programmes.sortedBy { it.startTime }
                    }
                }
        }
        return result
    }
}
