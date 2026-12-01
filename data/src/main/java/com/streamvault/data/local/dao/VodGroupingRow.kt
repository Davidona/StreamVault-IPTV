package com.streamvault.data.local.dao

import androidx.room.ColumnInfo

data class VodGroupingRow(
    val id: Long,
    val name: String,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "tmdb_id") val tmdbId: Long?,
    @ColumnInfo(name = "release_date") val releaseDate: String?,
    val year: String?,
    @ColumnInfo(name = "duration_seconds") val durationSeconds: Int,
    @ColumnInfo(name = "episode_run_time") val episodeRunTime: String?
)
