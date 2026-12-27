package com.streamvault.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import com.streamvault.data.util.GuideTextPatterns
import com.streamvault.data.util.guideTextPatterns
import com.streamvault.data.epg.EpgNameNormalizer
import com.streamvault.data.epg.EpgResolutionEngine
import com.streamvault.data.epg.GuideImportFilter
import com.streamvault.data.epg.pinSource
import com.streamvault.data.epg.storedPin
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.EpgChannelEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgOverrideCandidate
import com.streamvault.domain.model.EpgSourceType
import com.streamvault.data.parser.XmltvParseResult
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.parser.XmltvIngestionLimits
import com.streamvault.data.parser.XmltvLimitExceeded
import com.streamvault.data.parser.XmltvLimitKind
import com.streamvault.domain.util.ProviderInputSanitizer
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.data.util.ProviderUrlProtocolResolver
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.data.remote.http.HttpRequestProfile
import com.streamvault.data.remote.http.openCancellableResponse
import com.streamvault.data.remote.http.safeRequestIdentitySummary
import com.streamvault.data.remote.http.withRequestProfile
import com.streamvault.domain.model.ChannelEpgMapping
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.EpgSource
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.ProviderEpgSourceAssignment
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.XmltvTimezonePolicy
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.util.PersistedTimestampPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.streamvault.domain.util.KeyedMutexRegistry
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import com.streamvault.data.remote.NetworkTimeoutConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

internal fun limitEpgInput(
    input: InputStream,
    maxBytes: Long = NetworkTimeoutConfig.EPG_MAX_SIZE_BYTES,
    kind: XmltvLimitKind = XmltvLimitKind.DECOMPRESSED_BYTES,
): InputStream = object : FilterInputStream(input) {
    private var bytesRead = 0L

    override fun read(): Int {
        if (bytesRead >= maxBytes) {
            return if (super.read() == -1) -1 else throw XmltvLimitExceeded(kind, maxBytes)
        }
        return super.read().also { if (it >= 0) bytesRead++ }
    }

    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (bytesRead >= maxBytes) {
            return if (super.read() == -1) -1 else throw XmltvLimitExceeded(kind, maxBytes)
        }
        val remaining = (maxBytes - bytesRead).coerceAtMost(len.toLong()).toInt()
        return super.read(bytes, off, remaining).also { if (it > 0) bytesRead += it }
    }
}

internal fun openLimitedXmltvInput(
    rawInput: InputStream,
    url: String,
    xmltvParser: XmltvParser,
    limits: XmltvIngestionLimits = XmltvIngestionLimits()
): InputStream {
    val rawLimited = limitEpgInput(rawInput, limits.maxRawBytes, XmltvLimitKind.RAW_BYTES)
    val decompressed = xmltvParser.maybeDecompressXmltv(url, rawLimited)
    return limitEpgInput(
        decompressed,
        limits.maxDecompressedBytes,
        XmltvLimitKind.DECOMPRESSED_BYTES
    )
}

internal fun shouldRateLimitEpgRefresh(
    lastSuccessfulRefreshAt: Long,
    now: Long,
    minimumIntervalMillis: Long
): Boolean = PersistedTimestampPolicy.isFresh(
    lastSuccessfulRefreshAt,
    now,
    minimumIntervalMillis
)

