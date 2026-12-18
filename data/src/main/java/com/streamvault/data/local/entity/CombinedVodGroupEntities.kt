package com.streamvault.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * Duplicate groups of a combined source's Movies or Series, across its providers: one row per movie or series in a
 * group of two or more. Like [VodGroupMemberEntity], but keyed by the combined source, because the same title can be
 * grouped differently in two combined sources that share a provider.
 */
@Entity(
    tableName = "combined_vod_group_members",
    foreignKeys = [ForeignKey(
        entity = CombinedM3uProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profile_id"],
        onDelete = ForeignKey.CASCADE
    )],
    primaryKeys = ["profile_id", "content_type", "content_id"],
    indices = [Index(value = ["profile_id", "content_type", "anchor_id"])]
)
data class CombinedVodGroupMemberEntity(
    @ColumnInfo(name = "profile_id") val profileId: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "content_id") val contentId: Long,
    /** Lowest row id in the group. Ungrouped titles page under their own id. */
    @ColumnInfo(name = "anchor_id") val anchorId: Long,
    val confidence: String
)

/**
 * Build state of [CombinedVodGroupMemberEntity] rows for one combined source and content type. [membersKey] is the
 * enabled providers the groups were built from; a different set means a rebuild. Triggers on `movies` and `series`
 * set [dirty] when a member's titles change. `built_at` follows [VodGroupIndexStateEntity]: 0 never built, negative
 * a rebuild that has not committed.
 */
@Entity(
    tableName = "combined_vod_group_state",
    foreignKeys = [ForeignKey(
        entity = CombinedM3uProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profile_id"],
        onDelete = ForeignKey.CASCADE
    )],
    primaryKeys = ["profile_id", "content_type"]
)
data class CombinedVodGroupStateEntity(
    @ColumnInfo(name = "profile_id") val profileId: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "members_key") val membersKey: String,
    val dirty: Boolean,
    @ColumnInfo(name = "built_at") val builtAt: Long
)
