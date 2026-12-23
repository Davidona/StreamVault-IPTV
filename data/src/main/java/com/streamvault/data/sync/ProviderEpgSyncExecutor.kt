package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.entity.ChannelGuideSyncEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.stalker.StalkerApiError
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerRequestCoordinator
import com.streamvault.data.remote.stalker.StalkerRequestDescriptor
import com.streamvault.data.remote.xtream.XtreamUrlFactory
import com.streamvault.data.repository.EpgNoMatchingIdsException
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.model.StalkerRequestPriority
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.streamvault.domain.sync.SyncMessageCode

/** Owns provider-neutral guide policy and the provider-specific XMLTV/native guide handoffs. */
internal class ProviderEpgSyncExecutor(
    private val preferencesRepository: PreferencesRepository,
    private val epgRepository: EpgRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val channelDao: ChannelDao,
    private val programDao: ProgramDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val stalkerPortalStateStore: StalkerPortalStateStore,
    private val stalkerRequestCoordinator: StalkerRequestCoordinator,
    private val createStalkerProvider: (Provider) -> StalkerProvider,
    private val xtreamSupport: SyncManagerXtreamSupport,
    private val progress: (Long, ((String) -> Unit)?, String) -> Unit,
    private val sanitizeThrowableMessage: (Throwable?) -> String
) {
    private val stalkerGuideWindowCursor = StalkerGuideWindowCursor()

    suspend fun syncXtreamProviderEpg(
        provider: Provider,
        metadata: SyncMetadata,
        now: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): ProviderGuideSyncResult = syncProviderEpg(provider, metadata, now, force, onProgress) { warnings ->
        var retryable = false
        if (fetchesProviderGuide(provider) &&
            (force || ContentCachePolicy.shouldRefresh(metadata.lastEpgSuccess, ContentCachePolicy.EPG_TTL_MILLIS, now))
        ) {
            try {
                progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_EPG))
                val xmltvUrl = provider.epgUrl.ifBlank {
                    XtreamUrlFactory.buildXmltvUrl(
                        provider.serverUrl.trimEnd('/'),
                        provider.username,
                        provider.password
                    )
                }
                UrlSecurityPolicy.validateXtreamEpgUrl(xmltvUrl)?.let { throw IllegalStateException(it) }
                xtreamSupport.retryTransient {
                    requireResult(epgRepository.refreshEpg(provider.id, xmltvUrl), "Failed to refresh EPG")
                }
                val epgCount = programDao.countByProvider(provider.id)
                syncMetadataRepository.updateMetadata(
                    metadata.copy(lastEpgSync = now, lastEpgSuccess = now, epgCount = epgCount)
                )
                if (epgCount == 0) warnings += syncMessage(SyncMessageCode.WARN_EPG_ZERO_PROGRAMS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "EPG sync failed (non-fatal): ${sanitizeThrowableMessage(e)}")
                retryable = isRetryableEpgException(e)
                // The reason reaches the guide job's lastError, which Settings shows.
                warnings += noMatchingIdsWarning(e)
                    ?: syncMessage(SyncMessageCode.WARN_EPG_XMLTV_FAILED, describeGuideFailure(e))
            }
        }
        retryable
    }

    suspend fun syncM3uProviderEpg(
        provider: Provider,
        metadata: SyncMetadata,
        now: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): ProviderGuideSyncResult = syncProviderEpg(provider, metadata, now, force, onProgress) { warnings ->
        var retryable = false
        val epgUrl = provider.epgUrl
        if (fetchesProviderGuide(provider) && epgUrl.isNotBlank() &&
            (force || ContentCachePolicy.shouldRefresh(metadata.lastEpgSuccess, ContentCachePolicy.EPG_TTL_MILLIS, now))
        ) {
            val validationError = UrlSecurityPolicy.validateOptionalEpgUrl(epgUrl)
            if (validationError != null) {
                warnings += syncMessage(SyncMessageCode.WARN_EPG_URL_INVALID, validationError)
            } else {
                try {
                    progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_EPG))
                    xtreamSupport.retryTransient {
                        requireResult(epgRepository.refreshEpg(provider.id, epgUrl), "Failed to refresh EPG")
                    }
                    syncMetadataRepository.updateMetadata(
                        metadata.copy(
                            lastEpgSync = now,
                            lastEpgSuccess = now,
                            epgCount = programDao.countByProvider(provider.id)
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "EPG sync failed (non-fatal): ${sanitizeThrowableMessage(e)}")
                    retryable = isRetryableEpgException(e)
                    warnings += noMatchingIdsWarning(e) ?: syncMessage(SyncMessageCode.WARN_EPG_SYNC_FAILED)
                }
            }
        }
        retryable
    }

    suspend fun syncStalkerProviderEpg(
        provider: Provider,
        metadata: SyncMetadata,
        now: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): ProviderGuideSyncResult = syncProviderEpg(provider, metadata, now, force, onProgress) { warnings ->
        var retryable = false
        if (fetchesProviderGuide(provider) &&
            (force || ContentCachePolicy.shouldRefresh(metadata.lastEpgSuccess, ContentCachePolicy.EPG_TTL_MILLIS, now))
        ) {
            // Older versions learned "unsupported" from transient failures. Re-probe so
            // those saved observations cannot permanently suppress guide recovery.
            val outcome = syncStalkerPreferredEpg(provider, now, onProgress)
            retryable = outcome.retryable
            warnings += outcome.warnings
        }
        retryable
    }

    private suspend fun syncStalkerPreferredEpg(
        provider: Provider,
        now: Long,
        onProgress: ((String) -> Unit)?
    ): StalkerGuideOutcome {
        val warnings = mutableListOf<String>()
        var retryable = false
        val currentEpgUrl = provider.epgUrl
        var shouldUseNativeGuide = currentEpgUrl.isBlank()

        if (currentEpgUrl.isNotBlank()) {
            val epgValidationError = UrlSecurityPolicy.validateOptionalEpgUrl(currentEpgUrl)
            if (epgValidationError != null) {
                Log.w(TAG, "Portal XMLTV URL invalid for provider ${provider.id}: $epgValidationError")
                warnings.add(syncMessage(SyncMessageCode.WARN_PORTAL_XMLTV_INVALID))
                shouldUseNativeGuide = true
            } else {
                try {
                    progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_EPG))
                    xtreamSupport.retryTransient {
                        requireResult(epgRepository.refreshEpg(provider.id, currentEpgUrl), "Failed to refresh EPG")
                    }
                    val epgCount = programDao.countByProvider(provider.id)
                    if (epgCount > 0) {
                        transactionRunner.inTransaction {
                            syncMetadataRepository.updateMetadata(
                                (syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)).copy(
                                    lastEpgSync = now,
                                    lastEpgSuccess = now,
                                    epgCount = epgCount
                                )
                            )
                        }
                    } else {
                        warnings.add(syncMessage(SyncMessageCode.WARN_PORTAL_XMLTV_ZERO))
                        shouldUseNativeGuide = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Portal XMLTV sync failed for provider ${provider.id}: ${sanitizeThrowableMessage(e)}")
                    retryable = isRetryableEpgException(e)
                    warnings.add(
                        syncMessage(SyncMessageCode.WARN_PORTAL_XMLTV_FAILED, describeGuideFailure(e))
                    )
                    shouldUseNativeGuide = true
                }
            }
        }

        if (shouldUseNativeGuide) {
            val native = syncStalkerPortalEpg(
                provider = provider,
                now = now,
                onProgress = onProgress
            )
            warnings += native.warnings
            retryable = retryable || native.retryable
        }

        return StalkerGuideOutcome(warnings, retryable)
    }

    private suspend fun syncStalkerPortalEpg(
        provider: Provider,
        now: Long,
        onProgress: ((String) -> Unit)?
    ): StalkerGuideOutcome {
        val channels = channelDao.getGuideSyncEntriesByProvider(provider.id)
        if (channels.isEmpty()) return StalkerGuideOutcome()

        // Channels sharing a guide id (SD and HD) are one request that keeps every channel's alias.
        val guideRequests = channels
            .mapNotNull(::toStalkerGuideRequest)
            .groupBy(StalkerGuideRequest::channelKey)
            .values
            .map { sharing ->
                sharing.first().copy(aliases = sharing.flatMapTo(linkedSetOf()) { it.aliases })
            }
        if (guideRequests.isEmpty()) {
            return StalkerGuideOutcome(listOf(syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_NO_CHANNEL_IDS)))
        }

        val previousProgramCount = programDao.countByProvider(provider.id)
        val api = createStalkerProvider(provider)
        val aliasToChannelKey = buildMap {
            guideRequests.forEach { request ->
                request.aliases.forEach { alias -> putIfAbsent(alias, request.channelKey) }
            }
        }
        val failedChannels = mutableListOf<String>()
        val insertBuffer = ArrayList<com.streamvault.data.local.entity.ProgramEntity>(STALKER_GUIDE_PROGRAM_BATCH_SIZE)
        // Per replaced channel, the earliest start imported so far: everything ending after it is gone.
        val replacedFrom = LinkedHashMap<String, Long>()
        val bulkCoveredChannelKeys = linkedSetOf<String>()
        // The portal may send the same guide once per channel sharing a key; keep one of them.
        val bulkSourceByChannelKey = HashMap<String, String>()
        var importedProgramCount = 0
        var providerRateLimited = false
        var bulkGuideFailed = false
        var bulkEpgReturnedEmpty = false

        suspend fun flushPrograms() {
            if (insertBuffer.isEmpty()) return
            val chunk = insertBuffer.toList()
            insertBuffer.clear()
            transactionRunner.inTransaction {
                // The portal sends only the coming hours, so programmes that ended before the new
                // data starts are kept as history for catch-up.
                chunk
                    .groupBy { it.channelId }
                    .forEach { (channelId, rows) ->
                        val from = rows.minOf { it.startTime }
                        val previousFrom = replacedFrom[channelId] ?: Long.MAX_VALUE
                        if (from < previousFrom) {
                            // Bounded above so a later batch never deletes what an earlier one inserted.
                            programDao.deleteForChannelEndingWithin(provider.id, channelId, from, previousFrom)
                            replacedFrom[channelId] = from
                        }
                    }
                programDao.insertAll(chunk)
                importedProgramCount += chunk.size
            }
        }

        runSuspendCatching {
            stalkerRequestCoordinator.execute(
                providerId = provider.id,
                priority = StalkerRequestPriority.EPG,
                descriptor = StalkerRequestDescriptor(
                    contentType = "EPG",
                    action = "BULK_GUIDE"
                )
            ) {
                api.streamBulkEpg(periodHours = 6) { program ->
                    val resolvedChannelKey = aliasToChannelKey[program.channelId] ?: return@streamBulkEpg
                    if (program.endTime <= program.startTime) return@streamBulkEpg
                    val source = bulkSourceByChannelKey.getOrPut(resolvedChannelKey) { program.channelId }
                    if (source != program.channelId) return@streamBulkEpg
                    bulkCoveredChannelKeys += resolvedChannelKey
                    insertBuffer += program.copy(
                        providerId = provider.id,
                        channelId = resolvedChannelKey
                    ).toEntity()
                    if (insertBuffer.size >= STALKER_GUIDE_PROGRAM_BATCH_SIZE) flushPrograms()
                }
            }.let { result ->
                if (result is Result.Error) {
                    throw result.exception ?: IllegalStateException(result.message)
                }
                if (result is Result.Success && result.data == 0) {
                    bulkEpgReturnedEmpty = true
                }
            }
        }.onFailure { error ->
            bulkGuideFailed = true
            providerRateLimited = error.hasStalkerRateLimit()
            Log.d(TAG, "Bulk Stalker portal EPG fetch unavailable for provider ${provider.id}", error)
        }

        val uncoveredGuideRequests = guideRequests.filterNot { it.channelKey in bulkCoveredChannelKeys }
        // Bulk coverage avoids per-channel crawling of intentionally omitted channels.
        // A failed bulk response remains incomplete and is retried by its owning worker.
        val bulkGuideUsable = bulkCoveredChannelKeys.isNotEmpty()
        // Incremental rows survive a broken response, but they do not establish a complete guide.
        val bulkGuideIncomplete = bulkGuideFailed && bulkGuideUsable
        val perChannelGuideWindowed = !bulkGuideUsable && uncoveredGuideRequests.size > STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN
        // A windowed crawl only covers the whole lineup after every window ran once; until then
        // the guide must not be reported fresh, or the planner pauses with most channels empty.
        var windowedCrawlComplete = true
        val fallbackGuideRequests = if (providerRateLimited || bulkGuideUsable) {
            emptyList()
        } else if (perChannelGuideWindowed) {
            val windowCount = (uncoveredGuideRequests.size + STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN - 1) /
                STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN
            val window = stalkerGuideWindowCursor.next(provider.id, windowCount, now)
            windowedCrawlComplete = window.completesCycle
            uncoveredGuideRequests
                .drop(window.index * STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN)
                .take(STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN)
        } else {
            uncoveredGuideRequests
        }

        var ignorePerChannelGuide = false
        var emptyChannelCount = 0
        var anyChannelHadGuide = false
        fallbackGuideRequests.forEachIndexed { index, request ->
            if (ignorePerChannelGuide) return@forEachIndexed
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_PORTAL_EPG, index + 1, fallbackGuideRequests.size))
            runSuspendCatching {
                var perChannelRecordCount = 0
                val foreignChannelIds = HashSet<String>()
                // Buffered locally so a broken (bulk-shaped) response is never committed under this channel.
                val channelRows = ArrayList<com.streamvault.data.local.entity.ProgramEntity>()
                val streamResult = stalkerRequestCoordinator.execute(
                    providerId = provider.id,
                    priority = StalkerRequestPriority.EPG,
                    descriptor = StalkerRequestDescriptor(
                        contentType = "EPG",
                        action = "CHANNEL_GUIDE",
                        itemKey = request.portalChannelId
                    )
                ) {
                    api.streamEpg(request.portalChannelId) { program ->
                        if (program.endTime <= program.startTime) return@streamEpg
                        if (program.channelId !in request.aliases) foreignChannelIds += program.channelId
                        channelRows += program.copy(
                            providerId = provider.id,
                            channelId = request.channelKey
                        ).toEntity()
                        perChannelRecordCount++
                        if (perChannelRecordCount >= STALKER_PER_CHANNEL_RECORD_SANITY_CAP || foreignChannelIds.size > 1) {
                            throw StalkerBrokenPerChannelEpgException(request.channelName)
                        }
                    }
                }
                if (streamResult is Result.Error) {
                    throw streamResult.exception ?: IllegalStateException(streamResult.message)
                }
                insertBuffer += channelRows
                if (insertBuffer.size >= STALKER_GUIDE_PROGRAM_BATCH_SIZE) flushPrograms()
                if (perChannelRecordCount == 0) emptyChannelCount++ else anyChannelHadGuide = true
                // Single channels often have no guide; several in a row with none means the portal has none.
                if (bulkEpgReturnedEmpty && !anyChannelHadGuide &&
                    emptyChannelCount >= STALKER_EMPTY_CHANNELS_BEFORE_SKIP
                ) {
                    ignorePerChannelGuide = true
                    Log.w(
                        TAG,
                        "Stalker portal returned empty bulk and per-channel EPG; " +
                            "skipping remaining per-channel guide calls."
                    )
                }
            }.onFailure { error ->
                if (error.hasStalkerRateLimit()) {
                    providerRateLimited = true
                    ignorePerChannelGuide = true
                    Log.w(
                        TAG,
                        "Stalker provider ${provider.id} entered rate-limit cooldown; cancelling remaining per-channel EPG requests."
                    )
                } else if (error is StalkerBrokenPerChannelEpgException) {
                    ignorePerChannelGuide = true
                    failedChannels += request.channelName
                    Log.w(
                        TAG,
                        "Stalker portal returned bulk-shaped payload for per-channel EPG request " +
                            "(${request.channelKey}); skipping remaining per-channel guide calls."
                    )
                } else {
                    failedChannels += request.channelName
                    Log.w(
                        TAG,
                        "Stalker portal EPG fetch failed for provider ${provider.id} channel ${request.channelKey}",
                        error
                    )
                }
            }
        }

        flushPrograms()

        if (replacedFrom.isEmpty() && failedChannels.isNotEmpty()) {
            return StalkerGuideOutcome(
                listOf("Stalker portal guide sync failed for all ${failedChannels.size} channels; keeping existing guide data."),
                retryable = true
            )
        }

        val epgCount = programDao.countByProvider(provider.id)
        if (replacedFrom.isNotEmpty() || bulkCoveredChannelKeys.isNotEmpty()) {
            api.recordEpgCapability(supported = true)
        }
        val guideLooksHealthy = epgCount >= STALKER_MIN_HEALTHY_EPG_PROGRAMS || previousProgramCount == 0
        transactionRunner.inTransaction {
            val existingMetadata = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
            syncMetadataRepository.updateMetadata(
                existingMetadata.copy(
                    lastEpgSync = now,
                    lastEpgSuccess = if (guideLooksHealthy && !bulkGuideIncomplete && windowedCrawlComplete) {
                        now
                    } else {
                        existingMetadata.lastEpgSuccess
                    },
                    epgCount = epgCount
                )
            )
        }

        val warnings = mutableListOf<String>()
        if (providerRateLimited) {
            warnings.add(syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_RATE_LIMITED))
        }
        if (perChannelGuideWindowed) {
            warnings.add(
                syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_WINDOWED, STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN)
            )
        }
        if (epgCount == 0) warnings.add(syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_ZERO))
        if (failedChannels.isNotEmpty()) {
            warnings.add(
                syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_PARTIAL, epgCount, failedChannels.size, summarizeChannelNames(failedChannels))
            )
        }
        val incompleteGuide = bulkGuideIncomplete ||
            (!guideLooksHealthy && previousProgramCount >= STALKER_MIN_HEALTHY_EPG_PROGRAMS)
        if (incompleteGuide) {
            warnings.add(
                syncMessage(SyncMessageCode.WARN_STALKER_GUIDE_INCOMPLETE, importedProgramCount, replacedFrom.size)
            )
        }
        // Some warnings are only information (a large line-up is crawled in windows on purpose),
        // so a retry follows real failures and a crawl that has windows left.
        return StalkerGuideOutcome(
            warnings = warnings,
            retryable = providerRateLimited || failedChannels.isNotEmpty() ||
                incompleteGuide || !windowedCrawlComplete
        )
    }

    private data class StalkerGuideOutcome(
        val warnings: List<String> = emptyList(),
        val retryable: Boolean = false
    )

    private data class StalkerGuideRequest(
        /** Guide rows are stored under this key: the XMLTV id, else the portal channel id. */
        val channelKey: String,
        /** The portal only knows its own numeric channel id, not the XMLTV id. */
        val portalChannelId: String,
        val channelName: String,
        val aliases: Set<String>
    )

    private fun toStalkerGuideRequest(channel: ChannelGuideSyncEntity): StalkerGuideRequest? {
        val normalizedEpgKey = channel.epgChannelId
            ?.trim()
            ?.takeUnless(::isLikelyPlaceholderStalkerGuideKey)
        val streamKey = channel.streamId.takeIf { it > 0L }?.toString()
        val channelKey = normalizedEpgKey ?: streamKey ?: return null
        val aliases = linkedSetOf<String>().apply {
            normalizedEpgKey?.let(::add)
            streamKey?.let(::add)
        }
        return StalkerGuideRequest(
            channelKey = channelKey,
            portalChannelId = streamKey ?: channelKey,
            channelName = channel.name.ifBlank { channelKey },
            aliases = aliases
        )
    }

    private fun isLikelyPlaceholderStalkerGuideKey(value: String): Boolean =
        when (value.trim().lowercase()) {
            "no details available", "n/a", "null", "none", "unknown" -> true
            else -> false
        }

    private fun summarizeChannelNames(channelNames: List<String>): String {
        val distinctNames = channelNames.distinct()
        if (distinctNames.isEmpty()) return "unknown channels"
        val preview = distinctNames.take(3).joinToString()
        val remaining = distinctNames.size - 3
        return if (remaining > 0) "$preview, and $remaining more" else preview
    }

    suspend fun syncJellyfinProviderEpg(
        provider: Provider,
        metadata: SyncMetadata,
        now: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): ProviderGuideSyncResult = syncProviderEpg(provider, metadata, now, force, onProgress) { false }

    suspend fun syncXtreamEpgOnly(provider: Provider, onProgress: ((String) -> Unit)?) =
        syncXmlTvEpgOnly(
            provider = provider,
            epgUrl = provider.epgUrl.ifBlank {
                XtreamUrlFactory.buildXmltvUrl(
                    provider.serverUrl.trimEnd('/'),
                    provider.username,
                    provider.password
                )
            },
            validateUrl = UrlSecurityPolicy::validateXtreamEpgUrl,
            onProgress = onProgress
        )

    suspend fun syncM3uEpgOnly(provider: Provider, onProgress: ((String) -> Unit)?) =
        syncXmlTvEpgOnly(
            provider = provider,
            epgUrl = provider.epgUrl,
            validateUrl = UrlSecurityPolicy::validateOptionalEpgUrl,
            onProgress = onProgress
        )

    suspend fun syncStalkerEpgOnly(provider: Provider, onProgress: ((String) -> Unit)?) {
        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_SECTION, syncSection("EPG")))
        val hiddenLiveCategoryIds = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE).first()
        val guidePolicy = provider.guideSourcePolicy
        if (guidePolicy == GuideSourcePolicy.DISABLED) {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_GUIDE_DISABLED))
            epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
            return
        }
        if (shouldUseProviderGuide(guidePolicy)) {
            syncStalkerPreferredEpg(provider, System.currentTimeMillis(), onProgress)
        }
        if (shouldUseExternalGuide(guidePolicy)) {
            refreshExternalGuide(provider, hiddenLiveCategoryIds, onProgress)
        } else {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESOLVING_PROVIDER_EPG_MAPPINGS))
            epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
        }
    }

    private suspend fun syncXmlTvEpgOnly(
        provider: Provider,
        epgUrl: String,
        validateUrl: (String) -> String?,
        onProgress: ((String) -> Unit)?
    ) {
        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_SECTION, syncSection("EPG")))
        val hiddenLiveCategoryIds = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE).first()
        val guidePolicy = provider.guideSourcePolicy
        if (guidePolicy == GuideSourcePolicy.DISABLED) {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_GUIDE_DISABLED))
            epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
            return
        }
        if (!shouldUseProviderGuide(guidePolicy)) {
            if (shouldUseExternalGuide(guidePolicy)) {
                refreshExternalGuide(provider, hiddenLiveCategoryIds, onProgress)
            }
            return
        }
        if (epgUrl.isBlank()) throw IllegalStateException("No EPG URL configured for this provider")
        validateUrl(epgUrl)?.let { throw IllegalStateException(it) }
        xtreamSupport.retryTransient {
            requireResult(epgRepository.refreshEpg(provider.id, epgUrl), "Failed to refresh EPG")
        }
        val now = System.currentTimeMillis()
        val metadata = (syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)).copy(
            lastEpgSync = now,
            lastEpgSuccess = now,
            epgCount = programDao.countByProvider(provider.id)
        )
        syncMetadataRepository.updateMetadata(metadata)
        if (shouldUseExternalGuide(guidePolicy)) {
            refreshExternalGuide(provider, hiddenLiveCategoryIds, onProgress)
        } else {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESOLVING_PROVIDER_EPG_MAPPINGS))
            epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
        }
    }

    private suspend fun syncProviderEpg(
        provider: Provider,
        metadata: SyncMetadata,
        now: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?,
        syncNativeGuide: suspend (MutableList<String>) -> Boolean
    ): ProviderGuideSyncResult {
        val warnings = mutableListOf<String>()
        var hasRetryableFailure = syncNativeGuide(warnings)
        val hiddenLiveCategoryIds = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE).first()
        when {
            shouldUseExternalGuide(provider.guideSourcePolicy) -> {
                val externalFailure = refreshExternalGuide(provider, hiddenLiveCategoryIds, onProgress, warnings)
                hasRetryableFailure = hasRetryableFailure || externalFailure
            }
            provider.guideSourcePolicy == GuideSourcePolicy.DISABLED -> {
                progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_GUIDE_DISABLED))
                epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
            }
            else -> {
                progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESOLVING_PROVIDER_EPG_MAPPINGS))
                epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
            }
        }
        // With no provider guide fetched (external-only policy or SKIP mode), a clean external
        // refresh and resolution pass is the whole guide run, so it is what the schedule tracks.
        if ((provider.guideSourcePolicy == GuideSourcePolicy.EXTERNAL_ONLY ||
                provider.epgSyncMode == ProviderEpgSyncMode.SKIP) &&
            warnings.isEmpty() && !hasRetryableFailure
        ) {
            transactionRunner.inTransaction {
                val current = syncMetadataRepository.getMetadata(provider.id) ?: metadata
                syncMetadataRepository.updateMetadata(current.copy(
                    lastEpgSync = now, lastEpgSuccess = now, epgCount = programDao.countByProvider(provider.id)
                ))
            }
        }
        return ProviderGuideSyncResult(warnings, hasRetryableFailure)
    }

    private suspend fun refreshExternalGuide(
        provider: Provider,
        hiddenLiveCategoryIds: Set<Long>,
        onProgress: ((String) -> Unit)?,
        warnings: MutableList<String>? = null
    ): Boolean {
        // One failing source must not block re-resolution: sources that refreshed fine (and
        // channels added since the last run) still need mappings, so always resolve afterwards.
        var refreshFailure: Exception? = null
        try {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_REFRESHING_EXTERNAL_EPG))
            xtreamSupport.retryTransient {
                requireResult(epgSourceRepository.refreshAllForProvider(provider.id), "External EPG source refresh failed")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "External EPG source refresh failed (non-fatal): ${sanitizeThrowableMessage(e)}")
            refreshFailure = e
        }
        var resolutionFailure: Exception? = null
        try {
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESOLVING_EPG_MAPPINGS))
            epgSourceRepository.resolveForProvider(provider.id, hiddenLiveCategoryIds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "External EPG resolution failed (non-fatal): ${sanitizeThrowableMessage(e)}")
            resolutionFailure = e
        }
        val failure = refreshFailure ?: resolutionFailure ?: return false
        if (refreshFailure != null && resolutionFailure != null) failure.addSuppressed(resolutionFailure)
        if (warnings == null) throw failure
        if (refreshFailure != null) warnings.add(syncMessage(SyncMessageCode.WARN_EXTERNAL_EPG_REFRESH_FAILED))
        if (resolutionFailure != null) warnings.add(syncMessage(SyncMessageCode.WARN_EXTERNAL_EPG_RESOLUTION_FAILED))
        return isRetryableEpgException(failure)
    }

    /** SKIP stops only the provider's own guide; external sources and resolution still run. */
    private fun fetchesProviderGuide(provider: Provider): Boolean =
        provider.epgSyncMode != ProviderEpgSyncMode.SKIP && shouldUseProviderGuide(provider.guideSourcePolicy)

    private fun shouldUseProviderGuide(policy: GuideSourcePolicy): Boolean =
        policy == GuideSourcePolicy.AUTO || policy == GuideSourcePolicy.PROVIDER_ONLY

    private fun shouldUseExternalGuide(policy: GuideSourcePolicy): Boolean =
        policy == GuideSourcePolicy.AUTO || policy == GuideSourcePolicy.EXTERNAL_ONLY

    private fun Throwable.hasStalkerRateLimit(): Boolean =
        generateSequence(this as Throwable?) { it.cause }
            .any { it is StalkerApiError.RateLimited }

    /** Sanitized message plus the root cause type, e.g. "Failed to refresh EPG: timeout (SocketTimeoutException)". */
    private fun describeGuideFailure(error: Throwable): String {
        val message = sanitizeThrowableMessage(error)
        val root = generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).last()
        val rootType = root.javaClass.simpleName.takeIf { it.isNotBlank() && root !== error }
        val described = if (rootType != null && !message.contains(rootType)) "$message ($rootType)" else message
        return described.take(MAX_GUIDE_FAILURE_CHARS)
    }

    private fun noMatchingIdsWarning(error: Throwable): String? =
        (error.cause as? EpgNoMatchingIdsException)?.let {
            syncMessage(SyncMessageCode.WARN_EPG_NO_MATCHING_IDS, it.skippedProgrammes)
        }

    private fun isRetryableEpgException(e: Exception): Boolean =
        e is java.io.IOException ||
            e is java.net.SocketTimeoutException ||
            e is java.net.ConnectException ||
            e is java.net.UnknownHostException ||
            e.cause?.let {
                it is java.io.IOException ||
                    it is java.net.SocketTimeoutException ||
                    it is java.net.ConnectException ||
                    it is java.net.UnknownHostException
            } == true

    private fun <T> requireResult(result: Result<T>, fallbackMessage: String): T = when (result) {
        is Result.Success -> result.data
        is Result.Error -> throw IllegalStateException(result.message.ifBlank { fallbackMessage }, result.exception)
        is Result.Loading -> throw IllegalStateException("Unexpected loading state")
    }

    private class StalkerBrokenPerChannelEpgException(channelName: String) :
        RuntimeException("Stalker portal returned bulk-shaped EPG for per-channel request ($channelName)")

    private companion object {
        const val TAG = "ProviderEpgSync"
        const val STALKER_GUIDE_PROGRAM_BATCH_SIZE = 5_000
        const val STALKER_MIN_HEALTHY_EPG_PROGRAMS = 3
        const val STALKER_PER_CHANNEL_RECORD_SANITY_CAP = 5_000
        const val STALKER_PER_CHANNEL_EPG_REQUESTS_PER_RUN = 48
        const val STALKER_EMPTY_CHANNELS_BEFORE_SKIP = 5
        const val MAX_CAUSE_DEPTH = 8
        const val MAX_GUIDE_FAILURE_CHARS = 300
    }
}

/**
 * Rotates the Stalker per-channel guide window on every run (not once per calendar day), so
 * consecutive runs cover different channels. The cursor lives for the process; after a restart it
 * is seeded from the clock hour so restarts do not keep repeating the same window.
 */
internal class StalkerGuideWindowCursor {
    data class Window(val index: Int, val completesCycle: Boolean)

    private class State(var nextIndex: Int, var windowsSinceCycle: Int)

    private val states = HashMap<Long, State>()

    @Synchronized
    fun next(providerId: Long, windowCount: Int, now: Long): Window {
        require(windowCount > 0) { "windowCount must be positive" }
        val state = states.getOrPut(providerId) {
            State(nextIndex = ((now / SEED_INTERVAL_MILLIS) % windowCount).toInt(), windowsSinceCycle = 0)
        }
        val index = state.nextIndex.mod(windowCount)
        state.nextIndex = (index + 1) % windowCount
        state.windowsSinceCycle++
        val completesCycle = state.windowsSinceCycle >= windowCount
        if (completesCycle) state.windowsSinceCycle = 0
        return Window(index, completesCycle)
    }

    private companion object {
        const val SEED_INTERVAL_MILLIS = 60L * 60L * 1000L
    }
}
