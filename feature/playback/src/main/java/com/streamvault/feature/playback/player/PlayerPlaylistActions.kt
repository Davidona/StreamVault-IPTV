@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.streamvault.feature.playback.player

import com.streamvault.domain.playback.orderedByRequestedRawIds
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.feature.playback.R
import com.streamvault.domain.repository.ChannelRepository
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A category shown in the channel list overlay that has not become the zapping list yet. */
internal data class PlayerOverlayCategoryBrowse(
    val categoryId: Long,
    val isVirtual: Boolean,
    val channels: List<Channel> = emptyList()
) {
    fun isFor(categoryId: Long, isVirtual: Boolean): Boolean =
        this.categoryId == categoryId && this.isVirtual == isVirtual
}

internal fun PlayerViewModel.observeCombinedLivePlaylist(
    profileId: Long,
    categoryId: Long
): Flow<List<Channel>> = when {
    categoryId == ChannelRepository.ALL_CHANNELS_ID -> {
        playerPlaylistCoordinator.getCombinedAllChannels(profileId).map(::applyCombinedSourceProviderFilter)
    }

    categoryId == VirtualCategoryIds.RECENT -> {
        combinedProviderIdsFlow(profileId)
            .flatMapLatest { providerIds -> observeRecentLiveIds(effectiveCombinedProviderIds(providerIds), 24) }
            .withFrozenRecentOrder()
            .flatMapLatest { ids -> loadLiveChannelsByOrderedIds(ids, currentCombinedSourceFilterProviderId) }
    }

    categoryId == VirtualCategoryIds.FAVORITES -> {
        combinedProviderIdsFlow(profileId)
            .flatMapLatest { providerIds -> observeLiveFavorites(effectiveCombinedProviderIds(providerIds)) }
            .map { favorites -> favorites.sortedBy { it.position }.map { it.contentId } }
            .flatMapLatest { ids -> loadLiveChannelsByOrderedIds(ids, currentCombinedSourceFilterProviderId) }
    }

    categoryId < 0L -> {
        playerPlaylistCoordinator.getFavoritesByGroup(-categoryId)
            .map { favorites ->
                favorites
                    .sortedBy { it.position }
                    .let { groupFavorites ->
                        currentCombinedSourceFilterProviderId?.let { selectedProviderId ->
                            groupFavorites.filter { it.providerId == selectedProviderId }
                        } ?: groupFavorites
                    }
                    .map { it.contentId }
            }
            .flatMapLatest { ids -> loadLiveChannelsByOrderedIds(ids, currentCombinedSourceFilterProviderId) }
    }

    else -> {
        playerPlaylistCoordinator.getCombinedCategories(profileId).flatMapLatest { combinedCategories ->
            combinedCategoriesById = combinedCategories.associateBy { it.category.id }
            val combinedCategory = combinedCategoriesById[categoryId]
            if (combinedCategory == null) {
                flowOf(emptyList())
            } else {
                playerPlaylistCoordinator.getCombinedChannels(profileId, combinedCategory)
                    .map(::applyCombinedSourceProviderFilter)
            }
        }
    }
}

internal fun PlayerViewModel.observeRecentChannels() {
    recentChannelsJob?.cancel()
    if (currentContentType != ContentType.LIVE || (currentProviderId <= 0 && currentCombinedProfileId == null)) {
        recentChannelsFlow.value = emptyList()
        return
    }

    // Playlist context, not playback-session work: a zap (which starts a new session) must not
    // stop it. prepare() restarts it, and onCleared cancels it.
    recentChannelsJob = viewModelScope.launch {
        val recentFlow = currentCombinedProfileId?.let { profileId ->
            combinedProviderIdsFlow(profileId)
                .flatMapLatest { providerIds -> observeRecentLiveIds(effectiveCombinedProviderIds(providerIds), 12) }
                .flatMapLatest { ids -> loadLiveChannelsByOrderedIds(ids, currentCombinedSourceFilterProviderId) }
        } ?: playbackHistoryCoordinator.recentlyWatchedByProvider(currentProviderId, limit = 12)
            .map { history ->
                history.asSequence()
                    .filter { it.contentType == ContentType.LIVE }
                    .sortedByDescending { it.lastWatchedAt }
                    .distinctBy { it.contentId }
                    .map { it.contentId }
                    .toList()
            }
            .flatMapLatest { ids -> loadLiveChannelsByOrderedIds(ids) }

        combine(recentFlow, playerPreferencesCoordinator.liveChannelNumberingMode) { channels, numberingMode ->
            numberingMode to channels
        }.collect { (numberingMode, channels) ->
            channelNumberingMode = numberingMode
            val currentListNumbers = channelList.withIndex().associate { (index, channel) ->
                channel.id to resolveChannelNumber(channel, index)
            }
            recentChannelsFlow.value = channels
                .filterNot { it.id == currentContentId }
                .map { channel ->
                    if (numberingMode == ChannelNumberingMode.HIDDEN) {
                        channel.copy(numberVisible = false)
                    } else {
                        currentListNumbers[channel.id]?.let { number ->
                            channel.copy(number = number)
                        } ?: channel
                    }
                }
        }
    }
}

