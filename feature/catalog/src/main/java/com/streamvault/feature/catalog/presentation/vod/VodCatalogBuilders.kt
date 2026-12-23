package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.Favorite
import com.streamvault.feature.catalog.presentation.vod.matchesVodGroupMembership

/**
 * Browse shelves keyed by [VodCategoryKey]. Two provider categories that share a name get
 * two keys (and two shelves); [categoryLabels] carries the name each shelf displays.
 */
data class VodCatalogSnapshot<Item>(
    val grouped: Map<VodCategoryKey, List<Item>>,
    val categoryKeys: List<VodCategoryKey>,
    val categoryCounts: Map<VodCategoryKey, Int>,
    val categoryLabels: Map<VodCategoryKey, String>,
    val libraryCount: Int
)

suspend fun <Item> buildVodPreviewCatalog(
    allFavorites: List<Favorite>,
    customCategories: List<Category>,
    providerCategories: List<Category>,
    providerCategoryCounts: Map<Long, Int>,
    libraryCount: Int,
    hiddenProviderCategoryIds: Set<Long>,
    loadItemsByIds: suspend (List<Long>) -> List<Item>,
    providerPreviews: Map<Long?, List<Item>>,
    itemIds: (Item) -> List<Long>,
    itemCategoryId: (Item) -> Long?,
    itemProviderId: (Item) -> Long = { 0L },
    copyWithFavorite: (Item, Boolean) -> Item
): VodCatalogSnapshot<Item> {
    val globalFavoriteIds = allFavorites
        .asSequence()
        .filter { it.groupId == null }
        .map(Favorite::contentId)
        .toSet()
    val previewRows = linkedMapOf<VodCategoryKey, List<Item>>()
    val countMap = linkedMapOf<VodCategoryKey, Int>()
    val labels = linkedMapOf<VodCategoryKey, String>()

    val favoritesIds = allFavorites
        .asSequence()
        .filter { it.groupId == null }
        .sortedBy(Favorite::position)
        .map(Favorite::contentId)
        .toList()
    if (favoritesIds.isNotEmpty()) {
        val previewIds = favoritesIds.take(VodBrowseDefaults.PREVIEW_ROW_LIMIT)
        val preview = loadItemsByIds(previewIds)
            .orderByRequestedIds(previewIds, itemIds)
            .filterNot { item -> isInHiddenCategory(itemProviderId(item), itemCategoryId(item), hiddenProviderCategoryIds) }
            .let { items -> markVodFavorites(items, globalFavoriteIds, itemIds, copyWithFavorite) }
        if (preview.isNotEmpty()) {
            previewRows[VodBrowseDefaults.FAVORITES_CATEGORY] = preview
            countMap[VodBrowseDefaults.FAVORITES_CATEGORY] = favoritesIds.size
        }
    }

    val customCategoryPreviewIds = customCategories
        .filter { it.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID }
        .associateWith { category ->
            allFavorites
                .asSequence()
                .filter { matchesVodGroupMembership(it.groupId, category.id) }
                .sortedBy(Favorite::position)
                .map(Favorite::contentId)
                .take(VodBrowseDefaults.PREVIEW_ROW_LIMIT)
                .toList()
        }

    val idsToPreload = buildSet {
        addAll(favoritesIds.take(VodBrowseDefaults.PREVIEW_ROW_LIMIT))
        customCategoryPreviewIds.values.forEach(::addAll)
    }
    val preloadedById = if (idsToPreload.isEmpty()) {
        emptyMap()
    } else {
        loadItemsByIds(idsToPreload.toList())
            .flatMap { item -> itemIds(item).map { rawItemId -> rawItemId to item } }
            .toMap()
    }

    customCategoryPreviewIds.forEach { (category, previewIds) ->
        if (previewIds.isNotEmpty()) {
            val preview = previewIds.mapNotNull(preloadedById::get)
                .filterNot { item -> isInHiddenCategory(itemProviderId(item), itemCategoryId(item), hiddenProviderCategoryIds) }
                .let { items -> markVodFavorites(items, globalFavoriteIds, itemIds, copyWithFavorite) }
            if (preview.isNotEmpty()) {
                val key = VodCategoryKey.custom(category)
                previewRows[key] = preview
                countMap[key] = allFavorites.count { favorite -> matchesVodGroupMembership(favorite.groupId, category.id) }
                labels[key] = category.name
            }
        }
    }

    val requestedProviderCategoryIds = providerPreviews.keys.filterNotNull().toSet()
    providerCategories.forEach { category ->
        val key = VodCategoryKey.provider(category.id)
        countMap[key] = providerCategoryCounts[category.id] ?: providerPreviews[category.id]?.size ?: 0
        labels[key] = category.oneLineLabel
    }
    providerCategories
        .filter { category -> category.id in requestedProviderCategoryIds }
        .forEach { category ->
            val preview = providerPreviews[category.id].orEmpty()
                .let { items -> markVodFavorites(items, globalFavoriteIds, itemIds, copyWithFavorite) }
            previewRows[VodCategoryKey.provider(category.id)] = preview
        }

    return VodCatalogSnapshot(
        grouped = previewRows,
        categoryKeys = previewRows.keys.toList(),
        categoryCounts = countMap,
        categoryLabels = labels,
        libraryCount = libraryCount
    )
}