@Singleton
class EpgSourceRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val epgSourceDao: EpgSourceDao,
    private val providerEpgSourceDao: ProviderEpgSourceDao,
    private val channelEpgMappingDao: ChannelEpgMappingDao,
    private val epgChannelDao: EpgChannelDao,
    private val epgProgrammeDao: EpgProgrammeDao,
    private val xmltvParser: XmltvParser,
    private val okHttpClient: OkHttpClient,
    private val resolutionEngine: EpgResolutionEngine,
    private val preferencesRepository: PreferencesRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val programReminderManager: dagger.Lazy<ProgramReminderManager>? = null,
    private val channelDao: ChannelDao? = null
) : EpgSourceRepository {

    companion object {
        private const val TAG = "EpgSourceRepo"
        private const val MAX_EPG_RAW_SIZE_BYTES = NetworkTimeoutConfig.EPG_MAX_RAW_SIZE_BYTES
        private const val CHANNEL_BATCH_SIZE = 2_000
        private const val PROGRAMME_BATCH_SIZE = 5_000
        private const val MAX_SYNTHESIZED_CHANNELS = 100_000
        private const val SWAP_CHANNEL_CHUNK = 100
        private const val SWAP_CHUNKS_PER_TRANSACTION = 3
        private const val SWAP_DELETE_CHUNK_ROWS = 5_000
        private const val ORPHAN_SOURCE_GRACE_MS = 10L * 60L * 1000L
        private const val MIN_REFRESH_INTERVAL_MS = 5L * 60L * 1000L // 5 minutes
        private const val LIMIT_ERROR_SUFFIX = "exceeded safety limit"
        internal const val EMPTY_SOURCE_ERROR = "No programmes in guide; kept previous data"
        internal const val PAST_SOURCE_ERROR = "Guide has only past programmes; kept previous data"
        internal const val INTERRUPTED_DOWNLOAD_ERROR = "Guide download was interrupted by the server"

        /** True when [error] or any cause is an HTTP/2 stream reset (e.g. "stream was reset: CANCEL"). */
        internal fun isStreamReset(error: Throwable?): Boolean =
            generateSequence(error) { it.cause }.take(8).any {
                it is okhttp3.internal.http2.StreamResetException
            }
    }

    private val sourceRefreshMutexes = KeyedMutexRegistry<Long>()

    /**
     * Sources whose last import left programmes out, with the providers whose channels it kept.
     * In memory only: it matters just while the refresh rate limit lasts.
     */
    private val cutImports = ConcurrentHashMap<Long, Set<Long>>()

    internal var importUnwantedBudget = GuideImportFilter.UNWANTED_PROGRAMME_BUDGET

    /** Outlives the guide picker: fetching the programmes of a pinned channel takes a while. */
    internal var pinFetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val pinnedProgrammeFetches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun observePinnedProgrammeFetches(): Flow<Unit> = pinnedProgrammeFetches

    // Dedicated client for EPG downloads: longer read timeout for large/slow feeds,
    // and no automatic Accept-Encoding: gzip (we inspect XMLTV compression magic manually).
    private val epgHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            // Guide files can be hundreds of MB: keep them out of the shared HTTP disk cache (NET-07).
            .cache(null)
            .readTimeout(NetworkTimeoutConfig.EPG_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    // Fallback for servers/CDNs that reset HTTP/2 streams on large downloads; same config, HTTP/1.1 only.
    private val epgHttp1Client: OkHttpClient by lazy {
        epgHttpClient.newBuilder()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .build()
    }

    // ── EPG Source CRUD ────────────────────────────────────────────

    override fun getAllSources(): Flow<List<EpgSource>> =
        epgSourceDao.getAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getSourceById(id: Long): EpgSource? =
        epgSourceDao.getById(id)?.toDomain()

    override suspend fun addSource(
        name: String,
        url: String,
        timezonePolicy: XmltvTimezonePolicy,
        timezoneId: String?,
        origin: EpgSourceOrigin
    ): Result<EpgSource> {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return Result.error("URL cannot be empty")
        val trimmedUrl = ProviderUrlProtocolResolver.resolve(trimmed)
        val validationError = UrlSecurityPolicy.validateOptionalEpgUrl(trimmedUrl)
        if (validationError != null) return Result.error(validationError)

        val existing = epgSourceDao.getByUrl(trimmedUrl)
        if (existing != null) return Result.error("A source with this URL already exists")
        val normalizedTimezone = validateXmltvTimezonePolicy(timezonePolicy, timezoneId)
        if (normalizedTimezone is Result.Error) return normalizedTimezone
        val normalizedTimezoneId = (normalizedTimezone as Result.Success).data

        val trimmedName = name.trim().takeIf { it.isNotEmpty() } ?: "EPG Source"
        val now = System.currentTimeMillis()
        val entity = EpgSourceEntity(
            name = trimmedName,
            url = trimmedUrl,
            timezonePolicy = timezonePolicy,
            timezoneId = normalizedTimezoneId,
            createdAt = now,
            updatedAt = now,
            origin = origin
        )
        val id = epgSourceDao.insert(entity)
        return Result.success(entity.copy(id = id).toDomain())
    }

    override suspend fun updateSource(source: EpgSource): Result<Unit> {
        val trimmed = source.url.trim()
        val trimmedUrl = if (trimmed.isBlank()) trimmed else ProviderUrlProtocolResolver.resolve(trimmed)
        val validationError = UrlSecurityPolicy.validateOptionalEpgUrl(trimmedUrl)
        if (validationError != null) return Result.error(validationError)

        val existing = epgSourceDao.getById(source.id) ?: return Result.error("Source not found")
        val normalizedTimezone = validateXmltvTimezonePolicy(source.timezonePolicy, source.timezoneId)
        if (normalizedTimezone is Result.Error) return normalizedTimezone
        val normalizedTimezoneId = (normalizedTimezone as Result.Success).data
        // The parsed guide depends on the URL and timezone settings, but HTTP validators and the
        // refresh rate limit do not. Drop them so the next refresh downloads and re-parses.
        val parseInputsChanged = trimmedUrl != existing.url ||
            source.timezonePolicy != existing.timezonePolicy ||
            normalizedTimezoneId != existing.timezoneId
        val updated = existing.copy(
            name = source.name.trim().takeIf { it.isNotEmpty() } ?: existing.name,
            url = trimmedUrl,
            enabled = source.enabled,
            priority = source.priority,
            timezonePolicy = source.timezonePolicy,
            timezoneId = normalizedTimezoneId,
            updatedAt = System.currentTimeMillis()
        )
        epgSourceDao.update(
            if (parseInputsChanged) {
                updated.copy(etag = null, lastModifiedHeader = null, lastRefreshAt = 0L)
            } else {
                updated
            }
        )
        return Result.success(Unit)
    }

    override suspend fun deleteSource(id: Long) {
        // Hold the refresh lock so a running refresh cannot re-insert rows or swap staging rows
        // into a source that is being deleted. A refresh holds this lock for its whole run, so
        // deletion waits for it. Deletes stay in bounded chunks (not one transaction) because a
        // guide can hold millions of programmes; every chunk is idempotent and the source row goes
        // last, so an interrupted delete is simply retried.
        val affectedProviderIds = sourceRefreshMutexes.withLock(id) {
            val providerIds = providerEpgSourceDao.getProviderIdsForSourceSync(id)
            // The staging rows (-id) of an interrupted refresh go with it so they cannot leak.
            deleteSourceRows(id)
            deleteSourceRows(-id)
            providerIds
        }
        // Registry removes only idle entries, so this cannot drop a mutex someone holds or awaits.
        sourceRefreshMutexes.forget(id)
        resolveAffectedProviders(affectedProviderIds)
    }

    /**
     * Removes PLAYLIST-origin sources that no provider references any more, and staging rows
     * (negative ids) left behind by a refresh that died. Each source is cleaned under its refresh
     * lock, so a refresh that is running right now is never disturbed (it holds the lock for the
     * whole download/parse/swap). Fresh sources get a grace period: `addSource` and
     * `assignSourceToProvider` are two steps and must not be separated by this cleanup.
     */
    override suspend fun cleanupOrphanedSources(): Int {
        var removed = 0
        val createdBefore = System.currentTimeMillis() - ORPHAN_SOURCE_GRACE_MS
        for (id in epgSourceDao.getUnreferencedPlaylistSourceIds(createdBefore)) {
            // A source that is refreshing right now is skipped, not waited for; the next pass gets it.
            val deleted = sourceRefreshMutexes.tryWithLock(id) {
                // Re-check under the lock: an assignment may have appeared meanwhile.
                if (epgSourceDao.countUnreferencedPlaylistSource(id, createdBefore) > 0) {
                    deleteSourceRows(id)
                    deleteSourceRows(-id)
                    true
                } else {
                    false
                }
            }
            if (deleted == true) removed++
            sourceRefreshMutexes.forget(id)
        }
        for (stagingId in epgSourceDao.getStagingSourceIds()) {
            // A live refresh holds this lock for its whole run, so holding it here means any staging
            // row still present is a crash leftover; a held lock means "in use": skip it.
            val deleted = sourceRefreshMutexes.tryWithLock(-stagingId) {
                deleteSourceRows(stagingId)
                true
            }
            if (deleted == true) removed++
        }
        return removed
    }

    /** Deletes every channel and programme of [sourceId] in bounded statements, then the source row. */
    private suspend fun deleteSourceRows(sourceId: Long) {
        while (epgProgrammeDao.deleteBySourceChunk(sourceId, SWAP_DELETE_CHUNK_ROWS) >= SWAP_DELETE_CHUNK_ROWS) {
            yield()
        }
        while (epgChannelDao.deleteBySourceChunk(sourceId, SWAP_DELETE_CHUNK_ROWS) >= SWAP_DELETE_CHUNK_ROWS) {
            yield()
        }
        if (sourceId > 0L) {
            channelEpgMappingDao.deletePinsForSource(sourceId)
            channelEpgMappingDao.forgetDormantPinsForSource(sourceId)
        }
        epgSourceDao.delete(sourceId)
    }

    /**
     * Publishes a fully staged guide (rows under [stagingId]) as [sourceId]. Parsing already wrote
     * the staging rows in short batches, so this only moves rows, one short transaction per group
     * of channels: each deletes those channels' live rows and moves their staged rows, so a reader
     * sees every channel either fully old or fully new, never empty. If the process dies part way,
     * the unswapped channels keep their old guide, the swapped ones have the new one, and whatever
     * is left under [stagingId] is removed by [cleanupOrphanedSources]. Channels the new feed no
     * longer lists are removed last.
     *
     * A feed that is not [complete] may stop part way through a channel's schedule, so it only
     * replaces the live programmes inside the time range it covers and removes no channel.
     */
    private suspend fun swapStagedSource(stagingId: Long, sourceId: Long, complete: Boolean = true) {
        val stagedIds = LinkedHashSet<String>().apply {
            addAll(epgProgrammeDao.getChannelIdsForSource(stagingId))
            addAll(epgChannelDao.getChannelIdsForSource(stagingId))
        }
        val previousIds = LinkedHashSet<String>().apply {
            addAll(epgProgrammeDao.getChannelIdsForSource(sourceId))
            addAll(epgChannelDao.getChannelIdsForSource(sourceId))
        }
        stagedIds.chunked(SWAP_CHANNEL_CHUNK).chunked(SWAP_CHUNKS_PER_TRANSACTION).forEach { group ->
            transactionRunner.inTransaction {
                group.forEach { ids ->
                    if (complete) {
                        epgProgrammeDao.deleteForChannels(sourceId, ids)
                    } else {
                        epgProgrammeDao.getChannelSpans(stagingId, ids).orEmpty().forEach { span ->
                            epgProgrammeDao.deleteForChannelOverlapping(sourceId, span.channelId, span.startTime, span.endTime)
                        }
                    }
                    epgChannelDao.deleteForChannels(sourceId, ids)
                    epgProgrammeDao.moveChannelsToSource(stagingId, sourceId, ids)
                    epgChannelDao.moveChannelsToSource(stagingId, sourceId, ids)
                }
            }
            yield()
        }
        // A truncated download must not delete the guide of channels it never reached.
        if (complete) previousIds.filterNot(stagedIds::contains).chunked(SWAP_CHANNEL_CHUNK).forEach { ids ->
            transactionRunner.inTransaction {
                epgProgrammeDao.deleteForChannels(sourceId, ids)
                epgChannelDao.deleteForChannels(sourceId, ids)
            }
            yield()
        }
        epgSourceDao.delete(stagingId)
    }

    override suspend fun setSourceEnabled(id: Long, enabled: Boolean) {
        epgSourceDao.setEnabled(id, enabled)
        resolveAffectedProviders(providerEpgSourceDao.getProviderIdsForSourceSync(id))
    }

    override suspend fun getProviderIdsForSource(sourceId: Long): List<Long> =
        providerEpgSourceDao.getProviderIdsForSourceSync(sourceId)

    // ── Provider ↔ Source assignment ───────────────────────────────

    override fun getAssignmentsForProvider(providerId: Long): Flow<List<ProviderEpgSourceAssignment>> =
        providerEpgSourceDao.getForProvider(providerId)
            .map { entities -> entities.map { it.toDomain() } }

    override suspend fun assignSourceToProvider(
        providerId: Long,
        epgSourceId: Long,
        priority: Int
    ): Result<Unit> {
        val source = epgSourceDao.getById(epgSourceId) ?: return Result.error("Source not found")
        providerEpgSourceDao.insert(
            ProviderEpgSourceEntity(
                providerId = providerId,
                epgSourceId = source.id,
                priority = priority
            )
        )
        resolveProviderUsingPreferences(providerId)
        return Result.success(Unit)
    }

    override suspend fun unassignSourceFromProvider(providerId: Long, epgSourceId: Long) {
        providerEpgSourceDao.delete(providerId, epgSourceId)
        resolveProviderUsingPreferences(providerId)
    }

    override suspend fun updateAssignmentPriority(providerId: Long, epgSourceId: Long, priority: Int) {
        val assignments = providerEpgSourceDao.getForProviderSync(providerId)
        val target = assignments.find { it.epgSourceId == epgSourceId } ?: return
        providerEpgSourceDao.update(target.copy(priority = priority))
        resolveProviderUsingPreferences(providerId)
    }

    override suspend fun swapAssignmentPriorities(
        providerId: Long,
        epgSourceId1: Long,
        newPriority1: Int,
        epgSourceId2: Long,
        newPriority2: Int
    ) {
        val assignments = providerEpgSourceDao.getForProviderSync(providerId)
        val target1 = assignments.find { it.epgSourceId == epgSourceId1 } ?: return
        val target2 = assignments.find { it.epgSourceId == epgSourceId2 } ?: return
        providerEpgSourceDao.swapPriorities(
            target1.copy(priority = newPriority1),
            target2.copy(priority = newPriority2)
        )
        resolveProviderUsingPreferences(providerId)
    }

    // ── Refresh / Ingestion ────────────────────────────────────────

    override suspend fun refreshSource(sourceId: Long): Result<Unit> =
        refreshSourceInternal(sourceId, resolveAffectedProviders = true)

    private suspend fun refreshSourceInternal(
        sourceId: Long,
        resolveAffectedProviders: Boolean,
        missingChannelId: String? = null
    ): Result<Unit> {
        val first = refreshSourceOnce(sourceId, resolveAffectedProviders, forceHttp1 = false, missingChannelId)
        if (first is Result.Error && isStreamReset(first.exception)) {
            Log.w(TAG, "Source $sourceId download was reset over HTTP/2; retrying once over HTTP/1.1")
            return refreshSourceOnce(sourceId, resolveAffectedProviders, forceHttp1 = true, missingChannelId)
        }
        return first
    }

    private suspend fun refreshSourceOnce(
        sourceId: Long,
        resolveAffectedProviders: Boolean,
        forceHttp1: Boolean,
        /** A pinned guide channel with nothing stored: refresh for it, whatever the rate limit says. */
        missingChannelId: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        sourceRefreshMutexes.withLock(sourceId) {
            val source = epgSourceDao.getById(sourceId)
                ?: return@withLock Result.error("Source not found")

            val now = System.currentTimeMillis()

            // Rate-limit: skip if last successful refresh was less than 5 minutes ago
            if (missingChannelId != null) {
                // An earlier refresh may have stored it while this one waited for the lock.
                if (epgProgrammeDao.countUpcomingForChannel(sourceId, missingChannelId, now) > 0) {
                    return@withLock Result.success(Unit)
                }
            } else if (shouldRateLimitEpgRefresh(source.lastRefreshAt, now, MIN_REFRESH_INTERVAL_MS) &&
                !lacksProviderOfCutImport(sourceId)
            ) {
                Log.d(TAG, "Skipping refresh for source $sourceId: last refresh was ${(now - source.lastRefreshAt) / 1000}s ago")
                return@withLock Result.success(Unit)
            }

            try {

                var responseEtag: String? = null
                var responseLastModified: String? = null

                val rawInputStream: java.io.InputStream = if (source.url.startsWith("content://")) {
                    context.contentResolver.openInputStream(Uri.parse(source.url))
                        ?: run {
                            val err = "Cannot open local file"
                            epgSourceDao.updateRefreshError(sourceId, err)
                            return@withLock Result.error(err)
                        }
                } else {
                    // Let OkHttp negotiate/decompress standard gzip responses. We still
                    // inspect the payload bytes later so download URLs that return raw
                    // gzip data without transparent decompression continue to work.
                    val requestProfile = HttpRequestProfile(ownerTag = "epg-source:$sourceId")
                    val request = Request.Builder()
                        .url(source.url)
                        // Preserve the actual wire representation so the smaller raw-byte
                        // ceiling is enforced before our own gzip detection/decompression.
                        .header("Accept-Encoding", "identity")
                        .apply {
                            // An import cut off by a limit must be downloaded again, not answered with 304.
                            if (source.lastError?.contains(LIMIT_ERROR_SUFFIX) != true) {
                                source.etag?.let { header("If-None-Match", it) }
                                source.lastModifiedHeader?.let { header("If-Modified-Since", it) }
                            }
                        }
                        .build()
                        .withRequestProfile(requestProfile)
                    val client = if (forceHttp1) epgHttp1Client else epgHttpClient
                    val ownedResponse = client.newCall(request).openCancellableResponse()
                    val response = ownedResponse.response

                    if (response.code == 304) {
                        ownedResponse.close()
                        val now = System.currentTimeMillis()
                        epgSourceDao.updateRefreshSuccess(sourceId, now)
                        if (resolveAffectedProviders) {
                            resolveAffectedProviders(providerEpgSourceDao.getProviderIdsForSourceSync(sourceId))
                        }
                        return@withLock Result.success(Unit)
                    }

                    if (!response.isSuccessful) {
                        Log.w(
                            TAG,
                            "EPG request failed for source $sourceId (${response.request.safeRequestIdentitySummary(requestProfile)}): HTTP ${response.code}"
                        )
                        val err = "HTTP ${response.code}"
                        ownedResponse.close()
                        epgSourceDao.updateRefreshError(sourceId, err)
                        return@withLock Result.error("Failed to download EPG: $err")
                    }

                    val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (contentLength > MAX_EPG_RAW_SIZE_BYTES) {
                        ownedResponse.close()
                        val exception = XmltvLimitExceeded(XmltvLimitKind.RAW_BYTES, MAX_EPG_RAW_SIZE_BYTES)
                        val err = xmltvLimitMessage(exception)
                        epgSourceDao.updateRefreshError(sourceId, err)
                        return@withLock Result.error(err, exception)
                    }

                    val bodyStream = response.body?.byteStream() ?: run {
                        ownedResponse.close()
                        epgSourceDao.updateRefreshError(sourceId, "Empty response")
                        return@withLock Result.error("Empty EPG response")
                    }
                    responseEtag = response.header("ETag")
                    responseLastModified = response.header("Last-Modified")
                    object : FilterInputStream(bodyStream) {
                        override fun close() {
                            try {
                                super.close()
                            } finally {
                                ownedResponse.close()
                            }
                        }
                    }
                }

                val channelBatch = ArrayList<EpgChannelEntity>(CHANNEL_BATCH_SIZE)
                val programmeBatch = ArrayList<EpgProgrammeEntity>(PROGRAMME_BATCH_SIZE)
                var channelCount = 0
                var programmeCount = 0
                var newestProgrammeEnd = 0L
                // Programmes may reference ids without a <channel> element. Record them so the
                // exact-ID matcher (which indexes epg_channels) can still map those channels.
                val declaredChannelIds = HashSet<String>()
                val undeclaredProgrammeChannelIds = LinkedHashSet<String>()

                // Stage new data under a negative source ID to avoid clobbering
                // live data during download/parse. Swap atomically on success.
                val stagingId = -sourceId
                val sourceTimezoneId = source.parserTimezoneId()
                prepareStagingSource(source, stagingId)

                val filteredProviderIds = HashSet<Long>()
                val importFilter = buildImportFilter(sourceId, filteredProviderIds)
                val parserLimits = XmltvIngestionLimits().let { limits ->
                    // The programme limit stays what it was for the channels in use.
                    if (importFilter == null) limits
                    else limits.copy(maxProgrammes = limits.maxProgrammes + importFilter.unwantedBudget)
                }
                var programmeLimitHit: XmltvLimitExceeded? = null
                var parseResult: XmltvParseResult? = null
                var partialByLimit = false
                rawInputStream.use { raw ->
                    openLimitedXmltvInput(raw, source.url, xmltvParser).use { decompressed ->
                      try {
                        parseResult = xmltvParser.parseStreamingWithChannels(
                            inputStream = decompressed,
                            timezoneId = sourceTimezoneId,
                            limits = parserLimits,
                            keepProgramme = importFilter?.let { filter ->
                                { channelId: String ->
                                    // A channel without <channel> element stays pickable even if all
                                    // its programmes are left out.
                                    if (channelId !in declaredChannelIds &&
                                        undeclaredProgrammeChannelIds.size < MAX_SYNTHESIZED_CHANNELS
                                    ) {
                                        undeclaredProgrammeChannelIds += channelId
                                    }
                                    filter.keep(channelId)
                                }
                            },
                            onChannel = { xmltvChannel ->
                                importFilter?.onChannel(xmltvChannel.id, xmltvChannel.displayName, xmltvChannel.displayNames)
                                declaredChannelIds += xmltvChannel.id
                                undeclaredProgrammeChannelIds -= xmltvChannel.id
                                channelBatch.add(
                                    EpgChannelEntity(
                                        epgSourceId = stagingId,
                                        xmltvChannelId = xmltvChannel.id,
                                        displayName = xmltvChannel.displayName,
                                        normalizedName = EpgNameNormalizer.storedKeys(
                                            xmltvChannel.displayName,
                                            xmltvChannel.displayNames
                                        ),
                                        iconUrl = xmltvChannel.iconUrl
                                    )
                                )
                                channelCount++
                                if (channelBatch.size >= CHANNEL_BATCH_SIZE) {
                                    val rows = channelBatch.toList()
                                    channelBatch.clear()
                                    transactionRunner.inTransaction { epgChannelDao.insertAll(rows) }
                                }
                            },
                            onProgramme = { programme ->
                                if (programme.channelId !in declaredChannelIds &&
                                    undeclaredProgrammeChannelIds.size < MAX_SYNTHESIZED_CHANNELS
                                ) {
                                    undeclaredProgrammeChannelIds += programme.channelId
                                }
                                programmeBatch.add(
                                    EpgProgrammeEntity(
                                        epgSourceId = stagingId,
                                        xmltvChannelId = programme.channelId,
                                        startTime = programme.startTime,
                                        endTime = programme.endTime,
                                        title = programme.title,
                                        subtitle = programme.subtitle,
                                        description = programme.description,
                                        category = programme.category,
                                        lang = programme.lang,
                                        rating = programme.rating,
                                        imageUrl = programme.imageUrl,
                                        episodeInfo = programme.episodeInfo
                                    )
                                )
                                programmeCount++
                                newestProgrammeEnd = maxOf(newestProgrammeEnd, programme.endTime)
                                if (programmeBatch.size >= PROGRAMME_BATCH_SIZE) {
                                    val rows = programmeBatch.toList()
                                    programmeBatch.clear()
                                    transactionRunner.inTransaction { epgProgrammeDao.insertAll(rows) }
                                }
                            }
                        )
                      } catch (e: XmltvLimitExceeded) {
                        // Too many programmes: keep what is already staged instead of discarding the
                        // whole guide. Other limits (bytes, channels, fields) still fail the refresh.
                        if (e.kind != XmltvLimitKind.PROGRAMMES || programmeCount == 0) throw e
                        Log.w(TAG, "Source $sourceId hit the programme limit after $programmeCount programmes; keeping the partial guide")
                        programmeLimitHit = e
                        partialByLimit = true
                      }
                    }
                }

                // Flush remaining staging batches
                // One transaction for the trailing channel rows, synthesized channels and trailing
                // programmes: a single invalidation instead of one per statement.
                if (channelBatch.isNotEmpty() || undeclaredProgrammeChannelIds.isNotEmpty() || programmeBatch.isNotEmpty()) {
                    transactionRunner.inTransaction {
                        if (channelBatch.isNotEmpty()) {
                            epgChannelDao.insertAll(channelBatch.toList())
                        }
                        undeclaredProgrammeChannelIds.chunked(CHANNEL_BATCH_SIZE).forEach { ids ->
                            epgChannelDao.insertAll(
                                ids.map { id ->
                                    EpgChannelEntity(
                                        epgSourceId = stagingId,
                                        xmltvChannelId = id,
                                        displayName = id,
                                        normalizedName = EpgNameNormalizer.normalize(id),
                                        iconUrl = null
                                    )
                                }
                            )
                        }
                        if (programmeBatch.isNotEmpty()) {
                            epgProgrammeDao.insertAll(programmeBatch.toList())
                        }
                    }
                }

                // A stale cached file must not replace a guide that still reaches into the future.
                val finishedAt = System.currentTimeMillis()
                val rejection = when {
                    programmeCount == 0 -> EMPTY_SOURCE_ERROR
                    newestProgrammeEnd <= finishedAt &&
                        epgProgrammeDao.hasProgrammesEndingAfter(sourceId, finishedAt) -> PAST_SOURCE_ERROR
                    else -> null
                }
                if (rejection != null) {
                    // Keep the existing guide and do not store this response's ETag/Last-Modified:
                    // otherwise the next refresh would get a 304 and the empty state would stick.
                    Log.w(TAG, "Source $sourceId rejected ($programmeCount programmes, $channelCount channels): $rejection")
                    transactionRunner.inTransaction {
                        epgProgrammeDao.deleteBySource(stagingId)
                        epgChannelDao.deleteBySource(stagingId)
                        epgSourceDao.delete(stagingId)
                    }
                    epgSourceDao.updateRefreshError(sourceId, rejection)
                    return@withLock Result.error("Failed to refresh EPG source: $rejection")
                }

                // Publish the staged guide in short per-channel-chunk transactions (DB-07).
                val rootClosed = !partialByLimit && parseResult?.rootClosed == true
                if (!rootClosed) {
                    Log.w(TAG, "Source $sourceId ended before the closing </tv>; merging this partial import into the existing guide")
                }
                swapStagedSource(stagingId, sourceId, complete = rootClosed)

                epgSourceDao.updateRefreshSuccess(sourceId, System.currentTimeMillis())
                programmeLimitHit?.let { limit ->
                    // Partial success: the swap and last-success bookkeeping above stand; surface the
                    // truncation through the same status field used for refresh errors.
                    epgSourceDao.updateRefreshError(sourceId, xmltvLimitMessage(limit))
                }
                // Without validators the next refresh reads the file again: a cut-off download is
                // completed, and channels added or picked since then get their programmes.
                val partial = importFilter?.dropped == true || !rootClosed
                if (importFilter?.dropped == true) {
                    cutImports[sourceId] = filteredProviderIds
                } else {
                    cutImports.remove(sourceId)
                }
                epgSourceDao.updateConditionalHeaders(
                    sourceId,
                    responseEtag.takeUnless { partial },
                    responseLastModified.takeUnless { partial }
                )
                if (resolveAffectedProviders) {
                    resolveAffectedProviders(providerEpgSourceDao.getProviderIdsForSourceSync(sourceId))
                }
                Log.d(TAG, "Refreshed source $sourceId: $channelCount channels, $programmeCount programmes")
                Result.success(Unit)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "Failed to refresh source $sourceId", e)
                // Clean up any staged rows on failure
                val stagingId = -sourceId
                runSuspendCatching {
                    transactionRunner.inTransaction {
                        epgProgrammeDao.deleteBySource(stagingId)
                        epgChannelDao.deleteBySource(stagingId)
                        epgSourceDao.delete(stagingId)
                    }
                }
                val limitError = e as? XmltvLimitExceeded
                val interrupted = isStreamReset(e)
                val statusMessage = when {
                    limitError != null -> xmltvLimitMessage(limitError)
                    interrupted -> INTERRUPTED_DOWNLOAD_ERROR
                    else -> e.message ?: "Unknown error"
                }
                epgSourceDao.updateRefreshError(sourceId, statusMessage)
                if (limitError != null) {
                    Result.error(statusMessage, e)
                } else {
                    Result.error("Failed to refresh EPG source: ${if (interrupted) statusMessage else e.message}", e)
                }
            }
        }
    }

    private fun xmltvLimitMessage(error: XmltvLimitExceeded): String =
        "EPG ${error.kind.label} $LIMIT_ERROR_SUFFIX"

    /** True when a provider now uses [sourceId] whose channels its cut-down import did not look for. */
    private suspend fun lacksProviderOfCutImport(sourceId: Long): Boolean {
        val covered = cutImports[sourceId] ?: return false
        return providerEpgSourceDao.getProviderIdsForSourceSync(sourceId).any { it !in covered }
    }

    /**
     * Null (keep everything) while no provider with channels uses the source. The providers whose
     * channels the filter looks for are added to [filteredProviderIds].
     */
    private suspend fun buildImportFilter(sourceId: Long, filteredProviderIds: MutableSet<Long>): GuideImportFilter? {
        val channels = channelDao ?: return null
        val epgIds = HashSet<String>()
        val names = HashSet<String>()
        val pinnedIds = HashSet<String>()
        providerEpgSourceDao.getProviderIdsForSourceSync(sourceId).forEach { providerId ->
            channels.getGuideSyncEntriesByProvider(providerId).forEach { channel ->
                filteredProviderIds += providerId
                names += channel.name
                channel.epgChannelId?.let(epgIds::add)
            }
            channelEpgMappingDao.getForProvider(providerId).forEach { row ->
                row.storedPin()?.takeIf { it.epgSourceId == sourceId }?.xmltvChannelId?.let(pinnedIds::add)
            }
        }
        if (names.isEmpty()) return null
        return GuideImportFilter(epgIds, names, pinnedIds, importUnwantedBudget)
    }

    override suspend fun refreshAllForProvider(providerId: Long): Result<Unit> {
        val assignments = providerEpgSourceDao.getEnabledForProviderSync(providerId)
        val errors = mutableListOf<String>()
        // Keep the first underlying exception so the caller's retry logic can classify
        // transport failures (IOException etc.) instead of seeing a bare message.
        var firstFailure: Throwable? = null
        for (assignment in assignments) {
            val result = refreshSourceInternal(assignment.epgSourceId, resolveAffectedProviders = false)
            if (result is Result.Error) {
                errors.add("Source ${assignment.epgSourceId}: ${result.message}")
                if (firstFailure == null) firstFailure = result.exception
            }
        }
        return if (errors.isEmpty()) {
            Result.success(Unit)
        } else {
            Result.error("Some sources failed: ${errors.joinToString("; ")}", firstFailure)
        }
    }

    // ── Resolution ─────────────────────────────────────────────────

    override suspend fun resolveForProvider(
        providerId: Long,
        hiddenLiveCategoryIds: Set<Long>
    ): EpgResolutionSummary {
        val summary = resolutionEngine.resolveForProvider(providerId, hiddenLiveCategoryIds)
        // Every provider and external guide refresh converges here once the guide is final,
        // so move or dismiss reminders whose programme changed. Never fail the refresh for it.
        programReminderManager?.let { manager ->
            try {
                manager.get().reconcile(providerId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Reminder reconciliation failed for provider $providerId: ${e.message}")
            }
        }
        return summary
    }

    override suspend fun getResolutionSummary(providerId: Long): EpgResolutionSummary =
        resolutionEngine.getResolutionSummary(providerId)

    override suspend fun getChannelMapping(providerId: Long, channelId: Long): ChannelEpgMapping? =
        channelEpgMappingDao.getForChannel(providerId, channelId)?.toDomain()

    override suspend fun getChannelMappingConfidences(
        providerId: Long,
        channelIds: List<Long>,
    ): Map<Long, Float> {
        if (channelIds.isEmpty()) return emptyMap()
        return channelIds.distinct().chunked(500)
            .flatMap { chunk -> channelEpgMappingDao.getForChannels(providerId, chunk) }
            .associate { mapping -> mapping.providerChannelId to mapping.confidence }
    }

    override suspend fun getOverrideCandidates(
        providerId: Long,
        query: String,
        limit: Int
    ): List<EpgOverrideCandidate> {
        val assignments = providerEpgSourceDao.getEnabledForProviderSync(providerId)
        if (assignments.isEmpty()) return emptyList()

        val sourceNamesById = epgSourceDao.getAllSync().associate { it.id to it.name }
        val trimmedQuery = query.trim()

        // Blank query fetches all (up to limit per source)
        val patterns = if (trimmedQuery.isBlank()) GuideTextPatterns("*", null) else guideTextPatterns(trimmedQuery)

        val candidatesBySource = assignments.map { assignment ->
            val sourceName = sourceNamesById[assignment.epgSourceId].orEmpty()
            epgChannelDao.searchBySource(assignment.epgSourceId, patterns.pattern, patterns.foldedPattern, limit)
                .map { candidate ->
                    EpgOverrideCandidate(
                        epgSourceId = assignment.epgSourceId,
                        epgSourceName = sourceName,
                        xmltvChannelId = candidate.xmltvChannelId,
                        displayName = candidate.displayName,
                        iconUrl = candidate.iconUrl
                    )
                }
        }
        // The sources take turns, so one large source cannot fill the whole list and hide the others.
        return (0 until limit).asSequence()
            .flatMap { index -> candidatesBySource.asSequence().mapNotNull { it.getOrNull(index) } }
            .take(limit)
            .toList()
            .sortedWith(compareBy<EpgOverrideCandidate>({ it.epgSourceName.lowercase() }, { it.displayName.lowercase() }, { it.xmltvChannelId.lowercase() }))
    }

    override suspend fun applyManualOverride(
        providerId: Long,
        channelId: Long,
        epgSourceId: Long,
        xmltvChannelId: String
    ): Result<Unit> {
        val assignment = providerEpgSourceDao.getEnabledForProviderSync(providerId)
            .firstOrNull { it.epgSourceId == epgSourceId }
            ?: return Result.error("Assign and enable this EPG source before using it as an override")

        val candidate = epgChannelDao.getBySourceAndChannelId(assignment.epgSourceId, xmltvChannelId)
            ?: return Result.error("Selected XMLTV channel was not found in the assigned source")

        val existing = channelEpgMappingDao.getForChannel(providerId, channelId)
        channelEpgMappingDao.upsert(
            ChannelEpgMappingEntity(
                id = existing?.id ?: 0,
                providerChannelId = channelId,
                providerId = providerId,
                sourceType = EpgSourceType.EXTERNAL.name,
                epgSourceId = assignment.epgSourceId,
                xmltvChannelId = candidate.xmltvChannelId,
                matchType = EpgMatchType.MANUAL.name,
                confidence = 1.0f,
                source = pinSource(channelDao?.getById(channelId)?.streamId ?: 0L),
                isManualOverride = true,
                updatedAt = System.currentTimeMillis()
            )
        )
        // A large guide is stored only partly for channels nothing used so far: fetch this one now.
        pinFetchScope.launch {
            runSuspendCatching {
                val now = System.currentTimeMillis()
                if (epgProgrammeDao.countUpcomingForChannel(epgSourceId, candidate.xmltvChannelId, now) == 0) {
                    val fetched = refreshSourceInternal(
                        epgSourceId,
                        resolveAffectedProviders = true,
                        missingChannelId = candidate.xmltvChannelId
                    )
                    if (fetched is Result.Success) pinnedProgrammeFetches.tryEmit(Unit)
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun clearManualOverride(providerId: Long, channelId: Long): Result<Unit> {
        val existing = channelEpgMappingDao.getForChannel(providerId, channelId)
            ?: return Result.success(Unit)
        if (!existing.isManualOverride) {
            return Result.success(Unit)
        }
        // Delete the pinned row so the next resolution pass can auto-assign via ID/name match.
        channelEpgMappingDao.deleteForChannel(providerId, channelId)
        resolveProviderUsingPreferences(providerId)
        return Result.success(Unit)
    }

    // ── Resolved query ─────────────────────────────────────────────

    override suspend fun getResolvedProgramsForChannels(
        providerId: Long,
        channelIds: List<Long>,
        startTime: Long,
        endTime: Long
    ): Map<String, List<Program>> =
        resolutionEngine.getResolvedProgrammes(providerId, channelIds, startTime, endTime)

    override suspend fun searchResolvedPrograms(
        providerId: Long,
        query: String,
        startTime: Long,
        endTime: Long,
        channelIds: List<Long>?,
        limit: Int
    ): Map<Long, List<Program>> =
        resolutionEngine.searchResolvedProgrammes(providerId, query, startTime, endTime, channelIds, limit)

    private suspend fun resolveAffectedProviders(providerIds: Iterable<Long>) {
        providerIds
            .asSequence()
            .filter { it > 0L }
            .distinct()
            .forEach { providerId ->
                resolveProviderUsingPreferences(providerId)
            }
    }

    private suspend fun resolveProviderUsingPreferences(providerId: Long) {
        val hiddenLiveCategoryIds = preferencesRepository
            .getHiddenCategoryIds(providerId, ContentType.LIVE)
            .first()
        resolveForProvider(providerId, hiddenLiveCategoryIds)
    }

    private suspend fun prepareStagingSource(source: EpgSourceEntity, stagingId: Long) {
        val now = System.currentTimeMillis()
        transactionRunner.inTransaction {
            epgProgrammeDao.deleteBySource(stagingId)
            epgChannelDao.deleteBySource(stagingId)
            epgSourceDao.delete(stagingId)
            epgSourceDao.insert(
                EpgSourceEntity(
                    id = stagingId,
                    name = "${source.name} staging",
                    url = "streamvault://epg-source-staging/${source.id}",
                    enabled = false,
                    priority = Int.MAX_VALUE,
                    timezonePolicy = source.timezonePolicy,
                    timezoneId = source.timezoneId,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
    }

    private fun EpgSourceEntity.parserTimezoneId(): String? = when (timezonePolicy) {
        // No zone chosen: times without an offset are read as UTC, as for provider and playlist
        // guides. Dropping them left common feeds with no guide at all.
        XmltvTimezonePolicy.REQUIRE_OFFSET,
        XmltvTimezonePolicy.UTC -> "UTC"
        XmltvTimezonePolicy.EXPLICIT_ZONE -> timezoneId
    }
}

internal fun validateXmltvTimezonePolicy(
    policy: XmltvTimezonePolicy,
    timezoneId: String?
): Result<String?> {
    val normalized = timezoneId?.trim()?.takeIf(String::isNotEmpty)
    return when (policy) {
        XmltvTimezonePolicy.REQUIRE_OFFSET,
        XmltvTimezonePolicy.UTC -> Result.success(null)
        XmltvTimezonePolicy.EXPLICIT_ZONE -> {
            if (normalized == null) {
                Result.error("Choose a timezone for offset-less XMLTV timestamps")
            } else {
                runCatching { java.time.ZoneId.of(normalized).id }
                    .fold(
                        onSuccess = Result.Companion::success,
                        onFailure = { Result.error("Invalid XMLTV timezone '$normalized'", it) }
                    )
            }
        }
    }
}
