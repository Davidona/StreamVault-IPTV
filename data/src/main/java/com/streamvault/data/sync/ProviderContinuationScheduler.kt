package com.streamvault.data.sync

import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.contentPolicy

/** Maps provider-neutral continuation receipts onto the durable WorkManager scheduler. */
internal class ProviderContinuationScheduler(
    private val workScheduler: ProviderSyncWorkScheduler
) : SyncContinuationScheduler {
    override suspend fun schedule(snapshot: ProviderSnapshot, work: List<SyncContinuation>) {
        val providerId = snapshot.provider.id
        // Backstop: executors already skip switched-off sections, but a continuation for one must
        // never reach WorkManager even if an executor misses a case.
        val policy = snapshot.contentPolicy()
        val work = work.filterNot { continuation ->
            when (continuation.operation) {
                SyncContinuationOperation.INDEX_CATALOG -> policy.disables(continuation.section)
                SyncContinuationOperation.REFRESH_GUIDE -> !policy.guideEnabled
                else -> false
            }
        }
        if (work.any { it.operation == SyncContinuationOperation.FULL_CATALOG }) {
            // A catalog continuation resumes the committed provider workflow. The snapshot
            // generation is not a ProviderConfigRevisionEntity revision and must not be sent
            // through the configuration-edit worker path (fresh providers have no revision row).
            workScheduler.scheduleProviderResume(providerId)
        }
        if (work.any { it.operation == SyncContinuationOperation.STALKER_BOOTSTRAP_RESUME }) {
            check(snapshot.provider.type == ProviderType.STALKER_PORTAL) {
                "Only Stalker providers can declare a Stalker bootstrap resume"
            }
            workScheduler.scheduleStalkerBootstrapResume(providerId)
        }
        val indexWork = work.filter { it.operation == SyncContinuationOperation.INDEX_CATALOG }
        when (snapshot.provider.type) {
            ProviderType.XTREAM_CODES -> indexWork
                .distinctBy { it.section }
                .forEach { continuation ->
                    workScheduler.scheduleXtreamIndex(
                        providerId = providerId,
                        section = continuation.section,
                        force = continuation.force
                    )
                }
            ProviderType.STALKER_PORTAL -> if (indexWork.isNotEmpty()) {
                workScheduler.scheduleStalkerIndex(
                    providerId = providerId,
                    force = indexWork.any { it.force },
                    appendSuccessor = AutomaticSyncExecution.automatic.get() != true
                )
            }
            ProviderType.M3U,
            ProviderType.JELLYFIN -> check(indexWork.isEmpty()) {
                "${snapshot.provider.type} declared unsupported catalog index continuation work"
            }
        }
        if (work.any { it.operation == SyncContinuationOperation.REFRESH_GUIDE }) {
            // Queue the guide after catalog continuations. The Xtream guide worker also defers
            // while durable live/movie/series index jobs remain queued or running.
            workScheduler.scheduleBackgroundEpg(providerId)
        }
    }
}
