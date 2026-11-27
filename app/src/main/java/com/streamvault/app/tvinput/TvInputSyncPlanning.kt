package com.streamvault.app.tvinput

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.repository.ChannelPage

/** A channel row this input already published to TvProvider (id plus change fingerprint). */
internal data class ExistingTvChannel(val id: Long, val providerData: String)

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
 * The provider whose channels the TV input publishes. It follows the app's active provider;
 * when there is none, it uses the provider the Live Channels setup chose for the TV input
 * ([tvInputProviderId]), which is stored separately and never changes the active provider.
 */
internal suspend fun resolveTvInputProvider(
    activeProvider: Provider?,
    tvInputProviderId: Long?,
    providers: suspend () -> List<Provider>
): Provider? {
    if (activeProvider != null) return activeProvider
    val pinnedId = tvInputProviderId ?: return null
    return providers().firstOrNull { it.id == pinnedId }
}

/**
 * Provider the Live Channels setup publishes: the active provider when one is set, else the
 * TV input's stored provider if it still exists, else the first saved provider.
 * [pinForTvInput] is true when the choice must be stored as the TV input's own provider
 * because the app has no active provider. The active provider is never changed.
 */
internal data class TvInputSetupProviderChoice(val provider: Provider, val pinForTvInput: Boolean)

internal fun chooseTvInputSetupProvider(
    activeProvider: Provider?,
    tvInputProviderId: Long?,
    providers: List<Provider>
): TvInputSetupProviderChoice? {
    if (activeProvider != null) return TvInputSetupProviderChoice(activeProvider, pinForTvInput = false)
    val fallback = providers.firstOrNull { it.id == tvInputProviderId } ?: providers.firstOrNull()
    return fallback?.let { TvInputSetupProviderChoice(it, pinForTvInput = true) }
}