internal fun PlayerViewModel.observeLastVisitedCategory() {
    lastVisitedCategoryJob?.cancel()
    if (currentContentType != ContentType.LIVE || (currentProviderId <= 0 && currentCombinedProfileId == null)) {
        _lastVisitedCategory.value = null
        return
    }

    lastVisitedCategoryJob = viewModelScope.launch {
        val categoriesFlow = currentCombinedProfileId?.let { profileId ->
            combinedProviderIdsFlow(profileId).flatMapLatest { providerIds ->
                combine(
                    playerPlaylistCoordinator.getCombinedCategories(profileId),
                    playerPlaylistCoordinator.getCustomCategories(providerIds)
                ) { combinedCategories, customCategories ->
                    combinedCategoriesById = combinedCategories.associateBy { it.category.id }
                    buildCombinedLiveCategories(
                        combinedCategories = combinedCategories,
                        customCategories = customCategories,
                        recentName = appContext.getString(R.string.player_recent_channels),
                        allChannelsName = appContext.getString(R.string.player_category_all_channels)
                    ) to null
                }
            }
        } ?: combine(
            playerPlaylistCoordinator.getCategories(currentProviderId),
            playerPlaylistCoordinator.getCustomCategories(listOf(currentProviderId)),
            playerPreferencesCoordinator.getLastLiveCategoryId(currentProviderId),
            playerPreferencesCoordinator.getHiddenCategoryIds(currentProviderId, ContentType.LIVE)
        ) { providerCategories, customCategories, lastVisitedCategoryId, hiddenCategoryIds ->
            val visibleProviderCategories = providerCategories.filter { category ->
                category.id == ChannelRepository.ALL_CHANNELS_ID || category.id !in hiddenCategoryIds
            }
            val adjustedProviderCategories = visibleProviderCategories.map { category ->
                if (category.id == ChannelRepository.ALL_CHANNELS_ID) {
                    category.copy(
                        count = providerCategories
                            .filter { it.id != ChannelRepository.ALL_CHANNELS_ID && it.id !in hiddenCategoryIds }
                            .sumOf(Category::countForTotals)
                    )
                } else {
                    category
                }
            }
            val allCategories = customCategories + adjustedProviderCategories
            val lastVisited = if (lastVisitedCategoryId == null || lastVisitedCategoryId == VirtualCategoryIds.RECENT) {
                null
            } else {
                allCategories.firstOrNull { it.id == lastVisitedCategoryId }
            }
            allCategories to lastVisited
        }

        categoriesFlow.collect { (allCategories, lastVisited) ->
            availableCategoriesFlow.value = allCategories
            _lastVisitedCategory.value = lastVisited
        }
    }
}

fun PlayerViewModel.openLastVisitedCategory() {
    if (isSingleStreamFlow.value) return
    val category = _lastVisitedCategory.value ?: return
    if (currentContentType != ContentType.LIVE) return
    if (isCategoryParentalLocked(category)) {
        requestParentalUnlock(PlayerParentalUnlockTarget.LastVisitedCategory(category))
        return
    }

    browseOverlayCategory(categoryId = category.id, isVirtual = category.isVirtual)
    openChannelListOverlay(preserveCategoryBrowse = true)
}

