package com.streamvault.data.epg

import com.streamvault.data.provider.getMetadataSnapshot
import android.util.Log
import com.streamvault.data.util.guideTextPatterns
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toDomainProgram
import com.streamvault.data.sync.DatabaseMaintenanceManager
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.EpgSourceType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.overlapsWindow
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.model.storedGuideWindow
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves the best EPG source and channel for each provider channel.
 *
 * Resolution order per channel:
 * 1. Manual override (future)
 * 2. External source with exact ID match (highest-priority source first)
 * 3. External source with normalized name match (highest-priority source first)
 *    In 2 and 3 a guide channel that has programmes beats one that is only declared.
 * 4. Provider-native EPG if available
 * 5. No EPG
 *
 * A playlist header guide of a playlist with its own EPG URL is only a fallback: it is left out for
 * the channels that guide has upcoming programmes for.
 *
 * Results are persisted in `channel_epg_mappings` and used by the guide grid.
 */
@Singleton
class EpgResolutionEngine @Inject constructor(
    private val channelDao: ChannelDao,
    private val channelEpgMappingDao: ChannelEpgMappingDao,
    private val providerEpgSourceDao: ProviderEpgSourceDao,
    private val epgChannelDao: EpgChannelDao,
    private val epgProgrammeDao: EpgProgrammeDao,
    private val programDao: ProgramDao,
    private val providerSnapshotDao: ProviderSnapshotDao,
    private val providerSnapshotRepository: ProviderSnapshotRepository
) {
    companion object {
        private const val TAG = "EpgResolutionEngine"
        private const val LOW_CONFIDENCE_THRESHOLD = 0.7f
        private const val MAX_REMATCH_ATTEMPTS = 6
        private const val SHIFTED_SEARCH_LIMIT_FACTOR = 4
        /** How long the pin of a channel the provider no longer lists is kept, as for favorites. */
        private const val MISSING_PIN_GRACE_MS = DatabaseMaintenanceManager.ORPHAN_GRACE_MILLIS
    }

    /**
     * Runs a full resolution pass for a provider.
     * - Loads all channels for the provider
     * - Loads all assigned external EPG sources (priority-ordered)
     * - For each channel, finds the best match
     * - Persists results in `channel_epg_mappings`
     *
     * @return summary statistics
     */
    suspend fun resolveForProvider(
        providerId: Long,
        hiddenLiveCategoryIds: Set<Long> = emptySet()
    ): EpgResolutionSummary = withContext(Dispatchers.Default) {
        val allChannels = channelDao.getByProviderSync(providerId)
        val hiddenChannelIds = allChannels
            .filter { channel -> channel.categoryId != null && channel.categoryId in hiddenLiveCategoryIds }
            .mapTo(HashSet()) { it.id }
        val guideSourcePolicy = providerSnapshotDao.getConfig(providerId)?.guideSourcePolicy ?: GuideSourcePolicy.AUTO
        val now = System.currentTimeMillis()
        val existingMappings = rebindReturnedPins(providerId, allChannels)
        val missingPins = pinsOfMissingChannels(existingMappings, allChannels, now)
        if (allChannels.isEmpty()) {
            if (missingPins.isEmpty()) {
                channelEpgMappingDao.deleteByProvider(providerId)
            } else {
                channelEpgMappingDao.replaceForProvider(providerId, missingPins)
            }
            return@withContext EpgResolutionSummary()
        }

        // Preserve existing manual overrides, including those of channels that are only hidden:
        // replaceForProvider rewrites every row, and un-hiding a category must not lose the user's pins.
        val rowsWithPin = existingMappings.filter { it.storedPin() != null }
            .associateBy { it.providerChannelId }
        val streamIdByChannel = allChannels.associate { it.id to it.streamId }
        // Also written back with their stream id, so these pins can follow their channel too.
        val hiddenManualOverrides = hiddenChannelIds.mapNotNull { channelId ->
            rowsWithPin[channelId]?.withPinnedStream(streamIdByChannel.getValue(channelId))
        }
        // Other hidden channels are matched too: showing a category again must not wait for a sync.
        val channels = allChannels.filterNot { it.id in hiddenChannelIds && it.id in rowsWithPin }

        if (channels.isEmpty()) {
            channelEpgMappingDao.replaceForProvider(providerId, hiddenManualOverrides + missingPins)
            return@withContext EpgResolutionSummary()
        }

        val allowExternalMappings = allowsExternalMappings(guideSourcePolicy)
        val allowProviderNativeMappings = allowsProviderNativeMappings(guideSourcePolicy)

        val enabledAssignments = if (allowExternalMappings) {
            providerEpgSourceDao.getEnabledForProviderSync(providerId)
        } else {
            emptyList()
        }
        val sourceIds = enabledAssignments.map { it.epgSourceId }

        // Load all EPG channels from assigned sources in one query
        val epgChannelsBySource = if (sourceIds.isNotEmpty()) {
            epgChannelDao.getBySources(sourceIds).groupBy { it.epgSourceId }
        } else {
            emptyMap()
        }

        // Build lookup indexes for fast matching
        // sourceId -> exact-ID lookup (trimmed id first, then case-folded, e.g. "BBCOne.uk" vs
        // "bbcone.uk"). It resolves to the stored id because programme queries compare it exactly.
        val exactIdIndex = mutableMapOf<Long, ExactIdIndex>()
        // sourceId -> (normalizedName -> xmltvChannelId)
        val nameIndex = mutableMapOf<Long, Map<String, String>>()
        // The same for the other display names of each guide channel.
        val otherNameIndex = mutableMapOf<Long, Map<String, String>>()

        for ((sourceId, epgChannels) in epgChannelsBySource) {
            exactIdIndex[sourceId] = ExactIdIndex.build(epgChannels.map { it.xmltvChannelId })
            // For name index, first occurrence wins (avoids ambiguity)
            val nameMap = mutableMapOf<String, String>()
            for (ch in epgChannels) {
                // Re-normalize instead of trusting the stored key: rows imported by older
                // versions stripped every non-Latin letter (e.g. "НТВ HD" was stored as "hd").
                val normalized = EpgNameNormalizer.normalize(ch.displayName)
                if (EpgNameNormalizer.isMatchableKey(normalized) && normalized !in nameMap) {
                    nameMap[normalized] = ch.xmltvChannelId
                }
            }
            nameIndex[sourceId] = nameMap
            // A name several guide channels also go by ("BBC One" on every region) picks none of them.
            val otherNames = HashMap<String, String?>()
            for (ch in epgChannels) {
                for (key in EpgNameNormalizer.otherKeys(ch.normalizedName)) {
                    val taken = key in otherNames && otherNames[key] != ch.xmltvChannelId
                    otherNames[key] = if (taken) null else ch.xmltvChannelId
                }
            }
            otherNameIndex[sourceId] = buildMap {
                otherNames.forEach { (key, id) -> if (id != null) put(key, id) }
            }
        }

        // Large merged guides declare many channels they carry no programmes for.
        val idsWithProgrammes = sourceIds.associateWith { sourceId ->
            epgProgrammeDao.getChannelIdsForSource(sourceId).orEmpty().toHashSet()
        }
        fun Pair<Long, String>.hasProgrammes() = second in idsWithProgrammes[first].orEmpty()

        // Check which channels have provider-native EPG data
        val providerEpgChannelIds = channels.mapNotNull { it.epgChannelId?.trim()?.takeIf(String::isNotEmpty) }
        val providerNativeChannelIds = if (providerEpgChannelIds.isNotEmpty()) {
            // SQLite bind-variable cap is 999 on older Android; keep chunks small
            // (same pattern as EpgRepositoryImpl.getPrograms).
            if (providerEpgChannelIds.size <= 500) {
                programDao.getChannelIdsWithPrograms(providerId, providerEpgChannelIds)
            } else {
                providerEpgChannelIds.chunked(500).flatMap { chunk ->
                    programDao.getChannelIdsWithPrograms(providerId, chunk)
                }
            }.toHashSet()
        } else {
            emptySet()
        }

        val fallbackSourceIds = if (allowProviderNativeMappings && sourceIds.isNotEmpty()) {
            headerFallbackSourceIds(providerId)
        } else {
            emptySet()
        }
        val primaryAssignments = enabledAssignments.filterNot { it.epgSourceId in fallbackSourceIds }
        // Channels the entered EPG URL covers. A dead URL leaves only past programmes, which do not count.
        val coveredChannelIds = if (fallbackSourceIds.isEmpty()) {
            emptySet()
        } else {
            providerEpgChannelIds.chunked(500).flatMapTo(HashSet()) { chunk ->
                programDao.getChannelIdsWithProgramsEndingAfter(providerId, chunk, now).orEmpty()
            }
        }

        val existingMappingsByChannel = existingMappings.associateBy { it.providerChannelId }

        var exactIdMatches = 0
        var normalizedNameMatches = 0
        var providerNativeMatches = 0
        var manualMatches = 0
        var unresolvedCount = 0

        val mappings = channels.map { channel ->
            // The summary counts the channels the user can see.
            val counted = if (channel.id in hiddenChannelIds) 0 else 1
            val existing = existingMappingsByChannel[channel.id]
            // 1. Check for manual override
            val manual = rowsWithPin[channel.id]?.storedPin()
            var dormantPin: ChannelEpgMappingEntity? = null
            if (manual != null) {
                if (!isMappingAllowed(manual, guideSourcePolicy)) {
                    // A pin the guide policy excludes stays stored as it is: reads leave it out,
                    // and it applies again when the policy allows its source.
                    if (existing?.isManualOverride == true) return@map existing.withPinnedStream(channel.streamId)
                    dormantPin = manual.copy(source = pinSource(channel.streamId))
                } else if (manual.sourceType == EpgSourceType.EXTERNAL.name && manual.epgSourceId !in sourceIds) {
                    // Its source is disabled or unassigned: match automatically until it is back.
                    dormantPin = manual.copy(source = pinSource(channel.streamId))
                } else {
                    manualMatches += counted
                    return@map manual.copy(
                        matchedAt = manual.matchedAt.takeIf { it > 0L } ?: now,
                        failedAttempts = 0,
                        source = pinSource(channel.streamId),
                        updatedAt = now
                    )
                }
            }

            val automatic = run automatic@{
                val channelEpgId = channel.epgChannelId?.trim()?.takeIf(String::isNotEmpty)

                // 2 and 3. External sources in priority order: exact ID, then normalized name
                val assignments =
                    if (channelEpgId != null && channelEpgId in coveredChannelIds) primaryAssignments
                    else enabledAssignments
                val exactCandidates = assignments.mapNotNull { assignment ->
                    val sid = assignment.epgSourceId
                    channelEpgId?.let { exactIdIndex[sid]?.lookup(it) }?.let { sid to it }
                }
                val channelNormalizedName = EpgNameNormalizer.normalize(channel.name)
                // First display names of every source come before any other name.
                val nameCandidates = if (EpgNameNormalizer.isMatchableKey(channelNormalizedName)) {
                    listOf(nameIndex, otherNameIndex).flatMap { index ->
                        assignments.mapNotNull { assignment ->
                            val sid = assignment.epgSourceId
                            index[sid]?.get(channelNormalizedName)?.let { sid to it }
                        }
                    }
                } else {
                    emptyList()
                }
                val exactWithProgrammes = exactCandidates.firstOrNull { it.hasProgrammes() }
                val nameWithProgrammes = nameCandidates.firstOrNull { it.hasProgrammes() }
                val exact = exactWithProgrammes
                    ?: exactCandidates.firstOrNull().takeIf { nameWithProgrammes == null }
                if (exact != null) {
                    exactIdMatches += counted
                    return@automatic ChannelEpgMappingEntity(
                        providerChannelId = channel.id,
                        providerId = providerId,
                        sourceType = EpgSourceType.EXTERNAL.name,
                        epgSourceId = exact.first,
                        xmltvChannelId = exact.second,
                        matchType = EpgMatchType.EXACT_ID.name,
                        confidence = 1.0f,
                        matchedAt = now,
                        failedAttempts = 0,
                        source = "tvg_id",
                        updatedAt = now
                    )
                }
                val byName = nameWithProgrammes ?: nameCandidates.firstOrNull()
                if (byName != null) {
                    normalizedNameMatches += counted
                    return@automatic ChannelEpgMappingEntity(
                        providerChannelId = channel.id,
                        providerId = providerId,
                        sourceType = EpgSourceType.EXTERNAL.name,
                        epgSourceId = byName.first,
                        xmltvChannelId = byName.second,
                        matchType = EpgMatchType.NORMALIZED_NAME.name,
                        confidence = 0.7f,
                        matchedAt = now,
                        failedAttempts = 0,
                        source = "name_match",
                        updatedAt = now
                    )
                }

                // 4. Fall back to provider-native EPG
                if (allowProviderNativeMappings && channelEpgId != null && channelEpgId in providerNativeChannelIds) {
                    providerNativeMatches += counted
                    return@automatic ChannelEpgMappingEntity(
                        providerChannelId = channel.id,
                        providerId = providerId,
                        sourceType = EpgSourceType.PROVIDER.name,
                        epgSourceId = null,
                        xmltvChannelId = channelEpgId,
                        matchType = EpgMatchType.PROVIDER_NATIVE.name,
                        confidence = 0.5f,
                        matchedAt = now,
                        failedAttempts = 0,
                        source = "provider_native",
                        updatedAt = now
                    )
                }

                // 5. No EPG
                unresolvedCount += counted
                Log.v(TAG, "Unresolved: channel=${channel.name} (id=${channel.id}), " +
                    "epgId=${channelEpgId ?: "null"}, " +
                    "normalizedName=$channelNormalizedName, " +
                    "idInAnySource=${enabledAssignments.any { channelEpgId != null && exactIdIndex[it.epgSourceId]?.lookup(channelEpgId) != null }}, " +
                    "nameInAnySource=${enabledAssignments.any { channelNormalizedName in (nameIndex[it.epgSourceId] ?: emptyMap()) }}")
                ChannelEpgMappingEntity(
                    providerChannelId = channel.id,
                    providerId = providerId,
                    sourceType = EpgSourceType.NONE.name,
                    epgSourceId = null,
                    xmltvChannelId = null,
                    matchType = null,
                    confidence = 0f,
                    matchedAt = existing?.matchedAt ?: 0L,
                    failedAttempts = (existing?.failedAttempts ?: 0).coerceAtMost(MAX_REMATCH_ATTEMPTS - 1) + 1,
                    source = "unmatched",
                    updatedAt = now
                )
            }
            dormantPin?.let { automatic.withDormantPin(it) } ?: automatic
        }

        channelEpgMappingDao.replaceForProvider(providerId, mappings + hiddenManualOverrides + missingPins)

        val visibleMappings = mappings.filterNot { it.providerChannelId in hiddenChannelIds }
        val summary = EpgResolutionSummary(
            totalChannels = allChannels.size - hiddenChannelIds.size,
            exactIdMatches = exactIdMatches,
            normalizedNameMatches = normalizedNameMatches,
            providerNativeMatches = providerNativeMatches,
            manualMatches = manualMatches,
            unresolvedChannels = unresolvedCount,
            lowConfidenceChannels = visibleMappings.count { it.confidence > 0f && it.confidence < LOW_CONFIDENCE_THRESHOLD },
            rematchCandidateChannels = visibleMappings.count {
                it.failedAttempts < MAX_REMATCH_ATTEMPTS &&
                    (it.sourceType == EpgSourceType.NONE.name || (it.confidence > 0f && it.confidence < LOW_CONFIDENCE_THRESHOLD))
            }
        )
        Log.d(TAG, "Resolution for provider $providerId: $summary")
        summary
    }

    /** The playlist header guides that the EPG URL entered on the playlist takes priority over. */
    private suspend fun headerFallbackSourceIds(providerId: Long): Set<Long> {
        val config = providerSnapshotRepository.getMetadataSnapshot(providerId)?.configuration as? M3uConfig
        val epgUrl = config?.epgUrl?.trim()?.takeIf(String::isNotEmpty) ?: return emptySet()
        return providerEpgSourceDao.getPlaylistSourceIdsExcept(providerId, epgUrl).orEmpty().toSet()
    }

    /** The stored rows, with the pin of a dropped channel moved to the row it came back under. */
    private suspend fun rebindReturnedPins(
        providerId: Long,
        channels: List<ChannelEntity>
    ): List<ChannelEpgMappingEntity> {
        var rows = channelEpgMappingDao.getForProvider(providerId).orEmpty()
        val channelIds = channels.mapTo(HashSet(channels.size)) { it.id }
        val orphans = rows.filter { it.providerChannelId !in channelIds && it.storedPin() != null }
        if (orphans.isEmpty()) return rows
        val channelsByStream = channels.filter { it.streamId > 0L }.associateBy { it.streamId }
        for (orphan in orphans) {
            val target = orphan.storedPin()?.pinnedStreamId()?.let(channelsByStream::get) ?: continue
            // A pin set on the returned channel meanwhile wins.
            if (rows.any { it.providerChannelId == target.id && it.storedPin() != null }) continue
            channelEpgMappingDao.movePin(orphan, target.id)
            rows = rows.filterNot { it.providerChannelId == target.id || it.id == orphan.id } +
                orphan.copy(providerChannelId = target.id)
        }
        return rows
    }

    /** Pins to keep for channels that are gone for now and may come back. */
    private fun pinsOfMissingChannels(
        rows: List<ChannelEpgMappingEntity>,
        channels: List<ChannelEntity>,
        now: Long
    ): List<ChannelEpgMappingEntity> {
        val channelIds = channels.mapTo(HashSet(channels.size)) { it.id }
        val streamIds = channels.mapTo(HashSet(channels.size)) { it.streamId }
        return rows.mapNotNull { row ->
            if (row.providerChannelId in channelIds) return@mapNotNull null
            val pin = row.storedPin() ?: return@mapNotNull null
            val streamId = pin.pinnedStreamId()?.takeIf { it !in streamIds } ?: return@mapNotNull null
            val missingSince = pin.pinMissingSince() ?: now
            row.withPinnedStream(streamId, missingSince)
                .takeIf { now - missingSince <= MISSING_PIN_GRACE_MS }
        }
    }

    /**
     * Queries resolved programme data for a set of channels.
     *
     * For channels mapped to EXTERNAL, reads from `epg_programmes`.
     * For channels mapped to PROVIDER, reads from `programs`.
     * For unmapped channels, returns empty.
     *
     * Returns map keyed by the channel's stream ID when available, otherwise its `epgChannelId`.
     *
     * Each channel's own guide offset (`epg_shift_minutes`, M3U `tvg-shift`) is applied here: channels
     * sharing one XMLTV id get the same stored programmes moved by their own offset. [startTime] and
     * [endTime] describe the window AFTER that offset (the provider-level shift is applied by the caller).
     */
    suspend fun getResolvedProgrammes(
        providerId: Long,
        channelIds: List<Long>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>> = withContext(Dispatchers.IO) {
        if (channelIds.isEmpty()) return@withContext emptyMap()
        val guideSourcePolicy = providerSnapshotDao.getConfig(providerId)?.guideSourcePolicy ?: GuideSourcePolicy.AUTO
        if (guideSourcePolicy == GuideSourcePolicy.DISABLED) return@withContext emptyMap()

        val storedMappings = if (channelIds.size <= 500) {
            channelEpgMappingDao.getForChannels(providerId, channelIds)
        } else {
            channelIds.chunked(500).flatMap { chunk ->
                channelEpgMappingDao.getForChannels(providerId, chunk)
            }
        }.filter { mapping ->
            isMappingAllowed(mapping, guideSourcePolicy) ||
                (mapping.isManualOverride && allowsProviderNativeMappings(guideSourcePolicy))
        }

        if (storedMappings.isEmpty()) return@withContext emptyMap()

        val channels = if (channelIds.size <= 500) {
            channelDao.getGuideLookupsByIds(channelIds)
        } else {
            channelIds.chunked(500).flatMap { chunk ->
                channelDao.getGuideLookupsByIds(chunk)
            }
        }
        val channelById = channels.associateBy { it.id }
        // A channel whose pin the policy excludes shows the provider's own guide meanwhile.
        val mappings = storedMappings.mapNotNull { mapping ->
            if (isMappingAllowed(mapping, guideSourcePolicy)) return@mapNotNull mapping
            val epgId = channelById[mapping.providerChannelId]?.epgChannelId?.trim()?.takeIf(String::isNotEmpty)
                ?: return@mapNotNull null
            mapping.copy(sourceType = EpgSourceType.PROVIDER.name, epgSourceId = null, xmltvChannelId = epgId)
        }

        val result = mutableMapOf<String, List<Program>>()
        val externalWithoutProgrammes = mutableListOf<ChannelEpgMappingEntity>()

        // Group external mappings by source
        val externalBySource = mappings
            .filter { it.sourceType == EpgSourceType.EXTERNAL.name && it.epgSourceId != null && it.xmltvChannelId != null }
            .groupBy { it.epgSourceId!! }

        for ((sourceId, sourceMappings) in externalBySource) {
            val xmltvIds = sourceMappings.map { it.xmltvChannelId!! }.distinct()
            val (queryStart, queryEnd) = storedGuideWindow(
                startTime, endTime, sourceMappings.map { channelById[it.providerChannelId]?.epgShiftMinutes ?: 0 }
            )
            val programmes = if (xmltvIds.size <= 500) {
                epgProgrammeDao.getForChannels(sourceId, xmltvIds, queryStart, queryEnd)
            } else {
                xmltvIds.chunked(500).flatMap { chunk ->
                    epgProgrammeDao.getForChannels(sourceId, chunk, queryStart, queryEnd)
                }
            }
            val programsByXmltvId = programmes.groupBy { it.xmltvChannelId }

            for (mapping in sourceMappings) {
                val channel = channelById[mapping.providerChannelId] ?: continue
                val lookupKey = channel.streamId.takeIf { it > 0L }?.toString()
                    ?: channel.epgChannelId?.trim()?.takeIf(String::isNotEmpty)
                    ?: continue
                val progs = programsByXmltvId[mapping.xmltvChannelId]
                    ?.map { it.toDomainProgram(providerId) }
                    ?.shiftIntoWindow(channel.epgShiftMinutes, startTime, endTime)
                    ?.sortedBy { it.startTime }
                    .orEmpty()
                if (progs.isNotEmpty()) {
                    result[lookupKey] = progs
                } else {
                    externalWithoutProgrammes += mapping
                }
            }
        }

        // For PROVIDER type, we don't need to query — the existing ProgramDao path
        // in EpgRepositoryImpl handles that. But we can include them here for completeness
        // of the resolved query path.
        // An external match with nothing to show falls back to the provider's guide too, unless the
        // policy allows external guides only.
        val providerMappings = if (allowsProviderNativeMappings(guideSourcePolicy)) {
            mappings.filter { it.sourceType == EpgSourceType.PROVIDER.name && it.xmltvChannelId != null } +
                externalWithoutProgrammes.mapNotNull { mapping ->
                    val epgId = channelById[mapping.providerChannelId]?.epgChannelId?.trim()
                        ?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    mapping.copy(sourceType = EpgSourceType.PROVIDER.name, epgSourceId = null, xmltvChannelId = epgId)
                }
        } else {
            emptyList()
        }
        if (providerMappings.isNotEmpty()) {
            val providerXmltvIds = providerMappings.mapNotNull { it.xmltvChannelId }.distinct()
            val (providerQueryStart, providerQueryEnd) = storedGuideWindow(
                startTime, endTime, providerMappings.map { channelById[it.providerChannelId]?.epgShiftMinutes ?: 0 }
            )
            val providerPrograms = if (providerXmltvIds.size <= 500) {
                programDao.getForChannelsSync(providerId, providerXmltvIds, providerQueryStart, providerQueryEnd)
            } else {
                providerXmltvIds.chunked(500).flatMap { chunk ->
                    programDao.getForChannelsSync(providerId, chunk, providerQueryStart, providerQueryEnd)
                }
            }
            val groupedByChannel = providerPrograms
                .map { it.toDomain() }
                .groupBy { it.channelId }

            for (mapping in providerMappings) {
                val channel = channelById[mapping.providerChannelId] ?: continue
                val lookupKey = channel.streamId.takeIf { it > 0L }?.toString()
                    ?: channel.epgChannelId?.trim()?.takeIf(String::isNotEmpty)
                    ?: continue
                // Don't overwrite external data (external wins if already resolved)
                if (lookupKey !in result) {
                    val progs = groupedByChannel[mapping.xmltvChannelId]
                        ?.shiftIntoWindow(channel.epgShiftMinutes, startTime, endTime)
                        .orEmpty()
                    if (progs.isNotEmpty()) {
                        result[lookupKey] = progs
                    }
                }
            }
        }

        result
    }

    /** Exact XMLTV id lookup: trimmed id first, then a case-folded fallback. Values are trimmed stored ids. */
    internal class ExactIdIndex private constructor(
        private val byTrimmedId: Map<String, String>,
        private val byFoldedId: Map<String, String>
    ) {
        fun lookup(channelEpgId: String): String? {
            val trimmed = channelEpgId.trim()
            if (trimmed.isEmpty()) return null
            return byTrimmedId[trimmed] ?: byFoldedId[trimmed.lowercase(Locale.ROOT)]
        }

        companion object {
            fun build(xmltvChannelIds: Collection<String>): ExactIdIndex {
                val byTrimmedId = HashMap<String, String>(xmltvChannelIds.size)
                val byFoldedId = HashMap<String, String>(xmltvChannelIds.size)
                for (id in xmltvChannelIds) {
                    val trimmed = id.trim()
                    if (trimmed.isEmpty()) continue
                    byTrimmedId.putIfAbsent(trimmed, trimmed)
                    // First occurrence wins when ids differ only by case.
                    byFoldedId.putIfAbsent(trimmed.lowercase(Locale.ROOT), trimmed)
                }
                return ExactIdIndex(byTrimmedId, byFoldedId)
            }
        }
    }

    /**
     * External-guide programmes in the window whose title or description contains [query], keyed by the
     * internal channel id they are mapped to. Returns nothing when the provider's guide policy excludes
     * external guides. [channelIds] limits the search to a guide category; null searches every mapped channel.
     */
    suspend fun searchResolvedProgrammes(
        providerId: Long,
        query: String,
        startTime: Long,
        endTime: Long,
        channelIds: List<Long>?,
        limit: Int
    ): Map<Long, List<Program>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2 || limit <= 0) return@withContext emptyMap()
        val guideSourcePolicy = providerSnapshotDao.getConfig(providerId)?.guideSourcePolicy ?: GuideSourcePolicy.AUTO
        if (!allowsExternalMappings(guideSourcePolicy)) return@withContext emptyMap()
        val patterns = guideTextPatterns(trimmed)
        // Channels with a per-channel guide offset see the shared XMLTV programmes at another time, so
        // the stored-time window is widened by the offsets and every row is re-checked after shifting.
        val shiftByChannel = channelDao.getNonZeroEpgShifts(providerId).orEmpty()
            .associate { it.id to it.epgShiftMinutes }
        val (queryStart, queryEnd) = storedGuideWindow(startTime, endTime, shiftByChannel.values + 0)
        // Widened windows can return out-of-window rows first (the SQL limit counts them), so ask for more.
        val queryLimit = if (shiftByChannel.isEmpty()) limit else limit.toLong().times(SHIFTED_SEARCH_LIMIT_FACTOR)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val rows = when {
            channelIds == null ->
                epgProgrammeDao.searchMappedProgrammes(providerId, patterns.pattern, patterns.foldedPattern, queryStart, queryEnd, queryLimit)
            channelIds.isEmpty() -> emptyList()
            else -> channelIds.distinct().chunked(500).flatMap { chunk ->
                epgProgrammeDao.searchMappedProgrammesForChannels(
                    providerId, chunk, patterns.pattern, patterns.foldedPattern, queryStart, queryEnd, queryLimit
                )
            }.sortedBy { it.programme.startTime }.take(queryLimit)
        }
        val programs = rows.mapNotNull { row ->
            val program = row.programme.toDomainProgram(providerId)
                .shiftedByMinutes(shiftByChannel[row.providerChannelId] ?: 0)
            if (program.overlapsWindow(startTime, endTime)) row.providerChannelId to program else null
        }
        val ordered = if (shiftByChannel.isEmpty()) programs else programs.sortedBy { it.second.startTime }
        ordered.take(limit)
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, channelPrograms) -> channelPrograms.sortedBy { it.startTime } }
    }

    /** Moves each programme by [shiftMinutes] and keeps those still overlapping the requested window. */
    private fun List<Program>.shiftIntoWindow(shiftMinutes: Int, startTime: Long, endTime: Long): List<Program> =
        map { it.shiftedByMinutes(shiftMinutes) }.filter { it.overlapsWindow(startTime, endTime) }

    private fun allowsExternalMappings(policy: GuideSourcePolicy): Boolean =
        policy == GuideSourcePolicy.AUTO || policy == GuideSourcePolicy.EXTERNAL_ONLY

    private fun allowsProviderNativeMappings(policy: GuideSourcePolicy): Boolean =
        policy == GuideSourcePolicy.AUTO || policy == GuideSourcePolicy.PROVIDER_ONLY

    private fun isMappingAllowed(mapping: ChannelEpgMappingEntity, policy: GuideSourcePolicy): Boolean = when (mapping.sourceType) {
        EpgSourceType.EXTERNAL.name -> allowsExternalMappings(policy)
        EpgSourceType.PROVIDER.name -> allowsProviderNativeMappings(policy)
        EpgSourceType.NONE.name -> policy != GuideSourcePolicy.DISABLED
        else -> false
    }

    /**
     * Returns resolution statistics from the persisted mappings.
     */
    suspend fun getResolutionSummary(providerId: Long): EpgResolutionSummary {
        val stats = channelEpgMappingDao.getResolutionStats(providerId)
        var total = 0
        var exactId = 0
        var normalizedName = 0
        var providerNative = 0
        var manual = 0
        var unresolved = 0

        for (row in stats) {
            total += row.cnt
            when {
                row.sourceType == EpgSourceType.NONE.name -> unresolved += row.cnt
                row.matchType == EpgMatchType.EXACT_ID.name -> exactId += row.cnt
                row.matchType == EpgMatchType.NORMALIZED_NAME.name -> normalizedName += row.cnt
                row.matchType == EpgMatchType.PROVIDER_NATIVE.name -> providerNative += row.cnt
                row.matchType == EpgMatchType.MANUAL.name -> manual += row.cnt
            }
        }

        return EpgResolutionSummary(
            totalChannels = total,
            exactIdMatches = exactId,
            normalizedNameMatches = normalizedName,
            providerNativeMatches = providerNative,
            manualMatches = manual,
            unresolvedChannels = unresolved,
            lowConfidenceChannels = channelEpgMappingDao.countLowConfidence(providerId, LOW_CONFIDENCE_THRESHOLD),
            rematchCandidateChannels = channelEpgMappingDao.countRematchCandidates(
                providerId = providerId,
                minConfidence = LOW_CONFIDENCE_THRESHOLD,
                maxAttempts = MAX_REMATCH_ATTEMPTS
            )
        )
    }
}