private fun <Item> List<Item>.orderByRequestedIds(
    requestedIds: List<Long>,
    itemIds: (Item) -> List<Long>
): List<Item> {
    val positions = requestedIds.withIndex().associate { it.value to it.index }
    return sortedBy { item ->
        itemIds(item).mapNotNull(positions::get).minOrNull() ?: Int.MAX_VALUE
    }
}

fun <Item> buildVodSearchCatalog(
    items: List<Item>,
    allFavorites: List<Favorite>,
    customCategories: List<Category>,
    providerCategories: List<Category>,
    hiddenProviderCategoryIds: Set<Long>,
    itemIds: (Item) -> List<Long>,
    itemCategoryId: (Item) -> Long?,
    itemProviderId: (Item) -> Long = { 0L },
    itemCategoryName: (Item) -> String?,
    copyWithFavorite: (Item, Boolean) -> Item
): VodCatalogSnapshot<Item> {
    val globalFavoriteIds = allFavorites
        .asSequence()
        .filter { it.groupId == null }
        .map(Favorite::contentId)
        .toSet()
    val enrichedItems = markVodFavorites(
        items.filterNot { item -> isInHiddenCategory(itemProviderId(item), itemCategoryId(item), hiddenProviderCategoryIds) },
        globalFavoriteIds,
        itemIds,
        copyWithFavorite
    )
    val labels = linkedMapOf<VodCategoryKey, String>()
    providerCategories.forEach { category -> labels[VodCategoryKey.provider(category.id)] = category.oneLineLabel }
    val grouped = linkedMapOf<VodCategoryKey, List<Item>>()
    // A combined source lists its categories under combined ids, while titles keep their provider's own.
    val combinedSource = providerCategories.any { CombinedVodScope.isCategory(it.id) }
    enrichedItems
        .groupBy { item ->
            val categoryId = itemCategoryId(item)?.let { id ->
                if (combinedSource) CombinedVodScope.categoryId(itemProviderId(item), id) else id
            }
            val categoryName = itemCategoryName(item)
            when {
                categoryId != null -> VodCategoryKey.provider(categoryId).also { key ->
                    if (key !in labels && categoryName != null) labels[key] = categoryName
                }
                categoryName != null -> VodCategoryKey.unresolvedName(categoryName).also { key ->
                    labels[key] = categoryName
                }
                else -> VodBrowseDefaults.UNCATEGORIZED_CATEGORY
            }
        }
        .let(grouped::putAll)

    val favoriteMatches = enrichedItems.filter { item -> itemIds(item).any { rawItemId -> rawItemId in globalFavoriteIds } }
    if (favoriteMatches.isNotEmpty()) {
        grouped[VodBrowseDefaults.FAVORITES_CATEGORY] = favoriteMatches
    }

    val customKeys = customCategories
        .filter { it.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID }
        .map { customCategory ->
            val key = VodCategoryKey.custom(customCategory)
            val itemIdsInGroup = allFavorites
                .asSequence()
                .filter { matchesVodGroupMembership(it.groupId, customCategory.id) }
                .map(Favorite::contentId)
                .toSet()
            grouped[key] = enrichedItems.filter { item ->
                itemIds(item).any { rawItemId -> rawItemId in itemIdsInGroup }
            }
            labels[key] = customCategory.name
            key
        }

    val providerKeys = providerCategories.map { VodCategoryKey.provider(it.id) }
    val placedKeys = buildSet {
        add(VodBrowseDefaults.FAVORITES_CATEGORY)
        addAll(customKeys)
        addAll(providerKeys)
    }
    val titleComparator = vodTitleComparator()
    val orderedKeys = buildList {
        if (grouped.containsKey(VodBrowseDefaults.FAVORITES_CATEGORY)) {
            add(VodBrowseDefaults.FAVORITES_CATEGORY)
        }
        customKeys.filter(grouped::containsKey).forEach(::add)
        providerKeys.filter(grouped::containsKey).forEach(::add)
        grouped.keys
            .filterNot { it in placedKeys }
            .sortedWith(compareBy(titleComparator) { key -> labels[key] ?: key.value })
            .forEach(::add)
    }

    return VodCatalogSnapshot(
        grouped = grouped,
        categoryKeys = orderedKeys,
        categoryCounts = orderedKeys.associateWith { key -> grouped[key]?.size ?: 0 },
        categoryLabels = labels,
        libraryCount = items.size
    )
}

fun <Item> markVodFavorites(
    items: List<Item>,
    globalFavoriteIds: Set<Long>,
    itemIds: (Item) -> List<Long>,
    copyWithFavorite: (Item, Boolean) -> Item
): List<Item> = items.map { item ->
    copyWithFavorite(item, itemIds(item).any { rawItemId -> rawItemId in globalFavoriteIds })
}