internal fun PlayerViewModel.loadPlaylist(
    categoryId: Long,
    providerId: Long,
    isVirtual: Boolean,
    initialChannelId: Long
) {
    playlistJob?.cancel()
    playlistJob = null
    // Movie and episode category ids can equal live ones; only live playback has a channel list.
    if (currentContentType != ContentType.LIVE) return
    // Outlives zaps so favourites, hidden channels and numbering changes keep updating the list.
    playlistJob = viewModelScope.launch {
        observePlaylistChannels(categoryId, providerId, isVirtual).collect { (numberingMode, displayedChannels) ->
            channelNumberingMode = numberingMode
            channelList = displayedChannels
            if (overlayCategoryBrowse == null) {
                currentChannelFlowList.value = displayedChannels
            }
            // Remember where the playing channel was so CH+/CH- keep working if it leaves the list.
            if (currentChannelIndex != -1) channelAnchorIndex = currentChannelIndex
            val targetId = if (currentContentId != -1L) currentContentId else initialChannelId
            if (targetId != -1L) {
                currentChannelIndex = channelList.indexOfFirst { it.id == targetId }
            }
            if (currentChannelIndex == -1) {
                currentChannelIndex = channelList.indexOfFirst { it.streamUrl == currentStreamUrl }
            }

            if (currentChannelIndex != -1) {
                channelAnchorIndex = currentChannelIndex
                channelNotFoundNoticeChannelId = -1L
                currentChannelFlow.value = channelList[currentChannelIndex].sanitizedForPlayer()
                refreshCurrentChannelRecording()
                val channel = channelList[currentChannelIndex]
                displayChannelNumberFlow.value = resolveChannelNumber(channel, currentChannelIndex)
            } else if (displayedChannels.isNotEmpty() && currentContentId != -1L &&
                channelNotFoundNoticeChannelId != currentContentId
            ) {
                channelNotFoundNoticeChannelId = currentContentId
                showPlayerNotice(
                    message = appContext.getString(R.string.player_channel_not_found),
                    recoveryType = PlayerRecoveryType.SOURCE,
                    actions = listOf(PlayerNoticeAction.OPEN_GUIDE)
                )
            }
        }
    }
}

/**
 * Shows [categoryId] in the channel list overlay without touching the zapping list. CH+/CH-,
 * number entry and Retry keep using the playing channel's category until a browsed channel is
 * picked ([commitOverlayCategoryBrowse]). Choosing the zapping category again ends the browse.
 */
internal fun PlayerViewModel.browseOverlayCategory(categoryId: Long, isVirtual: Boolean) {
    overlayCategoryBrowseJob?.cancel()
    overlayCategoryBrowseJob = null
    activeCategoryIdFlow.value = categoryId
    if (categoryId == currentCategoryId && isVirtual == isVirtualCategory) {
        overlayCategoryBrowse = null
        currentChannelFlowList.value = channelList
        return
    }
    overlayCategoryBrowse = PlayerOverlayCategoryBrowse(categoryId = categoryId, isVirtual = isVirtual)
    overlayCategoryBrowseJob = viewModelScope.launch {
        observePlaylistChannels(categoryId, currentProviderId, isVirtual).collect { (_, channels) ->
            val browse = overlayCategoryBrowse
            if (browse == null || !browse.isFor(categoryId, isVirtual)) return@collect
            overlayCategoryBrowse = browse.copy(channels = channels)
            currentChannelFlowList.value = channels
        }
    }
}

/** Drops an uncommitted browse so the overlay shows the zapping list again. */
internal fun PlayerViewModel.endOverlayCategoryBrowse() {
    if (overlayCategoryBrowse == null) return
    overlayCategoryBrowseJob?.cancel()
    overlayCategoryBrowseJob = null
    overlayCategoryBrowse = null
    activeCategoryIdFlow.value = currentCategoryId
    currentChannelFlowList.value = channelList
}

/**
 * Makes the browsed category the zapping list and plays [channelId] from it. Returns false
 * when no browse is active or the channel is not in it.
 */
