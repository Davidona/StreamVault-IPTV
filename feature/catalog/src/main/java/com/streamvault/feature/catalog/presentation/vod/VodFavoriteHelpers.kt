package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VirtualGroup
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.trakt.TraktFavoriteActionResult
import com.streamvault.domain.trakt.TraktFavoriteFailure
import com.streamvault.domain.trakt.TraktFavoriteIdentity
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktFavorites
import kotlinx.coroutines.flow.first

data class VodDialogSelection<T>(
    val selectedItem: T,
    val groupMemberships: List<Long>
)

private fun toStoredVodGroupId(groupId: Long): Long = kotlin.math.abs(groupId)

private fun toVirtualVodGroupId(groupId: Long): Long = -kotlin.math.abs(groupId)

fun matchesVodGroupMembership(storedGroupId: Long?, categoryId: Long): Boolean {
    if (storedGroupId == null) return false
    val normalizedStored = kotlin.math.abs(storedGroupId)
    val normalizedCategory = kotlin.math.abs(categoryId)
    return normalizedStored == normalizedCategory
}

suspend fun <T> loadVodDialogSelection(
    item: T,
    providerId: Long,
    itemId: Long,
    contentType: ContentType,
    favoriteRepository: FavoriteRepository,
    copyWithFavorite: (T, Boolean) -> T
): VodDialogSelection<T> {
    val memberships = favoriteRepository.getGroupMemberships(providerId, itemId, contentType)
        .map(::toVirtualVodGroupId)
    val isFavorite = favoriteRepository.isFavorite(providerId, itemId, contentType)
    return VodDialogSelection(
        selectedItem = copyWithFavorite(item, isFavorite),
        groupMemberships = memberships
    )
}

/** A grouped title is a favorite when any of its versions is, as in the grid. */
suspend fun isAnyVodFavorite(
    providerId: Long,
    itemIds: List<Long>,
    contentType: ContentType,
    favoriteRepository: FavoriteRepository
): Boolean = itemIds.any { favoriteRepository.isFavorite(providerId, it, contentType) }

suspend fun setVodFavorite(
    providerId: Long,
    itemId: Long,
    contentType: ContentType,
    isFavorite: Boolean,
    favoriteRepository: FavoriteRepository
) {
    if (isFavorite) {
        favoriteRepository.addFavorite(providerId, itemId, contentType)
    } else {
        favoriteRepository.removeFavorite(providerId, itemId, contentType)
    }
}

suspend fun updateVodGroupMembership(
    providerId: Long,
    itemId: Long,
    groupId: Long,
    contentType: ContentType,
    shouldBeMember: Boolean,
    favoriteRepository: FavoriteRepository
): Result<List<Long>> {
    val encodedGroupId = toStoredVodGroupId(groupId)
    val change = if (shouldBeMember) {
        favoriteRepository.addFavorite(providerId, itemId, contentType, groupId = encodedGroupId)
    } else {
        favoriteRepository.removeFavorite(providerId, itemId, contentType, groupId = encodedGroupId)
    }
    if (change is Result.Error) return change
    return Result.success(
        favoriteRepository.getGroupMemberships(providerId, itemId, contentType)
            .map(::toVirtualVodGroupId)
    )
}

/**
 * Category ids of the groups on [memberIds] that cannot take a title of [titleProviderId]: a group belongs to one
 * provider, and a combined source lists the groups of all its members.
 */
suspend fun foreignVodGroupIds(
    memberIds: List<Long>,
    titleProviderId: Long,
    contentType: ContentType,
    favoriteRepository: FavoriteRepository
): Set<Long> = memberIds.filter { it != titleProviderId }
    .flatMap { favoriteRepository.getGroups(it, contentType).first() }
    .mapTo(mutableSetOf()) { toVirtualVodGroupId(it.id) }

suspend fun createVodGroup(
    providerId: Long,
    name: String,
    contentType: ContentType,
    favoriteRepository: FavoriteRepository
): Result<VirtualGroup> =
    favoriteRepository.createGroup(providerId, name, contentType = contentType)

/**
 * Mirrors a favorite change to Trakt. Titles without a TMDB id are skipped. False means the push failed and the
 * user should be told; not being connected and incognito are not failures.
 */
suspend fun pushTraktFavorite(
    traktFavorites: TraktFavorites,
    type: TraktFavoriteType,
    tmdbId: Long?,
    favorited: Boolean
): Boolean {
    val id = tmdbId?.takeIf { it > 0L } ?: return true
    val result = traktFavorites.setFavorited(TraktFavoriteIdentity(type, id), favorited)
    return result !is TraktFavoriteActionResult.Failure ||
        result.reason == TraktFavoriteFailure.DISCONNECTED ||
        result.reason == TraktFavoriteFailure.INCOGNITO
}
