package com.streamvault.data.repository

import com.streamvault.data.epg.GuideSearchQuery
import com.streamvault.data.epg.GuideSearchTerms
import com.streamvault.data.epg.GuideSearchVisibility
import com.streamvault.data.epg.GuideTextMatch
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.GuideProgrammeHit
import com.streamvault.data.local.dao.GuideSearchDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.overlapsWindow
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.model.storedGuideWindow
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.GuideChannelMatch
import com.streamvault.domain.repository.GuideSearchRepository
import com.streamvault.domain.repository.GuideSearchResult
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

@Singleton
class GuideSearchRepositoryImpl @Inject constructor(
    private val guideSearchDao: GuideSearchDao,
    private val channelDao: ChannelDao,
    private val providerSnapshotDao: ProviderSnapshotDao,
    private val channelRepository: ChannelRepository,
    private val preferencesRepository: PreferencesRepository
) : GuideSearchRepository {

    override fun searchChannels(
        providerId: Long,
        query: String,
        limit: Int,
        includeUpcoming: Boolean
    ): Flow<GuideSearchResult> = flow {
        val terms = GuideSearchTerms.parse(query)
        val policy = providerSnapshotDao.getConfig(providerId)?.guideSourcePolicy ?: GuideSourcePolicy.AUTO
        if (terms == null || limit <= 0 || policy == GuideSourcePolicy.DISABLED) {
            emit(GuideSearchResult(isComplete = true))
            return@flow
        }
        val now = System.currentTimeMillis()
        val scope = SearchScope(
            providerId = providerId,
            terms = terms,
            policy = policy,
            providerShiftMinutes = preferencesRepository.getEpgTimeShiftMinutes(providerId),
            channelShiftMinutes = channelDao.getNonZeroEpgShifts(providerId).map { it.epgShiftMinutes }.distinct(),
            now = now,
            limit = limit,
            hiddenChannelIds = preferencesRepository.getHiddenChannelIds(providerId).first(),
            visibility = GuideSearchVisibility(
                hiddenCategoryIds = preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE).first(),
                includeProtected = AdultContentVisibilityPolicy.showInAggregatedSurfaces(
                    preferencesRepository.parentalControlLevel.first()
                )
            )
        )
        // What is on air is a few rows per channel, so it is found and shown before the much larger rest of the day.
        val onNow = search(scope, later = false)
        emit(GuideSearchResult(onNow, isComplete = !includeUpcoming))
        if (includeUpcoming) emit(GuideSearchResult(onNow, search(scope, later = true), isComplete = true))
    }.flowOn(Dispatchers.IO)

    /** The programmes on air, or with [later] the ones that start within the next 24 hours. */
    private suspend fun search(scope: SearchScope, later: Boolean): List<GuideChannelMatch> {
        val endTime = scope.now + if (later) UPCOMING_WINDOW_MS else 1L
        val order = if (later) SOONEST_FIRST else BEST_FIRST
        val shifts = scope.channelShiftMinutes.map { it + scope.providerShiftMinutes } + scope.providerShiftMinutes
        val (storedStart, storedEnd) = storedGuideWindow(scope.now, endTime, shifts)
        val best = HashMap<Long, Candidate>()

        fun offer(channelId: Long, shiftMinutes: Int, matched: MatchedProgramme) {
            val program = matched.program.shiftedByMinutes(shiftMinutes + scope.providerShiftMinutes)
            if (!program.overlapsWindow(scope.now, endTime) || (later && program.startTime <= scope.now)) return
            val candidate = Candidate(channelId, program, matched.match)
            val current = best[channelId]
            if (current == null || order.compare(candidate, current) < 0) best[channelId] = candidate
        }

        if (scope.policy != GuideSourcePolicy.PROVIDER_ONLY) {
            val byEntry = guideSearchDao.findProgrammes(
                GuideSearchQuery.externalGuides(
                    scope.providerId, scope.terms, storedStart, storedEnd, MAX_PROGRAMMES, later, scope.visibility
                )
            ).matching(scope).groupBy { it.sourceId to it.guideKey }
            byEntry.keys.map { it.second }.distinct().chunked(MAX_KEYS_PER_QUERY).forEach { keys ->
                guideSearchDao.getExternalGuideChannels(scope.providerId, keys).forEach { channel ->
                    // Hidden and protected channels must not use up the limit.
                    if (channel.channelId in scope.hiddenChannelIds ||
                        !scope.visibility.shows(channel.categoryId, channel.isAdult, channel.isUserProtected)
                    ) return@forEach
                    byEntry[channel.sourceId to channel.guideKey]?.forEach { programme ->
                        offer(channel.channelId, channel.epgShiftMinutes, programme)
                    }
                }
            }
        }
        if (scope.policy != GuideSourcePolicy.EXTERNAL_ONLY) {
            val byKey = guideSearchDao.findProgrammes(
                GuideSearchQuery.nativeGuide(
                    scope.providerId, scope.terms, storedStart, storedEnd, MAX_PROGRAMMES, later, scope.visibility
                )
            ).matching(scope).groupBy { it.guideKey.trim() }
            val externalWins = scope.policy != GuideSourcePolicy.PROVIDER_ONLY
            byKey.keys.chunked(MAX_KEYS_PER_QUERY).forEach { keys ->
                guideSearchDao.getNativeGuideChannels(
                    scope.providerId, keys, externalWins, scope.now, scope.providerShiftMinutes
                ).forEach { channel ->
                    if (channel.channelId in scope.hiddenChannelIds ||
                        !scope.visibility.shows(channel.categoryId, channel.isAdult, channel.isUserProtected)
                    ) return@forEach
                    listOfNotNull(channel.epgChannelId?.trim(), channel.streamId.takeIf { it > 0L }?.toString())
                        .distinct()
                        .flatMap { byKey[it].orEmpty() }
                        .forEach { programme -> offer(channel.channelId, channel.epgShiftMinutes, programme) }
                }
            }
        }

        val ranked = best.values.sortedWith(order).take(scope.limit)
        if (ranked.isEmpty()) return emptyList()
        // Comes back in the requested order. With channel grouping on, one entry can stand for several matched variants.
        return channelRepository.getChannelsByIds(ranked.map { it.channelId }).first().mapNotNull { channel ->
            channel.allVariantRawIds().mapNotNull(best::get).minWithOrNull(order)
                ?.let { GuideChannelMatch(channel, it.program) }
        }
    }

    private fun List<GuideProgrammeHit>.matching(scope: SearchScope): List<MatchedProgramme> = mapNotNull { hit ->
        val match = scope.terms.match(hit.title, hit.subtitle, hit.description) ?: return@mapNotNull null
        MatchedProgramme(
            sourceId = hit.sourceId,
            guideKey = hit.guideKey,
            match = match,
            program = Program(
                channelId = hit.guideKey,
                title = hit.title,
                description = hit.description,
                startTime = hit.startTime,
                endTime = hit.endTime,
                providerId = scope.providerId
            )
        )
    }

    private class SearchScope(
        val providerId: Long,
        val terms: GuideSearchTerms,
        val policy: GuideSourcePolicy,
        val providerShiftMinutes: Int,
        val channelShiftMinutes: List<Int>,
        val now: Long,
        val limit: Int,
        val hiddenChannelIds: Set<Long>,
        val visibility: GuideSearchVisibility
    )

    private class MatchedProgramme(
        val sourceId: Long?,
        val guideKey: String,
        val match: GuideTextMatch,
        val program: Program
    )

    private class Candidate(
        val channelId: Long,
        val program: Program,
        val match: GuideTextMatch
    )

    private companion object {
        const val UPCOMING_WINDOW_MS = 24 * 60 * 60 * 1000L

        /** Bounds the rows a common word ("news") brings into memory. */
        const val MAX_PROGRAMMES = 2_000

        /** The key list is bound twice in one statement, and SQLite on Android 7-10 allows 999 arguments. */
        const val MAX_KEYS_PER_QUERY = 400

        /** Title matches first. */
        val BEST_FIRST: Comparator<Candidate> = compareBy({ it.match }, { it.program.startTime }, { it.channelId })

        val SOONEST_FIRST: Comparator<Candidate> = compareBy({ it.program.startTime }, { it.match }, { it.channelId })
    }
}