internal fun PlayerViewModel.commitOverlayCategoryBrowse(channelId: Long, dismissOverlays: Boolean): Boolean {
    val browse = overlayCategoryBrowse ?: return false
    val targetIndex = browse.channels.indexOfFirst { it.id == channelId }
    if (targetIndex == -1) return false
    val playingChannelId = currentContentId
    overlayCategoryBrowseJob?.cancel()
    overlayCategoryBrowseJob = null
    overlayCategoryBrowse = null
    currentCategoryId = browse.categoryId
    isVirtualCategory = browse.isVirtual
    activeCategoryIdFlow.value = browse.categoryId
    channelList = browse.channels
    currentChannelFlowList.value = browse.channels
    // The last channel is kept by identity, so it survives the list swap.
    currentChannelIndex = browse.channels.indexOfFirst { it.id == playingChannelId }
    changeChannel(targetIndex)
    if (dismissOverlays) closeOverlays()
    // Observe the committed category from now on.
    loadPlaylist(
        categoryId = browse.categoryId,
        providerId = currentProviderId,
        isVirtual = browse.isVirtual,
        initialChannelId = channelId
    )
    return true
}

private fun PlayerViewModel.observePlaylistChannels(
    categoryId: Long,
    providerId: Long,
    isVirtual: Boolean
): Flow<Pair<ChannelNumberingMode, List<Channel>>> {
    val flows = currentCombinedProfileId?.let { profileId ->
        observeCombinedLivePlaylist(profileId, categoryId)
    } ?: if (isVirtual) {
        if (categoryId == VirtualCategoryIds.RECENT) {
            playbackHistoryCoordinator.recentlyWatchedByProvider(providerId, limit = 24)
                .map { history ->
                    history.asSequence()
                        .filter { it.contentType == ContentType.LIVE }
                        .sortedByDescending { it.lastWatchedAt }
                        .distinctBy { it.contentId }
                        .map { it.contentId }
                        .toList()
                }
                .withFrozenRecentOrder()
                .flatMapLatest { ids ->
                    if (ids.isEmpty()) flowOf(emptyList())
                    else playerPlaylistCoordinator.getChannelsByIds(ids).map { unsorted ->
                        unsorted.orderedByRequestedRawIds(ids)
                    }
                }
        } else if (categoryId == VirtualCategoryIds.FAVORITES) {
            playerPlaylistCoordinator.getFavorites(currentProviderId)
                .map { favorites -> favorites.sortedBy { it.position }.map { it.contentId } }
                .flatMapLatest { ids ->
                    if (ids.isEmpty()) flowOf(emptyList())
                    else playerPlaylistCoordinator.getChannelsByIds(ids).map { unsorted ->
                        unsorted.orderedByRequestedRawIds(ids)
                    }
                }
        } else {
            val groupId = if (categoryId < 0) -categoryId else categoryId
            playerPlaylistCoordinator.getFavoritesByGroup(groupId)
                .map { favorites -> favorites.sortedBy { it.position }.map { it.contentId } }
                .flatMapLatest { ids ->
                    if (ids.isEmpty()) flowOf(emptyList())
                    else playerPlaylistCoordinator.getChannelsByIds(ids).map { unsorted ->
                        unsorted.orderedByRequestedRawIds(ids)
                    }
                }
        }
    } else {
        playerPlaylistCoordinator.getChannelsByNumber(providerId, categoryId)
    }

    val orderedFlows = if (isVirtual && categoryId != VirtualCategoryIds.RECENT) {
        playerPlaylistCoordinator.orderVirtual(providerId, currentCombinedProfileId, categoryId, flows)
    } else flows
    return combine(orderedFlows, playerPreferencesCoordinator.liveChannelNumberingMode) { channels, numberingMode ->
        val displayedChannels = when (numberingMode) {
            ChannelNumberingMode.GROUP -> channels.mapIndexed { index, channel ->
                channel.copy(number = index + 1)
            }
            ChannelNumberingMode.PROVIDER -> channels
            ChannelNumberingMode.HIDDEN -> channels.map { it.copy(numberVisible = false) }
        }
        numberingMode to displayedChannels.sanitizedChannelsForPlayer()
    }
}

private fun PlayerViewModel.applyCombinedSourceProviderFilter(channels: List<Channel>): List<Channel> {
    val selectedProviderId = currentCombinedSourceFilterProviderId ?: return channels
    return channels.filter { it.providerId == selectedProviderId }
}

