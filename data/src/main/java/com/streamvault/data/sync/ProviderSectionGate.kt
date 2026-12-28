package com.streamvault.data.sync

import com.streamvault.data.provider.getMetadataSnapshot
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Resolves a provider's effective [ProviderContentPolicy] for sync, index and guide entry points.
 *
 * Entry points that already hold a [ProviderSnapshot] or [LegacyProvider] derive the policy from
 * it directly ([policyOf]); entry points that only know a provider id use [policy]. A provider
 * that cannot be resolved has no policy, and callers must then keep their existing behaviour
 * (the provider-missing handling is theirs, not the gate's).
 */
internal class ProviderSectionGate(
    private val loadPolicy: suspend (Long) -> ProviderContentPolicy?
) {
    constructor(snapshots: ProviderSnapshotRepository?) : this(
        { providerId -> snapshots?.getMetadataSnapshot(providerId)?.contentPolicy() }
    )

    suspend fun policy(providerId: Long): ProviderContentPolicy? = loadPolicy(providerId)

    /**
     * True when the provider is unknown: the gate only blocks work it can positively identify.
     * Providers without switches (M3U, Jellyfin) are never blocked.
     */
    suspend fun allows(providerId: Long, contentType: ContentType): Boolean =
        policy(providerId)?.let { !it.sectionsSwitchable || it.allows(contentType) } ?: true

    suspend fun guideEnabled(providerId: Long): Boolean = policy(providerId)?.guideEnabled ?: true

    companion object {
        fun policyOf(snapshot: ProviderSnapshot): ProviderContentPolicy = snapshot.contentPolicy()
        fun policyOf(provider: LegacyProvider): ProviderContentPolicy = provider.contentPolicy()
    }
}

/** True when this section's catalogue is switched off (index jobs and continuations skip it). Never for M3U or Jellyfin. */
internal fun ProviderContentPolicy.disables(section: ContentType?): Boolean =
    sectionsSwitchable && section != null && !allows(section)

/** Every section that has work under this policy, in index order. */
internal fun ProviderContentPolicy.enabledVodSections(): List<ContentType> = buildList {
    if (moviesEnabled) add(ContentType.MOVIE)
    if (seriesEnabled) add(ContentType.SERIES)
}

/**
 * True when a repair/refresh section is switched off for this provider. A section the provider
 * type cannot have (M3U series, Jellyfin live) is not "switched off": it keeps its existing
 * unsupported-section handling. EPG follows the guide switch.
 */
internal fun ProviderContentPolicy.disables(section: SyncRepairSection): Boolean = when (section) {
    SyncRepairSection.LIVE -> supports(ProviderContentSection.LIVE) && !liveEnabled
    SyncRepairSection.EPG -> sectionsSwitchable && !guideEnabled
    SyncRepairSection.MOVIES -> supports(ProviderContentSection.MOVIES) && !isEnabled(ProviderContentSection.MOVIES)
    SyncRepairSection.SERIES -> supports(ProviderContentSection.SERIES) && !isEnabled(ProviderContentSection.SERIES)
}

/** Xtream index job state for a section the user switched off; never retried, cleared by a re-enable sync. */
internal const val XTREAM_INDEX_STATE_DISABLED = "DISABLED"

/**
 * Carries the candidate configuration's policy through an edit sync. The candidate is committed
 * only inside the first catalog transaction, so until then the stored policy is the old one and
 * must not veto a section the edit has just turned on (see `SyncCatalogStore.sectionOpen`).
 */
internal class CandidatePolicyContext(
    val providerId: Long,
    val policy: ProviderContentPolicy
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CandidatePolicyContext>
}
