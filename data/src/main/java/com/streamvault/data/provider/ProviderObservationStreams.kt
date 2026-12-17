package com.streamvault.data.provider

import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderAccountRuntimeEntity
import com.streamvault.data.local.entity.StalkerPortalStateEntity
import com.streamvault.domain.model.LegacyProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal class ProviderObservationStreams(
    providerDao: ProviderDao,
    providerSnapshotDao: ProviderSnapshotDao,
    private val projection: ProviderPublicProjection,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private data class CachedProjection(
        val source: ProviderConfigEntity,
        val value: RedactedProviderConfigurationProjection
    )

    private val cacheLock = Any()
    private val projectionCache = mutableMapOf<Long, CachedProjection>()

    private val publicConfigurations: Flow<Map<Long, RedactedProviderConfigurationProjection>> =
        providerSnapshotDao.observeConfigs()
            .distinctUntilChanged()
            .map(::resolveConfigurationRows)

    val providers: Flow<List<LegacyProvider>> = combine(
        providerDao.getAll(),
        publicConfigurations,
        providerSnapshotDao.observeRuntimes(),
        providerSnapshotDao.observeStalkerPortalStates()
    ) { identities, configurations, runtimes, portalStates ->
        val runtimeByProvider = runtimes.associateBy(ProviderAccountRuntimeEntity::providerId)
        val portalStateByProvider = portalStates.associateBy(StalkerPortalStateEntity::providerId)
        identities.map { identity ->
            projection.assemble(
                identity = identity,
                configuration = configurations[identity.id],
                runtime = runtimeByProvider[identity.id],
                portalState = portalStateByProvider[identity.id]
            )
        }
    }.flowOn(workDispatcher).logFirstEmission()

    val activeProvider: Flow<LegacyProvider?> = providers
        .map { list -> list.firstOrNull(LegacyProvider::isActive) }
        .distinctUntilChanged()

    /**
     * Logs how long a subscriber waited for its first provider list. A long wait means another
     * transaction held the database write lock (docs/startup-database-lock-plan.md). Release
     * builds log only waits of a second or more.
     */
    private fun <T> Flow<T>.logFirstEmission(): Flow<T> = flow {
        val subscribedAt = SystemClock.elapsedRealtime()
        var first = true
        collect { value ->
            if (first) {
                first = false
                val waitedMs = SystemClock.elapsedRealtime() - subscribedAt
                if (com.streamvault.data.BuildConfig.DEBUG) {
                    Log.i(TAG, "provider list first emission after ${waitedMs}ms")
                } else if (waitedMs >= SLOW_FIRST_EMISSION_MS) {
                    Log.w(TAG, "provider list first emission after ${waitedMs}ms")
                }
            }
            emit(value)
        }
    }

    private fun resolveConfigurationRows(
        rows: List<ProviderConfigEntity>
    ): Map<Long, RedactedProviderConfigurationProjection> = synchronized(cacheLock) {
        val currentProviderIds = rows.asSequence().map(ProviderConfigEntity::providerId).toSet()
        projectionCache.keys.retainAll(currentProviderIds)
        val resolved = rows.associate { row ->
            val cached = projectionCache[row.providerId]
            val value = if (cached != null && cached.source == row) {
                cached.value
            } else {
                projection.decode(row).also { decoded ->
                    projectionCache[row.providerId] = CachedProjection(row, decoded)
                }
            }
            row.providerId to value
        }
        resolved
    }

    private companion object {
        const val TAG = "ProviderObservation"
        const val SLOW_FIRST_EMISSION_MS = 1_000L
    }
}
