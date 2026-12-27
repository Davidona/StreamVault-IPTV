package com.streamvault.domain.repository

import com.streamvault.domain.model.ChannelEpgMapping
import com.streamvault.domain.model.EpgOverrideCandidate
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.EpgSource
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.ProviderEpgSourceAssignment
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.model.XmltvTimezonePolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface EpgSourceRepository {
    companion object {
        /** Most guide channels [getOverrideCandidates] returns by default. */
        const val OVERRIDE_CANDIDATE_LIMIT = 150
    }


    // ── EPG Source CRUD ────────────────────────────────────────────

    fun getAllSources(): Flow<List<EpgSource>>

    /** Emits after the programmes of a hand-picked guide channel were fetched in the background. */
    fun observePinnedProgrammeFetches(): Flow<Unit> = emptyFlow()


    suspend fun getSourceById(id: Long): EpgSource?

    suspend fun addSource(
        name: String,
        url: String,
        timezonePolicy: XmltvTimezonePolicy = XmltvTimezonePolicy.REQUIRE_OFFSET,
        timezoneId: String? = null,
        origin: EpgSourceOrigin = EpgSourceOrigin.USER
    ): Result<EpgSource>

    suspend fun updateSource(source: EpgSource): Result<Unit>

    suspend fun deleteSource(id: Long)

    suspend fun setSourceEnabled(id: Long, enabled: Boolean)
    /** Returns all provider IDs that have this source assigned, regardless of UI load state. */
    suspend fun getProviderIdsForSource(sourceId: Long): List<Long>
    // ── Provider ↔ Source assignment ───────────────────────────────

    fun getAssignmentsForProvider(providerId: Long): Flow<List<ProviderEpgSourceAssignment>>

    suspend fun assignSourceToProvider(providerId: Long, epgSourceId: Long, priority: Int): Result<Unit>

    suspend fun unassignSourceFromProvider(providerId: Long, epgSourceId: Long)

    suspend fun updateAssignmentPriority(providerId: Long, epgSourceId: Long, priority: Int)

    /** Atomically swaps the priorities of two assignments within a single database transaction. */
    suspend fun swapAssignmentPriorities(
        providerId: Long,
        epgSourceId1: Long,
        newPriority1: Int,
        epgSourceId2: Long,
        newPriority2: Int
    )

    // ── Refresh / Ingestion ────────────────────────────────────────

    suspend fun refreshSource(sourceId: Long): Result<Unit>

    suspend fun refreshAllForProvider(providerId: Long): Result<Unit>

    // ── Resolution ─────────────────────────────────────────────────

    suspend fun resolveForProvider(providerId: Long, hiddenLiveCategoryIds: Set<Long> = emptySet()): EpgResolutionSummary

    suspend fun getResolutionSummary(providerId: Long): EpgResolutionSummary

    suspend fun getChannelMapping(providerId: Long, channelId: Long): ChannelEpgMapping?

    suspend fun getChannelMappingConfidences(providerId: Long, channelIds: List<Long>): Map<Long, Float>

    suspend fun getOverrideCandidates(
        providerId: Long,
        query: String,
        limit: Int = OVERRIDE_CANDIDATE_LIMIT
    ): List<EpgOverrideCandidate>

    suspend fun applyManualOverride(
        providerId: Long,
        channelId: Long,
        epgSourceId: Long,
        xmltvChannelId: String
    ): Result<Unit>

    suspend fun clearManualOverride(providerId: Long, channelId: Long): Result<Unit>

    // ── Resolved query ─────────────────────────────────────────────

    suspend fun getResolvedProgramsForChannels(
        providerId: Long,
        channelIds: List<Long>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>>

    /**
     * External-guide programmes in the window whose title or description contains [query], keyed by the
     * internal channel id each is mapped to. [channelIds] limits the search; null searches every channel.
     */
    suspend fun searchResolvedPrograms(
        providerId: Long,
        query: String,
        startTime: Long,
        endTime: Long,
        channelIds: List<Long>? = null,
        limit: Int = 250
    ): Map<Long, List<Program>> = emptyMap()

    /**
     * Deletes PLAYLIST-origin sources no provider references any more and leftover staging rows of
     * interrupted refreshes. Returns the number of sources removed.
     */
    suspend fun cleanupOrphanedSources(): Int = 0
}
