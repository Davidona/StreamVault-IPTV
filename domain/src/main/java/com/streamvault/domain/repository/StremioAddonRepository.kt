package com.streamvault.domain.repository

import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioAddon
import com.streamvault.domain.model.stremio.StremioCatalogPage
import com.streamvault.domain.model.stremio.StremioCatalogQuery
import com.streamvault.domain.model.stremio.StremioCatalogRef
import com.streamvault.domain.model.stremio.StremioManifest
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioMetaResolution
import com.streamvault.domain.model.stremio.StremioResourceResolution
import com.streamvault.domain.model.stremio.StremioStream
import com.streamvault.domain.model.stremio.StremioSubtitle
import kotlinx.coroutines.flow.Flow

interface StremioAddonRepository {
    fun observeAddons(): Flow<List<StremioAddon>>

    suspend fun getAddon(id: Long): StremioAddon?

    suspend fun getManifest(addonId: Long): StremioManifest?

    suspend fun fetchCatalog(
        addonId: Long,
        catalog: StremioCatalogRef,
        query: StremioCatalogQuery
    ): Result<StremioCatalogPage>

    suspend fun resolveMeta(
        catalogOriginAddonId: Long,
        type: StremioMediaType,
        exactId: String
    ): StremioMetaResolution

    suspend fun resolveStreams(
        type: StremioMediaType,
        exactId: String,
        addonIds: Set<Long>? = null
    ): StremioResourceResolution<StremioStream>

    suspend fun resolveSubtitles(
        type: StremioMediaType,
        exactVideoId: String,
        videoHash: String? = null,
        videoSize: Long? = null,
        filename: String? = null,
        addonIds: Set<Long>? = null
    ): StremioResourceResolution<StremioSubtitle>

    suspend fun inspectAddon(url: String): Result<StremioManifest> = Result.error("Addon request failed")
    suspend fun fetchAddonDirectory(url: String, catalog: StremioCatalogRef):
        Result<List<com.streamvault.domain.model.stremio.StremioDirectoryEntry>> = Result.error("Addon request failed")
    suspend fun reportActivity(resource: String, type: StremioMediaType, id: String,
        extras: List<Pair<String, String>>) {}

    suspend fun installAddon(installUrl: String): Result<StremioAddon>

    /**
     * Like [installAddon], but an installed add-on with the same manifest id is left as it is (its
     * configured URL is kept) and returned.
     */
    suspend fun installAddonIfNew(installUrl: String): Result<StremioAddon>

    suspend fun refreshAddon(id: Long): Result<StremioAddon> =
        Result.error("Addon refresh is not supported")

    /** Emits each completed provider batch while retaining deterministic install order. */
    suspend fun resolveStreamsProgressively(
        type: StremioMediaType,
        exactId: String,
        addonIds: Set<Long>? = null,
        onProgress: suspend (StremioResourceResolution<StremioStream>) -> Unit
    ): StremioResourceResolution<StremioStream> {
        val result = resolveStreams(type, exactId, addonIds)
        onProgress(result)
        return result
    }

    suspend fun removeAddon(id: Long): Result<Unit>

    suspend fun setAddonEnabled(id: Long, enabled: Boolean): Result<Unit>

    suspend fun moveAddon(id: Long, offset: Int): Result<Unit>

    suspend fun setCatalogEnabled(addonId: Long, catalogKey: String, enabled: Boolean): Result<Unit>
}
