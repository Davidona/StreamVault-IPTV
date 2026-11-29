package com.streamvault.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * One row per movie or series that belongs to a duplicate group of two or more titles.
 * Titles that are not grouped have no row. Browse pages over groups by joining this table.
 */
@Entity(
    tableName = "vod_group_members",
    foreignKeys = [ForeignKey(
        entity = ProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["provider_id"],
        onDelete = ForeignKey.CASCADE
    )],
    primaryKeys = ["content_type", "content_id"],
    indices = [
        Index(value = ["content_type", "anchor_id"]),
        Index(value = ["provider_id", "content_type"])
    ]
)
data class VodGroupMemberEntity(
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "content_id") val contentId: Long,
    /** Lowest row id in the group. Ungrouped titles page under their own id. */
    @ColumnInfo(name = "anchor_id") val anchorId: Long,
    val confidence: String
)

/**
 * Build state of [VodGroupMemberEntity] rows for one provider and content type.
 * `built_at = 0` means the index has never finished building; a negative value means a rebuild
 * started and has not committed. Triggers on `movies` and `series`
 * set `dirty = 1` when a column that grouping reads changes.
 */
@Entity(
    tableName = "vod_group_index_state",
    foreignKeys = [ForeignKey(
        entity = ProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["provider_id"],
        onDelete = ForeignKey.CASCADE
    )],
    primaryKeys = ["provider_id", "content_type"]
)
data class VodGroupIndexStateEntity(
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    val dirty: Boolean,
    @ColumnInfo(name = "built_at") val builtAt: Long
)
