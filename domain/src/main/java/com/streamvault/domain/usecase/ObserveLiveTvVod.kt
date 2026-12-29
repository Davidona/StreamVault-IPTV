package com.streamvault.domain.usecase

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveTvVodAggregator
import com.streamvault.domain.model.LiveTvVodAiring
import com.streamvault.domain.model.LiveTvVodCandidate
import com.streamvault.domain.model.LiveTvVodCatalog
import com.streamvault.domain.model.LiveTvVodClassifier
import com.streamvault.domain.model.LiveTvVodEligibility
import com.streamvault.domain.model.LiveTvVodKind
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.overlapsWindow
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.model.storedGuideWindow
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.util.runSuspendCatching
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive

/**
 * Surfaces movies or series episodes currently airing on a provider's live channels.
 *
 * EPG data can come from external XMLTV guides (resolved mappings) or a provider-native guide;
 * both paths are queried. The flow refreshes on a fixed interval so programme boundaries roll over
 * and catalogue matches update without the screen having to reload.
 */
class ObserveLiveTvVod @Inject constructor(
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
) {
    companion object {
        const val DEFAULT_REFRESH_INTERVAL_MS = 30_000L
        private const val WINDOW_SLACK_MS = 60_000L
    }

    operator fun invoke(
        providerIds: List<Long>,
        kind: LiveTvVodKind,
        hiddenLiveCategoryIds: Set<Long> = emptySet(),
        parentalControlLevel: Int = 0,
        refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS,
    ): Flow<List<LiveTvVodAiring>> {
        val providers = providerIds.filter { it > 0L }.distinct()
        if (providers.isEmpty()) return flowOf(emptyList())
        return flow {
            while (currentCoroutineContext().isActive) {
                emit(load(providers, kind, hiddenLiveCategoryIds, parentalControlLevel, System.currentTimeMillis()))
                delay(refreshIntervalMs)
            }
        }.distinctUntilChanged()
    }

    internal suspend fun load(
        providerIds: List<Long>,
        kind: LiveTvVodKind,
        hiddenLiveCategoryIds: Set<Long>,
        parentalControlLevel: Int,
        now: Long,
    ): List<LiveTvVodAiring> {
        val catalog = loadCatalog(providerIds, kind)
        val candidates = buildList {
            for (providerId in providerIds) {
                runSuspendCatching {
                    collectCandidates(
                        providerId = providerId,
                        kind = kind,
                        catalog = catalog,
                        hiddenLiveCategoryIds = hiddenLiveCategoryIds,
                        parentalControlLevel = parentalControlLevel,
                        now = now,
                    )
                }.getOrDefault(emptyList()).let(::addAll)
            }
        }
        return LiveTvVodAggregator.aggregate(candidates, kind)
    }

    private suspend fun collectCandidates(
        providerId: Long,
        kind: LiveTvVodKind,
        catalog: LiveTvVodCatalog,
        hiddenLiveCategoryIds: Set<Long>,
        parentalControlLevel: Int,
        now: Long,
    ): List<LiveTvVodCandidate> {
        val channels = channelRepository.getChannels(providerId).firstOrNull().orEmpty()
        if (channels.isEmpty()) return emptyList()
        val categories = channelRepository.getCategories(providerId).firstOrNull().orEmpty()
        val eligible = LiveTvVodEligibility.eligibleChannels(
            channels = channels,
            categories = categories,
            hiddenLiveCategoryIds = hiddenLiveCategoryIds,
            parentalControlLevel = parentalControlLevel,
        )
        if (eligible.isEmpty()) return emptyList()

        val programs = currentProgramsFor(providerId, eligible, now)
        return buildList {
            for (channel in eligible) {
                val program = programs[channel.id] ?: continue
                val classification = LiveTvVodClassifier.classify(program, catalog) ?: continue
                if (classification.kind != kind) continue
                if (parentalControlLevel > 0 && (classification.isAdult || classification.isUserProtected)) continue
                add(LiveTvVodCandidate(classification, channel, program))
            }
        }
    }

    private suspend fun loadCatalog(providerIds: List<Long>, kind: LiveTvVodKind): LiveTvVodCatalog {
        val movies = if (kind == LiveTvVodKind.MOVIE) {
            providerIds.flatMap { providerId ->
                runSuspendCatching { movieRepository.getMovies(providerId).firstOrNull().orEmpty() }
                    .getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }
        val series = if (kind == LiveTvVodKind.SERIES_EPISODE) {
            providerIds.flatMap { providerId ->
                runSuspendCatching { seriesRepository.getSeries(providerId).firstOrNull().orEmpty() }
                    .getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }
        return LiveTvVodCatalog.of(movies = movies, series = series)
    }

    private suspend fun currentProgramsFor(
        providerId: Long,
        channels: List<Channel>,
        now: Long,
    ): Map<Long, Program> {
        val windowStart = now - WINDOW_SLACK_MS
        val windowEnd = now + WINDOW_SLACK_MS
        val resolved = runSuspendCatching {
            epgRepository.getResolvedProgramsForChannels(
                providerId = providerId,
                channelIds = channels.map { it.id },
                startTime = windowStart,
                endTime = windowEnd,
            )
        }.getOrDefault(emptyMap())
        val result = mutableMapOf<Long, Program>()
        val unresolved = mutableListOf<Channel>()
        for (channel in channels) {
            val key = channel.guideLookupKey()
            val resolvedPrograms = key?.let(resolved::get).orEmpty()
            if (resolvedPrograms.isNotEmpty()) {
                // Resolved guides win even during a gap, matching the Live TV guide's lookup order.
                currentProgram(resolvedPrograms, now)?.let { result[channel.id] = it }
            } else {
                unresolved += channel
            }
        }
        if (unresolved.isEmpty()) return result

        val lookupKeys = unresolved.flatMap { channel ->
            listOfNotNull(
                channel.epgChannelId?.trim()?.takeIf(String::isNotBlank),
                channel.streamId.takeIf { it > 0L }?.toString(),
            )
        }.distinct()
        if (lookupKeys.isEmpty()) return result

        val shifts = unresolved.map(Channel::epgShiftMinutes).distinct() + 0
        val (queryStart, queryEnd) = storedGuideWindow(windowStart, windowEnd, shifts)
        val providerPrograms = runSuspendCatching {
            epgRepository.getProgramsForChannelsSnapshot(
                providerId = providerId,
                channelIds = lookupKeys,
                startTime = queryStart,
                endTime = queryEnd,
            )
        }.getOrDefault(emptyMap())
        for (channel in unresolved) {
            val programs = buildList {
                channel.epgChannelId?.trim()?.takeIf(String::isNotBlank)?.let { key ->
                    addAll(providerPrograms[key].orEmpty())
                }
                channel.streamId.takeIf { it > 0L }?.toString()?.let { key ->
                    addAll(providerPrograms[key].orEmpty())
                }
            }
                .distinctBy { Triple(it.id, it.startTime, it.endTime) }
                .map { it.shiftedByMinutes(channel.epgShiftMinutes) }
                .filter { it.overlapsWindow(windowStart, windowEnd) }
                .sortedBy { it.startTime }
            currentProgram(programs, now)?.let { result[channel.id] = it }
        }
        return result
    }

    private fun currentProgram(programs: List<Program>, now: Long): Program? =
        programs.firstOrNull { it.startTime <= now && now < it.endTime }

    private fun Channel.guideLookupKey(): String? =
        streamId.takeIf { it > 0L }?.toString()
            ?: epgChannelId?.trim()?.takeIf { it.isNotEmpty() }
}
