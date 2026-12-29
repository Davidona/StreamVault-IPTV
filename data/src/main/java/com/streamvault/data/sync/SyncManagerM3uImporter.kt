package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.parser.M3uGroupTitles
import com.streamvault.data.parser.M3uLiveChannelClassifier
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.parser.M3uPlaybackMetadataCodec
import com.streamvault.data.parser.M3uMediaKind
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.data.parser.M3uVodClassifier
import com.streamvault.data.parser.M3uXtreamAccounts
import com.streamvault.data.remote.http.HttpRequestProfile
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.data.remote.http.safeRequestIdentitySummary
import com.streamvault.data.remote.http.toGenericRequestProfile
import com.streamvault.data.remote.http.withRequestProfile
import com.streamvault.data.util.AdultContentClassifier
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.repository.M3uClassificationTarget
import com.streamvault.domain.repository.M3uSeriesAssignment
import com.streamvault.domain.sync.Section
import com.streamvault.domain.sync.SyncProgress
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.zip.GZIPInputStream
import com.streamvault.domain.sync.SyncMessageCode

private const val M3U_PROGRESS_INTERVAL = 5_000
private const val M3U_SERIES_RECONCILIATION_PAGE_SIZE = 2_048
private const val M3U_MAX_SERIES_CATEGORY_QUERY_IDS = 900
private const val M3U_IMPORTER_TAG = "SyncManagerM3u"

// Shrink guard: a refresh that would cut a committed catalog of at least
// M3U_SHRINK_GUARD_MIN_PREVIOUS rows to under 1/M3U_SHRINK_GUARD_RATIO of its size is treated
// as a likely provider error page ("account expired", "max connections") rather than a real
// catalog. It is committed only after M3U_SHRINK_CONFIRMATION_IMPORTS consecutive imports
// of the same playlist produced the identical shrunk result.
private const val M3U_SHRINK_GUARD_MIN_PREVIOUS = 50
private const val M3U_SHRINK_GUARD_RATIO = 10
private const val M3U_SHRINK_CONFIRMATION_IMPORTS = 3

/** Provider-supplied ratings outside the domain's 0..10 range (or NaN/Infinity) become 0. */
internal fun sanitizeM3uRating(raw: String?): Float =
    raw?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..10f } ?: 0f

internal fun isSuspiciousCatalogShrink(previousCount: Int, newCount: Int): Boolean =
    previousCount >= M3U_SHRINK_GUARD_MIN_PREVIOUS &&
        newCount.toLong() * M3U_SHRINK_GUARD_RATIO < previousCount.toLong()

private fun sanitizeCatchUpSource(source: String?, catchUpType: String?): String? {
    val value = source?.trim().orEmpty()
    if (value.isEmpty() || value.length > 8_192) return null
    if (value.any { it == '\r' || it == '\n' || it == '\t' }) return null

    // Append-mode sources are query fragments, not standalone URLs. Preserve them after
    // validating that they cannot inject another scheme or a control separator.
    if (value.startsWith('?') || value.startsWith('&')) {
        val mode = catchUpType?.trim()?.lowercase().orEmpty()
        return value.takeIf { mode.isEmpty() || mode in setOf("default", "append", "shift", "timeshift") }
    }

    val validationValue = value.replace(Regex("\\$?\\{[^}]{1,64}\\}"), "catchup-token")
    return value.takeIf { UrlSecurityPolicy.isAllowedStreamEntryUrl(validationValue) }
}

