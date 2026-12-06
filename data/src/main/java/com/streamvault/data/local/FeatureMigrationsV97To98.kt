package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV97To98 {
    /**
     * Index-only migration. No table or column changes.
     *
     * Drops indexes that are strict leftmost prefixes of another index on the same table (every
     * insert wrote one extra B-tree per redundant index), and adds the indexes that serve the channel
     * browse ordering and EPG retention deletes.
     *
     * Dropped:
     * - programs (provider_id), (provider_id, channel_id), (provider_id, channel_id, start_time):
     *   prefixes of the unique (provider_id, channel_id, start_time, end_time).
     * - epg_programmes (epg_source_id), (epg_source_id, xmltv_channel_id, start_time): prefixes of the
     *   unique (epg_source_id, xmltv_channel_id, start_time, end_time). The remaining composites still
     *   start with the epg_source_id foreign key column, which is all Room's FK check needs.
     * - channels (provider_id), (provider_id, category_id): prefixes of (provider_id, stream_id) unique,
     *   and of (provider_id, category_id, logical_group_id) / the new browse indexes.
     *
     * Added:
     * - channels (provider_id, number, id) and (provider_id, category_id, number, id): the index order
     *   matches `ORDER BY c.number, c.id`, so browse queries need no sort.
     * - epg_programmes (epg_source_id, end_time): retention deletes `WHERE epg_source_id = ? AND end_time < ?`.
     *
     * All statements use IF [NOT] EXISTS so the migration is idempotent. This SQL is frozen.
     */
    val MIGRATION_97_98 = object : Migration(97, 98) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS `index_programs_provider_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_programs_provider_id_channel_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_programs_provider_id_channel_id_start_time`")
            db.execSQL("DROP INDEX IF EXISTS `index_epg_programmes_epg_source_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_epg_programmes_epg_source_id_xmltv_channel_id_start_time`")
            db.execSQL("DROP INDEX IF EXISTS `index_channels_provider_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_channels_provider_id_category_id`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channels_provider_id_number_id` " +
                    "ON `channels` (`provider_id`, `number`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channels_provider_id_category_id_number_id` " +
                    "ON `channels` (`provider_id`, `category_id`, `number`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_epg_programmes_epg_source_id_end_time` " +
                    "ON `epg_programmes` (`epg_source_id`, `end_time`)"
            )
        }
    }
}
