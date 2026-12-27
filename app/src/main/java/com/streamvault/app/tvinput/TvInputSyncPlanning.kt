package com.streamvault.app.tvinput

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Program
import com.streamvault.domain.repository.ChannelPage

/** A channel row this input already published to TvProvider (id plus change fingerprint). */
internal data class ExistingTvChannel(val id: Long, val providerData: String)

/** A programme row already in TvProvider. */
internal data class ExistingTvProgram(val id: Long, val channelRowId: Long)

/** What the incremental TV-input sync does with one catalogue channel. */
internal sealed interface TvChannelSyncAction {
    data object Insert : TvChannelSyncAction
    data class Update(val rowId: Long) : TvChannelSyncAction
    data object Unchanged : TvChannelSyncAction
    /** The key was already handled earlier in this sync (for example a grouped variant). */
    data object Duplicate : TvChannelSyncAction
}

/**
 * Diffs catalogue channels against the rows already in TvProvider one page at a time, so a
 * refresh only writes inserted, changed and removed rows. Only the existing rows' keys and
 * fingerprints are held; catalogue channels are streamed through [classify].
 */
internal class TvChannelDiff(existing: Map<String, ExistingTvChannel>) {
    private val unseen = HashMap(existing)
    private val handled = HashSet<String>()

    fun classify(key: String, providerData: String): TvChannelSyncAction {
        if (!handled.add(key)) return TvChannelSyncAction.Duplicate
        val row = unseen.remove(key) ?: return TvChannelSyncAction.Insert
        return if (row.providerData == providerData) {
            TvChannelSyncAction.Unchanged
        } else {
            TvChannelSyncAction.Update(row.id)
        }
    }

    /** Rows whose channel no longer exists. Call only after every page was classified. */
    fun staleRowIds(): List<Long> = unseen.values.map(ExistingTvChannel::id)
}

/**
 * Walks a provider's channels page by page. [loadPage] gets (limit, offset); paging stops when
 * the query itself returned fewer raw rows than [pageSize], so pages emptied by visibility
 * filtering do not end the walk early.
 */
internal suspend fun forEachTvChannelPage(
    pageSize: Int,
    loadPage: suspend (limit: Int, offset: Int) -> ChannelPage,
    onPage: suspend (List<Channel>) -> Unit
) {
    require(pageSize > 0)
    var offset = 0
    while (true) {
        val page = loadPage(pageSize, offset)
        if (page.channels.isNotEmpty()) onPage(page.channels)
        if (!page.hasMoreAfter(pageSize)) return
        offset += pageSize
    }
}

/**
 * The provider the TV input publishes, given what is known. Order:
 * 1. the provider the user explicitly picked for the TV input ([pickedProviderId]), if it still exists;
 * 2. the app's active provider, which is the default until the user picks one;
 * 3. the first saved provider, so Live Channels still work when the app has no active provider.
 * The active provider is never changed by any of this.
 */
internal fun selectTvInputProvider(
    activeProvider: Provider?,
    pickedProviderId: Long?,
    providers: List<Provider>
): Provider? =
    providers.firstOrNull { it.id == pickedProviderId }
        ?: activeProvider
        ?: providers.firstOrNull()

/**
 * Resolves the provider the sync publishes with [selectTvInputProvider]. The provider list is
 * only loaded when it is needed (a pick exists or there is no active provider).
 */
internal suspend fun resolveTvInputProvider(
    activeProvider: Provider?,
    pickedProviderId: Long?,
    providers: suspend () -> List<Provider>
): Provider? {
    if (pickedProviderId == null && activeProvider != null) return activeProvider
    return selectTvInputProvider(activeProvider, pickedProviderId, providers())
}

/**
 * The programmes of one channel to publish: everything already over inside the lookback window, then at most
 * [upcomingLimit] current and future ones. The limit must not be used up by past programmes.
 */
internal fun selectTvPrograms(programs: List<Program>, now: Long, upcomingLimit: Int): List<Program> {
    val (over, upcoming) = programs.sortedBy { it.startTime }.partition { it.endTime <= now }
    return over + upcoming.take(upcomingLimit)
}
