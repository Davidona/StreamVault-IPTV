package com.streamvault.data.repository

import com.streamvault.data.provider.metadataSnapshot
import java.util.Locale
import android.util.Log
import com.streamvault.data.util.guideTextPatterns
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.local.entity.ProgramBrowseEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.parser.XmltvIngestionLimits
import com.streamvault.data.parser.XmltvLimitExceeded
import com.streamvault.data.parser.XmltvLimitKind
import com.streamvault.data.parser.XmltvParseResult
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.parser.lookupXmltvZone
import com.streamvault.data.remote.http.HttpRequestProfile
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.data.remote.http.safeRequestIdentitySummary
import com.streamvault.data.remote.http.toGenericRequestProfile
import com.streamvault.data.remote.http.withRequestProfile
import com.streamvault.data.util.rankSearchResults
import com.streamvault.data.util.throttleLatest
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import com.streamvault.data.remote.NetworkTimeoutConfig
import com.streamvault.data.remote.xtream.XtreamNetworkException
import com.streamvault.data.remote.xtream.parseXtreamRetryAfter
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.util.KeyedMutexRegistry
import javax.inject.Inject
import javax.inject.Singleton

/** An XMLTV feed with programmes, none of them under a channel id the provider's channels use. */
internal class EpgNoMatchingIdsException(val skippedProgrammes: Int) : RuntimeException(
    "No guide channel IDs matched your channels ($skippedProgrammes programmes skipped); kept the existing guide"
)

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class EpgRepositoryImpl @Inject constructor(
    private val programDao: ProgramDao,
    private val providerDao: ProviderDao,
    private val xmltvParser: XmltvParser,
    private val okHttpClient: OkHttpClient,
    private val transactionRunner: DatabaseTransactionRunner,
    private val epgSourceRepository: EpgSourceRepository,
    private val preferencesRepository: PreferencesRepository,
    private val providerCapabilityResolver: ProviderCapabilityResolver? = null,
    private val retryAfterStore: EpgRetryAfterStore? = null,
    private val externalScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val channelDao: ChannelDao? = null
) : EpgRepository {

    private suspend fun shiftMsFor(providerId: Long): Long =
        preferencesRepository.getEpgTimeShiftMinutes(providerId) * 60_000L

    /** Per-channel guide offset (M3U `tvg-shift`) of the channel with this internal id; 0 when unknown. */
    private suspend fun channelEpgShiftMinutes(internalChannelId: Long): Int {
        if (internalChannelId <= 0L) return 0
        return channelDao?.getEpgShiftsByIds(listOf(internalChannelId)).orEmpty().firstOrNull()?.epgShiftMinutes ?: 0
    }

    private fun Program.shifted(offsetMs: Long): Program =
        if (offsetMs == 0L) this
        else copy(startTime = startTime + offsetMs, endTime = endTime + offsetMs)

    private fun List<Program>.shiftAll(offsetMs: Long): List<Program> =
        if (offsetMs == 0L) this else map { it.shifted(offsetMs) }

    private val providerRefreshMutexes = KeyedMutexRegistry<Long>()

    private val epgHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            // Guide files can be hundreds of MB: keep them out of the shared HTTP disk cache (NET-07).
            .cache(null)
            .readTimeout(NetworkTimeoutConfig.EPG_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    companion object {
        private const val MAX_EPG_SIZE_BYTES = NetworkTimeoutConfig.EPG_MAX_SIZE_BYTES
        private const val BYTES_PER_MIB = 1_048_576L
        private const val EPG_PROGRAM_BATCH_SIZE = 10_000
        internal const val PROGRAM_DELETE_CHUNK_ROWS = 5_000

        /** Channels per swap transaction; also keeps `IN (...)` well under SQLite's 999 bound args. */
        internal const val PROGRAM_SWAP_CHANNEL_CHUNK = 100

        /**
         * Channel chunks swapped per transaction. Each commit invalidates every open `programs`
         * query, so 3 x 100 channels (~60k rows for a 1M-programme guide) cuts swap invalidations
         * threefold while keeping each write transaction short.
         */
        internal const val PROGRAM_SWAP_CHUNKS_PER_TRANSACTION = 3

        /** Window in which bursts of table invalidations collapse into one downstream emission. */
        internal const val GUIDE_BURST_WINDOW_MS = 300L
        private const val NOW_AND_NEXT_LOOKBACK_MS = 60L * 60L * 1000L
        private const val NOW_AND_NEXT_LOOKAHEAD_MS = 2L * 60L * 60L * 1000L
        private const val NOW_AND_NEXT_REFRESH_INTERVAL_MS = 60L * 1000L
        private const val PROVIDER_XMLTV_DEFAULT_TIMEZONE = "UTC"
        internal const val EMPTY_GUIDE_MESSAGE = "EPG contained no programmes; kept the existing guide"
        internal const val PAST_GUIDE_MESSAGE = "EPG contained only past programmes; kept the existing guide"
    }

    override fun getProgramsForChannel(
        providerId: Long,
        channelId: String,
        startTime: Long,
        endTime: Long
    ): Flow<List<Program>> =
        preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            programDao.getForChannel(providerId, channelId, startTime - offsetMs, endTime - offsetMs)
                .map { entities -> entities.map { it.toDomain().shifted(offsetMs) } }
        }.distinctUntilChanged()

    override fun getProgramsForChannels(
        providerId: Long,
        channelIds: List<String>,
        startTime: Long,
        endTime: Long
    ): Flow<Map<String, List<Program>>> {
        if (channelIds.isEmpty()) return flowOf(emptyMap())
        val chunks = channelIds.chunked(500)
        return preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            if (chunks.size == 1) {
                programDao.getForChannels(providerId, channelIds, startTime - offsetMs, endTime - offsetMs)
                    .map { entities -> entities.map { it.toDomain().shifted(offsetMs) }.groupBy { it.channelId } }
            } else {
                // Stay reactive for large guides: combine the chunked Room flows.
                combine(chunks.map { chunk ->
                    programDao.getForChannels(providerId, chunk, startTime - offsetMs, endTime - offsetMs)
                }) { arrays ->
                    arrays.flatMap { it.toList() }
                        .map { it.toDomain().shifted(offsetMs) }
                        .groupBy { it.channelId }
                }
            }
        }
            // Imports invalidate `programs` once per committed batch; collapse the burst (first value
            // is immediate) and drop identical results. The O(n) equals is bounded by the visible
            // window (<=500 channels x a few hours) and is far cheaper than a Compose re-render.
            .throttleLatest(GUIDE_BURST_WINDOW_MS)
            .distinctUntilChanged()
    }

    override suspend fun getProgramsForChannelsSnapshot(
        providerId: Long,
        channelIds: List<String>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>> {
        if (channelIds.isEmpty()) return emptyMap()

        val offsetMs = shiftMsFor(providerId)
        val adjustedStart = startTime - offsetMs
        val adjustedEnd = endTime - offsetMs

        val entities = if (channelIds.size <= 500) {
            programDao.getForChannelsSync(providerId, channelIds, adjustedStart, adjustedEnd)
        } else {
            channelIds.chunked(500).flatMap { chunk ->
                programDao.getForChannelsSync(providerId, chunk, adjustedStart, adjustedEnd)
            }
        }

        return entities
            .map { it.toDomain().shifted(offsetMs) }
            .groupBy { it.channelId }
    }

    override fun getProgramsByCategory(
        providerId: Long,
        categoryId: Long,
        startTime: Long,
        endTime: Long
    ): Flow<List<Program>> =
        preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            programDao.getForCategory(providerId, categoryId, startTime - offsetMs, endTime - offsetMs)
                .map { entities -> entities.map { it.toDomain().shifted(offsetMs) } }
        }.throttleLatest(GUIDE_BURST_WINDOW_MS).distinctUntilChanged()

    override fun searchPrograms(
        providerId: Long,
        query: String,
        startTime: Long,
        endTime: Long,
        categoryId: Long?,
        limit: Int
    ): Flow<List<Program>> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.length < 2) return flowOf(emptyList())
        val patterns = guideTextPatterns(normalizedQuery)
        return preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            programDao.searchPrograms(
                providerId = providerId,
                queryPattern = patterns.pattern,
                foldedPattern = patterns.foldedPattern,
                startTime = startTime - offsetMs,
                endTime = endTime - offsetMs,
                categoryId = categoryId,
                limit = limit
            ).map { entities ->
                entities.map { it.toDomain().shifted(offsetMs) }
                    .rankSearchResults(normalizedQuery) { it.title }
            }
        }.distinctUntilChanged()
    }

    override fun getNowPlaying(providerId: Long, channelId: String): Flow<Program?> =
        preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            nowTicker.flatMapLatest { realNow ->
                programDao.getNowPlaying(providerId, channelId, realNow - offsetMs)
                    .map { it?.toDomain()?.shifted(offsetMs) }
            }
        }.distinctUntilChanged()

    override fun getNowPlayingForChannels(providerId: Long, channelIds: List<String>): Flow<Map<String, Program?>> {
        if (channelIds.isEmpty()) return flowOf(emptyMap())

        val chunks = channelIds.chunked(500)
        return preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            nowTicker.flatMapLatest { realNow ->
                val now = realNow - offsetMs
                if (chunks.size == 1) {
                    programDao.getNowPlayingForChannels(providerId, channelIds, now)
                        .map { entities -> mapNowPlayingByChannel(channelIds, entities, offsetMs) }
                } else {
                    combine(chunks.map { chunk ->
                        programDao.getNowPlayingForChannels(providerId, chunk, now)
                    }) { arrays ->
                        mapNowPlayingByChannel(channelIds, arrays.flatMap { it.toList() }, offsetMs)
                    }
                }
            }
        }.throttleLatest(GUIDE_BURST_WINDOW_MS).distinctUntilChanged()
    }

    override suspend fun getNowPlayingForChannelsSnapshot(
        providerId: Long,
        channelIds: List<String>
    ): Map<String, Program?> {
        if (channelIds.isEmpty()) return emptyMap()

        val offsetMs = shiftMsFor(providerId)
        val now = System.currentTimeMillis() - offsetMs
        val entities = if (channelIds.size <= 500) {
            programDao.getNowPlayingForChannelsSync(providerId, channelIds, now)
        } else {
            channelIds.chunked(500).flatMap { chunk ->
                programDao.getNowPlayingForChannelsSync(providerId, chunk, now)
            }
        }

        val grouped = entities.map { it.toDomain().shifted(offsetMs) }.groupBy { it.channelId }
        return channelIds.associateWith { id -> grouped[id]?.firstOrNull() }
    }

    override fun getNowAndNext(providerId: Long, channelId: String): Flow<Pair<Program?, Program?>> =
        preferencesRepository.epgTimeShiftMinutes(providerId).flatMapLatest { minutes ->
            val offsetMs = minutes * 60_000L
            nowTicker.flatMapLatest { realNow ->
                val now = realNow - offsetMs
                programDao.getForChannel(
                    providerId = providerId,
                    channelId = channelId,
                    startTime = now - NOW_AND_NEXT_LOOKBACK_MS,
                    endTime = now + NOW_AND_NEXT_LOOKAHEAD_MS
                ).map { entities ->
                    val programs = entities.map { it.toDomain() }
                    val current = programs.find { it.startTime <= now && it.endTime > now }
                    val nextStart = current?.endTime ?: now
                    val next = programs.firstOrNull { it.startTime >= nextStart && it != current }
                    current?.shifted(offsetMs) to next?.shifted(offsetMs)
                }
            }
        }.distinctUntilChanged()

    override suspend fun refreshEpg(providerId: Long, epgUrl: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            providerRefreshMutexes.withLock(providerId) {
                val remaining = retryAfterStore?.remainingMillis(providerId, epgUrl, System.currentTimeMillis()) ?: 0L
                if (remaining > 0L) {
                    return@withLock Result.error("EPG request deferred by provider", XtreamNetworkException(
                        "EPG request deferred by provider", retryAfterMs = remaining
                    ))
                }
                val stagingProviderId = -providerId
                // Offset-less timestamps resolve against, in order: the zone the user set for this
                // provider (follows DST, unlike the constant minute shift), the Stalker device
                // timezone, then the XMLTV convention of UTC instead of silently dropping the programme.
                val userTimezoneId = preferencesRepository.getEpgTimezoneId(providerId)
                    ?.trim()
                    ?.takeIf { zone ->
                        (lookupXmltvZone(zone) != null).also { usable ->
                            if (!usable) Log.w("EpgRepository", "Ignoring unknown EPG timezone for provider $providerId")
                        }
                    }
                val providerTimezoneId = userTimezoneId ?: (providerCapabilityResolver?.metadataSnapshot(providerId)?.configuration as? StalkerConfig)
                    ?.device
                    ?.timezone
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
                    ?.takeIf { zone ->
                        // An unknown portal timezone must not fail the refresh; use the UTC default.
                        (lookupXmltvZone(zone) != null).also { usable ->
                            if (!usable) Log.w("EpgRepository", "Ignoring unknown Stalker timezone for provider $providerId")
                        }
                    }
                    ?: PROVIDER_XMLTV_DEFAULT_TIMEZONE
                // OkHttp may already have removed transport gzip, so the outer bound uses the
                // decompressed ceiling; the inner bound still caps gzip payloads we inflate ourselves.
                val ingestionLimits = XmltvIngestionLimits(maxRawBytes = MAX_EPG_SIZE_BYTES)
                // Panel-wide xmltv.php files often cover far more channels than this account
                // carries. Keep only programmes the guide can actually show for this provider.
                val knownGuideKeys = loadKnownGuideKeys(providerId)
                var stagedProgramCount = 0
                var newestStagedEnd = 0L
                var parseResult: XmltvParseResult? = null
                var skippedProgramCount = 0
                val stagedChannelIds = LinkedHashSet<String>()
                val batch = ArrayList<ProgramEntity>(EPG_PROGRAM_BATCH_SIZE)
                suspend fun flushBatch() {
                    if (batch.isEmpty()) return
                    val rows = batch.toList()
                    batch.clear()
                    transactionRunner.inTransaction {
                        programDao.insertAll(rows)
                    }
                    yield()
                }
                try {
                    val providerRequestProfile = providerCapabilityResolver
                        ?.metadataSnapshot(providerId)
                        ?.toLegacyProvider()
                        ?.toGenericRequestProfile(ownerTag = "provider:$providerId/epg")
                        ?: HttpRequestProfile(ownerTag = "provider:$providerId/epg")
                    val request = Request.Builder()
                        .url(epgUrl)
                        .build()
                        .withRequestProfile(providerRequestProfile)
                    epgHttpClient.newCall(request).useCancellableResponse { response ->
                        if (!response.isSuccessful) {
                            Log.w(
                                "EpgRepository",
                                "EPG request failed for provider $providerId (${request.safeRequestIdentitySummary(providerRequestProfile)}): HTTP ${response.code}"
                            )
                            val message = "Failed to download EPG: HTTP ${response.code}"
                            // Preserve transient HTTP failures through the guide executor's result wrapper.
                            // Authentication and other permanent client errors must not enter retry backoff.
                            val cause = if (response.code == 408 || response.code == 429 || response.code in 500..599) {
                                val retryAfter = parseXtreamRetryAfter(response.header("Retry-After"))
                                if (retryAfter != null && retryAfter > 0L) {
                                    retryAfterStore?.record(providerId, epgUrl, System.currentTimeMillis(), retryAfter)
                                }
                                XtreamNetworkException(message, statusCode = response.code, retryAfterMs = retryAfter)
                            } else null
                            return@withLock Result.error(message, cause)
                        }

                        retryAfterStore?.clear(providerId, epgUrl)
                        val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                        if (contentLength > MAX_EPG_SIZE_BYTES) {
                            return@withLock Result.error(
                                "EPG file too large (${contentLength / BYTES_PER_MIB} MB; limit ${MAX_EPG_SIZE_BYTES / BYTES_PER_MIB} MB)"
                            )
                        }

                        val body = response.body ?: return@withLock Result.error("Empty EPG response")

                        clearProgrammes(stagingProviderId)

                        body.byteStream().use { rawStream ->
                            // Let OkHttp negotiate/decompress standard gzip responses. We still
                            // inspect the bytes so download-style URLs that return raw `.gz`
                            // payloads without transparent decompression continue to work.
                            openLimitedXmltvInput(rawStream, epgUrl, xmltvParser, ingestionLimits).use { xmlInput ->
                                parseResult = xmltvParser.parseStreaming(xmlInput, timezoneId = providerTimezoneId) { program ->
                                    // Store under the playlist's own epgChannelId spelling(s) so lookups
                                    // by epgChannelId hit regardless of XMLTV casing/whitespace.
                                    val storedIds = if (knownGuideKeys == null) {
                                        listOf(program.channelId)
                                    } else {
                                        knownGuideKeys[canonicalGuideKey(program.channelId)]
                                    }
                                    if (storedIds == null) {
                                        skippedProgramCount++
                                        return@parseStreaming
                                    }
                                    storedIds.forEach { storedId ->
                                        if (stagedProgramCount >= ingestionLimits.maxProgrammes) {
                                            throw XmltvLimitExceeded(
                                                XmltvLimitKind.PROGRAMMES,
                                                ingestionLimits.maxProgrammes.toLong()
                                            )
                                        }
                                        batch.add(
                                            program.copy(channelId = storedId, providerId = stagingProviderId).toEntity()
                                        )
                                        stagedChannelIds += storedId
                                        stagedProgramCount++
                                        newestStagedEnd = maxOf(newestStagedEnd, program.endTime)
                                        if (batch.size >= EPG_PROGRAM_BATCH_SIZE) {
                                            flushBatch()
                                        }
                                    }
                                }
                            }
                        }
                    }

                    flushBatch()
                    if (skippedProgramCount > 0) {
                        Log.d(
                            "EpgRepository",
                            "EPG for provider $providerId: skipped $skippedProgramCount programmes for channels not in the catalog"
                        )
                    }

                    if (stagedProgramCount == 0 && skippedProgramCount > 0) {
                        // The feed has programmes, just none under an id of this catalog.
                        clearProgrammes(stagingProviderId)
                        val failure = EpgNoMatchingIdsException(skippedProgramCount)
                        return@withLock Result.error(failure.message.orEmpty(), failure)
                    }

                    if (stagedProgramCount == 0) {
                        // An empty or fully unparseable feed (e.g. `<tv></tv>` while the panel
                        // regenerates its guide) must not wipe the guide we already have.
                        Log.w("EpgRepository", "EPG for provider $providerId contained no programmes; keeping the existing guide")
                        clearProgrammes(stagingProviderId)
                        return@withLock Result.error(EMPTY_GUIDE_MESSAGE)
                    }

                    // A stale cached file must not replace a guide that still reaches into the future.
                    val now = System.currentTimeMillis()
                    if (newestStagedEnd <= now && programDao.hasProgramsEndingAfter(providerId, now)) {
                        Log.w("EpgRepository", "EPG for provider $providerId has only past programmes; keeping the existing guide")
                        clearProgrammes(stagingProviderId)
                        return@withLock Result.error(PAST_GUIDE_MESSAGE)
                    }

                    val rootClosed = parseResult?.rootClosed == true
                    if (!rootClosed) {
                        Log.w("EpgRepository", "EPG for provider $providerId ended before the closing </tv>; merging this partial import into the existing guide")
                    }
                    swapStagedGuide(stagingProviderId, providerId, stagedChannelIds, complete = rootClosed)

                    Result.success(Unit)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    clearProgrammes(stagingProviderId)
                    if (e is XmltvLimitExceeded) {
                        Result.error(
                            "EPG ${e.kind.label} exceeded safety limit (${formatXmltvLimit(e.kind, e.maximum)})",
                            e
                        )
                    } else {
                        Result.error("Failed to refresh EPG: ${e.message}", e)
                    }
                }
            }
        }

    /** Deletes every row of [providerId] in bounded statements so no write holds the DB for long. */
    private suspend fun clearProgrammes(providerId: Long) {
        while (programDao.deleteByProviderChunk(providerId, PROGRAM_DELETE_CHUNK_ROWS) >= PROGRAM_DELETE_CHUNK_ROWS) {
            yield()
        }
    }

    /**
     * Publishes a fully staged guide. Downloading and parsing already happened into staging rows
     * (written in short batch transactions), so this only moves rows. It runs one short
     * transaction per group of channels: each one replaces those channels' live programmes with the
     * staged ones, so a reader sees every channel either fully old or fully new, never empty. If
     * the swap stops part way, unswapped channels keep their old guide and the leftover staging
     * rows are cleared by the next refresh. Channels the new feed no longer lists are removed last.
     *
     * A feed that is not [complete] may stop part way through a channel's schedule, so it only
     * replaces the live rows inside the time range it covers and removes no channel.
     */
    private suspend fun swapStagedGuide(
        stagingProviderId: Long,
        providerId: Long,
        stagedChannelIds: Collection<String>,
        complete: Boolean = true
    ) {
        val previousChannelIds = programDao.getChannelIdsForProvider(providerId)
        // Statements stay at 100 channels (bind-arg bound); several statements share one transaction
        // so readers see one invalidation per group instead of one per 100 channels.
        stagedChannelIds.chunked(PROGRAM_SWAP_CHANNEL_CHUNK)
            .chunked(PROGRAM_SWAP_CHUNKS_PER_TRANSACTION)
            .forEach { group ->
                transactionRunner.inTransaction {
                    group.forEach { channels ->
                        if (complete) {
                            programDao.deleteForChannels(providerId, channels)
                        } else {
                            programDao.getChannelSpans(stagingProviderId, channels).orEmpty().forEach { span ->
                                programDao.deleteForChannelOverlapping(providerId, span.channelId, span.startTime, span.endTime)
                            }
                        }
                        programDao.moveChannelsToProvider(stagingProviderId, providerId, channels)
                    }
                }
                yield()
            }
        if (!complete) return
        val staged = stagedChannelIds.toHashSet()
        previousChannelIds.filterNot(staged::contains).chunked(PROGRAM_SWAP_CHANNEL_CHUNK).forEach { channels ->
            programDao.deleteForChannels(providerId, channels)
            yield()
        }
    }

    /** Canonical matching key for guide channel ids: trimmed and case-folded. */
    private fun canonicalGuideKey(id: String): String = id.trim().lowercase(Locale.ROOT)

    /**
     * Maps the canonical key of every playlist channel id to the exact spelling(s) the playlist
     * uses (channel lookups query `programs.channel_id` by the channel's own epgChannelId).
     */
    private suspend fun loadKnownGuideKeys(providerId: Long): Map<String, List<String>>? {
        val entries = channelDao?.getGuideSyncEntriesByProvider(providerId).orEmpty()
        // Without a catalog (first sync, or no channel DAO in tests) keep the previous
        // behaviour and import everything rather than dropping the whole guide.
        if (entries.isEmpty()) return null
        val keys = HashMap<String, LinkedHashSet<String>>(entries.size * 2)
        fun add(spelling: String) {
            val canonical = canonicalGuideKey(spelling)
            if (canonical.isNotEmpty()) keys.getOrPut(canonical) { LinkedHashSet(2) } += spelling
        }
        entries.forEach { entry ->
            // Lookups use the channel's epgChannelId both raw and trimmed, so keep both spellings.
            entry.epgChannelId?.let { raw ->
                add(raw)
                add(raw.trim())
            }
            entry.streamId.takeIf { it > 0L }?.let { add(it.toString()) }
        }
        return keys.takeIf { it.isNotEmpty() }?.mapValues { it.value.toList() }
    }

    private fun formatXmltvLimit(kind: XmltvLimitKind, limit: Long): String = when (kind) {
        XmltvLimitKind.RAW_BYTES, XmltvLimitKind.DECOMPRESSED_BYTES -> "${limit / BYTES_PER_MIB} MB"
        else -> limit.toString()
    }

    override suspend fun clearOldPrograms(beforeTime: Long) {
        programDao.deleteOld(beforeTime)
    }

    override fun onProviderDeleted(providerId: Long) {
        retryAfterStore?.clearProvider(providerId)
        // Entries are reference-counted and removed after the final refresh exits.
    }

    override suspend fun getResolvedProgramsForChannels(
        providerId: Long,
        channelIds: List<Long>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>> {
        val offsetMs = shiftMsFor(providerId)
        return epgSourceRepository.getResolvedProgramsForChannels(
            providerId, channelIds, startTime - offsetMs, endTime - offsetMs
        ).mapValues { (_, programs) -> programs.shiftAll(offsetMs) }
    }

    override suspend fun searchResolvedPrograms(
        providerId: Long,
        query: String,
        startTime: Long,
        endTime: Long,
        channelIds: List<Long>?,
        limit: Int
    ): Map<Long, List<Program>> {
        val offsetMs = shiftMsFor(providerId)
        return epgSourceRepository.searchResolvedPrograms(
            providerId, query, startTime - offsetMs, endTime - offsetMs, channelIds, limit
        ).mapValues { (_, programs) -> programs.shiftAll(offsetMs) }
    }

    override suspend fun getResolvedProgramsForPlaybackChannel(
        providerId: Long,
        internalChannelId: Long,
        epgChannelId: String?,
        streamId: Long,
        startTime: Long,
        endTime: Long
    ): List<Program> {
        val normalizedChannelId = epgChannelId?.trim()?.takeIf { it.isNotEmpty() }
        val lookupKey = streamId.takeIf { it > 0L }?.toString() ?: normalizedChannelId
        val offsetMs = shiftMsFor(providerId)

        if (internalChannelId > 0L && lookupKey != null) {
            val resolvedPrograms = epgSourceRepository.getResolvedProgramsForChannels(
                providerId = providerId,
                channelIds = listOf(internalChannelId),
                startTime = startTime - offsetMs,
                endTime = endTime - offsetMs
            )[lookupKey].orEmpty()
            if (resolvedPrograms.isNotEmpty()) {
                return resolvedPrograms.shiftAll(offsetMs).sortedBy { it.startTime }
            }
        }

        if (normalizedChannelId != null) {
            // getProgramsForChannel already applies the provider offset internally; the channel's own
            // `tvg-shift` offset is added on top, so the stored window moves the other way.
            val channelShiftMinutes = channelEpgShiftMinutes(internalChannelId)
            val channelOffsetMs = channelShiftMinutes * 60_000L
            return getProgramsForChannel(
                providerId, normalizedChannelId, startTime - channelOffsetMs, endTime - channelOffsetMs
            )
                .first()
                .map { it.shiftedByMinutes(channelShiftMinutes) }
                .sortedBy { it.startTime }
        }

        return emptyList()
    }

    private val nowTicker: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(NOW_AND_NEXT_REFRESH_INTERVAL_MS)
        }
    }.shareIn(externalScope, SharingStarted.WhileSubscribed(), replay = 1)

    private fun mapNowPlayingByChannel(
        channelIds: List<String>,
        entities: List<ProgramBrowseEntity>,
        offsetMs: Long = 0L
    ): Map<String, Program?> {
        val grouped = entities.map { it.toDomain().shifted(offsetMs) }.groupBy { it.channelId }
        return channelIds.associateWith { id -> grouped[id]?.firstOrNull() }
    }

}
