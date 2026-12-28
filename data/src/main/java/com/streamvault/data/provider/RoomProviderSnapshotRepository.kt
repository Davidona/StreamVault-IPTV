package com.streamvault.data.provider

import android.util.Log
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.domain.model.Provider as StableProvider

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.StalkerPortalStateDao
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.StalkerPortalStateEntity
import com.streamvault.domain.model.*
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomProviderSnapshotRepository internal constructor(
    private val providerDao: ProviderDao,
    private val snapshotDao: ProviderSnapshotDao,
    private val stalkerPortalStateDao: StalkerPortalStateDao,
    private val codec: ProviderConfigurationCodec,
    private val gson: Gson,
    private val workDispatcher: CoroutineDispatcher
) : ProviderSnapshotRepository {
    @Inject
    constructor(
        providerDao: ProviderDao,
        snapshotDao: ProviderSnapshotDao,
        stalkerPortalStateDao: StalkerPortalStateDao,
        codec: ProviderConfigurationCodec,
        gson: Gson
    ) : this(
        providerDao = providerDao,
        snapshotDao = snapshotDao,
        stalkerPortalStateDao = stalkerPortalStateDao,
        codec = codec,
        gson = gson,
        workDispatcher = Dispatchers.IO
    )

    private val stringListType = object : TypeToken<List<String>>() {}.type

    override suspend fun getSnapshot(providerId: Long): ProviderSnapshot? =
        loadSnapshot(providerId, ::openConfiguration)

    override suspend fun getSnapshotWithoutCredentials(providerId: Long): ProviderSnapshot? =
        loadSnapshot(providerId) { stored ->
            codec.decodeForPublicProjection(stored.type, stored.encryptedConfigJson)
        }

    private suspend fun loadSnapshot(
        providerId: Long,
        decode: suspend (ProviderConfigEntity) -> ProviderConfiguration
    ): ProviderSnapshot? = withContext(workDispatcher) {
        val provider = providerDao.getById(providerId) ?: return@withContext null
        val storedConfig = snapshotDao.getConfig(providerId) ?: return@withContext null
        if (storedConfig.type != provider.type) {
            throw IllegalStateException("Provider/configuration type mismatch for $providerId")
        }
        val runtime = snapshotDao.getRuntime(providerId)
        val learning = if (provider.type == ProviderType.STALKER_PORTAL) {
            stalkerPortalStateDao.get(providerId)?.toGenerationValidLearning(
                gson,
                storedConfig.configurationGeneration
            )
        } else null
        val configuration = decode(storedConfig)
        ProviderSnapshot(
            provider = StableProvider(
                id = provider.id,
                name = provider.name,
                type = provider.type,
                isActive = provider.isActive,
                status = provider.status,
                lastSyncedAt = provider.lastSyncedAt,
                createdAt = provider.createdAt
            ),
            configuration = configuration,
            configurationGeneration = storedConfig.configurationGeneration,
            accountRuntime = runtime?.let {
                ProviderAccountRuntime(
                    maxConnections = it.maxConnections,
                    expirationDate = it.expirationDate,
                    apiVersion = it.apiVersion,
                    allowedOutputFormats = gson.fromJson(it.allowedOutputFormatsJson, stringListType),
                    catalogLayout = it.catalogLayout,
                    catalogLayoutDetectionVersion = it.catalogLayoutDetectionVersion,
                    observedAt = it.observedAt,
                    serverTimezone = it.serverTimezone
                )
            } ?: ProviderAccountRuntime(),
            stalkerLearning = learning
        )
    }

    private suspend fun openConfiguration(storedConfig: ProviderConfigEntity): ProviderConfiguration {
        val decodedConfiguration = codec.decodeForKeyMigration(
            storedConfig.type,
            storedConfig.encryptedConfigJson
        )
        if (decodedConfiguration.requiresReencryption) {
            runSuspendCatching {
                val replacement = codec.encodeForKeyMigration(decodedConfiguration.configuration)
                if (replacement.usesPreferredKey &&
                    replacement.payload != storedConfig.encryptedConfigJson
                ) {
                    snapshotDao.rekeyConfigIfUnchanged(
                        providerId = storedConfig.providerId,
                        configurationGeneration = storedConfig.configurationGeneration,
                        expectedJson = storedConfig.encryptedConfigJson,
                        replacementJson = replacement.payload,
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }.onFailure { error ->
                Log.w(TAG, "Could not migrate provider credential encryption for ${storedConfig.providerId}.", error)
            }
        }
        return decodedConfiguration.configuration
    }

    override suspend fun compareAndSetStalkerLearning(
        providerId: Long,
        learning: StalkerPortalLearning
    ): Boolean {
        val existing = stalkerPortalStateDao.get(providerId)
        val observedAt = learning.latestObservedAtForSnapshot()
        return snapshotDao.compareAndSetStalkerLearning(
            (existing ?: StalkerPortalStateEntity(providerId)).copy(
                configurationGeneration = learning.configurationGeneration,
                learningJson = gson.toJson(learning),
                observationSource = learning.latestSourceForSnapshot().name,
                observedAt = observedAt,
                validatedAt = maxOf(existing?.validatedAt ?: 0L, observedAt)
            )
        )
    }

    override suspend fun recordAccountObservation(
        providerId: Long,
        account: ProviderAccountRuntime,
        status: ProviderStatus
    ) {
        snapshotDao.updateAccountObservation(
            providerId = providerId,
            maxConnections = account.maxConnections,
            expirationDate = account.expirationDate,
            apiVersion = account.apiVersion,
            allowedOutputFormatsJson = gson.toJson(account.allowedOutputFormats),
            serverTimezone = account.serverTimezone,
            observedAt = account.observedAt
        )
        val current = providerDao.getById(providerId)?.status ?: return
        accountStatusToStore(current, status)?.let { providerDao.updateStatus(providerId, it) }
    }

    override suspend fun updateCatalogLayout(providerId: Long, layout: CatalogLayout, detectionVersion: Int) {
        snapshotDao.updateCatalogLayout(providerId, layout, detectionVersion)
    }

    private companion object {
        const val TAG = "ProviderSnapshotRepository"
    }
}

/**
 * The provider status a login changes, or null to leave the sync-owned status as it is. A login
 * only says something when the server blocks the account, or calls a blocked one active again.
 */
internal fun accountStatusToStore(current: ProviderStatus, reported: ProviderStatus): ProviderStatus? {
    return when {
        reported in BLOCKED_ACCOUNT_STATUSES && reported != current -> reported
        reported == ProviderStatus.ACTIVE && current in BLOCKED_ACCOUNT_STATUSES -> ProviderStatus.ACTIVE
        else -> null
    }
}

private val BLOCKED_ACCOUNT_STATUSES = setOf(ProviderStatus.EXPIRED, ProviderStatus.DISABLED)

/**
 * The status a sync outcome may store. The server's word on an Xtream account outranks how a sync
 * went; only a later login that calls the account active lifts it ([accountStatusToStore]).
 */
internal fun syncStatusKeepingAccountState(
    type: ProviderType,
    current: ProviderStatus,
    syncStatus: ProviderStatus
): ProviderStatus =
    if (type == ProviderType.XTREAM_CODES && current in BLOCKED_ACCOUNT_STATUSES) current else syncStatus
