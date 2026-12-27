package com.streamvault.data.repository

import com.streamvault.data.util.containsCjk
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.data.util.rethrowIfCancellation
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.tracing.Trace
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelBrowseEntity
import com.streamvault.data.local.entity.ChannelPickerRow
import com.streamvault.data.local.entity.LiveCategoryCount
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.remote.stalker.StalkerLogoUrlResolver
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.data.util.rankSearchResults
import com.streamvault.data.util.toFtsPrefixQuery
import com.streamvault.data.util.toSqlPrefixLikePattern
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ChannelQualityOption
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.model.LiveChannelVariantAttributes
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.ChannelPage
import com.streamvault.domain.repository.ChannelPickerEntry
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.util.ChannelNormalizer
import com.streamvault.domain.util.SearchTextNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelRepositoryImpl @Inject constructor(
    private val channelDao: ChannelDao,
    private val categoryDao: CategoryDao,
    private val favoriteDao: FavoriteDao,
    private val categoryFlowCache: ChannelCategoryFlowCache,
    private val preferencesRepository: PreferencesRepository,
    private val parentalControlManager: com.streamvault.domain.manager.ParentalControlManager,
    private val xtreamStreamUrlResolver: XtreamStreamUrlResolver,
    private val providerSnapshotDao: ProviderSnapshotDao,
    private val providerConfigurationCodec: ProviderConfigurationCodec,
    private val foldedSearch: FoldedCatalogSearch
) : ChannelRepository {
    private companion object {
        const val TAG = "ChannelRepository"
        const val CATEGORY_FLOW_BUILD_TRACE = "StreamVault.CategoryFlow.Build"
        const val GLOBAL_SEARCH_LIMIT = 500
        const val FILTERED_SEARCH_LIMIT = 5_000
        const val CATEGORY_SEARCH_LIMIT = 300
        const val MIN_SEARCH_QUERY_LENGTH = 2
        const val SEARCH_FALLBACK_PAGE_SIZE = 512
        const val ADJACENT_PAGE_SIZE = 64
        // Past this many rows without a channel to play, waiting for the whole list is as fast.
        const val ADJACENT_SCAN_LIMIT = 2_000
    }

    private data class ChannelPresentationSettings(
        val numberingMode: ChannelNumberingMode,
        val groupingMode: LiveChannelGroupingMode,
        val labelMode: GroupedChannelLabelMode,
        val preferenceMode: LiveVariantPreferenceMode,
        val preferredVariants: Map<String, Long>,
        val observedQualities: Map<Long, LiveChannelObservedQuality>,
        val catchUpFallbackAvailable: Boolean
    )

    private data class ChannelPageInputs(
        val entities: List<ChannelBrowseEntity>,
        val level: Int,
        val unlockedCats: Set<Long>,
        val settings: ChannelPresentationSettings,
        val hiddenIds: Set<Long>,
        val hideDecorativeRows: Boolean
    )

    private data class RequestedChannelInputs(
        val requested: List<ChannelBrowseEntity>,
        val pool: List<ChannelBrowseEntity>,
        val level: Int,
        val settings: ChannelPresentationSettings,
        val hideDecorativeRows: Boolean
    )

    /** Everything a built row depends on, apart from its database rows. */
    private data class RowInputs(
        val groupingMode: LiveChannelGroupingMode,
        val labelMode: GroupedChannelLabelMode,
        val preferenceMode: LiveVariantPreferenceMode,
        val catchUpFallbackAvailable: Boolean,
        val preferredVariantId: Long?,
        val observedQualities: List<LiveChannelObservedQuality?>,
        val stalkerPortalUrl: String?
    )

    private class BuiltRow(val entities: List<ChannelBrowseEntity>, val inputs: RowInputs, val channel: Channel)

    /**
     * Keeps the rows of the previous page build that did not change. A larger page reads all its rows
     * again, so nothing is doubled or skipped when the table changed, but only builds the new ones.
     */
    private class RowReuse(private val previous: Map<String, BuiltRow>) {
        val rows = HashMap<String, BuiltRow>()

        fun channel(
            key: String,
            entities: List<ChannelBrowseEntity>,
            settings: ChannelPresentationSettings,
            stalkerPortalUrl: String?,
            build: () -> Channel
        ): Channel {
            val first = entities.first()
            val inputs = RowInputs(
                groupingMode = settings.groupingMode,
                labelMode = settings.labelMode,
                preferenceMode = settings.preferenceMode,
                catchUpFallbackAvailable = settings.catchUpFallbackAvailable,
                preferredVariantId = settings.preferredVariants["${first.providerId}|${first.logicalGroupId.trim()}"],
                observedQualities = entities.map { settings.observedQualities[it.id] },
                stalkerPortalUrl = stalkerPortalUrl
            )
            val row = previous[key]?.takeIf { it.inputs == inputs && it.entities == entities }
                ?: BuiltRow(entities, inputs, build())
            rows[key] = row
            return row.channel
        }
    }

    /** Rows of the last paged list. Only one, so it never holds more than the list on screen. */
    @Volatile
    private var lastPageRows: Map<String, BuiltRow> = emptyMap()

    /**
     * True when the two settings differ in observed stream quality at most, and in no way that
     * would change the list built from [entities]. The player saves an observation for every
     * stream it starts, so rebuilding a large list for each one competes with playback.
     */
    private fun onlyIrrelevantObservationsDiffer(
        old: ChannelPresentationSettings,
        new: ChannelPresentationSettings,
        entities: List<ChannelBrowseEntity>
    ): Boolean {
        // Identical observations mean something else emitted; leave that to rebuild as before.
        if (old.observedQualities == new.observedQualities) return false
        if (new.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS) return true
        val observed = old.observedQualities.keys + new.observedQualities.keys
        val groupOfObserved = entities.filter { it.id in observed }.associate { it.id to channelGroupKey(it) }
        val groupSizes = HashMap<String, Int>()
        val observedGroups = groupOfObserved.values.toHashSet()
        entities.forEach { entity ->
            val key = channelGroupKey(entity)
            if (key in observedGroups) groupSizes[key] = (groupSizes[key] ?: 0) + 1
        }
        val competing = groupOfObserved.filterValues { (groupSizes[it] ?: 0) > 1 }.keys
        return relevantObservations(old.observedQualities, groupOfObserved, competing, new.preferenceMode) ==
            relevantObservations(new.observedQualities, groupOfObserved, competing, new.preferenceMode)
    }

    /**
     * The parts of [observations] a grouped list depends on: the height of any listed stream, and
     * for streams [competing] with another variant everything [variantScore] and its tie-breaks read.
     */
    private fun relevantObservations(
        observations: Map<Long, LiveChannelObservedQuality>,
        groupOfObserved: Map<Long, String>,
        competing: Set<Long>,
        preferenceMode: LiveVariantPreferenceMode
    ): Map<Long, LiveChannelObservedQuality> {
        // Outside stability mode the time only breaks ties, so only the order within a group counts.
        val timeRanks: Map<String, List<Long>> = competing
            .groupBy({ groupOfObserved.getValue(it) }, { observations[it]?.lastSuccessfulAt ?: 0L })
            .mapValues { (_, times) -> times.filter { it > 0L }.distinct().sorted() }
        return groupOfObserved.keys.associateWith { id ->
            val quality = observations[id] ?: LiveChannelObservedQuality()
            if (id !in competing) {
                LiveChannelObservedQuality(lastObservedHeight = quality.lastObservedHeight)
            } else {
                LiveChannelObservedQuality(
                    lastObservedHeight = quality.lastObservedHeight,
                    lastObservedBitrate = if (preferenceMode == LiveVariantPreferenceMode.OBSERVED_ONLY) {
                        quality.lastObservedBitrate / 250_000
                    } else {
                        0
                    },
                    lastObservedFrameRate = quality.lastObservedFrameRate.toInt().toFloat(),
                    successCount = quality.successCount,
                    lastSuccessfulAt = if (preferenceMode == LiveVariantPreferenceMode.STABILITY_FIRST) {
                        quality.lastSuccessfulAt
                    } else {
                        timeRanks.getValue(groupOfObserved.getValue(id)).indexOf(quality.lastSuccessfulAt) + 1L
                    }
                )
            }
        }
    }

    override fun getChannels(providerId: Long): Flow<List<Channel>> =
        observeChannels(channelDao.getByProvider(providerId), providerId)

    override fun getChannelCount(providerId: Long): Flow<Int> =
        preferencesRepository.hideDecorativeLiveRows.flatMapLatest { hideDecorativeRows ->
            if (hideDecorativeRows) {
                channelDao.getCount(providerId)
            } else {
                channelDao.getRawCount(providerId)
            }
        }

    override fun getChannelsByCategory(providerId: Long, categoryId: Long): Flow<List<Channel>> =
        observeChannels(channelFlow(providerId, categoryId), providerId, categoryId)

    override fun getChannelsByCategoryPage(providerId: Long, categoryId: Long, limit: Int): Flow<ChannelPage> =
        observeChannelPage(channelFlowPage(providerId, categoryId, limit), providerId, categoryId, paged = true)

    override fun searchChannelsByCategoryPaged(
        providerId: Long,
        categoryId: Long,
        query: String,
        limit: Int
    ): Flow<ChannelPage> = observeChannelPage(
        searchChannelEntities(providerId, categoryId, query, limit),
        providerId,
        categoryId,
        paged = true
    )

    // Every list keeps the order of its query (number, playlist position, id), so the player steps
    // through channels as the Live list shows them.
    override fun getChannelsByNumber(providerId: Long, categoryId: Long): Flow<List<Channel>> =
        observeChannels(channelFlow(providerId, categoryId), providerId, categoryId)

    override fun getChannelsWithoutErrors(providerId: Long, categoryId: Long): Flow<List<Channel>> =
        observeChannels(channelFlowWithoutErrors(providerId, categoryId), providerId, categoryId)

    override fun getChannelsPreferringHealthy(providerId: Long, categoryId: Long): Flow<List<Channel>> =
        observeChannelPage(channelFlow(providerId, categoryId), providerId, categoryId, preferHealthy = true)
            .map { it.channels }

    override fun getChannelsWithoutErrorsPage(
        providerId: Long,
        categoryId: Long,
        limit: Int
    ): Flow<List<Channel>> =
        observeChannels(channelFlowWithoutErrorsPage(providerId, categoryId, limit), providerId, categoryId)

    override suspend fun getChannelsByCategoryPageOffset(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        offset: Int
    ): List<Channel> = channelPageOneShot(providerId, categoryId, limit, offset, withoutErrors = false).channels

    override fun observeProtectedChannelIds(providerId: Long): Flow<Set<Long>> =
        channelDao.observeProtectedIds(providerId).map { it.toSet() }

    override suspend fun getChannelsPageSnapshot(providerId: Long, limit: Int, offset: Int): ChannelPage =
        channelPageOneShot(providerId, ChannelRepository.ALL_CHANNELS_ID, limit, offset, withoutErrors = false)

    override suspend fun getChannelsWithoutErrorsPageOffset(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        offset: Int
    ): List<Channel> = channelPageOneShot(providerId, categoryId, limit, offset, withoutErrors = true).channels

    private suspend fun channelPageOneShot(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        offset: Int,
        withoutErrors: Boolean
    ): ChannelPage = withContext(Dispatchers.Default) {
        val settings = currentPresentationSettings()
        val level = preferencesRepository.parentalControlLevel.first()
        val unlockedCats = parentalControlManager.unlockedCategoriesForProvider(providerId).first()
        val hiddenIds = preferencesRepository.getHiddenChannelIds(providerId).first()
        val hideDecorativeRows = preferencesRepository.hideDecorativeLiveRows.first()
        val entities = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            if (withoutErrors) channelDao.getByProviderWithoutErrorsBrowsePageOffset(providerId, limit, offset)
            else channelDao.getByProviderBrowsePageOffset(providerId, limit, offset)
        } else {
            if (withoutErrors) channelDao.getByCategoryWithoutErrorsBrowsePageOffset(providerId, categoryId, limit, offset)
            else channelDao.getByCategoryBrowsePageOffset(providerId, categoryId, limit, offset)
        }
        val categoryUnlocked = isBrowsedCategoryUnlocked(categoryId, unlockedCats)
        val filtered = applyVisibilityFilter(entities, level, unlockedCats, hideDecorativeRows, categoryUnlocked)
            .filterNot { it.id in hiddenIds }
        val presented = buildPresentedChannels(
            filtered,
            settings,
            unlockedCats,
            categoryUnlocked = categoryUnlocked,
            stalkerPortalUrlForProvider = { stalkerPortalRoot(providerId) }
        )
        ChannelPage(applyNumbering(presented, settings.numberingMode, offset), rawRowCount = entities.size)
    }

    override suspend fun getChannelPickerEntries(
        providerId: Long,
        categoryId: Long
    ): List<ChannelPickerEntry> = withContext(Dispatchers.Default) {
        val rows = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            channelDao.getPickerRows(providerId)
        } else {
            channelDao.getPickerRowsByCategory(providerId, categoryId)
        }
        val settings = currentPresentationSettings()
        val level = preferencesRepository.parentalControlLevel.first()
        val unlockedCats = parentalControlManager.unlockedCategoriesForProvider(providerId).first()
        val hiddenIds = preferencesRepository.getHiddenChannelIds(providerId).first()
        val hideDecorativeRows = preferencesRepository.hideDecorativeLiveRows.first()
        buildPickerEntries(
            rows.map { it.toBrowseEntity() }, level, unlockedCats, settings, hiddenIds, hideDecorativeRows,
            isBrowsedCategoryUnlocked(categoryId, unlockedCats)
        )
    }

    override fun observeChannelPickerEntries(providerId: Long): Flow<List<ChannelPickerEntry>> =
        observePageInputs(
            channelDao.observePickerRows(providerId).map { rows -> rows.map { it.toBrowseEntity() } },
            providerId
        ).map { (entities, level, unlockedCats, settings, hiddenIds, hideDecorativeRows) ->
            buildPickerEntries(entities, level, unlockedCats, settings, hiddenIds, hideDecorativeRows)
        }.flowOn(Dispatchers.Default)

    private fun buildPickerEntries(
        entities: List<ChannelBrowseEntity>,
        level: Int,
        unlockedCats: Set<Long>,
        settings: ChannelPresentationSettings,
        hiddenIds: Set<Long>,
        hideDecorativeRows: Boolean,
        categoryUnlocked: Boolean = false
    ): List<ChannelPickerEntry> {
        val visible = applyVisibilityFilter(entities, level, unlockedCats, hideDecorativeRows, categoryUnlocked)
            .filterNot { it.id in hiddenIds }
        val groups: Collection<List<ChannelBrowseEntity>> =
            if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS) {
                visible.map(::listOf)
            } else {
                visible.groupByTo(linkedMapOf(), ::channelGroupKey).values
            }
        return groups.mapIndexed { index, group ->
            var shown = group.first()
            val name: String
            val canonicalName: String
            // Only a real group needs the variants scored, to know which one stands for it.
            if (settings.groupingMode != LiveChannelGroupingMode.RAW_VARIANTS && group.size > 1) {
                val channel = buildGroupedChannels(group, settings, { null }).single()
                shown = group.first { it.id == channel.id }
                name = channel.name
                canonicalName = channel.canonicalName
            } else {
                val classified = ChannelNormalizer.classify(shown.name, shown.providerId).canonicalName
                if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS) {
                    name = shown.name
                    canonicalName = classified
                } else {
                    canonicalName = classified.ifBlank { shown.name }
                    name = if (settings.labelMode == GroupedChannelLabelMode.ORIGINAL_PROVIDER_LABEL) {
                        shown.name
                    } else {
                        canonicalName
                    }
                }
            }
            val unlocked = categoryUnlocked || (shown.categoryId != null && shown.categoryId in unlockedCats)
            ChannelPickerEntry(
                id = shown.id,
                name = name,
                providerId = shown.providerId,
                categoryId = shown.categoryId,
                isAdult = shown.isAdult && !unlocked,
                isUserProtected = shown.isUserProtected && !unlocked,
                number = if (settings.numberingMode == ChannelNumberingMode.GROUP) index + 1 else shown.number,
                variantIds = group.map { it.id },
                variantNames = group.map { it.name },
                canonicalName = canonicalName,
                groupTitle = shown.groupTitle,
                streamUrl = shown.streamUrl,
                epgChannelId = shown.epgChannelId,
                streamId = shown.streamId
            )
        }
    }

    override suspend fun getPickedChannel(entry: ChannelPickerEntry): Channel? =
        getPickedChannels(listOf(entry))[entry.id]

    override suspend fun getPickedChannels(entries: List<ChannelPickerEntry>): Map<Long, Channel> =
        withContext(Dispatchers.Default) {
            if (entries.isEmpty()) return@withContext emptyMap()
            val settings = currentPresentationSettings()
            val built = HashMap<Long, Channel>()
            entries.groupBy { it.providerId }.forEach { (providerId, picked) ->
                // SQLite on Android 7-10 caps bound variables at 999.
                val entities = picked.flatMap { it.variantIds }.chunked(500)
                    .flatMap { ids -> channelDao.getBrowseByIds(providerId, ids) }
                    .sortedWith(compareBy<ChannelBrowseEntity>({ it.number }, { it.sortOrder }, { it.id }))
                val portalUrl = withContext(Dispatchers.IO) { stalkerPortalRoot(providerId) }
                val byRawId = buildRawVariantLookup(
                    buildPresentedChannels(entities, settings, emptySet(), stalkerPortalUrlForProvider = { portalUrl })
                )
                picked.forEach { entry ->
                    byRawId[entry.id]?.let { channel ->
                        // Lock flags and number as listed: a category unlock may be gone by now.
                        built.put(
                            entry.id,
                            channel.copy(
                                isAdult = entry.isAdult,
                                isUserProtected = entry.isUserProtected,
                                number = entry.number,
                                numberVisible = settings.numberingMode != ChannelNumberingMode.HIDDEN
                            )
                        )
                    }
                }
            }
            built
        }

    private fun ChannelPickerRow.toBrowseEntity() = ChannelBrowseEntity(
        id = id,
        name = name,
        streamUrl = streamUrl,
        categoryId = categoryId,
        number = number,
        sortOrder = sortOrder,
        providerId = providerId,
        isAdult = isAdult,
        isUserProtected = isUserProtected,
        logicalGroupId = logicalGroupId,
        errorCount = errorCount,
        groupTitle = groupTitle,
        epgChannelId = epgChannelId,
        streamId = streamId
    )

    override suspend fun getAdjacentChannel(
        providerId: Long,
        channelId: Long,
        direction: Int,
        skip: (Channel) -> Boolean
    ): Channel? = withContext(Dispatchers.Default) {
        val settings = currentPresentationSettings()
        val level = preferencesRepository.parentalControlLevel.first()
        val unlockedCats = parentalControlManager.unlockedCategoriesForProvider(providerId).first()
        val hiddenIds = preferencesRepository.getHiddenChannelIds(providerId).first()
        val hideDecorativeRows = preferencesRepository.hideDecorativeLiveRows.first()
        val portalUrl = withContext(Dispatchers.IO) { stalkerPortalRoot(providerId) }
        val listOrder = compareBy<ChannelBrowseEntity>({ it.number }, { it.sortOrder }, { it.id })

        fun visible(rows: List<ChannelBrowseEntity>) =
            applyVisibilityFilter(rows, level, unlockedCats, hideDecorativeRows).filterNot { it.id in hiddenIds }

        // The rows of the list entry [row] belongs to; the entry stands where the first of them is.
        suspend fun entryRows(row: ChannelBrowseEntity): List<ChannelBrowseEntity> =
            if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS || row.logicalGroupId.isBlank()) {
                listOf(row)
            } else {
                visible(channelDao.getByLogicalGroupId(providerId, row.logicalGroupId)).sortedWith(listOrder)
            }

        fun present(rows: List<ChannelBrowseEntity>): Channel = applyNumbering(
            buildPresentedChannels(rows, settings, unlockedCats, stalkerPortalUrlForProvider = { portalUrl }),
            settings.numberingMode
        ).single().let { channel ->
            if (settings.numberingMode == ChannelNumberingMode.GROUP) channel.copy(number = 0) else channel
        }

        val from = channelDao.getBrowseById(channelId)
            ?.takeIf { it.providerId == providerId && visible(listOf(it)).isNotEmpty() }
            ?: return@withContext null
        val fromRows = entryRows(from)
        // A variant that does not stand for its group is not found by the list either.
        if (fromRows.isEmpty() || present(fromRows).id != channelId) return@withContext null

        val head = fromRows.first()
        var cursor = head
        var wrapped = false
        var scanned = 0
        while (scanned < ADJACENT_SCAN_LIMIT) {
            val rows = if (direction > 0) {
                channelDao.getByProviderBrowseAfter(
                    providerId, cursor.number, cursor.sortOrder, cursor.id, ADJACENT_PAGE_SIZE
                )
            } else {
                channelDao.getByProviderBrowseBefore(
                    providerId, cursor.number, cursor.sortOrder, cursor.id, ADJACENT_PAGE_SIZE
                )
            }
            if (rows.isEmpty()) {
                if (wrapped) break
                wrapped = true
                val edge = if (direction > 0) Int.MIN_VALUE else Int.MAX_VALUE
                val edgeId = if (direction > 0) Long.MIN_VALUE else Long.MAX_VALUE
                cursor = head.copy(number = edge, sortOrder = edge, id = edgeId)
                continue
            }
            for (row in visible(rows)) {
                val members = entryRows(row)
                if (members.firstOrNull()?.id != row.id) continue
                // Back where it started: there is no other channel to step to.
                if (row.id == head.id) return@withContext present(fromRows)
                val channel = present(members)
                if (!skip(channel)) return@withContext channel
            }
            scanned += rows.size
            cursor = rows.last()
        }
        null
    }

    override fun searchChannelsByCategory(providerId: Long, categoryId: Long, query: String): Flow<List<Channel>> =
        searchChannelEntities(providerId, categoryId, query, CATEGORY_SEARCH_LIMIT)
            .let { flow -> observeChannels(flow, providerId, categoryId) }

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        categoryFlowCache.getOrCreate(providerId) { buildCategoriesFlow(providerId) }

    override suspend fun getCategoriesSnapshot(providerId: Long): List<Category> =
        buildCategoriesFlow(providerId).first()

    private fun buildCategoriesFlow(providerId: Long): Flow<List<Category>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.LIVE.name),
            decorativeAwareCategoryCountFlow(providerId),
            preferencesRepository.parentalControlLevel,
            parentalControlManager.unlockedCategoriesForProvider(providerId)
        ) { categories: List<CategoryEntity>, categoryCounts: List<LiveCategoryCount>, level: Int, unlockedCats: Set<Long> ->
            Trace.beginSection(CATEGORY_FLOW_BUILD_TRACE)
            try {
                val countMap = categoryCounts.associateBy { count -> count.categoryId }
                val countedCategories = categories.map { entity ->
                    val counts = countMap[entity.categoryId]
                    entity.toDomain().copy(count = counts?.itemCount ?: 0, primaryCount = counts?.primaryCount ?: 0)
                }
                val visibleCategories = if (level >= 3) {
                    countedCategories.filter { category -> !category.isAdult && !category.isUserProtected }
                } else {
                    countedCategories
                }
                val filteredCategories = visibleCategories.map { category ->
                    if (level < 3 && unlockedCats.contains(category.id)) {
                        category.copy(isUserProtected = false)
                    } else {
                        category
                    }
                }

                val allChannelsCategory = Category(
                    id = ChannelRepository.ALL_CHANNELS_ID,
                    name = "All Channels",
                    type = ContentType.LIVE,
                    // A channel listed under several groups is in each group count but belongs to one primary.
                    count = filteredCategories.sumOf(Category::countForTotals)
                )

                listOf(allChannelsCategory) + filteredCategories
            } finally {
                Trace.endSection()
            }
        }.flowOn(Dispatchers.Default)

    override fun searchChannels(providerId: Long, query: String): Flow<List<Channel>> {
        val favoritesFlow = favoriteDao.getGlobalByType(providerId, ContentType.LIVE.name)
        return flow {
            // Hidden and protected channels are dropped after the query, so read further when there are any.
            val hiddenCategoryIds = preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE).first()
            val includeProtected = AdultContentVisibilityPolicy.showInAggregatedSurfaces(
                preferencesRepository.parentalControlLevel.first()
            )
            val nothingHidden = hiddenCategoryIds.isEmpty() && includeProtected &&
                preferencesRepository.getHiddenChannelIds(providerId).first().isEmpty()
            val limit = if (nothingHidden) GLOBAL_SEARCH_LIMIT else FILTERED_SEARCH_LIMIT
            // Before variants are grouped, so that a hidden one is never the one that stands for the channel.
            emitAll(
                searchChannelEntities(
                    providerId, ChannelRepository.ALL_CHANNELS_ID, query, limit, hiddenCategoryIds, includeProtected
                ).map { rows -> rows.outsideCategories(hiddenCategoryIds, includeProtected) }
            )
        }
            .let { flow -> observeChannels(flow, providerId) }
            .map { channels ->
                channels.rankSearchResults(query) { channel ->
                    buildString {
                        append(channel.name)
                        append(' ')
                        append(channel.canonicalName)
                        channel.currentVariant?.originalName?.let {
                            append(' ')
                            append(it)
                        }
                    }
                }
            }
            .combine(favoritesFlow) { channels, favorites ->
                val favoriteIds = favorites.map { it.contentId }.toSet()
                channels.map { channel ->
                    if (channel.allVariantRawIds().any(favoriteIds::contains)) {
                        channel.copy(isFavorite = true)
                    } else {
                        channel
                    }
                }
            }
            .flowOn(Dispatchers.Default)
    }

    // Note: getChannel(channelId) returns the channel even when hidden — callers
    // look up a specific channel by id (e.g. HiddenChannelsDialog resolves the
    // hidden set back to Channel objects), they must not be gated by visibility.
    override suspend fun getChannel(channelId: Long): Channel? {
        val entity = channelDao.getBrowseById(channelId) ?: return null
        val stalkerPortalUrl = withContext(Dispatchers.IO) {
            stalkerPortalRoot(entity.providerId)
        }
        val settings = currentPresentationSettings()
        val observation = settings.observedQualities[channelId]
        if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS || entity.logicalGroupId.isBlank()) {
            return entity.toPresentedRawChannel(observation, stalkerPortalUrl, settings.catchUpFallbackAvailable)
        }
        val groupedEntities = channelDao.getByLogicalGroupId(entity.providerId, entity.logicalGroupId)
            .ifEmpty { listOf(entity) }
        return buildGroupedChannels(
            groupedEntities,
            settings,
            stalkerPortalUrlForProvider = { stalkerPortalUrl }
        ).firstOrNull()
    }

    override suspend fun withReplayMetadata(channelId: Long, streamInfo: StreamInfo): StreamInfo =
        streamInfo.withM3uReplayMetadata(channelDao.getById(channelId)?.playbackMetadataJson)

    override suspend fun getStreamInfo(channel: Channel, preferStableUrl: Boolean): Result<StreamInfo> = try {
        val persistedChannel = channelDao.getById(channel.selectedVariantId)
            ?: channelDao.getById(channel.id)
        xtreamStreamUrlResolver.resolveAndCommitMetadata(
            url = channel.streamUrl,
            fallbackProviderId = channel.providerId,
            fallbackStreamId = channel.streamId.takeIf { it > 0L }
                ?: channel.epgChannelId?.toLongOrNull()
                ?: channel.id.takeIf { it > 0L },
            fallbackContentType = ContentType.LIVE,
            preferStableUrl = preferStableUrl
        )?.let { resolvedStream ->
            Result.success(
                StreamInfo(
                    url = resolvedStream.url,
                    title = channel.name,
                    headers = resolvedStream.headers,
                    userAgent = resolvedStream.userAgent,
                    playbackTransportPolicy = resolvedStream.playbackTransportPolicy,
                    allowInvalidSsl = resolvedStream.allowInvalidSsl,
                    proxyHost = resolvedStream.proxyHost,
                    proxyPort = resolvedStream.proxyPort,
                    streamType = StreamType.fromContainerExtension(resolvedStream.containerExtension),
                    containerExtension = resolvedStream.containerExtension,
                    expirationTime = resolvedStream.expirationTime,
                    playbackContentKind = PlaybackContentKind.LIVE,
                    livePlaybackIdentity = LivePlaybackIdentity(channel.providerId, channel.id)
                ).withM3uPlaybackMetadata(persistedChannel?.playbackMetadataJson)
            )
        } ?: Result.error("No stream URL available for channel: ${channel.name}")
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        Result.error(e.message ?: "Failed to resolve stream URL for channel: ${channel.name}", e)
    }

    override suspend fun refreshChannels(providerId: Long): Result<Unit> =
        Result.success(Unit)

    override fun getChannelsByIds(ids: List<Long>, includeHidden: Boolean): Flow<List<Channel>> =
        observeChannelsByIds(ids, includeHidden, hiddenCategoryIds = emptySet(), includeProtected = true)

    override fun getVisibleChannelsByIds(
        ids: List<Long>, hiddenCategoryIds: Set<Long>, includeProtected: Boolean
    ): Flow<List<Channel>> =
        observeChannelsByIds(ids, includeHidden = false, hiddenCategoryIds, includeProtected)

    private fun List<ChannelBrowseEntity>.outsideCategories(
        hiddenCategoryIds: Set<Long>, includeProtected: Boolean
    ): List<ChannelBrowseEntity> =
        if (hiddenCategoryIds.isEmpty() && includeProtected) this else filterNot {
            it.categoryId in hiddenCategoryIds || !includeProtected && (it.isAdult || it.isUserProtected)
        }

    private fun observeChannelsByIds(
        ids: List<Long>, includeHidden: Boolean, hiddenCategoryIds: Set<Long>, includeProtected: Boolean
    ): Flow<List<Channel>> {
        if (ids.isEmpty()) return flowOf(emptyList())
        // SQLite on Android 7-10 caps bound variables at 999; chunk the IN (...) queries.
        return observeInChunks(ids.distinct()) { chunk -> channelDao.getByIds(chunk) }.flatMapLatest { requestedEntities ->
            if (requestedEntities.isEmpty()) {
                return@flatMapLatest flowOf(emptyList())
            }
            val logicalGroupIds = requestedEntities.mapNotNull { entity ->
                entity.logicalGroupId.takeIf(String::isNotBlank)
            }.distinct()
            val entityPoolFlow = if (logicalGroupIds.isEmpty()) {
                flowOf(requestedEntities)
            } else {
                observeInChunks(logicalGroupIds) { chunk -> channelDao.getByLogicalGroupIds(chunk) }
            }
            val hiddenIdsFlow: Flow<Set<Long>> = if (includeHidden) {
                flowOf(emptySet<Long>())
            } else {
                val providerIds = requestedEntities.map(ChannelBrowseEntity::providerId).distinct()
                combine(providerIds.map(preferencesRepository::getHiddenChannelIds)) { sets ->
                    sets.flatMapTo(mutableSetOf<Long>()) { it }
                }
            }
            combine(
                combine(flowOf(requestedEntities), entityPoolFlow, hiddenIdsFlow) { requested, pool, hiddenIds ->
                    fun List<ChannelBrowseEntity>.shown() =
                        filterNot { it.id in hiddenIds }.outsideCategories(hiddenCategoryIds, includeProtected)
                    requested.shown() to pool.shown()
                },
                preferencesRepository.parentalControlLevel,
                currentPresentationSettingsFlow(),
                preferencesRepository.hideDecorativeLiveRows
            ) { (requested, entityPool), level, settings, hideDecorativeRows ->
                RequestedChannelInputs(requested, entityPool, level, settings, hideDecorativeRows)
            }.distinctUntilChanged { old, new ->
                old == new.copy(settings = new.settings.copy(observedQualities = old.settings.observedQualities)) &&
                    onlyIrrelevantObservationsDiffer(old.settings, new.settings, new.pool)
            }.map { (requested, entityPool, level, settings, hideDecorativeRows) ->
                val filteredRequested = applyVisibilityFilter(requested, level, emptySet(), hideDecorativeRows)
                val filteredPool = applyVisibilityFilter(entityPool, level, emptySet(), hideDecorativeRows)
                val stalkerPortalUrls = (requested + filteredPool)
                    .asSequence()
                    .map(ChannelBrowseEntity::providerId)
                    .distinct()
                    .associateWith(::stalkerPortalRoot)
                buildChannelsForRequestedIds(
                    requestedIds = ids,
                    requestedEntities = filteredRequested,
                    entityPool = filteredPool.ifEmpty { filteredRequested },
                    settings = settings,
                    stalkerPortalUrlForProvider = { providerId -> stalkerPortalUrls[providerId] }
                )
            }.flowOn(Dispatchers.Default)
        }
    }

    override suspend fun incrementChannelErrorCount(channelId: Long): Result<Unit> = try {
        channelDao.incrementErrorCount(channelId)
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        Result.error("Failed to increment channel error count", e)
    }

    override suspend fun resetChannelErrorCount(channelId: Long): Result<Unit> = try {
        channelDao.resetErrorCount(channelId)
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        Result.error("Failed to reset channel error count", e)
    }

    private fun observeChannels(
        source: Flow<List<ChannelBrowseEntity>>,
        providerId: Long,
        browsedCategoryId: Long? = null
    ): Flow<List<Channel>> = observeChannelPage(source, providerId, browsedCategoryId).map { it.channels }

    /**
     * Like [observeChannels], but keeps the number of rows [source] emitted before the
     * visibility filter, so LIMIT-ed callers can decide whether another page exists.
     */
    private fun observeChannelPage(
        source: Flow<List<ChannelBrowseEntity>>,
        providerId: Long,
        browsedCategoryId: Long? = null,
        preferHealthy: Boolean = false,
        paged: Boolean = false
    ): Flow<ChannelPage> = observePageInputs(source, providerId)
        .map { (entities, level, unlockedCats, settings, hiddenIds, hideDecorativeRows) ->
            val categoryUnlocked = isBrowsedCategoryUnlocked(browsedCategoryId, unlockedCats)
            val visible = applyVisibilityFilter(entities, level, unlockedCats, hideDecorativeRows, categoryUnlocked)
                .filterNot { it.id in hiddenIds }
            // Failing channels drop out before variants are grouped, as in the *WithoutErrors queries.
            val healthy = if (preferHealthy) visible.filter { it.errorCount == 0 } else emptyList()
            val reuse = if (paged) RowReuse(lastPageRows) else null
            val channels = applyNumbering(
                buildPresentedChannels(
                    healthy.ifEmpty { visible },
                    settings,
                    unlockedCats,
                    categoryUnlocked = categoryUnlocked,
                    stalkerPortalUrlForProvider = { stalkerPortalRoot(providerId) },
                    reuse = reuse
                ),
                settings.numberingMode
            )
            if (reuse != null) lastPageRows = reuse.rows
            ChannelPage(
                channels = channels,
                rawRowCount = entities.size
            )
        }.flowOn(Dispatchers.Default)

    /** The rows of [source] with every preference a list built from them depends on. */
    private fun observePageInputs(
        source: Flow<List<ChannelBrowseEntity>>,
        providerId: Long
    ): Flow<ChannelPageInputs> = combine(
        combine(
            source,
            preferencesRepository.parentalControlLevel,
            parentalControlManager.unlockedCategoriesForProvider(providerId),
            currentPresentationSettingsFlow(),
            preferencesRepository.getHiddenChannelIds(providerId)
        ) { entities, level, unlockedCats, settings, hiddenIds ->
            arrayOf(entities, level, unlockedCats, settings, hiddenIds)
        },
        preferencesRepository.hideDecorativeLiveRows
    ) { values, hideDecorativeRows ->
        @Suppress("UNCHECKED_CAST")
        ChannelPageInputs(
            entities = values[0] as List<ChannelBrowseEntity>,
            level = values[1] as Int,
            unlockedCats = values[2] as Set<Long>,
            settings = values[3] as ChannelPresentationSettings,
            hiddenIds = values[4] as Set<Long>,
            hideDecorativeRows = hideDecorativeRows
        )
    }.distinctUntilChanged { old, new ->
        old == new.copy(settings = new.settings.copy(observedQualities = old.settings.observedQualities)) &&
            onlyIrrelevantObservationsDiffer(old.settings, new.settings, new.entities)
    }

    private fun decorativeAwareCategoryCountFlow(providerId: Long): Flow<List<LiveCategoryCount>> =
        combine(
            preferencesRepository.liveChannelGroupingMode,
            preferencesRepository.hideDecorativeLiveRows
        ) { groupingMode, hideDecorativeRows ->
            groupingMode to hideDecorativeRows
        }.flatMapLatest { (groupingMode, hideDecorativeRows) ->
            when {
                groupingMode == LiveChannelGroupingMode.GROUPED && hideDecorativeRows ->
                    channelDao.getGroupedCategoryCounts(providerId)
                groupingMode == LiveChannelGroupingMode.GROUPED ->
                    channelDao.getRawGroupedCategoryCounts(providerId)
                hideDecorativeRows ->
                    channelDao.getCategoryCounts(providerId)
                else ->
                    channelDao.getRawCategoryCounts(providerId)
            }
        }

    private fun currentPresentationSettingsFlow(): Flow<ChannelPresentationSettings> =
        combine(
            combine(
                preferencesRepository.liveChannelNumberingMode,
                preferencesRepository.liveChannelGroupingMode,
                preferencesRepository.groupedChannelLabelMode,
                preferencesRepository.liveVariantPreferenceMode,
                preferencesRepository.m3uCatchUpQueryFormat
            ) { numberingMode, groupingMode, labelMode, preferenceMode, catchUpQueryFormat ->
                arrayOf(numberingMode, groupingMode, labelMode, preferenceMode, catchUpQueryFormat)
            },
            preferencesRepository.liveVariantSelections,
            preferencesRepository.liveVariantObservations
        ) { settingsArray, preferredVariants, observedQualities ->
            ChannelPresentationSettings(
                numberingMode = settingsArray[0] as ChannelNumberingMode,
                groupingMode = settingsArray[1] as LiveChannelGroupingMode,
                labelMode = settingsArray[2] as GroupedChannelLabelMode,
                preferenceMode = settingsArray[3] as LiveVariantPreferenceMode,
                preferredVariants = preferredVariants,
                observedQualities = observedQualities,
                catchUpFallbackAvailable = (settingsArray[4] as String).isNotBlank()
            )
        }

    private suspend fun currentPresentationSettings(): ChannelPresentationSettings =
        currentPresentationSettingsFlow().first()

    private fun searchChannelEntities(
        providerId: Long,
        categoryId: Long,
        query: String,
        limit: Int,
        hiddenCategoryIds: Set<Long> = emptySet(),
        includeProtected: Boolean = true
    ): Flow<List<ChannelBrowseEntity>> =
        query.trim().let { rawQuery ->
            if (rawQuery.length < MIN_SEARCH_QUERY_LENGTH && !rawQuery.containsCjk()) {
                return@let flowOf(emptyList())
            }
            // "C+" or "E!" leave one letter for FTS; those are matched as written instead.
            val ftsQuery = rawQuery.toFtsPrefixQuery()
            val source = when {
                ftsQuery == null -> {
                    val prefixLike = rawQuery.toSqlPrefixLikePattern()
                    channelDao.searchByName(
                        providerId = providerId,
                        categoryId = categoryId.takeIf { it != ChannelRepository.ALL_CHANNELS_ID },
                        rawQuery = rawQuery,
                        prefixLike = prefixLike,
                        containsLike = "%$prefixLike",
                        limit = limit
                    )
                }
                categoryId == ChannelRepository.ALL_CHANNELS_ID -> channelDao.search(providerId, ftsQuery, limit)
                else -> channelDao.searchByCategory(providerId, categoryId, ftsQuery, limit)
            }
            searchVisibility(providerId, categoryId, hiddenCategoryIds, includeProtected).flatMapLatest { visibility ->
                safeSearchFlow(
                    providerId = providerId,
                    categoryId = categoryId,
                    limit = limit,
                    source = source,
                    fallback = { fallbackChannelSearch(providerId, categoryId, rawQuery, limit) },
                    rawQuery = rawQuery,
                    visibility = visibility
                )
            }
        }

    private fun buildChannelsForRequestedIds(
        requestedIds: List<Long>,
        requestedEntities: List<ChannelBrowseEntity>,
        entityPool: List<ChannelBrowseEntity>,
        settings: ChannelPresentationSettings,
        stalkerPortalUrlForProvider: (Long) -> String?
    ): List<Channel> {
        if (requestedEntities.isEmpty()) return emptyList()
        val channels = if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS) {
            val rawById = requestedEntities.associateBy { it.id }
            requestedIds.mapNotNull { rawId ->
                rawById[rawId]?.let { entity ->
                    entity.toPresentedRawChannel(
                        settings.observedQualities[rawId],
                        stalkerPortalUrlForProvider(entity.providerId),
                        settings.catchUpFallbackAvailable
                    )
                }
            }
        } else {
            val groupedChannels = buildGroupedChannels(entityPool, settings, stalkerPortalUrlForProvider)
            val groupedByRawId = buildRawVariantLookup(groupedChannels)
            val seenLogicalGroups = linkedSetOf<String>()
            requestedIds.mapNotNull { rawId ->
                groupedByRawId[rawId]
            }.filter { channel ->
                seenLogicalGroups.add(channel.logicalGroupId.ifBlank { channel.id.toString() })
            }
        }
        return if (settings.numberingMode == ChannelNumberingMode.HIDDEN) {
            channels.map { it.copy(numberVisible = false) }
        } else {
            channels
        }
    }

    private fun buildPresentedChannels(
        entities: List<ChannelBrowseEntity>,
        settings: ChannelPresentationSettings,
        unlockedCats: Set<Long>,
        stalkerPortalUrlForProvider: (Long) -> String?,
        categoryUnlocked: Boolean = false,
        reuse: RowReuse? = null
    ): List<Channel> {
        // Resolve once per provider for this presentation pass, including absent portal configs.
        // The callback may query Room, so invoking it for every channel is very expensive.
        val portalRoots = entities.map { it.providerId }.distinct()
            .associateWith(stalkerPortalUrlForProvider)
        val portalRootForProvider: (Long) -> String? = { portalRoots[it] }
        val base = if (settings.groupingMode == LiveChannelGroupingMode.RAW_VARIANTS) {
            entities.map { entity ->
                val portalRoot = portalRootForProvider(entity.providerId)
                val build = {
                    entity.toPresentedRawChannel(
                        settings.observedQualities[entity.id],
                        portalRoot,
                        settings.catchUpFallbackAvailable
                    )
                }
                reuse?.channel(entity.id.toString(), listOf(entity), settings, portalRoot, build) ?: build()
            }
        } else {
            buildGroupedChannels(entities, settings, portalRootForProvider, reuse)
        }
        return base.map { channel ->
            if (categoryUnlocked || (channel.categoryId != null && unlockedCats.contains(channel.categoryId))) {
                channel.copy(isUserProtected = false, isAdult = false)
            } else {
                channel
            }
        }
    }

    private fun buildGroupedChannels(
        entities: List<ChannelBrowseEntity>,
        settings: ChannelPresentationSettings,
        stalkerPortalUrlForProvider: (Long) -> String?,
        reuse: RowReuse? = null
    ): List<Channel> {
        val grouped = linkedMapOf<String, MutableList<ChannelBrowseEntity>>()
        entities.forEach { entity ->
            val key = channelGroupKey(entity)
            grouped.getOrPut(key) { mutableListOf() }.add(entity)
        }
        return grouped.map { (key, groupEntities) ->
            val portalRoot = stalkerPortalUrlForProvider(groupEntities.first().providerId)
            val build = { buildGroupedChannel(groupEntities, settings, portalRoot) }
            reuse?.channel(key, groupEntities, settings, portalRoot, build) ?: build()
        }
    }

    private fun buildGroupedChannel(
        groupEntities: List<ChannelBrowseEntity>,
        settings: ChannelPresentationSettings,
        stalkerPortalUrl: String?
    ): Channel {
        val variants = groupEntities.map { entity ->
            entity.toVariant(settings.observedQualities[entity.id])
        }
        val canonicalName = variants.firstNotNullOfOrNull { variant ->
            variant.canonicalName.takeIf(String::isNotBlank)
        } ?: groupEntities.first().name
        val selectedVariant = resolveSelectedVariant(
            providerId = groupEntities.first().providerId,
            logicalGroupId = groupEntities.first().logicalGroupId,
            variants = variants,
            preferenceMode = settings.preferenceMode,
            preferredVariants = settings.preferredVariants
        )
        val representative = groupEntities.first { it.id == selectedVariant.rawChannelId }
        val orderedVariants = variants
            .sortedWith(compareByDescending<LiveChannelVariant> {
                variantScore(it, settings.preferenceMode)
            }.thenBy { it.errorCount }.thenBy { it.originalName.length })
            .let { sorted ->
                listOf(selectedVariant) + sorted.filterNot { it.rawChannelId == selectedVariant.rawChannelId }
            }
        val displayName = when (settings.labelMode) {
            GroupedChannelLabelMode.ORIGINAL_PROVIDER_LABEL -> selectedVariant.originalName
            GroupedChannelLabelMode.CANONICAL,
            GroupedChannelLabelMode.HYBRID -> canonicalName
        }
        val qualityOptions = orderedVariants.mapNotNull(::variantQualityOption)
            .distinctBy { option -> option.url ?: "${option.height}:${option.label}" }
        val alternativeStreams = orderedVariants
            .map(LiveChannelVariant::streamUrl)
            .filter { it.isNotBlank() && it != selectedVariant.streamUrl }
            .distinct()

        return Channel(
            id = selectedVariant.rawChannelId,
            name = displayName,
            canonicalName = canonicalName,
            logoUrl = representative.resolveLogoUrl(stalkerPortalUrl),
            groupTitle = representative.groupTitle,
            categoryId = representative.categoryId,
            categoryName = representative.categoryName,
            streamUrl = selectedVariant.streamUrl,
            epgChannelId = selectedVariant.epgChannelId,
            number = representative.number,
            // The group sits where the playlist first lists it, whichever variant is selected.
            sortOrder = groupEntities.minOf { it.sortOrder },
            isFavorite = false,
            catchUpSupported = selectedVariant.catchUpSupported,
            catchUpDays = selectedVariant.catchUpDays,
            catchUpSource = selectedVariant.catchUpSource,
            catchUpType = selectedVariant.catchUpType,
            catchUpCorrectionSeconds = selectedVariant.catchUpCorrectionSeconds,
            epgShiftMinutes = selectedVariant.epgShiftMinutes,
            catchUpFallbackAvailable = settings.catchUpFallbackAvailable,
            providerId = representative.providerId,
            isAdult = representative.isAdult,
            isUserProtected = representative.isUserProtected,
            logicalGroupId = representative.logicalGroupId,
            selectedVariantId = selectedVariant.rawChannelId,
            errorCount = selectedVariant.errorCount,
            qualityOptions = qualityOptions,
            alternativeStreams = alternativeStreams,
            variants = orderedVariants,
            streamId = selectedVariant.streamId
        )
    }

    private fun resolveSelectedVariant(
        providerId: Long,
        logicalGroupId: String,
        variants: List<LiveChannelVariant>,
        preferenceMode: LiveVariantPreferenceMode,
        preferredVariants: Map<String, Long>
    ): LiveChannelVariant {
        val stickyKey = "${providerId}|${logicalGroupId.trim()}"
        preferredVariants[stickyKey]
            ?.let { preferredId -> variants.firstOrNull { it.rawChannelId == preferredId } }
            ?.let { return it }
        return variants.maxWithOrNull(
            compareBy<LiveChannelVariant> { variantScore(it, preferenceMode) }
                .thenByDescending { it.observedQuality.successCount }
                .thenByDescending { it.observedQuality.lastSuccessfulAt }
                .thenBy { -it.errorCount }
                .thenBy { -it.originalName.length }
        ) ?: variants.first()
    }

    private fun variantScore(
        variant: LiveChannelVariant,
        preferenceMode: LiveVariantPreferenceMode
    ): Long {
        val observedHeight = variant.observedQuality.lastObservedHeight
        val declaredHeight = variant.attributes.declaredHeight ?: 0
        val cappedObservedHeight = when {
            declaredHeight > 0 && observedHeight > 0 -> minOf(declaredHeight, observedHeight)
            observedHeight > 0 -> observedHeight
            else -> 0
        }
        val tagPreferredHeight = declaredHeight.takeIf { it > 0 } ?: observedHeight
        val conservativeHeight = when {
            cappedObservedHeight > 0 -> cappedObservedHeight
            declaredHeight > 0 -> declaredHeight
            else -> observedHeight
        }
        val declaredFrameRate = variant.attributes.frameRate ?: 0
        val observedFrameRate = variant.observedQuality.lastObservedFrameRate.toInt()
        val frameRateBonus = when {
            maxOf(declaredFrameRate, observedFrameRate) >= 60 -> 180L
            maxOf(declaredFrameRate, observedFrameRate) >= 50 -> 120L
            else -> 0L
        }
        val observedFrameRateBonus = when {
            observedFrameRate >= 60 -> 180L
            observedFrameRate >= 50 -> 120L
            else -> 0L
        }
        val codecBonus = when (variant.attributes.codecLabel) {
            "AV1" -> 160L
            "HEVC" -> 110L
            "HDR10", "HDR", "Dolby Vision" -> 90L
            else -> 0L
        }
        val hdrBonus = if (variant.attributes.isHdr) 140L else 0L
        val sourcePenalty = when (variant.attributes.sourceHint) {
            "Backup" -> 220L
            "Alternate" -> 140L
            "Lite", "Mobile", "Low" -> 260L
            "Test" -> 420L
            else -> 0L
        }
        val healthPenalty = variant.errorCount.toLong() * when (preferenceMode) {
            LiveVariantPreferenceMode.BEST_QUALITY -> 180L
            LiveVariantPreferenceMode.OBSERVED_ONLY -> 220L
            LiveVariantPreferenceMode.BALANCED -> 260L
            LiveVariantPreferenceMode.STABILITY_FIRST -> 420L
        }
        val successBonus = variant.observedQuality.successCount.toLong() * when (preferenceMode) {
            LiveVariantPreferenceMode.BEST_QUALITY -> 20L
            LiveVariantPreferenceMode.OBSERVED_ONLY -> 40L
            LiveVariantPreferenceMode.BALANCED -> 35L
            LiveVariantPreferenceMode.STABILITY_FIRST -> 60L
        }
        return when (preferenceMode) {
            LiveVariantPreferenceMode.BEST_QUALITY ->
                tagPreferredHeight.toLong() * 8 +
                    frameRateBonus +
                    codecBonus +
                    hdrBonus +
                    successBonus -
                    healthPenalty -
                    sourcePenalty
            LiveVariantPreferenceMode.OBSERVED_ONLY ->
                observedHeight.toLong() * 8 +
                    (variant.observedQuality.lastObservedBitrate / 250_000L) +
                    observedFrameRateBonus +
                    successBonus -
                    healthPenalty
            LiveVariantPreferenceMode.BALANCED ->
                conservativeHeight.toLong() * 6 +
                    frameRateBonus +
                    (codecBonus / 2) +
                    (hdrBonus / 2) +
                    successBonus -
                    healthPenalty -
                    sourcePenalty
            LiveVariantPreferenceMode.STABILITY_FIRST ->
                conservativeHeight.toLong() * 2 +
                    successBonus +
                    variant.observedQuality.lastSuccessfulAt / 60000L -
                    healthPenalty -
                    (sourcePenalty * 2)
        }
    }

    private fun variantQualityOption(variant: LiveChannelVariant): ChannelQualityOption? {
        if (variant.streamUrl.isBlank()) return null
        val labelParts = buildList {
            variant.attributes.resolutionLabel?.let(::add)
            variant.attributes.codecLabel?.takeIf { it == "HEVC" || it == "AV1" }?.let(::add)
            variant.attributes.transportLabel?.takeIf { it == "HLS" || it == "MPEG-TS" }?.let(::add)
            variant.attributes.sourceHint?.takeIf { it == "Backup" || it == "Alternate" }?.let(::add)
        }
        val label = labelParts.joinToString(" ").ifBlank {
            variant.attributes.resolutionLabel ?: variant.originalName
        }
        return ChannelQualityOption(
            label = label,
            height = variant.attributes.declaredHeight ?: variant.observedQuality.lastObservedHeight.takeIf { it > 0 },
            url = variant.streamUrl
        )
    }

    private fun buildRawVariantLookup(channels: List<Channel>): Map<Long, Channel> =
        buildMap {
            channels.forEach { channel ->
                channel.allVariantRawIds().forEach { rawId ->
                    put(rawId, channel)
                }
            }
        }

    /**
     * A channel listed under several M3U groups is unlocked while the unlocked category being
     * browsed lists it, even when its primary category is still locked.
     */
    private fun isBrowsedCategoryUnlocked(browsedCategoryId: Long?, unlockedCats: Set<Long>): Boolean =
        browsedCategoryId != null && browsedCategoryId != ChannelRepository.ALL_CHANNELS_ID &&
            unlockedCats.contains(browsedCategoryId)

    private fun applyVisibilityFilter(
        entities: List<ChannelBrowseEntity>,
        level: Int,
        unlockedCats: Set<Long>,
        hideDecorativeRows: Boolean,
        categoryUnlocked: Boolean = false
    ): List<ChannelBrowseEntity> {
        val usable = if (hideDecorativeRows) {
            entities.filterNot { entity ->
                ChannelNormalizer.isHashWrappedHeader(entity.name)
            }
        } else {
            entities
        }
        return if (level >= 3) {
            usable.filter { entity ->
                val isUnlocked = categoryUnlocked || (entity.categoryId != null && unlockedCats.contains(entity.categoryId))
                (!entity.isAdult && !entity.isUserProtected) || isUnlocked
            }
        } else {
            usable
        }
    }

    private fun applyNumbering(
        channels: List<Channel>,
        numberingMode: ChannelNumberingMode,
        offset: Int = 0
    ): List<Channel> = when (numberingMode) {
        ChannelNumberingMode.GROUP -> channels.mapIndexed { index, channel ->
            channel.copy(number = offset + index + 1)
        }
        ChannelNumberingMode.PROVIDER -> channels
        // Keep the real number: sorting and provider order depend on it. Only the display hides it.
        ChannelNumberingMode.HIDDEN -> channels.map { it.copy(numberVisible = false) }
    }

    private fun channelFlow(providerId: Long, categoryId: Long): Flow<List<ChannelBrowseEntity>> =
        if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            channelDao.getByProvider(providerId)
        } else {
            channelDao.getByCategory(providerId, categoryId)
        }

    private fun channelFlowPage(providerId: Long, categoryId: Long, limit: Int): Flow<List<ChannelBrowseEntity>> =
        if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            channelDao.getByProviderBrowsePage(providerId, limit)
        } else {
            channelDao.getByCategoryBrowsePage(providerId, categoryId, limit)
        }

    private fun channelFlowWithoutErrors(providerId: Long, categoryId: Long): Flow<List<ChannelBrowseEntity>> =
        if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            channelDao.getByProviderWithoutErrors(providerId)
        } else {
            channelDao.getByCategoryWithoutErrors(providerId, categoryId)
        }

    private fun channelFlowWithoutErrorsPage(
        providerId: Long,
        categoryId: Long,
        limit: Int
    ): Flow<List<ChannelBrowseEntity>> =
        if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            channelDao.getByProviderWithoutErrorsBrowsePage(providerId, limit)
        } else {
            channelDao.getByCategoryWithoutErrorsBrowsePage(providerId, categoryId, limit)
        }

    /** What a search in one category may show. Rows it hides must not count as matches, or they stop the fallback. */
    private data class SearchVisibility(
        val hiddenIds: Set<Long>,
        val level: Int,
        val unlockedCategories: Set<Long>,
        val hideDecorativeRows: Boolean,
        val categoryUnlocked: Boolean,
        val hiddenCategoryIds: Set<Long>,
        val includeProtected: Boolean
    )

    private fun searchVisibility(
        providerId: Long,
        categoryId: Long,
        hiddenCategoryIds: Set<Long>,
        includeProtected: Boolean
    ): Flow<SearchVisibility> = combine(
        preferencesRepository.getHiddenChannelIds(providerId),
        preferencesRepository.parentalControlLevel,
        parentalControlManager.unlockedCategoriesForProvider(providerId),
        preferencesRepository.hideDecorativeLiveRows
    ) { hiddenIds, level, unlocked, hideDecorativeRows ->
        SearchVisibility(
            hiddenIds, level, unlocked, hideDecorativeRows,
            isBrowsedCategoryUnlocked(categoryId, unlocked), hiddenCategoryIds, includeProtected
        )
    }.distinctUntilChanged()

    private fun List<ChannelBrowseEntity>.visibleTo(visibility: SearchVisibility): List<ChannelBrowseEntity> =
        applyVisibilityFilter(
            this, visibility.level, visibility.unlockedCategories, visibility.hideDecorativeRows, visibility.categoryUnlocked
        )
            .filterNot { it.id in visibility.hiddenIds }
            .outsideCategories(visibility.hiddenCategoryIds, visibility.includeProtected)

    private fun safeSearchFlow(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        source: Flow<List<ChannelBrowseEntity>>,
        fallback: () -> Flow<List<ChannelBrowseEntity>>,
        rawQuery: String,
        visibility: SearchVisibility
    ): Flow<List<ChannelBrowseEntity>> {
        // Matched as written, from the channels themselves: no index can find "C+".
        if (rawQuery.toFtsPrefixQuery() == null) return exactSpellingSearchFlow(source, fallback, rawQuery, visibility)
        val category = categoryId.takeIf { it != ChannelRepository.ALL_CHANNELS_ID }
        return foldedSearch.whenReady(
            before = { exactSpellingSearchFlow(source, fallback, rawQuery, visibility) },
            after = {
                suspend fun load(ids: List<Long>) =
                    loadInOrder(ids, ChannelBrowseEntity::id) { channelDao.getBrowseByIds(providerId, it) }
                foldedSearch.channelIds(providerId, category, rawQuery, limit).map { ids ->
                    load(ids).takeIf { it.visibleTo(visibility).isNotEmpty() }
                        ?: load(foldedSearch.channelIdsContaining(providerId, category, rawQuery, limit))
                }
            }
        )
    }

    private fun exactSpellingSearchFlow(
        source: Flow<List<ChannelBrowseEntity>>,
        fallback: () -> Flow<List<ChannelBrowseEntity>>,
        rawQuery: String,
        visibility: SearchVisibility
    ): Flow<List<ChannelBrowseEntity>> = flow {
        if (rawQuery.requiresNormalizedSearch()) {
            // FTS cannot unify Arabic/Greek/Cyrillic spelling variants: FTS is the first pass and the
            // normalized scan is bounded (see SCRIPT_FALLBACK_MAX_SCAN_ROWS) instead of walking the catalog.
            emitAll(
                ftsThenBoundedNormalizedSearch(
                    source = source,
                    fallback = fallback,
                    rowId = { it.id },
                    onFtsError = { error ->
                        Log.w(TAG, "FTS channel search failed for queryLength=${rawQuery.length}; using normalized search only", error)
                    }
                )
            )
            return@flow
        }
        try {
            source.collect { ftsRows ->
                if (ftsRows.visibleTo(visibility).isEmpty()) {
                    emitAll(fallback())
                } else {
                    emit(ftsRows)
                }
            }
        } catch (error: SQLiteException) {
            Log.w(TAG, "FTS channel search failed for query '$rawQuery'; using normalized search fallback", error)
            emitAll(fallback())
        }
    }

    private fun fallbackChannelSearch(
        providerId: Long,
        categoryId: Long,
        query: String,
        limit: Int
    ): Flow<List<ChannelBrowseEntity>> {
        if (SearchTextNormalizer.normalize(query).isBlank() || limit <= 0) return flowOf(emptyList())

        return flow {
            emit(ChannelSearchFallback.search(channelDao, providerId, categoryId, query, limit, SEARCH_FALLBACK_PAGE_SIZE))
        }
    }

    private fun channelGroupKey(entity: ChannelBrowseEntity): String =
        entity.logicalGroupId.takeIf(String::isNotBlank) ?: entity.id.toString()

    private fun ChannelBrowseEntity.toVariant(
        observedQuality: LiveChannelObservedQuality?
    ): LiveChannelVariant {
        val classification = ChannelNormalizer.classify(
            channelName = name,
            providerId = providerId,
            streamUrl = streamUrl
        )
        return LiveChannelVariant(
            rawChannelId = id,
            logicalGroupId = logicalGroupId.takeIf(String::isNotBlank) ?: classification.logicalGroupId,
            providerId = providerId,
            originalName = name,
            canonicalName = classification.canonicalName,
            streamUrl = streamUrl,
            streamId = streamId,
            epgChannelId = epgChannelId,
            number = number,
            errorCount = errorCount,
            catchUpSupported = catchUpSupported,
            catchUpDays = catchUpDays,
            catchUpSource = catchUpSource,
            catchUpType = catchUpType,
            catchUpCorrectionSeconds = catchUpCorrectionSeconds,
            epgShiftMinutes = epgShiftMinutes,
            categoryId = categoryId,
            isAdult = isAdult,
            isUserProtected = isUserProtected,
            attributes = classification.attributes,
            observedQuality = observedQuality ?: LiveChannelObservedQuality()
        )
    }

    private fun ChannelBrowseEntity.toPresentedRawChannel(
        observedQuality: LiveChannelObservedQuality?,
        stalkerPortalUrl: String?,
        catchUpFallbackAvailable: Boolean
    ): Channel {
        val variant = toVariant(observedQuality)
        return Channel(
            id = id,
            name = name,
            canonicalName = variant.canonicalName,
            logoUrl = resolveLogoUrl(stalkerPortalUrl),
            groupTitle = groupTitle,
            categoryId = categoryId,
            categoryName = categoryName,
            streamUrl = streamUrl,
            epgChannelId = epgChannelId,
            number = number,
            sortOrder = sortOrder,
            isFavorite = false,
            catchUpSupported = catchUpSupported,
            catchUpDays = catchUpDays,
            catchUpSource = catchUpSource,
            catchUpType = catchUpType,
            catchUpCorrectionSeconds = catchUpCorrectionSeconds,
            epgShiftMinutes = epgShiftMinutes,
            catchUpFallbackAvailable = catchUpFallbackAvailable,
            providerId = providerId,
            isAdult = isAdult,
            isUserProtected = isUserProtected,
            logicalGroupId = logicalGroupId.takeIf(String::isNotBlank) ?: variant.logicalGroupId,
            selectedVariantId = id,
            errorCount = errorCount,
            qualityOptions = listOfNotNull(variantQualityOption(variant)),
            alternativeStreams = emptyList(),
            variants = listOf(variant),
            streamId = streamId
        )
    }

    private fun ChannelBrowseEntity.resolveLogoUrl(stalkerPortalUrl: String?): String? {
        val supplierLogo = logoUrl?.takeIf { it.isNotBlank() }
        // The icon comes from an added guide source, so a setting that ignores those hides it too.
        val usesAddedGuide = guideSourcePolicy == GuideSourcePolicy.AUTO ||
            guideSourcePolicy == GuideSourcePolicy.EXTERNAL_ONLY
        val epgLogo = epgIconUrl?.takeIf { usesAddedGuide && it.isNotBlank() }
        val selected = when (channelLogoSourcePolicy) {
            ChannelLogoSourcePolicy.SUPPLIER_PREFERRED -> supplierLogo ?: epgLogo
            ChannelLogoSourcePolicy.EPG_PREFERRED -> epgLogo ?: supplierLogo
            ChannelLogoSourcePolicy.SUPPLIER_ONLY -> supplierLogo
            ChannelLogoSourcePolicy.EPG_ONLY -> epgLogo
        }
        if (selected.isNullOrBlank()) return null
        val portalUrl = stalkerPortalUrl ?: return selected
        return StalkerLogoUrlResolver.resolveChannelLogoUrl(portalUrl, selected)
    }

    private fun stalkerPortalRoot(providerId: Long): String? {
        val config = providerSnapshotDao.getConfigSync(providerId)
            ?.takeIf { it.type == ProviderType.STALKER_PORTAL }
            ?: return null
        val decoded = runCatching {
            providerConfigurationCodec.decode(config.type, config.encryptedConfigJson)
        }.getOrNull()
        return (decoded as? StalkerConfig)?.portalUrl?.trim()?.takeIf(String::isNotBlank)
    }
}
