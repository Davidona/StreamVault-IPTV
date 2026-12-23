package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery

/** A stored programme whose text matched a guide search. [sourceId] is null for the provider's own guide. */
data class GuideProgrammeHit(
    @ColumnInfo(name = "source_id") val sourceId: Long?,
    @ColumnInfo(name = "guide_key") val guideKey: String,
    val title: String,
    val subtitle: String?,
    val description: String,
    @ColumnInfo(name = "start_time") val startTime: Long,
    @ColumnInfo(name = "end_time") val endTime: Long
)

/** A channel that shows an external guide's programmes. */
data class ExternalGuideChannel(
    @ColumnInfo(name = "channel_id") val channelId: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "guide_key") val guideKey: String,
    @ColumnInfo(name = "epg_shift_minutes") val epgShiftMinutes: Int,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "is_adult") val isAdult: Boolean,
    @ColumnInfo(name = "is_user_protected") val isUserProtected: Boolean
)

/** A channel that shows the provider's own guide, which lists it under its EPG id or its stream id. */
data class NativeGuideChannel(
    @ColumnInfo(name = "channel_id") val channelId: Long,
    @ColumnInfo(name = "epg_channel_id") val epgChannelId: String?,
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "epg_shift_minutes") val epgShiftMinutes: Int,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "is_adult") val isAdult: Boolean,
    @ColumnInfo(name = "is_user_protected") val isUserProtected: Boolean
)

/** Lookups behind the guide option of Search. The programme queries are built by `GuideSearchQuery`. */
@Dao
interface GuideSearchDao {
    @RawQuery
    suspend fun findProgrammes(query: SupportSQLiteQuery): List<GuideProgrammeHit>

    @Query(
        """
        SELECT c.id AS channel_id, m.epg_source_id AS source_id, m.xmltv_channel_id AS guide_key, c.epg_shift_minutes,
            c.category_id, c.is_adult, c.is_user_protected
        FROM channel_epg_mappings m
        JOIN channels c ON c.id = m.provider_channel_id
        WHERE m.provider_id = :providerId
          AND m.source_type = 'EXTERNAL'
          AND m.epg_source_id IS NOT NULL
          AND m.xmltv_channel_id IN (:guideKeys)
        """
    )
    suspend fun getExternalGuideChannels(providerId: Long, guideKeys: List<String>): List<ExternalGuideChannel>

    /**
     * With [externalWins], channels are left out whose external guide has programmes that have not ended: they
     * do not show the provider's. One whose external match is empty falls back to the provider's guide.
     */
    @Query(
        """
        SELECT c.id AS channel_id, c.epg_channel_id, c.stream_id, c.epg_shift_minutes,
            c.category_id, c.is_adult, c.is_user_protected
        FROM channels c
        WHERE c.provider_id = :providerId
          AND (TRIM(c.epg_channel_id) IN (:guideKeys) OR CAST(c.stream_id AS TEXT) IN (:guideKeys))
          AND (
              :externalWins = 0
              OR NOT EXISTS (
                  SELECT 1 FROM channel_epg_mappings m
                  WHERE m.provider_id = c.provider_id AND m.provider_channel_id = c.id AND m.source_type = 'EXTERNAL'
                    AND EXISTS (
                        SELECT 1 FROM epg_programmes p
                        WHERE p.epg_source_id = m.epg_source_id AND p.xmltv_channel_id = m.xmltv_channel_id
                          AND p.end_time > :now - (c.epg_shift_minutes + :providerShiftMinutes) * 60000
                    )
              )
          )
        """
    )
    suspend fun getNativeGuideChannels(
        providerId: Long,
        guideKeys: List<String>,
        externalWins: Boolean,
        now: Long,
        providerShiftMinutes: Int
    ): List<NativeGuideChannel>
}
