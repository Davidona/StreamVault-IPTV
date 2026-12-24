package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.streamvault.data.local.entity.StremioAddonEntity
import com.streamvault.data.local.entity.StremioPlaybackHistoryEntity
import com.streamvault.data.repository.StremioCatalogSettingsCodec
import com.streamvault.domain.model.stremio.isStremioWatchedKey
import kotlinx.coroutines.flow.Flow

private fun historyUsedAt(row: StremioPlaybackHistoryEntity) = maxOf(row.lastWatchedAt, row.dismissedAtMs)

@Dao
interface StremioAddonDao {
    @Query("SELECT * FROM stremio_addons ORDER BY sort_order ASC, id ASC")
    fun observeAll(): Flow<List<StremioAddonEntity>>

    @Query("SELECT * FROM stremio_addons ORDER BY sort_order ASC, id ASC")
    suspend fun getAll(): List<StremioAddonEntity>

    @Query("SELECT * FROM stremio_addons WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StremioAddonEntity?

    @Query("SELECT * FROM stremio_addons WHERE install_url = :installUrl LIMIT 1")
    suspend fun getByInstallUrl(installUrl: String): StremioAddonEntity?

    @Query("SELECT * FROM stremio_addons WHERE manifest_id = :manifestId ORDER BY sort_order ASC, id ASC LIMIT 1")
    suspend fun getByManifestId(manifestId: String): StremioAddonEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM stremio_addons")
    suspend fun maxSortOrder(): Int

    @Insert
    suspend fun insert(entity: StremioAddonEntity): Long

    @Update
    suspend fun update(entity: StremioAddonEntity)

    @Query(
        "UPDATE stremio_addons SET manifest_id = :manifestId, name = :name, version = :version, " +
            "manifest_json = :manifestJson, updated_at = :updatedAt, " +
            "manifest_refreshed_at = :manifestRefreshedAt WHERE id = :id"
    )
    suspend fun updateManifest(
        id: Long,
        manifestId: String,
        name: String,
        version: String,
        manifestJson: String,
        updatedAt: Long,
        manifestRefreshedAt: Long
    )

    /** Re-points an installed add-on at a new manifest URL, keeping its row, order and choices. */
    @Query(
        "UPDATE stremio_addons SET install_url = :installUrl, manifest_id = :manifestId, name = :name, " +
            "version = :version, manifest_json = :manifestJson, updated_at = :updatedAt, " +
            "manifest_refreshed_at = :manifestRefreshedAt WHERE id = :id"
    )
    suspend fun replaceInstall(
        id: Long,
        installUrl: String,
        manifestId: String,
        name: String,
        version: String,
        manifestJson: String,
        updatedAt: Long,
        manifestRefreshedAt: Long
    )

    @Query(
        "SELECT * FROM stremio_playback_history " +
            "WHERE catalog_origin_key = :originKey OR stream_origin_key_hint = :originKey"
    )
    suspend fun historyOfOrigin(originKey: String): List<StremioPlaybackHistoryEntity>

    @Query("SELECT * FROM stremio_playback_history WHERE content_key = :contentKey LIMIT 1")
    suspend fun historyByKey(contentKey: String): StremioPlaybackHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entity: StremioPlaybackHistoryEntity)

    @Query("DELETE FROM stremio_playback_history WHERE content_key = :contentKey")
    suspend fun deleteHistory(contentKey: String)

    /**
     * [replaceInstall] for a new URL of the same add-on. History is keyed by a fingerprint of the
     * install URL, so it moves to the new fingerprint in the same transaction. If an entry already
     * exists there, the one used last is kept.
     */
    @Transaction
    suspend fun replaceInstallKeepingHistory(
        id: Long,
        installUrl: String,
        manifestId: String,
        name: String,
        version: String,
        manifestJson: String,
        updatedAt: Long,
        manifestRefreshedAt: Long,
        oldOriginKey: String,
        newOriginKey: String
    ) {
        replaceInstall(id, installUrl, manifestId, name, version, manifestJson, updatedAt, manifestRefreshedAt)
        historyOfOrigin(oldOriginKey).forEach { row ->
            val moved = row.copy(
                contentKey = row.contentKey.replace("stremio:addon:$oldOriginKey:", "stremio:addon:$newOriginKey:"),
                catalogOriginKey = if (row.catalogOriginKey == oldOriginKey) newOriginKey else row.catalogOriginKey,
                streamOriginKeyHint = if (row.streamOriginKeyHint == oldOriginKey) newOriginKey else row.streamOriginKeyHint
            )
            if (moved.contentKey != row.contentKey) {
                val existing = historyByKey(moved.contentKey)
                deleteHistory(row.contentKey)
                if (existing != null && historyUsedAt(existing) > historyUsedAt(moved)) return@forEach
            }
            upsertHistory(moved)
        }
    }

    @Query("UPDATE stremio_addons SET enabled = :enabled, updated_at = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE stremio_addons SET sort_order = :sortOrder, updated_at = :updatedAt WHERE id = :id")
    suspend fun setSortOrder(id: Long, sortOrder: Int, updatedAt: Long)

    @Query(
        "UPDATE stremio_addons SET catalog_settings_json = :catalogSettingsJson, updated_at = :updatedAt WHERE id = :id"
    )
    suspend fun setCatalogSettings(id: Long, catalogSettingsJson: String, updatedAt: Long)

    @Query("DELETE FROM stremio_playback_history")
    suspend fun deleteAllHistory()

    /** Forgets what was watched, also the ticks an add-on row keeps. The library and its add-ons stay. */
    @Transaction
    suspend fun clearWatchHistory() {
        deleteAllHistory()
        getAll().forEach { addon ->
            val settings = StremioCatalogSettingsCodec.decode(addon.catalogSettingsJson)
            val kept = settings.filterKeys { !isStremioWatchedKey(it) }
            if (kept.size != settings.size) {
                setCatalogSettings(addon.id, StremioCatalogSettingsCodec.encode(kept), addon.updatedAt)
            }
        }
    }

    @Query("DELETE FROM stremio_addons WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    suspend fun applyOrder(positions: List<Pair<Long, Int>>, updatedAt: Long) {
        positions.forEach { (id, sortOrder) -> setSortOrder(id, sortOrder, updatedAt) }
    }

    /**
     * Reads the order and writes the new one in a single transaction so two quick moves cannot
     * interleave and lose one. Returns false when the add-on is not installed.
     */
    @Transaction
    suspend fun moveAddon(id: Long, offset: Int, updatedAt: Long): Boolean {
        val addons = getAll()
        val index = addons.indexOfFirst { it.id == id }
        if (index < 0) return false
        val target = (index + offset).coerceIn(0, addons.lastIndex)
        if (target == index) return true
        val reordered = addons.toMutableList().apply { add(target, removeAt(index)) }
        applyOrder(reordered.mapIndexed { position, addon -> addon.id to position }, updatedAt)
        return true
    }

    /** Atomic read-modify-write of one catalog switch. Returns false when the add-on is not installed. */
    @Transaction
    suspend fun setCatalogEnabled(id: Long, catalogKey: String, enabled: Boolean, updatedAt: Long): Boolean {
        val entity = getById(id) ?: return false
        val settings = StremioCatalogSettingsCodec.decode(entity.catalogSettingsJson).toMutableMap()
        settings[catalogKey] = enabled
        setCatalogSettings(id, StremioCatalogSettingsCodec.encode(settings), updatedAt)
        return true
    }
}
