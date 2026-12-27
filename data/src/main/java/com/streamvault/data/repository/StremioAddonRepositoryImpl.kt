package com.streamvault.data.repository

import com.streamvault.data.local.dao.StremioAddonDao
import com.streamvault.data.local.entity.StremioAddonEntity
import com.streamvault.data.remote.stremio.StremioAddonClient
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioAddon
import com.streamvault.domain.model.stremio.StremioCatalogPage
import com.streamvault.domain.model.stremio.StremioCatalogQuery
import com.streamvault.domain.model.stremio.StremioCatalogRef
import com.streamvault.domain.model.stremio.StremioInstalledAddon
import com.streamvault.domain.model.stremio.StremioManifest
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioMetaResolution
import com.streamvault.domain.model.stremio.StremioResourceKind
import com.streamvault.domain.model.stremio.StremioResourceResolution
import com.streamvault.domain.model.stremio.StremioStream
import com.streamvault.domain.model.stremio.StremioSubtitle
import com.streamvault.domain.model.stremio.installFingerprint
import com.streamvault.domain.repository.StremioAddonRepository
import com.streamvault.domain.repository.StremioResourceResolver
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class StremioAddonRepositoryImpl @Inject constructor(
    private val dao: StremioAddonDao,
    private val client: StremioAddonClient,
    private val resourceResolver: StremioResourceResolver
) : StremioAddonRepository {

    override fun observeAddons(): Flow<List<StremioAddon>> =
        dao.observeAll().map { entities -> entities.map(StremioAddonEntity::toDomain) }

    override suspend fun getAddon(id: Long): StremioAddon? = dao.getById(id)?.toDomain()

    override suspend fun getManifest(addonId: Long): StremioManifest? =
        dao.getById(addonId)?.let { entity -> client.parseManifest(entity.manifestJson) }

    override suspend fun fetchCatalog(
        addonId: Long,
        catalog: StremioCatalogRef,
        query: StremioCatalogQuery
    ): Result<StremioCatalogPage> {
        val entity = dao.getById(addonId) ?: return Result.error("Addon is not installed")
        if (!entity.enabled) return Result.error("This addon is disabled")
        val catalogKey = catalog.settingsKey
        if (!StremioCatalogSettingsCodec.decode(entity.catalogSettingsJson).let { it[catalogKey] ?: true }) {
            return Result.error("This catalog is disabled")
        }
        val manifest = client.parseManifest(entity.manifestJson)
            ?: return Result.error("Addon manifest could not be read")
        val currentCatalog = manifest.catalogs.firstOrNull { it.settingsKey == catalogKey }
            ?: return Result.error("This catalog is no longer available")
        val missingRequired = currentCatalog.extras.firstOrNull { extra ->
            if (!extra.isRequired) return@firstOrNull false
            when (extra.name.lowercase()) {
                "search" -> query.search.isNullOrBlank()
                "genre" -> query.genre.isNullOrBlank()
                "skip" -> query.skip == null
                else -> query.extraValues[extra.name].isNullOrBlank()
            }
        }
        if (missingRequired != null) {
            val instruction = when (missingRequired.name.lowercase()) {
                "search" -> "Enter a search before loading this catalog"
                "genre" -> "Choose a genre before loading this catalog"
                else -> "This catalog requires a filter value"
            }
            return Result.error(instruction)
        }
        return client.fetchCatalog(entity.installUrl, currentCatalog.type, currentCatalog.id, query)
    }

    override suspend fun resolveMeta(
        catalogOriginAddonId: Long,
        type: StremioMediaType,
        exactId: String
    ): StremioMetaResolution {
        val candidates = resourceCandidates()
        val ordered = resourceResolver.candidates(
            addons = candidates,
            kind = StremioResourceKind.META,
            type = type,
            exactId = exactId,
            preferredAddonId = catalogOriginAddonId
        )
        return resourceResolver.resolveMeta(ordered, type, exactId) { addon ->
            client.fetchMeta(addon.installUrl, type, exactId)
        }
    }

    override suspend fun resolveStreams(
        type: StremioMediaType,
        exactId: String,
        addonIds: Set<Long>?
    ): StremioResourceResolution<StremioStream> = resolveStreamsProgressively(type, exactId, addonIds) {}

    override suspend fun resolveStreamsProgressively(
        type: StremioMediaType,
        exactId: String,
        addonIds: Set<Long>?,
        onProgress: suspend (StremioResourceResolution<StremioStream>) -> Unit
    ): StremioResourceResolution<StremioStream> {
        val eligible = resourceResolver.candidates(
            addons = resourceCandidates(),
            kind = StremioResourceKind.STREAM,
            type = type,
            exactId = exactId,
            addonIds = addonIds
        )
        return resourceResolver.resolveMany(eligible, request = { addon ->
            client.fetchStreams(addon.installUrl, type, exactId)
        }, onProgress = onProgress)
    }

    override suspend fun resolveSubtitles(
        type: StremioMediaType,
        exactVideoId: String,
        videoHash: String?,
        videoSize: Long?,
        filename: String?,
        addonIds: Set<Long>?
    ): StremioResourceResolution<StremioSubtitle> {
        val eligible = resourceResolver.candidates(
            addons = resourceCandidates(),
            kind = StremioResourceKind.SUBTITLES,
            type = type,
            exactId = exactVideoId,
            addonIds = addonIds
        )
        return resourceResolver.resolveMany(eligible, request = { addon ->
            client.fetchSubtitles(
                addon.installUrl,
                type,
                exactVideoId,
                videoHash,
                videoSize,
                filename
            )
        })
    }

    private suspend fun resourceCandidates(): List<StremioInstalledAddon> = dao.getAll().asSequence()
        .filter { it.enabled }
        .mapNotNull { entity ->
            val manifest = client.parseManifest(entity.manifestJson) ?: return@mapNotNull null
            StremioInstalledAddon(entity.toDomain(), manifest)
        }
        .toList()

    override suspend fun inspectAddon(url: String) = client.fetchManifest(url)

    override suspend fun fetchAddonDirectory(url: String, catalog: StremioCatalogRef) =
        client.fetchDirectory(url, catalog)

    override suspend fun reportActivity(resource: String, type: StremioMediaType, id: String,
        extras: List<Pair<String, String>>) {
        val kind = StremioResourceKind.fromResourceName(resource)
        if (kind !in setOf(StremioResourceKind.PLAYER, StremioResourceKind.LIBRARY)) return
        val candidates = resourceResolver.candidates(resourceCandidates(), kind, type, id)
            .filter { it.addon.catalogSettings["__activity_events"] == true }
        resourceResolver.resolveMany<Unit>(candidates, request = { addon ->
            when (val result = client.sendActivity(addon.installUrl, resource, type, id, extras)) {
                is Result.Success -> Result.success(listOf(Unit))
                is Result.Error -> result
                Result.Loading -> Result.Loading
            }
        })
    }

    override suspend fun installAddon(installUrl: String): Result<StremioAddon> =
        install(installUrl, replaceSameAddon = true)

    override suspend fun installAddonIfNew(installUrl: String): Result<StremioAddon> =
        install(installUrl, replaceSameAddon = false)

    private suspend fun install(installUrl: String, replaceSameAddon: Boolean): Result<StremioAddon> {
        val snapshotResult = client.fetchManifestSnapshot(installUrl)
        val snapshot = snapshotResult.getOrNull() ?: return Result.error(
            snapshotResult.errorMessageOrNull() ?: "Addon could not be installed",
            (snapshotResult as? Result.Error)?.exception
        )
        if (snapshot.manifest.behaviorHints.configurationRequired) {
            return Result.error(
                "This addon requires configuration. Configure it in your browser, then paste its configured manifest URL."
            )
        }
        if (dao.getByInstallUrl(snapshot.manifestUrl) != null) {
            return Result.error("This addon is already installed")
        }
        val now = System.currentTimeMillis()
        // The same add-on (manifest id) reached through another URL, such as a reconfigured variant,
        // replaces the installed row instead of installing twice; order and switches are kept.
        dao.getByManifestId(snapshot.manifest.id)?.let { existing ->
            if (!replaceSameAddon) return Result.success(existing.toDomain())
            val previous = existing.toDomain()
            dao.replaceInstallKeepingHistory(
                id = existing.id,
                installUrl = snapshot.manifestUrl,
                manifestId = snapshot.manifest.id,
                name = snapshot.manifest.name,
                version = snapshot.manifest.version,
                manifestJson = snapshot.manifestJson,
                updatedAt = now,
                manifestRefreshedAt = now,
                oldOriginKey = previous.installFingerprint(),
                newOriginKey = previous.copy(installUrl = snapshot.manifestUrl).installFingerprint()
            )
            val replaced = dao.getById(existing.id) ?: return Result.error("Addon disappeared during install")
            return Result.success(replaced.toDomain())
        }
        val entity = StremioAddonEntity(
            installUrl = snapshot.manifestUrl,
            manifestId = snapshot.manifest.id,
            name = snapshot.manifest.name,
            version = snapshot.manifest.version,
            manifestJson = snapshot.manifestJson,
            enabled = true,
            sortOrder = dao.maxSortOrder() + 1,
            catalogSettingsJson = "",
            createdAt = now,
            updatedAt = now,
            manifestRefreshedAt = now
        )
        val id = dao.insert(entity)
        return Result.success(entity.copy(id = id).toDomain())
    }

    override suspend fun refreshAddon(id: Long): Result<StremioAddon> {
        val existing = dao.getById(id) ?: return Result.error("Addon is not installed")
        val snapshotResult = client.fetchManifestSnapshot(existing.installUrl)
        val snapshot = snapshotResult.getOrNull() ?: return Result.error(
            snapshotResult.errorMessageOrNull() ?: "Addon manifest could not be refreshed",
            (snapshotResult as? Result.Error)?.exception
        )
        if (snapshot.manifest.behaviorHints.configurationRequired) {
            return Result.error("This addon still requires configuration in its browser setup.")
        }
        val now = System.currentTimeMillis()
        dao.updateManifest(
            id = id,
            manifestId = snapshot.manifest.id,
            name = snapshot.manifest.name,
            version = snapshot.manifest.version,
            manifestJson = snapshot.manifestJson,
            updatedAt = now,
            manifestRefreshedAt = now
        )
        val refreshed = dao.getById(id) ?: return Result.error("Addon disappeared during refresh")
        return Result.success(refreshed.toDomain())
    }

    override suspend fun removeAddon(id: Long): Result<Unit> {
        dao.delete(id)
        return Result.success(Unit)
    }

    override suspend fun setAddonEnabled(id: Long, enabled: Boolean): Result<Unit> {
        dao.setEnabled(id, enabled, System.currentTimeMillis())
        return Result.success(Unit)
    }

    override suspend fun moveAddon(id: Long, offset: Int): Result<Unit> {
        if (offset == 0) return Result.success(Unit)
        if (!dao.moveAddon(id, offset, System.currentTimeMillis())) return Result.error("Addon is not installed")
        return Result.success(Unit)
    }

    override suspend fun setCatalogEnabled(
        addonId: Long,
        catalogKey: String,
        enabled: Boolean
    ): Result<Unit> {
        if (!dao.setCatalogEnabled(addonId, catalogKey, enabled, System.currentTimeMillis())) {
            return Result.error("Addon is not installed")
        }
        return Result.success(Unit)
    }
}

private fun StremioAddonEntity.toDomain(): StremioAddon = StremioAddon(
    id = id,
    installUrl = installUrl,
    manifestId = manifestId,
    name = name,
    version = version,
    manifestJson = manifestJson,
    enabled = enabled,
    sortOrder = sortOrder,
    catalogSettings = StremioCatalogSettingsCodec.decode(catalogSettingsJson),
    createdAt = createdAt,
    updatedAt = updatedAt,
    manifestRefreshedAt = manifestRefreshedAt
)
