package com.streamvault.data.sync

import com.streamvault.data.provider.getMetadataSnapshot
import com.streamvault.data.local.dao.StalkerIndexJobDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * What happens to an existing provider's data after a committed config change turns sections off
 * (decision D6). Call [apply] right after the new configuration is committed, so the section gate
 * is already closed and no worker starts new work for the section. Order:
 *
 * 1. cancel the unique work of the turned-off section (index chain, background guide) and mark
 *    its index jobs `DISABLED`;
 * 2. purge the section's catalogue data ([ProviderSectionDataPurger]);
 * 3. clear the section's in-memory state;
 * 4. put index work back for the sections that stay on, if they still had some queued.
 *
 * A newly enabled section is not handled here: the normal edit sync (D7) fetches it.
 * Failures are logged and swallowed. The configuration is already committed, a failed purge only
 * leaves stale rows that the closed gate keeps from being refreshed.
 */
@Singleton
class ProviderSectionTransitions @Inject constructor(
    private val purger: ProviderSectionDataPurger,
    private val syncCommands: ProviderSyncCommands,
    private val xtreamIndexJobDao: XtreamIndexJobDao,
    private val stalkerIndexJobDao: StalkerIndexJobDao,
    private val snapshots: ProviderSnapshotRepository
) {
    /** The policy of the committed configuration, taken before a change is committed. Null when unknown. */
    suspend fun currentPolicy(providerId: Long): ProviderContentPolicy? =
        snapshots.getMetadataSnapshot(providerId)?.contentPolicy()

    /** Returns the sections that were purged (empty when nothing was turned off). */
    suspend fun apply(
        providerId: Long,
        old: ProviderContentPolicy?,
        new: ProviderContentPolicy,
        now: Long = System.currentTimeMillis()
    ): Set<PurgedSection> {
        val turnedOff = sectionsTurnedOff(old, new)
        val guideTurnedOff = old != null && old.guideEnabled && !new.guideEnabled
        if (turnedOff.isEmpty() && !guideTurnedOff) return emptySet()
        // The config is already committed; finish the clean-up even if the caller is cancelled.
        withContext(NonCancellable) {
            try {
                if (guideTurnedOff) syncCommands.cancelBackgroundEpgSync(providerId)
                val indexTypes = turnedOff.flatMap { it.indexContentTypes() }
                if (indexTypes.isNotEmpty()) {
                    when (new.type) {
                        ProviderType.XTREAM_CODES -> syncCommands.cancelXtreamIndexSync(providerId)
                        ProviderType.STALKER_PORTAL -> syncCommands.cancelStalkerIndexSync(providerId)
                        else -> Unit
                    }
                    indexTypes.forEach { type ->
                        when (new.type) {
                            ProviderType.XTREAM_CODES -> xtreamIndexJobDao.disableSection(providerId, type.name, now)
                            ProviderType.STALKER_PORTAL -> stalkerIndexJobDao.disableSection(providerId, type.name, now)
                            else -> Unit
                        }
                    }
                }
                purger.purge(providerId, turnedOff)
                syncCommands.clearPurgedSectionState(providerId, turnedOff)
                if (indexTypes.isNotEmpty()) resumeRemainingIndexWork(providerId, new.type)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                logger.log(Level.WARNING, "Purging turned-off sections for provider $providerId failed", error)
            }
        }
        return turnedOff
    }

    /** Cancelling the unique index chain also stopped the sections that stay on; restart it if they had work. */
    private suspend fun resumeRemainingIndexWork(providerId: Long, type: ProviderType) {
        when (type) {
            ProviderType.XTREAM_CODES ->
                if (xtreamIndexJobDao.hasPendingWork(providerId)) syncCommands.scheduleXtreamIndexSync(providerId)
            ProviderType.STALKER_PORTAL ->
                if (stalkerIndexJobDao.getNextPending(providerId) != null) {
                    syncCommands.scheduleStalkerIndexSync(providerId)
                }
            else -> Unit
        }
    }

    private companion object {
        val logger: Logger = Logger.getLogger(ProviderSectionTransitions::class.java.name)
    }
}
