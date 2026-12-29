package com.streamvault.data.sync

import com.streamvault.data.local.dao.ChannelDao

/**
 * Keeps a hidden grouped channel hidden when a sync adds another variant of it.
 *
 * Hiding a grouped channel stores the row ids of the variants it had then. A row the provider adds
 * later is not among them, so the channel came back. Take [capture] before a live catalog write and
 * hand it to [hideNewVariants] after the write has committed.
 */
internal class HiddenVariantKeeper(
    private val channelDao: ChannelDao,
    private val hiddenIds: suspend (providerId: Long) -> Set<Long>,
    private val groupsChannels: suspend () -> Boolean,
    private val hide: suspend (providerId: Long, channelIds: Set<Long>) -> Unit
) {
    /** The groups that were hidden as a whole, with their rows, before the write. */
    class Snapshot(
        val providerId: Long,
        val newRowsAbove: Long,
        val hiddenGroups: Map<String, Set<Long>>
    )

    /** Null when there is nothing to keep hidden; with no hidden channel the database is not read. */
    suspend fun capture(providerId: Long): Snapshot? {
        val hidden = hiddenIds(providerId)
        if (hidden.isEmpty() || !groupsChannels()) return null
        val groups = hidden.chunked(QUERY_CHUNK_SIZE)
            .flatMap { channelDao.getLogicalGroupsByIds(providerId, it) }
            .map { it.logicalGroupId }
            .filter { it.isNotBlank() }
            .distinct()
        val hiddenGroups = rowsOfGroups(providerId, groups)
            .groupBy({ it.logicalGroupId }, { it.id })
            .filterValues { hidden.containsAll(it) }
            .mapValues { (_, ids) -> ids.toSet() }
        if (hiddenGroups.isEmpty()) return null
        return Snapshot(providerId, channelDao.getMaxId(), hiddenGroups)
    }

    suspend fun hideNewVariants(snapshot: Snapshot) {
        val hidden = hiddenIds(snapshot.providerId)
        // A group the user unhid while the sync ran stays visible.
        val groups = snapshot.hiddenGroups.filterValues { hidden.containsAll(it) }.keys.toList()
        val added = rowsOfGroups(snapshot.providerId, groups)
            .map { it.id }
            .filter { it > snapshot.newRowsAbove }
            .toSet()
        if (added.isNotEmpty()) hide(snapshot.providerId, added)
    }

    private suspend fun rowsOfGroups(providerId: Long, groups: List<String>) =
        groups.chunked(QUERY_CHUNK_SIZE).flatMap { channelDao.getRowsByLogicalGroups(providerId, it) }

    private companion object {
        // Old SQLite binds no more than 999 values.
        const val QUERY_CHUNK_SIZE = 900
    }
}