private fun PlayerViewModel.loadLiveChannelsByOrderedIds(
    ids: List<Long>,
    providerId: Long? = null
): Flow<List<Channel>> = if (ids.isEmpty()) {
    flowOf(emptyList())
} else {
    playerPlaylistCoordinator.getChannelsByIds(ids).map { unsorted ->
        val filtered = providerId?.let { requiredProviderId ->
            unsorted.filter { it.providerId == requiredProviderId }
        } ?: unsorted
        filtered.orderedByRequestedRawIds(ids)
    }
}

private fun PlayerViewModel.combinedProviderIdsFlow(profileId: Long): Flow<List<Long>> = flow {
    emit(playerPlaylistCoordinator.getProfile(profileId)?.members.orEmpty())
}.map { members ->
    currentCombinedProfileMembers = members
    members.filter { it.enabled }.map { it.providerId }
}

private fun PlayerViewModel.effectiveCombinedProviderIds(providerIds: List<Long>): List<Long> =
    currentCombinedSourceFilterProviderId?.let { selectedProviderId ->
        providerIds.filter { it == selectedProviderId }
    } ?: providerIds

/**
 * Keeps the zapping order of the Recent category stable for one collection of the flow. The
 * player's own playback writes bump lastWatchedAt of the channel being zapped to, which would
 * otherwise re-sort the list on every zap and make CH+/CH- bounce between two channels.
 */
internal fun Flow<List<Long>>.withFrozenRecentOrder(): Flow<List<Long>> = flow {
    var snapshot: List<Long>? = null
    collect { ids ->
        val frozen = freezeRecentOrder(snapshot, ids)
        snapshot = frozen
        emit(frozen)
    }
}

/** Existing ids keep their [previous] order, removed ids drop out, new ids are appended. */
internal fun freezeRecentOrder(previous: List<Long>?, latest: List<Long>): List<Long> {
    if (previous == null) return latest
    val latestSet = latest.toHashSet()
    val kept = previous.filter { it in latestSet }
    val keptSet = kept.toHashSet()
    return kept + latest.filter { it !in keptSet }
}

private fun PlayerViewModel.observeLiveFavorites(providerIds: List<Long>): Flow<List<Favorite>> = when (providerIds.size) {
    0 -> flowOf(emptyList())
    1 -> playerPlaylistCoordinator.getFavorites(providerIds.first())
    else -> playerPlaylistCoordinator.getFavorites(providerIds)
}

private fun PlayerViewModel.observeRecentLiveIds(providerIds: List<Long>, limit: Int): Flow<List<Long>> = when (providerIds.size) {
    0 -> flowOf(emptyList())
    1 -> playbackHistoryCoordinator.recentlyWatchedByProvider(providerIds.first(), limit)
        .map { history ->
            history.asSequence()
                .filter { it.contentType == ContentType.LIVE }
                .sortedByDescending { it.lastWatchedAt }
                .distinctBy { it.contentId }
                .map { it.contentId }
                .take(limit)
                .toList()
        }

    else -> combine(providerIds.map { providerId ->
        playbackHistoryCoordinator.recentlyWatchedByProvider(providerId, limit)
    }) { histories ->
        histories.toList()
            .flatMap { it }
            .asSequence()
            .filter { it.contentType == ContentType.LIVE }
            .sortedByDescending { it.lastWatchedAt }
            .distinctBy { it.providerId to it.contentId }
            .map { it.contentId }
            .take(limit)
            .toList()
    }
}

private fun buildCombinedLiveCategories(
    combinedCategories: List<com.streamvault.domain.model.CombinedCategory>,
    customCategories: List<Category>,
    recentName: String,
    allChannelsName: String
): List<Category> = buildList {
    val favoritesCategory = customCategories.find { it.id == VirtualCategoryIds.FAVORITES }
    if (favoritesCategory != null) {
        add(favoritesCategory)
    }
    add(
        Category(
            id = VirtualCategoryIds.RECENT,
            name = recentName,
            type = ContentType.LIVE,
            isVirtual = true,
            count = 0
        )
    )
    addAll(customCategories.filter { it.id != VirtualCategoryIds.FAVORITES })
    add(
        Category(
            id = ChannelRepository.ALL_CHANNELS_ID,
            name = allChannelsName,
            type = ContentType.LIVE,
            count = combinedCategories.sumOf { it.category.count }
        )
    )
    addAll(combinedCategories.map { it.category })
}