internal class SyncManagerM3uImporter(
    private val m3uParser: M3uParser,
    private val okHttpClient: OkHttpClient,
    private val syncCatalogStore: SyncCatalogStore,
    private val retryTransient: suspend (suspend () -> Unit) -> Unit,
    private val progress: (Long, ((String) -> Unit)?, String) -> Unit,
    private val emitProgress: (Long, SyncProgress) -> Unit,
    private val sizeLimits: CatalogSizeLimits = CatalogSizeLimits(),
    private val vodClassifier: M3uVodClassifier = M3uVodClassifier(),
    private val classificationDao: M3uClassificationDao? = null,
    private val classificationRepository: M3uClassificationRepository? = null,
    /** One-time M3U identity v1 -> v2 re-key; null only in tests that do not cover it. */
    private val identityRekeyer: M3uIdentityRekeyer? = null
) {
    private data class ShrinkRefusal(val signature: String, val count: Int)

    // In-memory on purpose: a process restart re-arms the guard, which fails safe.
    private val shrinkRefusals = java.util.concurrent.ConcurrentHashMap<Long, ShrinkRefusal>()

    /**
     * @param previousLiveCount committed Live TV rows before this import (shrink guard input).
     * @param previousMovieCount committed Movie rows before this import (shrink guard input).
     * @param allowCatalogShrink skips the shrink guard, e.g. for a deliberate provider edit.
     */
    suspend fun importPlaylist(
        provider: Provider,
        onProgress: ((String) -> Unit)?,
        includeLive: Boolean = true,
        includeMovies: Boolean = true,
        batchSize: Int = 1000,
        afterCatalogApply: (suspend () -> Unit)? = null,
        previousLiveCount: Int = 0,
        previousMovieCount: Int = 0,
        allowCatalogShrink: Boolean = false
    ): M3uImportStats {
        UrlSecurityPolicy.validatePlaylistSourceUrl(provider.m3uUrl.ifBlank { provider.serverUrl })?.let { message ->
            throw PlaylistDownloadException(message)
        }
        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_PLAYLIST))
        // D14 — emission M3U etape Downloading : Section.LIVE par convention (le M3U
        // peut contenir un melange Live/VOD, mais l'UI ne distingue pas). Mode
        // indetermine (total = 0) puisqu'on ne connait pas encore la taille du flux.
        emitProgress(provider.id,
            SyncProgress(
                section = Section.LIVE,
                current = 0,
                total = 0,
                currentLabel = "",
                itemsIndexed = 0
            )
        )
        // Before anything reads stream ids or overrides: moves a v1 catalog to v2 in place, once.
        identityRekeyer?.rekeyIfNeeded(provider.id)
        syncCatalogStore.clearProviderStaging(provider.id)
        val sessionId = syncCatalogStore.newSessionId()
        val stableLongHasher = StableLongHasher()
        var identityCollisions = M3uSourceIdentity.CollisionResolver(provider.id)
        var xtreamAccounts = M3uXtreamAccounts(provider.m3uUrl.ifBlank { provider.serverUrl })
        var liveCategories = CategoryAccumulator(provider.id, ContentType.LIVE, stableLongHasher)
        var movieCategories = CategoryAccumulator(provider.id, ContentType.MOVIE, stableLongHasher)
        val channelBatch = ArrayList<ChannelEntity>(batchSize)
        // Secondary categories (every `group-title` group after the first) of the rows in
        // channelBatch, keyed by the row's (stream id, primary category id).
        val secondaryCategories = HashMap<Pair<Long, Long?>, List<Long>>()
        val movieBatch = ArrayList<MovieEntity>(batchSize)
        val seriesCategoryIds = mutableSetOf<Long>()
        val persistedOverrides = classificationDao?.getOverrides(provider.id).orEmpty()
        val itemOverrides = persistedOverrides.associateBy { it.sourceKey }
        // A movie that was automatically classified before the override tables existed may
        // have no source key, but its destination-independent stream id is still recoverable.
        val itemOverridesByStreamId = persistedOverrides.associateBy { it.streamId }
        val categoryRules = classificationDao?.getCategoryRules(provider.id).orEmpty().associateBy { it.groupKey }
        // Overrides found only under their v1 source key, rewritten to the v2 key after the import
        // (legacy lookup, kept for one release: docs/review/PLAN-stable-content-identity.md 5).
        val legacyOverrideRewrites = LinkedHashMap<String, String>()

        fun findOverride(
            entry: M3uParser.M3uEntry,
            sourceKey: String,
            movieSourceKey: String,
            sourceStableId: Long,
            movieStableId: Long
        ): com.streamvault.data.local.entity.M3uClassificationOverrideEntity? {
            if (persistedOverrides.isEmpty()) return null
            itemOverrides[sourceKey]?.let { return it }
            // A movie (and an override written by M3uSourceIdentity.fromMovie) is keyed by URL only.
            itemOverrides[movieSourceKey]?.let { return it }
            val externalId = entry.identityExternalId
            val legacyKeys = listOf(
                M3uSourceIdentity.legacySourceKey(provider.id, externalId, entry.url, entry.name),
                // v1 fromMovie ignored the tvg-id.
                M3uSourceIdentity.legacySourceKey(provider.id, null, entry.url, entry.name)
            ).distinct()
            for (legacyKey in legacyKeys) {
                val legacy = itemOverrides[legacyKey] ?: continue
                if (sourceKey !in itemOverrides) legacyOverrideRewrites[legacyKey] = sourceKey
                return legacy
            }
            return itemOverridesByStreamId[sourceStableId]
                ?: itemOverridesByStreamId[movieStableId]
                ?: itemOverridesByStreamId[
                    M3uSourceIdentity.legacyStableLongId(provider.id, externalId, entry.url, entry.name)
                ]
        }
        var header = M3uParser.M3uHeader()
        var liveCount = 0
        var movieCount = 0
        var parsedCount = 0
        var invalidEntryCount = 0
        var xtreamSeriesEpisodeCount = 0
        var nextMilestone = M3U_PROGRESS_INTERVAL
        val warnings = mutableListOf<String>()
        var insecureStreamCount = 0
        var downloadAttempt = 0

        // A transient retry re-reads the playlist from byte 0, so every per-attempt counter,
        // buffer and staged row from the failed attempt must be dropped first. Otherwise
        // the entry limit and ratio checks see inflated totals, and re-staged rows are
        // ignored as duplicates so the live/movie counts come out too low.
        suspend fun resetForRetry() {
            syncCatalogStore.discardStagedImport(provider.id, sessionId)
            liveCategories = CategoryAccumulator(provider.id, ContentType.LIVE, stableLongHasher)
            movieCategories = CategoryAccumulator(provider.id, ContentType.MOVIE, stableLongHasher)
            identityCollisions = M3uSourceIdentity.CollisionResolver(provider.id)
            xtreamAccounts = M3uXtreamAccounts(provider.m3uUrl.ifBlank { provider.serverUrl })
            channelBatch.clear()
            secondaryCategories.clear()
            movieBatch.clear()
            seriesCategoryIds.clear()
            header = M3uParser.M3uHeader()
            liveCount = 0
            movieCount = 0
            parsedCount = 0
            invalidEntryCount = 0
            xtreamSeriesEpisodeCount = 0
            nextMilestone = M3U_PROGRESS_INTERVAL
            warnings.clear()
            insecureStreamCount = 0
        }

        fun enforceInvalidEntryRatio() {
            val candidateCount = parsedCount + invalidEntryCount
            if (candidateCount >= 100 &&
                invalidEntryCount * 100 > candidateCount * sizeLimits.maxM3uInvalidEntryRatioPercent
            ) {
                throw CatalogAdmissionExceeded("M3U invalid-entry ratio limit exceeded")
            }
        }

        try {
            openPlaylistStream(provider) { streamed ->
                downloadAttempt++
                if (downloadAttempt > 1) resetForRetry()
                streamed.contentLength
                    ?.takeIf { it > sizeLimits.maxM3uDecompressedBytes }
                    ?.let { throw CatalogAdmissionExceeded("M3U response length limit exceeded") }
                progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_PARSING_PLAYLIST))
                // D14 — emission M3U etape Parsing : meme section / mode indetermine.
                emitProgress(provider.id,
                    SyncProgress(
                        section = Section.LIVE,
                        current = 0,
                        total = 0,
                        currentLabel = "",
                        itemsIndexed = 0
                    )
                )
                BoundedInputStream(
                    input = maybeDecompressPlaylist(streamed),
                    maximumBytes = sizeLimits.maxM3uDecompressedBytes,
                    maximumLineBytes = sizeLimits.maxM3uLineBytes
                ).use { input ->
                    m3uParser.parseStreaming(
                        inputStream = input,
                        onHeader = { parsedHeader ->
                            // An over-long header value costs only that value, never the import.
                            val maxField = sizeLimits.maxM3uFieldLength
                            val boundedHeader = parsedHeader.copy(
                                tvgUrls = parsedHeader.tvgUrls.filter { it.length <= maxField },
                                userAgent = parsedHeader.userAgent?.takeIf { it.length <= maxField }
                            )
                            if (boundedHeader.tvgUrls.size != parsedHeader.tvgUrls.size) {
                                warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_URL_TOO_LONG)
                            }
                            val validEpgUrls = boundedHeader.tvgUrls.filter { UrlSecurityPolicy.validateOptionalEpgUrl(it) == null }
                            if (validEpgUrls.size != boundedHeader.tvgUrls.size) {
                                warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_URL_UNSUPPORTED)
                            }
                            header = boundedHeader.copy(tvgUrls = validEpgUrls)
                        },
                        onEntry = { rawEntry ->
                        // An over-long field never aborts the import: optional fields are dropped,
                        // and an entry whose identity/display fields are over-long is invalid.
                        val entry = boundEntryFields(rawEntry)
                        if (entry == null) {
                            invalidEntryCount++
                            enforceInvalidEntryRatio()
                            return@parseStreaming
                        }
                        parsedCount++
                        if (parsedCount > sizeLimits.maxM3uEntries) {
                            throw CatalogAdmissionExceeded("M3U entry limit exceeded")
                        }
                        enforceInvalidEntryRatio()
                        if (parsedCount >= nextMilestone) {
                            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_IMPORTED_ENTRIES, parsedCount))
                            // D14 — emission M3U etape Imported : current = nombre d'entrees
                            // parsees jusqu'ici (palier de M3U_PROGRESS_INTERVAL), `itemsIndexed`
                            // refletera la meme valeur (compteur cumulatif local).
                            emitProgress(provider.id,
                                SyncProgress(
                                    section = Section.LIVE,
                                    current = parsedCount,
                                    total = 0,
                                    currentLabel = "",
                                    itemsIndexed = parsedCount
                                )
                            )
                            nextMilestone += M3U_PROGRESS_INTERVAL
                        }
                        if (!UrlSecurityPolicy.isAllowedStreamEntryUrl(entry.url)) {
                            insecureStreamCount++
                            return@parseStreaming
                        }

                        val safeLogoUrl = UrlSecurityPolicy.sanitizeImportedAssetUrl(entry.tvgLogo)
                        val safeCatchUpSource = sanitizeCatchUpSource(entry.catchUpSource, entry.catchUpType)
                        val playbackMetadataJson = entry.playbackMetadata?.let(M3uPlaybackMetadataCodec::encode)

                        val ids = identityCollisions.peek(entry)
                        val sourceKey = ids.sourceKey
                        val sourceStableId = ids.sourceStableId
                        val movieSourceKey = ids.movieSourceKey
                        val movieStableId = ids.movieStableId
                        val override = findOverride(entry, sourceKey, movieSourceKey, sourceStableId, movieStableId)
                        val groups = M3uGroupTitles.split(entry.groupTitle)
                        // First matching rule wins, primary group first. The raw title is tried last
                        // so rules created before multi-group titles were split keep matching.
                        val groupRule = (groups.map(M3uSourceIdentity::groupKey) + M3uSourceIdentity.groupKey(entry.groupTitle))
                            .firstNotNullOfOrNull { categoryRules[it] }
                        val manualTarget = (override?.targetType ?: groupRule?.targetType)
                            ?.let { target -> runCatching { M3uClassificationTarget.valueOf(target) }.getOrNull() }
                        if (manualTarget == M3uClassificationTarget.SERIES) {
                            if (!includeLive) return@parseStreaming
                            identityCollisions.claim(entry, asMovie = false)
                            val groupTitle = groups.first()
                            val stableStreamId = override?.streamId
                                ?: sourceStableId
                            val categoryId = liveCategories.idFor(groupTitle)
                            val secondaryIds = groups.drop(1).map(liveCategories::idFor).filter { it != categoryId }.distinct()
                            if (liveCategories.count > sizeLimits.maxM3uCategoriesPerType) throw CatalogAdmissionExceeded("M3U live category limit exceeded")
                            if (secondaryIds.isNotEmpty()) secondaryCategories[stableStreamId to categoryId] = secondaryIds
                            if (classificationRepository != null) seriesCategoryIds += categoryId
                            channelBatch.add(
                                ChannelEntity(
                                    streamId = stableStreamId,
                                    name = entry.name,
                                    logoUrl = safeLogoUrl,
                                    groupTitle = groupTitle,
                                    categoryId = categoryId,
                                    categoryName = groupTitle,
                                    epgChannelId = entry.tvgId ?: entry.tvgName,
                                    number = (entry.tvgChno ?: 0).coerceAtLeast(0),
                                    streamUrl = entry.url,
                                    catchUpSupported = !entry.catchUp.isNullOrBlank() ||
                                        !entry.catchUpSource.isNullOrBlank() ||
                                        ((entry.timeshift?.trim()?.toIntOrNull() ?: 0) > 0),
                                    catchUpDays = (entry.catchUpDays ?: 0).coerceAtLeast(0),
                                    catchUpSource = safeCatchUpSource,
                                    catchUpType = entry.catchUpType,
                                    catchUpCorrectionSeconds = entry.catchUpCorrectionSeconds,
                                    epgShiftMinutes = entry.epgShiftMinutes,
                                    providerId = provider.id,
                                    isAdult = groups.any(AdultContentClassifier::isAdultCategoryName),
                                    playbackMetadataJson = playbackMetadataJson
                                )
                            )
                            if (channelBatch.size >= batchSize) {
                                liveCount += flushChannelBatch(provider.id, sessionId, channelBatch, secondaryCategories)
                            }
                            return@parseStreaming
                        }

                        xtreamAccounts.observe(entry.url)
                        val mediaClassification = vodClassifier.classify(
                            entry = entry,
                            xtreamAccounts = xtreamAccounts,
                            override = when {
                                manualTarget == M3uClassificationTarget.MOVIE -> M3uMediaKind.VOD
                                manualTarget == M3uClassificationTarget.LIVE -> M3uMediaKind.LIVE
                                provider.m3uVodClassificationEnabled -> null
                                else -> M3uMediaKind.LIVE
                            }
                        )
                        if (mediaClassification.isXtreamSeriesEpisode) {
                            // M3U has no automatic series grouping; importing each episode as a
                            // movie floods Movies. Exclude and report once per import.
                            if (xtreamSeriesEpisodeCount++ == 0) {
                                Log.w("SyncManagerM3uImporter", "Excluding Xtream /series/ episode entries from M3U import (not importable as movies)")
                            }
                            return@parseStreaming
                        }
                        if (mediaClassification.isVod) {
                            if (!includeMovies) return@parseStreaming
                            identityCollisions.claim(entry, asMovie = true)
                            // Movies have no secondary categories: only the first group is used.
                            val groupTitle = if (manualTarget == M3uClassificationTarget.MOVIE) {
                                "Movies"
                            } else {
                                groups.first()
                            }
                            val stableStreamId = override?.streamId
                                ?: movieStableId
                            val categoryId = if (manualTarget == M3uClassificationTarget.MOVIE) {
                                manualCategoryId(provider.id, ContentType.MOVIE, stableLongHasher)
                            } else {
                                movieCategories.idFor(groupTitle)
                            }
                            if (manualTarget == M3uClassificationTarget.MOVIE) {
                                movieCategories.register("Movies", categoryId)
                            }
                            if (movieCategories.count > sizeLimits.maxM3uCategoriesPerType) throw CatalogAdmissionExceeded("M3U movie category limit exceeded")
                            val isAdult = AdultContentClassifier.isAdultCategoryName(groupTitle)
                            movieBatch.add(
                                MovieEntity(
                                    streamId = stableStreamId,
                                    name = entry.name,
                                    posterUrl = safeLogoUrl,
                                    categoryId = categoryId,
                                    categoryName = groupTitle,
                                    streamUrl = entry.url,
                                    providerId = provider.id,
                                    rating = sanitizeM3uRating(entry.rating),
                                    year = entry.year,
                                    genre = entry.genre,
                                    isAdult = isAdult,
                                    playbackMetadataJson = playbackMetadataJson
                                )
                            )
                            if (movieBatch.size >= batchSize) {
                                movieCount += flushMovieBatch(provider.id, sessionId, movieBatch)
                            }
                        } else {
                            if (!includeLive) return@parseStreaming
                            identityCollisions.claim(entry, asMovie = false)
                            val stableStreamId = override?.streamId
                                ?: sourceStableId
                            val isAdult = groups.any(AdultContentClassifier::isAdultCategoryName)
                            // A playlist with no group-title or only a generic quality/status
                            // bucket ("Live", "Uncategorized", "FHD"...) gets its visible Live
                            // categories from the classifier; a meaningful provider group (brand,
                            // language, country...) stays primary and only receives additional
                            // auto genre categories.
                            val categoryLess = groups.all { M3uLiveChannelClassifier.isGenericGroupTitle(it) }
                            val allowAuto = !isAdult && !AdultContentClassifier.isAdultCategoryName(entry.name)
                            val autoClassification = if (allowAuto) {
                                // `genre` on #EXTINF is the playlist's EPG category hint
                                // (often "News", "Sports", "Movies"...), used when the channel
                                // name itself is not decisive.
                                M3uLiveChannelClassifier.classify(
                                    channelName = entry.name,
                                    groupTitles = groups,
                                    tvgId = entry.tvgId,
                                    tvgName = entry.tvgName,
                                    epgCategories = listOfNotNull(entry.genre)
                                )
                            } else {
                                null
                            }
                            val autoPrimary = autoClassification?.primaryGenre
                            val useAutoPrimary = categoryLess && autoPrimary != null
                            val requestedGroupTitle = if (useAutoPrimary) autoPrimary!!.categoryName else groups.first()
                            val categoryId = liveCategories.idFor(requestedGroupTitle)
                            val groupTitle = liveCategories.canonicalName(requestedGroupTitle)
                            // Every group gets a category, so one that only has secondary members
                            // is created and survives the stale-category cleanup at commit.
                            val autoSecondaryGenres = when {
                                autoClassification == null -> emptyList()
                                categoryLess -> autoClassification.secondaryGenres
                                else -> autoClassification.genres
                            }
                            val secondaryIds = buildList {
                                // Drop generic buckets when an auto genre becomes primary; keep
                                // existing explicit secondary groups for unclassified fallbacks.
                                if (!categoryLess || !useAutoPrimary) {
                                    addAll(groups.drop(1).map(liveCategories::idFor))
                                }
                                addAll(autoSecondaryGenres.map { liveCategories.idFor(it.categoryName) })
                            }.filter { it != categoryId }.distinct()
                            if (liveCategories.count > sizeLimits.maxM3uCategoriesPerType) throw CatalogAdmissionExceeded("M3U live category limit exceeded")
                            if (secondaryIds.isNotEmpty()) secondaryCategories[stableStreamId to categoryId] = secondaryIds
                            channelBatch.add(
                                ChannelEntity(
                                    streamId = stableStreamId,
                                    name = entry.name,
                                    logoUrl = safeLogoUrl,
                                    groupTitle = groupTitle,
                                    categoryId = categoryId,
                                    categoryName = groupTitle,
                                    epgChannelId = entry.tvgId ?: entry.tvgName,
                                    number = (entry.tvgChno ?: 0).coerceAtLeast(0),
                                    streamUrl = entry.url,
                                    catchUpSupported = !entry.catchUp.isNullOrBlank() ||
                                        !entry.catchUpSource.isNullOrBlank() ||
                                        ((entry.timeshift?.trim()?.toIntOrNull() ?: 0) > 0),
                                    catchUpDays = (entry.catchUpDays ?: 0).coerceAtLeast(0),
                                    catchUpSource = safeCatchUpSource,
                                    catchUpType = entry.catchUpType,
                                    catchUpCorrectionSeconds = entry.catchUpCorrectionSeconds,
                                    epgShiftMinutes = entry.epgShiftMinutes,
                                    providerId = provider.id,
                                    isAdult = isAdult,
                                    playbackMetadataJson = playbackMetadataJson
                                )
                            )
                            if (channelBatch.size >= batchSize) {
                                liveCount += flushChannelBatch(provider.id, sessionId, channelBatch, secondaryCategories)
                            }
                        }
                        },
                        onInvalidEntry = {
                        invalidEntryCount++
                        enforceInvalidEntryRatio()
                        },
                        declaredCharset = streamed.declaredCharset,
                        baseUrl = provider.m3uUrl.ifBlank { provider.serverUrl },
                        // Well-formed URLs with a scheme the player cannot open are not
                        // malformed input: warn about them instead of failing the ratio guard.
                        onUnsupportedUrl = {
                        insecureStreamCount++
                        }
                    )
                }
            }

            liveCount += flushChannelBatch(provider.id, sessionId, channelBatch, secondaryCategories)
            movieCount += flushMovieBatch(provider.id, sessionId, movieBatch)
            // Only commit a section if it produced at least one entry. Committing an
            // empty stage with includeLive=true runs stale deletion and wipes the entire
            // live-TV catalog — even though the absence of entries may reflect a server
            // error or a filtered playlist rather than a legitimate empty provider.
            // A successful full-playlist refresh must also commit an empty opposite section.
            // Otherwise changing the user's VOD-classification override leaves stale rows in
            // Movies or Live TV. Section-only retries retain the empty-catalog safeguard.
            // `parsedCount` includes entries later rejected by the URL policy, so it must not
            // decide this: a playlist whose every entry was rejected would otherwise commit two
            // empty sections and wipe the catalog before "Playlist is empty" is reported.
            val isSuccessfulFullRefresh = includeLive && includeMovies && liveCount + movieCount > 0
            val effectiveLive = includeLive && (liveCount > 0 || isSuccessfulFullRefresh)
            val effectiveMovies = includeMovies && (movieCount > 0 || isSuccessfulFullRefresh)
            enforceShrinkGuard(
                provider = provider,
                previousCount = (if (effectiveLive) previousLiveCount else 0) +
                    (if (effectiveMovies) previousMovieCount else 0),
                newLiveCount = if (effectiveLive) liveCount else null,
                newMovieCount = if (effectiveMovies) movieCount else null,
                allowCatalogShrink = allowCatalogShrink
            )
            syncCatalogStore.finalizeStagedImport(
                providerId = provider.id,
                sessionId = sessionId,
                liveCategories = if (effectiveLive) liveCategories.entities() else null,
                movieCategories = if (effectiveMovies) movieCategories.entities() else null,
                includeLive = effectiveLive,
                includeMovies = effectiveMovies,
                afterCatalogApply = afterCatalogApply
            )
            shrinkRefusals.remove(provider.id)
            legacyOverrideRewrites.forEach { (legacyKey, sourceKey) ->
                classificationDao?.rekeyOverrideSourceKey(provider.id, legacyKey, sourceKey)
            }
            if (classificationRepository != null && seriesCategoryIds.isNotEmpty()) {
                val categoryFilter = seriesCategoryIds.toList()
                    .takeIf { it.size <= M3U_MAX_SERIES_CATEGORY_QUERY_IDS }
                var afterRowId: Long? = null
                while (true) {
                    val stagedChannels = syncCatalogStore.m3uChannelStagePage(
                        providerId = provider.id,
                        sessionId = sessionId,
                        afterRowId = afterRowId,
                        categoryIds = categoryFilter,
                        limit = M3U_SERIES_RECONCILIATION_PAGE_SIZE
                    )
                    if (stagedChannels.isEmpty()) break
                    stagedChannels.forEach { stagedChannel ->
                        val override = itemOverridesByStreamId[stagedChannel.streamId]
                        val shouldReconcile = if (override != null) {
                            override.targetType == M3uClassificationTarget.SERIES.name
                        } else {
                            stagedChannel.categoryId in seriesCategoryIds
                        }
                        if (shouldReconcile) {
                            when (val result = classificationRepository.classifyChannelByStream(
                                provider.id,
                                stagedChannel.streamId,
                                M3uClassificationTarget.SERIES,
                                override?.toSeriesAssignment()
                            )) {
                                is com.streamvault.domain.model.Result.Error ->
                                    warnings += syncMessage(SyncMessageCode.WARN_M3U_CLASSIFICATION_FAILED, result.message)
                                else -> Unit
                            }
                        }
                    }
                    afterRowId = stagedChannels.last().rowId
                }
            }
        } finally {
            withContext(NonCancellable) {
                syncCatalogStore.discardStagedImport(provider.id, sessionId)
            }
        }

        if (xtreamSeriesEpisodeCount > 0) {
            warnings += syncMessage(SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, xtreamSeriesEpisodeCount)
        }
        if (insecureStreamCount > 0) {
            warnings += syncMessage(SyncMessageCode.WARN_M3U_INSECURE_STREAMS, insecureStreamCount)
        }

        return M3uImportStats(
            header = header,
            liveCount = liveCount,
            movieCount = movieCount,
            // Guide links carry over between #EXTM3U lines, so one bad link is reported per line.
            warnings = warnings.distinct()
        )
    }

    /**
     * Refuses to commit an import that would shrink the committed catalog to a small fraction
     * of its size. The same shrunk result from the same playlist is accepted on the
     * [M3U_SHRINK_CONFIRMATION_IMPORTS]th consecutive import, so a provider that really got
     * smaller (or a user who keeps refreshing it) is not blocked forever.
     */
    private fun enforceShrinkGuard(
        provider: Provider,
        previousCount: Int,
        newLiveCount: Int?,
        newMovieCount: Int?,
        allowCatalogShrink: Boolean
    ) {
        val newCount = (newLiveCount ?: 0) + (newMovieCount ?: 0)
        if (allowCatalogShrink || !isSuspiciousCatalogShrink(previousCount, newCount)) return
        // A managed playlist is written by the app from the user's own edits, so a smaller
        // file is always deliberate, never a provider outage.
        if (com.streamvault.domain.model.ManagedPlaylists.isManagedPlaylist(provider)) return
        val playlistUrl = provider.m3uUrl.ifBlank { provider.serverUrl }
        val signature = "$playlistUrl|live=$newLiveCount|movies=$newMovieCount"
        val refusal = shrinkRefusals.compute(provider.id) { _, current ->
            if (current != null && current.signature == signature) {
                current.copy(count = current.count + 1)
            } else {
                ShrinkRefusal(signature, 1)
            }
        } ?: ShrinkRefusal(signature, 1)
        if (refusal.count < M3U_SHRINK_CONFIRMATION_IMPORTS) {
            Log.w(
                M3U_IMPORTER_TAG,
                "Refused M3U catalog shrink provider=${provider.id} previous=$previousCount new=$newCount " +
                    "confirmation=${refusal.count}/$M3U_SHRINK_CONFIRMATION_IMPORTS"
            )
            throw CatalogShrinkRefused(
                "Playlist returned $newCount entries but the current catalog has $previousCount; " +
                    "kept the existing catalog. The smaller playlist is accepted if refreshing returns " +
                    "the same result ${M3U_SHRINK_CONFIRMATION_IMPORTS - refusal.count} more time(s)."
            )
        }
        Log.w(
            M3U_IMPORTER_TAG,
            "Accepting confirmed M3U catalog shrink provider=${provider.id} previous=$previousCount new=$newCount"
        )
    }

    private suspend fun openPlaylistStream(
        provider: Provider,
        block: suspend (StreamedPlaylist) -> Unit
    ) {
        val urlStr = provider.m3uUrl.ifBlank { provider.serverUrl }
        if (urlStr.startsWith("file:")) {
            java.io.File(java.net.URI(urlStr)).inputStream().use { input ->
                block(StreamedPlaylist(inputStream = input, contentLength = java.io.File(java.net.URI(urlStr)).length(), sourceName = urlStr))
            }
            return
        }

        val requestProfile = provider.toGenericRequestProfile(ownerTag = "provider:${provider.id}/m3u")
        retryTransient {
            val request = Request.Builder()
                .url(urlStr)
                .build()
                .withRequestProfile(requestProfile)
            okHttpClient.newCall(request).useCancellableResponse { response ->
                ensureSuccessfulPlaylistResponse(response, requestProfile)
                val body = response.body ?: throw IllegalStateException("Empty M3U response")
                body.byteStream().use { input ->
                    block(
                        StreamedPlaylist(
                            inputStream = input,
                            contentEncoding = response.header("Content-Encoding"),
                            contentLength = body.contentLength().takeIf { it >= 0L },
                            sourceName = urlStr,
                            declaredCharset = body.contentType()?.charset(null)
                        )
                    )
                }
            }
        }
    }

    private fun ensureSuccessfulPlaylistResponse(response: Response, requestProfile: HttpRequestProfile) {
        if (response.isSuccessful) return
        Log.w(
            M3U_IMPORTER_TAG,
            "Playlist request failed (${response.request.safeRequestIdentitySummary(requestProfile)}): HTTP ${response.code}"
        )
        if (response.code in 500..599 || response.code == 429) {
            // Transient — the retry wrapper will attempt again automatically.
            throw IOException("Transient HTTP ${response.code}")
        }
        // Non-transient failures: produce an actionable message so the user understands
        // exactly why this source was skipped (especially relevant for CombinedM3U profiles).
        val reason = when (response.code) {
            401 -> "subscription credentials were rejected (HTTP 401 Unauthorized) — check your username and password"
            403 -> "access was denied by the provider (HTTP 403 Forbidden) — your subscription may have expired or your IP is banned"
            404 -> "the playlist URL was not found on the server (HTTP 404 Not Found) — the provider URL may have changed"
            407 -> "a proxy authentication error occurred (HTTP 407) — check your network settings"
            else -> "the server returned an unexpected error (HTTP ${response.code})"
        }
        throw PlaylistDownloadException("Failed to download M3U playlist: $reason", response.code)
    }

    private fun maybeDecompressPlaylist(streamed: StreamedPlaylist): InputStream {
        val buffered = if (streamed.inputStream is BufferedInputStream) {
            streamed.inputStream
        } else {
            BufferedInputStream(streamed.inputStream, 64 * 1024)
        }
        buffered.mark(2)
        val first = buffered.read()
        val second = buffered.read()
        buffered.reset()
        val gzipMagic = first == 0x1f && second == 0x8b
        // Trust only the magic bytes: OkHttp already inflates Content-Encoding: gzip bodies, and a
        // ".gz" name can be served as plain text, so header/name hints would double-decompress.
        return if (gzipMagic) {
            GZIPInputStream(buffered, 64 * 1024)
        } else {
            buffered
        }
    }

    private suspend fun flushChannelBatch(
        providerId: Long,
        sessionId: Long,
        batch: MutableList<ChannelEntity>,
        secondaryCategories: MutableMap<Pair<Long, Long?>, List<Long>>
    ): Int {
        if (batch.isEmpty()) return 0
        val insertedCount = if (secondaryCategories.isEmpty()) {
            syncCatalogStore.stageM3uChannelBatch(providerId, sessionId, batch)
        } else {
            syncCatalogStore.stageM3uChannelBatch(providerId, sessionId, batch, secondaryCategories)
        }
        batch.clear()
        secondaryCategories.clear()
        return insertedCount
    }

    private suspend fun flushMovieBatch(providerId: Long, sessionId: Long, batch: MutableList<MovieEntity>): Int {
        if (batch.isEmpty()) return 0
        val insertedCount = syncCatalogStore.stageM3uMovieBatch(providerId, sessionId, batch)
        batch.clear()
        return insertedCount
    }

    private fun stableId(
        providerId: Long,
        contentType: ContentType,
        tvgId: String?,
        url: String,
        title: String,
        groupTitle: String?,
        hasher: StableLongHasher
    ): Long {
        val normalizedUrl = normalizeUrlForIdentity(url)
        val normalizedTvgId = tvgId?.trim()?.lowercase().orEmpty()
        val normalizedTitle = normalizeTextForIdentity(title)
        val normalizedGroup = normalizeTextForIdentity(groupTitle)
        val identity = if (normalizedTvgId.isNotBlank()) {
            "$providerId|${contentType.name}|tvg=$normalizedTvgId|url=$normalizedUrl"
        } else {
            "$providerId|${contentType.name}|url=$normalizedUrl|title=$normalizedTitle|group=$normalizedGroup"
        }
        return hasher.hash(identity)
    }

    private fun normalizeUrlForIdentity(url: String): String {
        val parsed = runCatching { URI(url) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase().orEmpty()
        val host = parsed?.host?.lowercase().orEmpty()
        val path = parsed?.path.orEmpty().trimEnd('/')
        val query = parsed?.query
            ?.split('&')
            ?.mapNotNull { pair ->
                val key = pair.substringBefore('=').lowercase()
                val value = pair.substringAfter('=', "")
                when (key) {
                    "token", "auth", "password", "username" -> null
                    else -> "$key=$value"
                }
            }
            ?.sorted()
            ?.joinToString("&")
            .orEmpty()
        return listOf(scheme, host, path, query)
            .joinToString("|")
            .ifBlank { url.trim().lowercase() }
    }

    private fun normalizeTextForIdentity(value: String?): String {
        return value.orEmpty().lowercase().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Applies [CatalogSizeLimits.maxM3uFieldLength] to one entry. Returns null (invalid entry) when
     * a field that defines the channel (name, group, tvg-id, tvg-name, URL, playback metadata) is
     * over-long, because dropping it would change identity or break playback. Purely optional
     * fields (logo, catch-up, language, country, rating, year, genre, user agent) are dropped
     * individually, e.g. a multi-KB `data:` logo yields a channel without a logo.
     */
    private fun boundEntryFields(entry: M3uParser.M3uEntry): M3uParser.M3uEntry? {
        val max = sizeLimits.maxM3uFieldLength
        fun String?.tooLong() = this != null && length > max
        if (entry.name.length > max || entry.groupTitle.length > max || entry.url.length > max ||
            entry.tvgId.tooLong() || entry.tvgName.tooLong() || entry.identityExternalId.tooLong()
        ) return null
        if (entry.playbackMetadata?.let(M3uPlaybackMetadataCodec::encode).tooLong()) return null
        fun String?.keep(): String? = if (tooLong()) null else this
        return entry.copy(
            tvgLogo = entry.tvgLogo.keep(),
            tvgLanguage = entry.tvgLanguage.keep(),
            tvgCountry = entry.tvgCountry.keep(),
            catchUp = entry.catchUp.keep(),
            catchUpType = entry.catchUpType.keep(),
            catchUpSource = entry.catchUpSource.keep(),
            timeshift = entry.timeshift.keep(),
            userAgent = entry.userAgent.keep(),
            rating = entry.rating.keep(),
            year = entry.year.keep(),
            genre = entry.genre.keep()
        )
    }

    /**
     * Caps total bytes (fatal) and per-line bytes (not fatal). A line longer than
     * [maximumLineBytes] is discarded up to its newline and replaced by
     * [M3uParser.OVERLONG_LINE_MARKER], which the parser counts as one invalid entry; at most one
     * line (plus the marker) is ever buffered.
     */
    private class BoundedInputStream(
        input: InputStream,
        private val maximumBytes: Long,
        private val maximumLineBytes: Int
    ) : java.io.FilterInputStream(input) {
        private val markerBytes = (M3uParser.OVERLONG_LINE_MARKER + "\n").toByteArray(Charsets.US_ASCII)
        private val chunk = ByteArray(CHUNK_SIZE)
        private var chunkPos = 0
        private var chunkLen = 0
        private val line = ByteArray(maxOf(maximumLineBytes, markerBytes.size) + 2)
        private var lineLen = 0
        private var discarding = false
        private var skipLfAfterMarker = false
        private var readyPos = 0
        private var readyLen = 0
        private var readBytes = 0L
        private var sourceEnded = false

        override fun read(): Int {
            if (readyPos >= readyLen && !fill()) return -1
            return line[readyPos++].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (readyPos >= readyLen && !fill()) return -1
            val count = minOf(length, readyLen - readyPos)
            System.arraycopy(line, readyPos, buffer, offset, count)
            readyPos += count
            return count
        }

        override fun skip(n: Long): Long {
            var skipped = 0L
            while (skipped < n && read() >= 0) skipped++
            return skipped
        }

        override fun available(): Int = readyLen - readyPos
        override fun markSupported(): Boolean = false
        override fun mark(readlimit: Int) = Unit
        override fun reset() = throw IOException("mark/reset not supported")

        /** Prepares the next line (or marker) in [line]; false at end of input. */
        private fun fill(): Boolean {
            readyPos = 0
            readyLen = 0
            while (true) {
                if (chunkPos >= chunkLen) {
                    val n = if (sourceEnded) -1 else `in`.read(chunk, 0, chunk.size)
                    if (n < 0) {
                        sourceEnded = true
                        return when {
                            discarding -> { discarding = false; emitMarker() }
                            lineLen > 0 -> { readyLen = lineLen; lineLen = 0; true }
                            else -> false
                        }
                    }
                    if (n == 0) continue
                    readBytes += n
                    if (readBytes > maximumBytes) throw CatalogAdmissionExceeded("M3U decompressed byte limit exceeded")
                    chunkPos = 0
                    chunkLen = n
                }
                val b = chunk[chunkPos++]
                // A bare CR (classic Mac playlists) is a terminator too. CR/LF bytes are passed
                // through untouched, so a CRLF pair is a CR segment followed by an LF segment that
                // downstream line readers still see as one terminator.
                if (skipLfAfterMarker) {
                    skipLfAfterMarker = false
                    // The marker already ends with its own terminator; drop the LF of a CRLF pair.
                    if (b == NEWLINE) continue
                }
                if (b == NEWLINE || b == CARRIAGE_RETURN) {
                    if (discarding) {
                        discarding = false
                        skipLfAfterMarker = b == CARRIAGE_RETURN
                        return emitMarker()
                    }
                    line[lineLen++] = b
                    readyLen = lineLen
                    lineLen = 0
                    return true
                }
                if (discarding) continue
                if (lineLen >= maximumLineBytes) {
                    discarding = true
                    lineLen = 0
                    continue
                }
                line[lineLen++] = b
            }
        }

        private fun emitMarker(): Boolean {
            System.arraycopy(markerBytes, 0, line, 0, markerBytes.size)
            lineLen = 0
            readyLen = markerBytes.size
            return true
        }

        private companion object {
            const val CHUNK_SIZE = 64 * 1024
            const val NEWLINE = '\n'.code.toByte()
            const val CARRIAGE_RETURN = '\r'.code.toByte()
        }
    }

    private fun manualCategoryId(providerId: Long, type: ContentType, hasher: StableLongHasher): Long =
        hasher.hash("m3u-manual-category:$providerId:${type.name}").coerceAtLeast(1L)

    private fun com.streamvault.data.local.entity.M3uClassificationOverrideEntity.toSeriesAssignment(): M3uSeriesAssignment? {
        val name = seriesName?.takeIf(String::isNotBlank) ?: return null
        return M3uSeriesAssignment(
            seriesName = name,
            seasonNumber = seasonNumber ?: 1,
            episodeNumber = episodeNumber ?: 0,
            episodeTitle = episodeTitle
        )
    }
}

/**
 * A playlist download/validation failure whose message is already user-actionable (HTTP status
 * explanation or URL-policy rejection). [SyncErrorSanitizer] keeps the message (after URL and
 * credential redaction) instead of collapsing it to a generic "Playlist download failed.".
 */
internal class PlaylistDownloadException(message: String, val statusCode: Int? = null) : IllegalStateException(message)

internal class CatalogAdmissionExceeded(message: String) : IllegalStateException(message)

/** A refresh that would drastically shrink the committed catalog; nothing was committed. */
internal class CatalogShrinkRefused(message: String) : IllegalStateException(message)
