package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV107To108 {
    private const val SCHEDULE_COLUMNS =
        "`id`, `provider_id`, `channel_id`, `channel_name`, `stream_url`, `program_title`, " +
            "`requested_start_ms`, `requested_end_ms`, `recurrence`, `recurring_rule_id`, `enabled`, " +
            "`is_manual`, `priority`, `created_at`, `updated_at`"
    private const val RUN_COLUMNS =
        "`id`, `schedule_id`, `provider_id`, `channel_id`, `channel_name`, `stream_url`, `program_title`, " +
            "`scheduled_start_ms`, `scheduled_end_ms`, `recurrence`, `recurring_rule_id`, `status`, " +
            "`source_type`, `resolved_url`, `headers_json`, `user_agent`, `network_profile_json`, " +
            "`expiration_time`, `provider_label`, `output_uri`, `output_display_path`, " +
            "`output_credentials_encrypted`, `bytes_written`, `average_throughput_bps`, `retry_count`, " +
            "`last_progress_at_ms`, `failure_category`, `failure_reason`, `terminal_at_ms`, `started_at_ms`, " +
            "`ended_at_ms`, `schedule_enabled`, `priority`, `alarm_start_at_ms`, `alarm_stop_at_ms`, " +
            "`exact_alarm_armed`, `created_at`, `updated_at`"

    /**
     * `recording_schedules` and `recording_runs` lose their foreign key to `providers`, so finished
     * recordings survive the deletion of their provider. SQLite can only do that by rebuilding both
     * tables. The runs are parked in a plain table while the schedules are rebuilt, so no drop can
     * cascade into them whether or not foreign keys are on. This SQL is frozen.
     */
    val MIGRATION_107_108 = object : Migration(107, 108) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE `recording_runs_parked` AS SELECT * FROM `recording_runs`")
            db.execSQL("DROP TABLE `recording_runs`")

            db.execSQL(
                "CREATE TABLE `recording_schedules_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`provider_id` INTEGER NOT NULL, `channel_id` INTEGER NOT NULL, `channel_name` TEXT NOT NULL, " +
                    "`stream_url` TEXT NOT NULL, `program_title` TEXT, `requested_start_ms` INTEGER NOT NULL, " +
                    "`requested_end_ms` INTEGER NOT NULL, `recurrence` TEXT NOT NULL, `recurring_rule_id` TEXT, " +
                    "`enabled` INTEGER NOT NULL, `is_manual` INTEGER NOT NULL, `priority` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)"
            )
            db.execSQL(
                "INSERT INTO `recording_schedules_new` ($SCHEDULE_COLUMNS) " +
                    "SELECT $SCHEDULE_COLUMNS FROM `recording_schedules`"
            )
            db.execSQL("DROP TABLE `recording_schedules`")
            db.execSQL("ALTER TABLE `recording_schedules_new` RENAME TO `recording_schedules`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_schedules_provider_id` " +
                    "ON `recording_schedules` (`provider_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_schedules_enabled_requested_start_ms` " +
                    "ON `recording_schedules` (`enabled`, `requested_start_ms`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_schedules_recurring_rule_id` " +
                    "ON `recording_schedules` (`recurring_rule_id`)"
            )

            db.execSQL(
                "CREATE TABLE `recording_runs` (`id` TEXT NOT NULL, `schedule_id` INTEGER NOT NULL, " +
                    "`provider_id` INTEGER NOT NULL, `channel_id` INTEGER NOT NULL, `channel_name` TEXT NOT NULL, " +
                    "`stream_url` TEXT NOT NULL, `program_title` TEXT, `scheduled_start_ms` INTEGER NOT NULL, " +
                    "`scheduled_end_ms` INTEGER NOT NULL, `recurrence` TEXT NOT NULL, `recurring_rule_id` TEXT, " +
                    "`status` TEXT NOT NULL, `source_type` TEXT NOT NULL, `resolved_url` TEXT, " +
                    "`headers_json` TEXT NOT NULL, `user_agent` TEXT, " +
                    "`network_profile_json` TEXT NOT NULL DEFAULT '{}', `expiration_time` INTEGER, " +
                    "`provider_label` TEXT, `output_uri` TEXT, `output_display_path` TEXT, " +
                    "`output_credentials_encrypted` TEXT, `bytes_written` INTEGER NOT NULL, " +
                    "`average_throughput_bps` INTEGER NOT NULL, `retry_count` INTEGER NOT NULL, " +
                    "`last_progress_at_ms` INTEGER, `failure_category` TEXT NOT NULL, `failure_reason` TEXT, " +
                    "`terminal_at_ms` INTEGER, `started_at_ms` INTEGER, `ended_at_ms` INTEGER, " +
                    "`schedule_enabled` INTEGER NOT NULL, `priority` INTEGER NOT NULL, " +
                    "`alarm_start_at_ms` INTEGER, `alarm_stop_at_ms` INTEGER, " +
                    "`exact_alarm_armed` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                    "FOREIGN KEY(`schedule_id`) REFERENCES `recording_schedules`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "INSERT INTO `recording_runs` ($RUN_COLUMNS) SELECT $RUN_COLUMNS FROM `recording_runs_parked`"
            )
            db.execSQL("DROP TABLE `recording_runs_parked`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_runs_schedule_id` ON `recording_runs` (`schedule_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_runs_provider_id` ON `recording_runs` (`provider_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_runs_status_scheduled_start_ms` " +
                    "ON `recording_runs` (`status`, `scheduled_start_ms`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_runs_alarm_start_at_ms` " +
                    "ON `recording_runs` (`alarm_start_at_ms`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recording_runs_alarm_stop_at_ms` " +
                    "ON `recording_runs` (`alarm_stop_at_ms`)"
            )
        }
    }
}
