package com.streamvault.data.local

import android.database.Cursor
import android.os.Build
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreamVaultDatabaseMigrationTest {

    private val testDbName = "streamvault-migration-test"

    @get:Rule
    val migrationTestHelper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        StreamVaultDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun everyExportedHistoricalSchemaMigratesToCurrent() {
        // Version 2 was never exported; validate every historical artifact that can ship.
        val exportedHistoricalVersions =
            (StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION - 1 downTo 3).toList() + 1

        exportedHistoricalVersions.forEach { startVersion ->
            // Schema v88 was exported with remove_diacritics=2, which only exists in SQLite
            // 3.27+ (API 30+). A v88 database could never be created on older platforms.
            if (startVersion == 88 && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return@forEach
            }
            val databaseName = "streamvault-every-schema-$startVersion"
            migrationTestHelper.createDatabase(databaseName, startVersion).close()
            val pathToCurrent = StreamVaultDatabaseMigrationRegistry.all
                .filter { migration -> migration.startVersion >= startVersion }

            try {
                migrationTestHelper.runMigrationsAndValidate(
                    databaseName,
                    StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
                    true,
                    *pathToCurrent.toTypedArray()
                ).close()
            } catch (error: Throwable) {
                throw AssertionError("Migration failed from exported schema v$startVersion", error)
            }
        }
    }

    @Test
    fun migrate107To108_keepsRecordings() {
        val databaseName = "streamvault-migrate-107-108-recordings"
        val schedule = "INSERT INTO recording_schedules (id, provider_id, channel_id, channel_name, stream_url, " +
            "requested_start_ms, requested_end_ms, recurrence, enabled, is_manual, priority, created_at, updated_at) " +
            "VALUES (4, 0, 7, 'One', 'http://example.org/1', 1, 2, 'NONE', 1, 0, 0, 1, 1)"
        val run = "INSERT INTO recording_runs (id, schedule_id, provider_id, channel_id, channel_name, stream_url, " +
            "scheduled_start_ms, scheduled_end_ms, recurrence, status, source_type, headers_json, " +
            "network_profile_json, bytes_written, average_throughput_bps, retry_count, failure_category, " +
            "schedule_enabled, priority, exact_alarm_armed, created_at, updated_at) VALUES ('run', 4, 0, 7, 'One', " +
            "'http://example.org/1', 1, 2, 'NONE', 'COMPLETED', 'TS', '{}', '{}', 99, 0, 0, 'NONE', 1, 0, 0, 1, 1)"
        val database = migrationTestHelper.createDatabase(databaseName, 107)
        // No provider row on purpose: only the kept rows matter here.
        database.execSQL("PRAGMA foreign_keys = OFF")
        database.execSQL(schedule)
        database.execSQL(run)
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName, 108, true, FeatureMigrationsV107To108.MIGRATION_107_108
        )
        assertEquals(99L, firstLong(migrated, "SELECT bytes_written FROM recording_runs WHERE id = 'run'"))
        assertEquals(1L, firstLong(migrated, "SELECT COUNT(*) FROM recording_schedules"))
        assertFalse(exists(migrated, "PRAGMA foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate91To92_assignsStableCombinedProfileIdentities() {
        val databaseName = "streamvault-migrate-91-92-profile-identity"
        val database = migrationTestHelper.createDatabase(databaseName, 91)
        database.execSQL(
            "INSERT INTO combined_m3u_profiles (id, name, enabled, created_at, updated_at) " +
                "VALUES (9101, 'Family', 1, 10, 20)"
        )
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName,
            92,
            true,
            FeatureMigrationsV91To92.MIGRATION_91_92
        )
        migrated.query("SELECT identity_key FROM combined_m3u_profiles WHERE id = 9101").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertTrue(cursor.getString(0).matches(Regex("combined-[0-9a-f]{32}")))
            assertEquals(false, cursor.moveToNext())
        }
        migrated.close()
    }

    @Test
    fun migrate92To93_assignsStableVirtualGroupIdentities() {
        val databaseName = "streamvault-migrate-92-93-group-identity"
        val database = migrationTestHelper.createDatabase(databaseName, 92)
        database.execSQL(
            "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) " +
                "VALUES (9301, 'Migration Provider', 'M3U', 1, 'ACTIVE', 0, 0)"
        )
        database.execSQL(
            "INSERT INTO virtual_groups (id, provider_id, name, icon_emoji, position, created_at, content_type) " +
                "VALUES (9302, 9301, 'News', NULL, 0, 10, 'LIVE')"
        )
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName,
            93,
            true,
            StreamVaultDatabaseMigrationRegistry.v92To93.single()
        )
        migrated.query("SELECT identity_key FROM virtual_groups WHERE id = 9302").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            val identity = cursor.getString(0)
            assertEquals(true, identity.startsWith("group-"))
            assertEquals(38, identity.length)
            assertEquals(false, cursor.moveToNext())
        }
        migrated.close()
    }

    @Test
    fun migrate93To94_addsNullableXtreamServerTimezone() {
        val databaseName = "streamvault-migrate-93-94-server-timezone"
        val database = migrationTestHelper.createDatabase(databaseName, 93)
        database.execSQL(
            "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) " +
                "VALUES (9401, 'Migration Provider', 'XTREAM_CODES', 1, 'ACTIVE', 0, 0)"
        )
        database.execSQL(
            "INSERT INTO provider_account_runtime (provider_id, max_connections, expiration_date, api_version, " +
                "allowed_output_formats_json, catalog_layout, catalog_layout_detection_version, observed_at) " +
                "VALUES (9401, 3, 1700000000000, '2.0', '[\"m3u8\"]', 'SPLIT', 1, 42)"
        )
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName,
            94,
            true,
            FeatureMigrationsV93To94.MIGRATION_93_94
        )
        migrated.query(
            "SELECT max_connections, api_version, observed_at, server_timezone " +
                "FROM provider_account_runtime WHERE provider_id = 9401"
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
            assertEquals("2.0", cursor.getString(1))
            assertEquals(42L, cursor.getLong(2))
            assertTrue(cursor.isNull(3))
        }
        migrated.query("PRAGMA foreign_key_check(provider_account_runtime)").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
        migrated.close()
    }

    @Test
    fun migrate94To95_storesStableContentKeysAndRebuildsChannelPreferences() {
        val databaseName = "streamvault-migrate-94-95-content-identity"
        val database = migrationTestHelper.createDatabase(databaseName, 94)
        database.execSQL(
            "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) " +
                "VALUES (9501, 'Migration Provider', 'XTREAM_CODES', 1, 'ACTIVE', 0, 0)"
        )
        database.execSQL(
            "INSERT INTO channels (id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days, " +
                "provider_id, is_adult, is_user_protected, logical_group_id, error_count, sync_fingerprint, " +
                "catch_up_correction_seconds) VALUES (95100, 5001, 'News', 'http://h/live/5001.ts', 1, 0, 0, " +
                "9501, 0, 0, '', 0, 'fp', 0)"
        )
        database.execSQL(
            "INSERT INTO series (id, series_id, provider_series_id, name, rating, last_modified, provider_id, " +
                "is_adult, is_user_protected, sync_fingerprint, cache_state, detail_hydrated_at, remote_stale_at, " +
                "catalog_origin) VALUES (95300, 71, NULL, 'Show', 0.0, 0, 9501, 0, 0, 'fp', 'SUMMARY_ONLY', 0, 0, 'NATIVE')"
        )
        database.execSQL(
            "INSERT INTO episodes (id, episode_id, title, episode_number, season_number, stream_url, duration_seconds, " +
                "rating, series_id, provider_id, watch_progress, last_watched_at, is_adult, is_user_protected) " +
                "VALUES (95400, 9001, 'Pilot', 1, 1, 'http://h/ep/9001.mkv', 0, 0.0, 95300, 9501, 0, 0, 0, 0)"
        )
        database.execSQL("INSERT INTO favorites VALUES (1, 9501, 95100, 'LIVE', 0, NULL, 0, 1)")
        database.execSQL("INSERT INTO favorites VALUES (2, 9501, 95999, 'LIVE', 1, NULL, 0, 1)")
        database.execSQL(
            "INSERT INTO playback_history VALUES (1, 95400, 'SERIES_EPISODE', 9501, 'Pilot', NULL, " +
                "'http://h/ep/9001.mkv', 10, 100, 5, 1, 'IN_PROGRESS', 95300, 1, 1)"
        )
        database.execSQL(
            "INSERT INTO playback_history VALUES (2, 95401, 'SERIES_EPISODE', 9501, 'Gone', NULL, " +
                "'http://h/ep/gone.mkv', 10, 100, 6, 1, 'IN_PROGRESS', 95300, 1, 2)"
        )
        database.execSQL("INSERT INTO channel_preferences VALUES (11, 95100, '16:9', 120, 77)")
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName,
            95,
            true,
            FeatureMigrationsV94To95.MIGRATION_94_95
        )
        migrated.query("SELECT id, remote_content_id, match_title FROM favorites ORDER BY id").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("5001", cursor.getString(1))
            assertEquals("News", cursor.getString(2))
            assertTrue(cursor.moveToNext())
            assertTrue(cursor.isNull(1))
            assertTrue(cursor.isNull(2))
        }
        migrated.query(
            "SELECT remote_content_id, parent_remote_content_id FROM playback_history ORDER BY id"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("9001", cursor.getString(0))
            assertEquals("71", cursor.getString(1))
            assertTrue(cursor.moveToNext())
            assertTrue(cursor.isNull(0))
            assertEquals("71", cursor.getString(1))
        }
        migrated.query(
            "SELECT provider_id, channel_id, remote_content_id, aspect_ratio, audio_video_offset_ms " +
                "FROM channel_preferences WHERE id = 11"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(9501L, cursor.getLong(0))
            assertEquals(95100L, cursor.getLong(1))
            assertEquals("5001", cursor.getString(2))
            assertEquals("16:9", cursor.getString(3))
            assertEquals(120, cursor.getInt(4))
        }
        migrated.query("SELECT m3u_identity_version FROM sync_metadata").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
        listOf("favorites", "playback_history", "channel_preferences", "sync_metadata").forEach { table ->
            migrated.query("PRAGMA foreign_key_check($table)").use { cursor ->
                assertFalse(cursor.moveToFirst())
            }
        }
        // The preference survives its channel row and still cascades with the provider.
        migrated.execSQL("PRAGMA foreign_keys = ON")
        migrated.execSQL("DELETE FROM channels WHERE id = 95100")
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences"))
        migrated.execSQL("DELETE FROM providers WHERE id = 9501")
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences"))
        migrated.close()
    }

    @Test
    fun migrate89To90_preservesCatalogRowsAndAddsCatchUpMetadataColumns() {
        val databaseName = "streamvault-migrate-89-90-catchup"
        val database = migrationTestHelper.createDatabase(databaseName, 89)
        database.execSQL(
            """
                INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at)
                VALUES (901, 'Migration Provider', 'M3U', 1, 'ACTIVE', 0, 0)
            """.trimIndent()
        )
        database.execSQL(
            """
                INSERT INTO channels (
                    stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                    provider_id, is_adult, is_user_protected, logical_group_id, error_count, sync_fingerprint
                ) VALUES (902, 'Archive Channel', 'https://example.invalid/live.ts', 1, 1, 3,
                         901, 0, 0, '', 0, 'before-migration')
            """.trimIndent()
        )
        database.execSQL(
            """
                INSERT INTO channel_import_stage (
                    session_id, provider_id, stream_id, name, stream_url, number,
                    catch_up_supported, catch_up_days, is_adult, logical_group_id, error_count, sync_fingerprint
                ) VALUES (903, 901, 902, 'Archive Channel', 'https://example.invalid/live.ts', 1,
                         1, 3, 0, '', 0, 'before-migration')
            """.trimIndent()
        )
        database.close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            databaseName,
            90,
            true,
            FeatureMigrationsV89To90.MIGRATION_89_90,
            FeatureMigrationsV90To91.MIGRATION_90_91
        )

        migrated.query("SELECT name FROM providers WHERE id = 901").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("Migration Provider", cursor.getString(0))
            assertEquals(false, cursor.moveToNext())
        }

        migrated.query(
            "SELECT catch_up_type, catch_up_correction_seconds FROM channels WHERE stream_id = 902"
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(null, cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
        }
        migrated.query(
            "SELECT catch_up_type, catch_up_correction_seconds FROM channel_import_stage WHERE stream_id = 902"
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(null, cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
        }

        migrated.execSQL(
            "UPDATE channels SET catch_up_type = 'append', catch_up_correction_seconds = -14400 WHERE stream_id = 902"
        )
        migrated.query(
            "SELECT catch_up_type, catch_up_correction_seconds FROM channels WHERE stream_id = 902"
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("append", cursor.getString(0))
            assertEquals(-14_400, cursor.getInt(1))
        }
        migrated.close()
    }

    @Test
    fun migrate9To10_createsBackfillsAndMaintainsFtsTables() {
        migrationTestHelper.createDatabase(testDbName, 9).apply {
            execSQL(
                """
                INSERT INTO channels (
                    stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                    provider_id, is_adult, is_user_protected, logical_group_id, error_count
                ) VALUES (1001, 'News One', 'http://test/live/news', 101, 0, 0, 1, 0, 0, '', 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movies (
                    stream_id, name, stream_url, duration_seconds, rating, provider_id,
                    watch_progress, last_watched_at, is_adult, is_user_protected
                ) VALUES (2001, 'Movie Alpha', 'http://test/movie/alpha', 7200, 7.5, 1, 0, 0, 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO series (
                    series_id, name, rating, last_modified, provider_id, is_adult, is_user_protected
                ) VALUES (3001, 'Series Prime', 8.1, 0, 1, 0, 0)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            testDbName,
            10,
            true,
            LegacyMigrationsV1To24.MIGRATION_9_10
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM channels_fts WHERE channels_fts MATCH 'news*'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM movies_fts WHERE movies_fts MATCH 'movie*'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM series_fts WHERE series_fts MATCH 'series*'"))

        migratedDb.execSQL(
            """
            INSERT INTO channels (
                stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                provider_id, is_adult, is_user_protected, logical_group_id, error_count
            ) VALUES (1002, 'Sports Arena', 'http://test/live/sports', 102, 0, 0, 1, 0, 0, '', 0)
            """.trimIndent()
        )
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM channels_fts WHERE channels_fts MATCH 'sports*'"))

        migratedDb.execSQL("UPDATE channels SET name = 'Sports Central' WHERE stream_id = 1002")
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM channels_fts WHERE channels_fts MATCH 'central*'"))

        migratedDb.execSQL("DELETE FROM channels WHERE stream_id = 1002")
        assertFalse(exists(migratedDb, "SELECT 1 FROM channels_fts WHERE channels_fts MATCH 'central*'"))

        migratedDb.close()
    }

    @Test
    fun migrate1To42_fullChainValidatesLatestSchema() {
        migrationTestHelper.createDatabase("streamvault-full-chain-test", 1).close()

        migrationTestHelper.runMigrationsAndValidate(
            "streamvault-full-chain-test",
            42,
            true,
            LegacyMigrationsV1To24.MIGRATION_1_2,
            LegacyMigrationsV1To24.MIGRATION_2_3,
            LegacyMigrationsV1To24.MIGRATION_3_4,
            LegacyMigrationsV1To24.MIGRATION_4_5,
            LegacyMigrationsV1To24.MIGRATION_5_6,
            LegacyMigrationsV1To24.MIGRATION_6_7,
            LegacyMigrationsV1To24.MIGRATION_7_8,
            LegacyMigrationsV1To24.MIGRATION_8_9,
            LegacyMigrationsV1To24.MIGRATION_9_10,
            LegacyMigrationsV1To24.MIGRATION_10_11,
            LegacyMigrationsV1To24.MIGRATION_11_12,
            LegacyMigrationsV1To24.MIGRATION_12_13,
            LegacyMigrationsV1To24.MIGRATION_13_14,
            LegacyMigrationsV1To24.MIGRATION_14_15,
            LegacyMigrationsV1To24.MIGRATION_15_16,
            LegacyMigrationsV1To24.MIGRATION_16_17,
            LegacyMigrationsV1To24.MIGRATION_17_18,
            LegacyMigrationsV1To24.MIGRATION_18_19,
            LegacyMigrationsV1To24.MIGRATION_19_20,
            LegacyMigrationsV1To24.MIGRATION_20_21,
            LegacyMigrationsV1To24.MIGRATION_21_22,
            LegacyMigrationsV1To24.MIGRATION_22_23,
            LegacyMigrationsV1To24.MIGRATION_23_24,
            LegacyMigrationsV24To49.MIGRATION_24_25,
            LegacyMigrationsV24To49.MIGRATION_25_26,
            LegacyMigrationsV24To49.MIGRATION_26_27,
            LegacyMigrationsV24To49.MIGRATION_27_28,
            LegacyMigrationsV24To49.MIGRATION_28_29,
            LegacyMigrationsV24To49.MIGRATION_29_30,
            LegacyMigrationsV24To49.MIGRATION_30_31,
            LegacyMigrationsV24To49.MIGRATION_31_32,
            LegacyMigrationsV24To49.MIGRATION_32_33,
            LegacyMigrationsV24To49.MIGRATION_33_34,
            LegacyMigrationsV24To49.MIGRATION_34_35,
            LegacyMigrationsV24To49.MIGRATION_35_36,
            LegacyMigrationsV24To49.MIGRATION_36_37,
            LegacyMigrationsV24To49.MIGRATION_37_38,
            LegacyMigrationsV24To49.MIGRATION_38_39,
            LegacyMigrationsV24To49.MIGRATION_39_40,
            LegacyMigrationsV24To49.MIGRATION_40_41,
            LegacyMigrationsV24To49.MIGRATION_41_42,
            LegacyMigrationsV24To49.MIGRATION_42_43,
            LegacyMigrationsV24To49.MIGRATION_43_44
        ).close()
    }

    @Test
    fun migrate44To51_publicMasterUpgradeValidatesLatestSchema() {
        migrationTestHelper.createDatabase("streamvault-public-master-44-51-test", 44).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    stalker_mac_address, stalker_device_profile, stalker_device_timezone, stalker_device_locale,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Public Master Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', '', '', '', '', 1, 1, '[]', 'UPFRONT', 1, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-public-master-44-51-test",
            52,
            true,
            LegacyMigrationsV24To49.MIGRATION_44_45,
            LegacyMigrationsV24To49.MIGRATION_45_46,
            LegacyMigrationsV24To49.MIGRATION_46_47,
            LegacyMigrationsV24To49.MIGRATION_47_48,
            LegacyMigrationsV24To49.MIGRATION_48_49,
            FeatureMigrationsV49To75.MIGRATION_49_50,
            FeatureMigrationsV49To75.MIGRATION_50_51,
            FeatureMigrationsV49To75.MIGRATION_51_52
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND name = 'Public Master Provider'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'http_user_agent'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'xtream_live_onboarding_state'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_tier'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_available_mem_mb'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'xtream_live_sync_mode'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND xtream_live_sync_mode = 'AUTO'"))

        migratedDb.close()
    }

    @Test
    fun migrate48To49_addsProviderHttpProfileColumns() {
        migrationTestHelper.createDatabase("streamvault-48-49-test", 48).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers,
                    stalker_mac_address, stalker_device_profile, stalker_device_timezone, stalker_device_locale,
                    is_active, max_connections, expiration_date, api_version, allowed_output_formats_json,
                    epg_sync_mode, xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (
                    1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', '', '',
                    '', '', '', '', 1, 1, NULL, NULL, '[]',
                    'UPFRONT', 1, 0, 'ACTIVE', 0, 0
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-48-49-test",
            49,
            true,
            LegacyMigrationsV24To49.MIGRATION_48_49
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'http_user_agent'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'http_headers'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND http_user_agent = '' AND http_headers = ''"))

        migratedDb.close()
    }

    @Test
    fun migrate49To50_createsXtreamLiveOnboardingStateTable() {
        migrationTestHelper.createDatabase("streamvault-49-50-test", 49).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-49-50-test",
            50,
            true,
            FeatureMigrationsV49To75.MIGRATION_49_50
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'xtream_live_onboarding_state'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_xtream_live_onboarding_state_provider_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'staged_flush_count'"))

        migratedDb.close()
    }

    @Test
    fun migrate50To51_addsXtreamLiveOnboardingProfileDiagnostics() {
        migrationTestHelper.createDatabase("streamvault-50-51-test", 50).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-50-51-test",
            51,
            true,
            FeatureMigrationsV49To75.MIGRATION_50_51
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_tier'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_batch_size'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_strategy'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_low_memory'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_memory_class_mb'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('xtream_live_onboarding_state') WHERE name = 'sync_profile_available_mem_mb'"))

        migratedDb.close()
    }

    @Test
    fun migrate51To52_addsXtreamLiveSyncMode() {
        migrationTestHelper.createDatabase("streamvault-51-52-test", 51).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-51-52-test",
            52,
            true,
            FeatureMigrationsV49To75.MIGRATION_51_52
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'xtream_live_sync_mode'"))

        migratedDb.close()
    }

    @Test
    fun migrate52To53_addsStalkerHardeningHydrationColumns() {
        migrationTestHelper.createDatabase("streamvault-52-53-test", 52).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-52-53-test",
            53,
            true,
            FeatureMigrationsV49To75.MIGRATION_52_53
        )

        val movieTable = "movie_category_hydration"
        val seriesTable = "series_category_hydration"
        listOf(
            "last_attempted_page",
            "last_successful_page",
            "retry_after_ms",
            "failure_count",
            "retry_budget_remaining",
            "last_page_fingerprint"
        ).forEach { column ->
            assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('$movieTable') WHERE name = '$column'"))
            assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('$seriesTable') WHERE name = '$column'"))
        }

        migratedDb.close()
    }

    @Test
    fun migrate53To54_addsStalkerIdentityColumns() {
        migrationTestHelper.createDatabase("streamvault-53-54-test", 53).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers, stalker_mac_address, stalker_device_profile,
                    stalker_device_timezone, stalker_device_locale, is_active, max_connections,
                    expiration_date, api_version, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, xtream_live_sync_mode, m3u_vod_classification_enabled,
                    status, last_synced_at, created_at
                ) VALUES (
                    1, 'Portal', 'STALKER_PORTAL', 'https://portal.example.com', '', '', '', '',
                    '', '', '00:1A:79:12:34:56', 'MAG250', 'UTC', 'en', 1, 1,
                    NULL, NULL, '[]', 'BACKGROUND', 0, 'AUTO', 0, 'ACTIVE', 0, 0
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-53-54-test",
            54,
            true,
            FeatureMigrationsV49To75.MIGRATION_53_54
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_serial_number'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_device_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_device_id2'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_signature'"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_serial_number = '' AND stalker_device_id = '' AND stalker_device_id2 = '' AND stalker_signature = ''"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate40To41_addsAudioVideoOffsetColumn() {
        migrationTestHelper.createDatabase("streamvault-40-41-test", 40).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-40-41-test",
            41,
            true,
            LegacyMigrationsV24To49.MIGRATION_40_41
        )

        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('channel_preferences') WHERE name = 'audio_video_offset_ms'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate41To42_createsPlaybackCompatibilityRecordsTable() {
        migrationTestHelper.createDatabase("streamvault-41-42-test", 41).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-41-42-test",
            42,
            true,
            LegacyMigrationsV24To49.MIGRATION_41_42
        )

        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'playback_compatibility_records'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('playback_compatibility_records') WHERE name = 'decoder_name'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate42To43_addsProviderSeriesIdColumn() {
        migrationTestHelper.createDatabase("streamvault-42-43-test", 42).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-42-43-test",
            43,
            true,
            LegacyMigrationsV24To49.MIGRATION_42_43
        )

        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('series') WHERE name = 'provider_series_id'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate43To44_addsPagedVodHydrationColumns() {
        migrationTestHelper.createDatabase("streamvault-43-44-test", 43).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-43-44-test",
            44,
            true,
            LegacyMigrationsV24To49.MIGRATION_43_44
        )

        listOf("movie_category_hydration", "series_category_hydration").forEach { table ->
            assertEquals(
                4,
                countRows(
                    migratedDb,
                    """
                    SELECT COUNT(*) FROM pragma_table_info('$table')
                    WHERE name IN ('last_loaded_page', 'total_pages', 'is_complete', 'page_size')
                    """.trimIndent()
                )
            )
        }

        migratedDb.close()
    }

    @Test
    fun migrate38To39_addsStalkerProviderColumnsAndUniqueIndex() {
        migrationTestHelper.createDatabase("streamvault-38-39-test", 38).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', 1, 1, '[]', 'UPFRONT', 1, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-38-39-test",
            39,
            true,
            LegacyMigrationsV24To49.MIGRATION_38_39
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_mac_address'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_device_profile'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_device_timezone'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_device_locale'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_mac_address = ''"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_providers_server_url_username_stalker_mac_address'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate32To33_backfillsMovieWatchCount() {
        migrationTestHelper.createDatabase("streamvault-32-33-test", 32).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', 1, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movies (
                    id, stream_id, name, stream_url, duration_seconds, rating, provider_id,
                    watch_progress, last_watched_at, is_adult, is_user_protected, sync_fingerprint, added_at
                ) VALUES (10, 2001, 'Movie', 'https://provider.example.com/movie.mp4', 7200, 7.5, 1, 0, 0, 0, 0, 'fp-10', 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO playback_history (
                    content_id, content_type, provider_id, title, poster_url, stream_url,
                    resume_position_ms, total_duration_ms, last_watched_at, watch_count, watched_status,
                    series_id, season_number, episode_number
                ) VALUES (10, 'MOVIE', 1, 'Movie', NULL, 'https://provider.example.com/movie.mp4', 1200, 7200, 55, 6, 'IN_PROGRESS', NULL, NULL, NULL)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO favorites (id, provider_id, content_id, content_type, position, group_id, added_at)
                VALUES (1, 1, 10, 'MOVIE', 0, NULL, 0)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-32-33-test",
            33,
            true,
            LegacyMigrationsV24To49.MIGRATION_32_33
        )

        assertEquals(6, countRows(migratedDb, "SELECT watch_count FROM movies WHERE id = 10"))
        migratedDb.close()
    }

    @Test
    fun migrate33To34_addsSuccessTimestampsAndProgramsEndTimeIndex() {
        migrationTestHelper.createDatabase("streamvault-33-34-test", 33).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', 1, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO sync_metadata (
                    provider_id, last_live_sync, last_movie_sync, last_series_sync, last_epg_sync,
                    last_movie_attempt, last_movie_success, last_movie_partial,
                    live_count, movie_count, series_count, epg_count, last_sync_status, movie_sync_mode,
                    movie_warnings_count, movie_catalog_stale, live_avoid_full_until, movie_avoid_full_until,
                    series_avoid_full_until, live_sequential_failures_remembered, live_healthy_sync_streak,
                    movie_parallel_failures_remembered, movie_healthy_sync_streak,
                    series_sequential_failures_remembered, series_healthy_sync_streak
                ) VALUES (
                    1, 11, 22, 33, 44,
                    55, 66, 77,
                    1, 2, 3, 4, 'SUCCESS', 'FULL',
                    0, 0, 0, 0,
                    0, 0, 0,
                    0, 0,
                    0, 0
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-33-34-test",
            34,
            true,
            LegacyMigrationsV24To49.MIGRATION_33_34
        )

        assertEquals(11, countRows(migratedDb, "SELECT last_live_success FROM sync_metadata WHERE provider_id = 1"))
        assertEquals(33, countRows(migratedDb, "SELECT last_series_success FROM sync_metadata WHERE provider_id = 1"))
        assertEquals(44, countRows(migratedDb, "SELECT last_epg_success FROM sync_metadata WHERE provider_id = 1"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_programs_provider_id_end_time_channel_id'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate44To45_dedupesGlobalFavoritesAndAddsNullSafeUniqueKey() {
        migrationTestHelper.createDatabase("streamvault-44-45-test", 44).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    stalker_mac_address, stalker_device_profile, stalker_device_timezone, stalker_device_locale,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'M3U', 'https://provider.example.com', '', '', '', '', '', '', '', '', 1, 1, '[]', 'UPFRONT', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO favorites (id, provider_id, content_id, content_type, position, group_id, added_at)
                VALUES (1, 1, 10, 'MOVIE', 400, NULL, 200)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO favorites (id, provider_id, content_id, content_type, position, group_id, added_at)
                VALUES (2, 1, 10, 'MOVIE', 100, NULL, 100)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-44-45-test",
            45,
            true,
            LegacyMigrationsV24To49.MIGRATION_44_45
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM favorites WHERE provider_id = 1 AND content_id = 10 AND content_type = 'MOVIE' AND group_id IS NULL"))
        assertEquals(100, countRows(migratedDb, "SELECT position FROM favorites WHERE provider_id = 1 AND content_id = 10 AND content_type = 'MOVIE' AND group_id IS NULL"))
        assertEquals(100, countRows(migratedDb, "SELECT added_at FROM favorites WHERE provider_id = 1 AND content_id = 10 AND content_type = 'MOVIE' AND group_id IS NULL"))
        assertEquals(0, countRows(migratedDb, "SELECT group_key FROM favorites WHERE provider_id = 1 AND content_id = 10 AND content_type = 'MOVIE' AND group_id IS NULL"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_favorites_provider_id_content_id_content_type_group_key'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate45To46_rebuildsSeriesStageWithProviderSeriesKey() {
        migrationTestHelper.createDatabase("streamvault-45-46-test", 45).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    stalker_mac_address, stalker_device_profile, stalker_device_timezone, stalker_device_locale,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'STALKER_PORTAL', 'https://provider.example.com', '', '', '', '', '00:1A:79:00:00:01', 'MAG250', 'UTC', 'en', 1, 1, '[]', 'UPFRONT', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO series_import_stage (
                    session_id, provider_id, series_id, name, poster_url, backdrop_url,
                    category_id, category_name, plot, cast, director, genre, release_date,
                    rating, tmdb_id, youtube_trailer, episode_run_time, last_modified,
                    is_adult, sync_fingerprint
                ) VALUES (10, 1, 256103980, 'Series', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, 'fp')
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-45-46-test",
            46,
            true,
            LegacyMigrationsV24To49.MIGRATION_45_46
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('series_import_stage') WHERE name = 'provider_series_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('series_import_stage') WHERE name = 'provider_series_key'"))
        assertEquals(256103980, countRows(migratedDb, "SELECT CAST(provider_series_key AS INTEGER) FROM series_import_stage WHERE session_id = 10 AND provider_id = 1"))

        migratedDb.close()
    }

    @Test
    fun migrate46To47_createsBrowseQueryIndexes() {
        migrationTestHelper.createDatabase("streamvault-46-47-test", 46).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-46-47-test",
            47,
            true,
            LegacyMigrationsV24To49.MIGRATION_46_47
        )

        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_movies_provider_id_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_movies_provider_id_category_id_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_movies_provider_id_rating_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_movies_provider_id_added_at_release_date_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_series_provider_id_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_series_provider_id_category_id_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_series_provider_id_rating_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_series_provider_id_last_modified_name_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_playback_history_provider_id_content_type_content_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_playback_history_provider_id_content_type_last_watched_at'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate47To48_createsXtreamIndexBackfillsRowsAndMarksSummaryState() {
        migrationTestHelper.createDatabase("streamvault-47-48-test", 47).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    stalker_mac_address, stalker_device_profile, stalker_device_timezone, stalker_device_locale,
                    is_active, max_connections, expiration_date, api_version, allowed_output_formats_json,
                    epg_sync_mode, xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (
                    1, 'Xtream Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '',
                    '', '', '', '', 1, 1, NULL, NULL, '[]',
                    'UPFRONT', 1, 0, 'ACTIVE', 1234, 1000
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO channels (
                    id, stream_id, name, logo_url, group_title, category_id, category_name,
                    stream_url, epg_channel_id, number, catch_up_supported, catch_up_days, catchUpSource,
                    provider_id, is_adult, is_user_protected, logical_group_id, error_count,
                    quality_options_json, sync_fingerprint
                ) VALUES (
                    10, 1001, 'News One', 'https://provider.example.com/news.png', 'News', 5, 'News',
                    'https://provider.example.com/live/1001', NULL, 1, 0, 0, NULL,
                    1, 0, 0, '', 0, NULL, 'live-fp'
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO categories (
                    id, category_id, name, parent_id, type, provider_id, is_adult, is_user_protected, sync_fingerprint
                ) VALUES
                    (101, 5, 'News', NULL, 'LIVE', 1, 0, 0, 'cat-live'),
                    (102, 6, 'Movies', NULL, 'MOVIE', 1, 0, 0, 'cat-movies'),
                    (103, 7, 'Series', NULL, 'SERIES', 1, 0, 0, 'cat-series')
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movies (
                    id, stream_id, name, poster_url, backdrop_url, category_id, category_name,
                    stream_url, container_extension, plot, cast, director, genre, release_date,
                    duration, duration_seconds, rating, year, tmdb_id, youtube_trailer,
                    provider_id, watch_progress, watch_count, last_watched_at, is_adult,
                    is_user_protected, sync_fingerprint, added_at
                ) VALUES (
                    20, 2001, 'Thin Movie', 'https://provider.example.com/thin.jpg', NULL, 6, 'Movies',
                    'https://provider.example.com/movie/2001.mp4', 'mp4', NULL, NULL, NULL, NULL, NULL,
                    NULL, 0, 6.5, NULL, NULL, NULL,
                    1, 0, 0, 0, 0, 0, 'movie-thin-fp', 111
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movies (
                    id, stream_id, name, poster_url, backdrop_url, category_id, category_name,
                    stream_url, container_extension, plot, cast, director, genre, release_date,
                    duration, duration_seconds, rating, year, tmdb_id, youtube_trailer,
                    provider_id, watch_progress, watch_count, last_watched_at, is_adult,
                    is_user_protected, sync_fingerprint, added_at
                ) VALUES (
                    21, 2002, 'Rich Movie', 'https://provider.example.com/rich.jpg', NULL, 6, 'Movies',
                    'https://provider.example.com/movie/2002.mp4', 'mp4', 'Plot', NULL, NULL, 'Drama', NULL,
                    '90 min', 5400, 7.5, '2025', 9876, NULL,
                    1, 0, 0, 0, 0, 0, 'movie-rich-fp', 222
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO series (
                    id, series_id, provider_series_id, name, poster_url, backdrop_url, category_id,
                    category_name, plot, cast, director, genre, release_date, rating, tmdb_id,
                    youtube_trailer, episode_run_time, last_modified, provider_id, is_adult,
                    is_user_protected, sync_fingerprint
                ) VALUES (
                    30, 3001, NULL, 'Thin Series', 'https://provider.example.com/thin-series.jpg', NULL, 7,
                    'Series', NULL, NULL, NULL, NULL, NULL, 6.0, NULL,
                    NULL, NULL, 333, 1, 0, 0, 'series-thin-fp'
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO series (
                    id, series_id, provider_series_id, name, poster_url, backdrop_url, category_id,
                    category_name, plot, cast, director, genre, release_date, rating, tmdb_id,
                    youtube_trailer, episode_run_time, last_modified, provider_id, is_adult,
                    is_user_protected, sync_fingerprint
                ) VALUES (
                    31, 3002, 'provider-series-3002', 'Rich Series', 'https://provider.example.com/rich-series.jpg', NULL, 7,
                    'Series', 'Plot', NULL, NULL, 'Drama', NULL, 8.0, 12345,
                    NULL, '45', 444, 1, 0, 0, 'series-rich-fp'
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO sync_metadata (
                    provider_id, last_live_sync, last_live_success, last_movie_sync, last_series_sync,
                    last_series_success, last_epg_sync, last_epg_success, last_movie_attempt,
                    last_movie_success, last_movie_partial, live_count, movie_count, series_count,
                    epg_count, last_sync_status, movie_sync_mode, movie_warnings_count, movie_catalog_stale,
                    live_avoid_full_until, movie_avoid_full_until, series_avoid_full_until,
                    live_sequential_failures_remembered, live_healthy_sync_streak,
                    movie_parallel_failures_remembered, movie_healthy_sync_streak,
                    series_sequential_failures_remembered, series_healthy_sync_streak
                ) VALUES (
                    1, 1200, 1200, 1300, 1400,
                    1400, 1500, 1500, 1300,
                    1300, 0, 1, 2, 2,
                    3, 'SUCCESS', 'FULL', 0, 0,
                    0, 0, 0,
                    0, 0,
                    0, 0,
                    0, 0
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-47-48-test",
            48,
            true,
            LegacyMigrationsV24To49.MIGRATION_47_48
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'xtream_content_index'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'xtream_index_jobs'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_xtream_content_index_provider_id_content_type_local_content_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('movies') WHERE name = 'cache_state'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('series') WHERE name = 'detail_hydrated_at'"))
        assertEquals(5, countRows(migratedDb, "SELECT COUNT(*) FROM xtream_content_index WHERE provider_id = 1"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM xtream_content_index WHERE content_type = 'LIVE' AND remote_id = '1001' AND image_url LIKE '%news.png'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM xtream_content_index WHERE content_type = 'SERIES' AND remote_id = 'provider-series-3002'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM movies WHERE id = 20 AND cache_state = 'SUMMARY_ONLY'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM movies WHERE id = 21 AND cache_state = 'DETAIL_HYDRATED'"))
        assertEquals(1234, countRows(migratedDb, "SELECT detail_hydrated_at FROM movies WHERE id = 21"))
        assertEquals(0, countRows(migratedDb, "SELECT detail_hydrated_at FROM movies WHERE id = 20"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM series WHERE id = 30 AND cache_state = 'SUMMARY_ONLY'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM series WHERE id = 31 AND cache_state = 'DETAIL_HYDRATED'"))
        assertEquals(1234, countRows(migratedDb, "SELECT detail_hydrated_at FROM series WHERE id = 31"))
        assertEquals(0, countRows(migratedDb, "SELECT detail_hydrated_at FROM series WHERE id = 30"))
        assertEquals(4, countRows(migratedDb, "SELECT COUNT(*) FROM xtream_index_jobs WHERE provider_id = 1"))
        assertEquals(2, countRows(migratedDb, "SELECT indexed_rows FROM xtream_index_jobs WHERE provider_id = 1 AND section = 'MOVIE'"))
        assertEquals(1, countRows(migratedDb, "SELECT total_categories FROM xtream_index_jobs WHERE provider_id = 1 AND section = 'MOVIE'"))
        assertEquals(1, countRows(migratedDb, "SELECT completed_categories FROM xtream_index_jobs WHERE provider_id = 1 AND section = 'MOVIE'"))

        migratedDb.close()
    }

    @Test
    fun migrate34To35_createsSearchHistoryTable() {
        migrationTestHelper.createDatabase("streamvault-34-35-test", 34).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-34-35-test",
            35,
            true,
            LegacyMigrationsV24To49.MIGRATION_34_35
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('search_history') WHERE name = 'query'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('search_history') WHERE name = 'content_scope'"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_search_history_query_content_scope_provider_id'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate31To32_scopesFavoritesAndSplitsMixedProviderGroups() {
        migrationTestHelper.createDatabase("streamvault-31-32-test", 31).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES
                    (1, 'Provider One', 'XTREAM_CODES', 'https://one.example.com', 'one', 'secret', '', '', 1, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 0),
                    (2, 'Provider Two', 'XTREAM_CODES', 'https://two.example.com', 'two', 'secret', '', '', 0, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO channels (
                    id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                    provider_id, is_adult, is_user_protected, logical_group_id, error_count, sync_fingerprint
                ) VALUES
                    (101, 1001, 'Provider One Global', 'https://one.example.com/live/1001', 1, 0, 0, 1, 0, 0, 'lg-101', 0, 'fp-101'),
                    (102, 1002, 'Provider One Grouped', 'https://one.example.com/live/1002', 2, 0, 0, 1, 0, 0, 'lg-102', 0, 'fp-102'),
                    (201, 2001, 'Provider Two Grouped', 'https://two.example.com/live/2001', 1, 0, 0, 2, 0, 0, 'lg-201', 0, 'fp-201')
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO virtual_groups (id, name, icon_emoji, position, created_at, content_type)
                VALUES (10, 'Mixed Group', NULL, 0, 100, 'LIVE')
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO favorites (id, content_id, content_type, position, group_id, added_at)
                VALUES
                    (1, 101, 'LIVE', 0, NULL, 1000),
                    (2, 102, 'LIVE', 1, 10, 1001),
                    (3, 201, 'LIVE', 0, 10, 1002)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-31-32-test",
            32,
            true,
            LegacyMigrationsV24To49.MIGRATION_31_32
        )

        assertEquals(2, countRows(migratedDb, "SELECT COUNT(*) FROM virtual_groups WHERE name = 'Mixed Group'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM virtual_groups WHERE provider_id = 1 AND name = 'Mixed Group'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM virtual_groups WHERE provider_id = 2 AND name = 'Mixed Group'"))

        assertEquals(2, countRows(migratedDb, "SELECT COUNT(*) FROM favorites WHERE provider_id = 1"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM favorites WHERE provider_id = 2"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM favorites WHERE provider_id = 1 AND group_id IS NULL"))

        val providerOneGroupId = firstLong(
            migratedDb,
            "SELECT group_id FROM favorites WHERE provider_id = 1 AND content_id = 102"
        )
        val providerTwoGroupId = firstLong(
            migratedDb,
            "SELECT group_id FROM favorites WHERE provider_id = 2 AND content_id = 201"
        )

        assertEquals(10L, providerOneGroupId)
        assertNotEquals(providerOneGroupId, providerTwoGroupId)

        migratedDb.close()
    }

    @Test
    fun migrate31To32_assignsLegacyGroupsWhenNoProviderIsActive() {
        migrationTestHelper.createDatabase("streamvault-31-32-no-active-test", 31).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES
                    (5, 'First Provider', 'XTREAM_CODES', 'https://one.example.com', 'one', 'secret', '', '', 0, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 10),
                    (7, 'Second Provider', 'XTREAM_CODES', 'https://two.example.com', 'two', 'secret', '', '', 0, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 20)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO virtual_groups (id, name, icon_emoji, position, created_at, content_type)
                VALUES (10, 'Legacy Group', NULL, 0, 100, 'LIVE')
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-31-32-no-active-test",
            32,
            true,
            LegacyMigrationsV24To49.MIGRATION_31_32
        )

        assertEquals(0, countRows(migratedDb, "SELECT COUNT(*) FROM virtual_groups WHERE provider_id = 0 OR provider_id IS NULL"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM virtual_groups WHERE id = 10 AND provider_id = 5"))

        migratedDb.close()
    }

    @Test
    fun migrate35To36_addsProgramRemindersAndEpgMatchMetadata() {
        migrationTestHelper.createDatabase("streamvault-35-36-test", 35).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-35-36-test",
            36,
            true,
            LegacyMigrationsV24To49.MIGRATION_35_36
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('channel_epg_mappings') WHERE name = 'matched_at'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('channel_epg_mappings') WHERE name = 'failed_attempts'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('channel_epg_mappings') WHERE name = 'source'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'program_reminders'"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_program_reminders_provider_id_channel_id_program_title_program_start_time'"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate36To37_createsTmdbIdentityTable() {
        migrationTestHelper.createDatabase("streamvault-36-37-test", 36).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, allowed_output_formats_json, epg_sync_mode,
                    xtream_fast_sync_enabled, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', 1, 1, '[]', 'PROVIDER', 0, 0, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movies (
                    id, stream_id, name, stream_url, duration_seconds, rating, tmdb_id, provider_id,
                    watch_progress, watch_count, last_watched_at, is_adult, is_user_protected, sync_fingerprint, added_at
                ) VALUES (10, 2001, 'Movie', 'https://provider.example.com/movie.mp4', 7200, 7.5, 12345, 1, 0, 0, 0, 0, 0, 'fp-10', 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO series (
                    id, series_id, name, rating, tmdb_id, last_modified, provider_id, is_adult, is_user_protected, sync_fingerprint
                ) VALUES (20, 3001, 'Series', 8.1, 67890, 0, 1, 0, 0, 'fp-20')
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-36-37-test",
            37,
            true,
            LegacyMigrationsV24To49.MIGRATION_36_37
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'tmdb_identity'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM tmdb_identity WHERE tmdb_id = 12345 AND content_type = 'MOVIE'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM tmdb_identity WHERE tmdb_id = 67890 AND content_type = 'SERIES'"))

        migratedDb.close()
    }

    @Test
    fun migrate14To15_addsAuditCompletionColumns() {
        migrationTestHelper.createDatabase("streamvault-14-15-test", 14).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    is_active, max_connections, expiration_date, status, last_synced_at, created_at
                ) VALUES (1, 'Provider', 'XTREAM_CODES', 'https://provider.example.com', 'demo', 'secret', '', '', 1, 1, NULL, 'ACTIVE', 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO playback_history (
                    content_id, content_type, provider_id, title, poster_url, stream_url,
                    resume_position_ms, total_duration_ms, last_watched_at, watch_count, series_id, season_number, episode_number
                ) VALUES (10, 'MOVIE', 1, 'Movie', NULL, 'https://provider.example.com/movie.mp4', 0, 7200, 0, 1, NULL, NULL, NULL)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-14-15-test",
            15,
            true,
            LegacyMigrationsV1To24.MIGRATION_14_15
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'api_version'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('channels') WHERE name = 'quality_options_json'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('programs') WHERE name = 'rating'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('playback_history') WHERE name = 'watched_status'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM playback_history WHERE watched_status = 'IN_PROGRESS'"))

        migratedDb.close()
    }

    @Test
    fun migrate14And15To77_preservesLegacyCatalogFavoritesAndHistory() {
        listOf(14, 15).forEach { startVersion ->
            val name = "streamvault-$startVersion-77-populated-legacy-chain"
            migrationTestHelper.createDatabase(name, startVersion).apply {
                execSQL(
                    """
                    INSERT INTO providers (
                        id, name, type, server_url, username, password, m3u_url, epg_url,
                        is_active, max_connections, expiration_date, status, last_synced_at, created_at
                    ) VALUES (1, 'Legacy Provider', 'XTREAM_CODES', 'https://provider.invalid', 'legacy-user', 'legacy-password', '', '', 1, 1, NULL, 'ACTIVE', 123, 456)
                    """.trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO categories (
                        id, category_id, name, parent_id, type, provider_id, is_adult, is_user_protected
                    ) VALUES (10, 100, 'Legacy protected category', NULL, 'MOVIE', 1, 0, 1)
                    """.trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO channels (
                        id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                        provider_id, is_adult, is_user_protected, logical_group_id, error_count
                    ) VALUES (11, 101, 'Legacy protected channel', 'https://stream.invalid/live', 101, 0, 0, 1, 0, 1, '', 0)
                    """.trimIndent()
                )
                execSQL(
                    "INSERT INTO channel_preferences (id, channel_id, aspect_ratio, updated_at) " +
                        "VALUES (12, 11, '4:3', 789)"
                )
                execSQL(
                    """
                    INSERT INTO movies (
                        id, stream_id, name, stream_url, duration_seconds, rating, provider_id,
                        watch_progress, last_watched_at, is_adult, is_user_protected
                    ) VALUES (20, 202, 'Legacy movie', 'https://stream.invalid/movie', 5400, 7.5, 1, 222, 333, 0, 1)
                    """.trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO virtual_groups (id, name, icon_emoji, position, created_at, content_type)
                    VALUES (30, 'Legacy favorites group', '★', 2, 111, 'MOVIE')
                    """.trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO favorites (id, content_id, content_type, position, group_id, added_at)
                    VALUES (31, 20, 'MOVIE', 1, 30, 222)
                    """.trimIndent()
                )
                if (startVersion >= 15) {
                    execSQL(
                        """
                        INSERT INTO playback_history (
                            id, content_id, content_type, provider_id, title, stream_url,
                            resume_position_ms, total_duration_ms, last_watched_at, watch_count,
                            watched_status, series_id, season_number, episode_number
                        ) VALUES (40, 20, 'MOVIE', 1, 'Legacy movie', 'https://stream.invalid/movie', 222000, 5400000, 333, 2, 'IN_PROGRESS', NULL, NULL, NULL)
                        """.trimIndent()
                    )
                } else {
                    execSQL(
                        """
                        INSERT INTO playback_history (
                            id, content_id, content_type, provider_id, title, stream_url,
                            resume_position_ms, total_duration_ms, last_watched_at, watch_count,
                            series_id, season_number, episode_number
                        ) VALUES (40, 20, 'MOVIE', 1, 'Legacy movie', 'https://stream.invalid/movie', 222000, 5400000, 333, 2, NULL, NULL, NULL)
                        """.trimIndent()
                    )
                }
                execSQL(
                    """
                    INSERT INTO sync_metadata (
                        provider_id, last_live_sync, last_movie_sync, last_series_sync, last_epg_sync,
                        live_count, movie_count, series_count, epg_count, last_sync_status
                    ) VALUES (1, 11, 22, 33, 44, 1, 2, 3, 4, 'SUCCESS')
                    """.trimIndent()
                )
                close()
            }

            val migrated = migrationTestHelper.runMigrationsAndValidate(
                name,
                StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
                true,
                *StreamVaultDatabaseMigrationRegistry.all
                    .filter { migration -> migration.startVersion >= startVersion }
                    .toTypedArray()
            )

            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id = 1 AND name = 'Legacy Provider'"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM categories WHERE id = 10 AND is_user_protected = 1"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id = 11 AND is_user_protected = 1"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences WHERE channel_id = 11 AND aspect_ratio = '4:3'"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM movies WHERE id = 20 AND watch_progress = 222 AND is_user_protected = 1"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM virtual_groups WHERE id = 30 AND provider_id = 1"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 31 AND provider_id = 1 AND content_id = 20 AND group_id IS NOT NULL"))
            assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 40 AND provider_id = 1 AND watched_status = 'IN_PROGRESS'"))
            assertEquals(11, countRows(migrated, "SELECT last_live_success FROM sync_metadata WHERE provider_id = 1"))
            assertEquals(22, countRows(migrated, "SELECT last_movie_sync FROM sync_metadata WHERE provider_id = 1"))
            assertEquals(0, countRows(migrated, "SELECT last_movie_success FROM sync_metadata WHERE provider_id = 1"))
            assertEquals(33, countRows(migrated, "SELECT last_series_success FROM sync_metadata WHERE provider_id = 1"))
            assertEquals(44, countRows(migrated, "SELECT last_epg_success FROM sync_metadata WHERE provider_id = 1"))
            assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            migrated.close()
        }
    }

    @Test
    fun migrate59To60_addsDownloadSourceColumns() {
        migrationTestHelper.createDatabase("streamvault-59-60-test", 59).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-59-60-test",
            60,
            true,
            FeatureMigrationsV49To75.MIGRATION_59_60
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'source_stream_url'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'source_stream_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'container_extension'"))

        migratedDb.close()
    }

    @Test
    fun migrate57To61_upgradeChainValidatesLatestSchema() {
        migrationTestHelper.createDatabase("streamvault-57-61-test", 57).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-57-61-test",
            61,
            true,
            FeatureMigrationsV49To75.MIGRATION_57_58,
            FeatureMigrationsV49To75.MIGRATION_58_59,
            FeatureMigrationsV49To75.MIGRATION_59_60,
            FeatureMigrationsV49To75.MIGRATION_60_61
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'source_stream_url'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'source_stream_id'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'container_extension'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'supports_resume'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name = 'retry_count'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_advanced_options_json'"))

        migratedDb.close()
    }

    @Test
    fun migrate60To61_release114To115UpgradePreservesProviders() {
        migrationTestHelper.createDatabase("streamvault-release-114-115-test", 60).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers, stalker_mac_address, stalker_device_profile,
                    stalker_device_timezone, stalker_device_locale, stalker_serial_number,
                    stalker_device_id, stalker_device_id2, stalker_signature, stalker_auth_mode,
                    stalker_portal_profile, stalker_portal_fingerprint, stalker_mag_preset,
                    stalker_last_bootstrap_recipe, stalker_endpoint_preference, stalker_cookie_mode,
                    stalker_playback_backend_hint, stalker_last_playback_mode,
                    stalker_credentials_required, stalker_mac_required, stalker_uses_temp_links,
                    stalker_module_restricted, stalker_strict_fingerprint_required,
                    stalker_recipe_fallback_used, stalker_recipe_rediscovery_attempts,
                    is_active, max_connections, expiration_date, api_version,
                    allowed_output_formats_json, epg_sync_mode, xtream_fast_sync_enabled,
                    xtream_live_sync_mode, m3u_vod_classification_enabled, status,
                    last_synced_at, created_at
                ) VALUES (
                    1, 'Release 1.0.14 Provider', 'STALKER_PORTAL', 'https://portal.example.com', '', '', '', '',
                    'MAG200 stbapp', '{\"X-Test\":\"1\"}', '00:1A:79:12:34:56', 'MAG250',
                    'UTC', 'en', 'serial-1', 'device-1', 'device-2', 'signature-1', 'AUTO',
                    'MAG_BASIC', 'BASIC_MAC', 'GENERIC_SAFE', 'GENERIC_SAFE', 'AUTO', 'NONE',
                    'AUTO', NULL, 0, 1, 0,
                    0, 0, 0, 0,
                    1, 1, NULL, 'legacy-api',
                    '[]', 'UPFRONT', 1,
                    'AUTO', 0, 'ACTIVE',
                    1234, 5678
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-release-114-115-test",
            61,
            true,
            FeatureMigrationsV49To75.MIGRATION_60_61
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_advanced_options_json'"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM providers WHERE id = 1 AND name = 'Release 1.0.14 Provider' AND stalker_advanced_options_json = ''"
            )
        )

        migratedDb.close()
    }

    @Test
    fun migrate60To61_addsStalkerAdvancedOptionsJson() {
        migrationTestHelper.createDatabase("streamvault-60-61-test", 60).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-60-61-test",
            61,
            true,
            FeatureMigrationsV49To75.MIGRATION_60_61
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_advanced_options_json'"))
        migratedDb.close()
    }

    @Test
    fun migrate62To64_addsStalkerStateAndStableCompatibilityProfile() {
        migrationTestHelper.createDatabase("streamvault-62-64-test", 62).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers, stalker_mac_address, stalker_device_profile,
                    stalker_device_timezone, stalker_device_locale, stalker_serial_number,
                    stalker_device_id, stalker_device_id2, stalker_signature, stalker_advanced_options_json,
                    stalker_auth_mode, stalker_portal_profile, stalker_portal_fingerprint,
                    stalker_mag_preset, stalker_last_bootstrap_recipe, stalker_endpoint_preference,
                    stalker_cookie_mode, stalker_playback_backend_hint, stalker_last_playback_mode,
                    stalker_credentials_required, stalker_mac_required, stalker_uses_temp_links,
                    stalker_module_restricted, stalker_strict_fingerprint_required,
                    stalker_recipe_fallback_used, stalker_recipe_rediscovery_attempts,
                    is_active, max_connections, expiration_date, api_version,
                    allowed_output_formats_json, epg_sync_mode, guide_source_policy,
                    channel_logo_source_policy, xtream_fast_sync_enabled, xtream_live_sync_mode,
                    m3u_vod_classification_enabled, status, last_synced_at, created_at
                ) VALUES (
                    1, 'Migrated Stalker', 'STALKER_PORTAL', 'https://portal.invalid', '', '', '', '',
                    '', '', '00:1A:79:00:00:01', 'MAG250', 'Asia/Jerusalem', 'en', '', '', '', '', '',
                    'AUTO', 'MAG_BASIC', 'BASIC_MAC', 'GENERIC_SAFE', 'GENERIC_SAFE', 'AUTO',
                    'NONE', 'AUTO', NULL, 0, 1, 0, 0, 0, 0, 0,
                    1, 1, NULL, NULL, '[]', 'BACKGROUND', 'AUTO', 'SUPPLIER_PREFERRED',
                    0, 'AUTO', 0, 'ACTIVE', 1234, 5678
                )
                """.trimIndent()
            )
            execSQL("INSERT INTO categories (category_id, name, parent_id, type, provider_id, is_adult, is_user_protected, sync_fingerprint) VALUES (10, 'Movies', NULL, 'MOVIE', 1, 0, 0, 'cat')")
            execSQL(
                """
                INSERT INTO movies (
                    stream_id, name, stream_url, duration_seconds, rating, provider_id,
                    watch_progress, watch_count, last_watched_at, is_adult, is_user_protected,
                    sync_fingerprint, added_at, cache_state, detail_hydrated_at, remote_stale_at
                ) VALUES (99, 'Cached Movie', 'stalker://cached', 7200, 8.0, 1, 321, 2, 999, 0, 0, 'movie', 1, 'HYDRATED', 2, 0)
                """.trimIndent()
            )
            execSQL("INSERT INTO favorites (provider_id, content_id, content_type, position, group_id, group_key, added_at) VALUES (1, 99, 'MOVIE', 0, NULL, 0, 100)")
            execSQL(
                """
                INSERT INTO movie_category_hydration (
                    provider_id, category_id, last_hydrated_at, item_count, last_status,
                    last_error, last_loaded_page, last_attempted_page, last_successful_page,
                    total_pages, is_complete, page_size, retry_after_ms, failure_count,
                    retry_budget_remaining, last_page_fingerprint
                ) VALUES (1, 10, 1000, 1, 'SUCCESS', NULL, 1, 1, 1, 3, 0, 18, 0, 0, 3, 'page-one')
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-62-64-test",
            64,
            true,
            FeatureMigrationsV49To75.MIGRATION_62_63,
            FeatureMigrationsV49To75.MIGRATION_63_64
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_catalog_mode'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'stalker_index_jobs'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'stalker_portal_state'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'stalker_remote_identities'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('stalker_index_jobs') WHERE name = 'skipped_malformed_rows'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('stalker_portal_state') WHERE name = 'endpoint_health_json'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_catalog_mode = 'ON_DEMAND'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM categories WHERE provider_id = 1 AND category_id = 10"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM movies WHERE provider_id = 1 AND stream_id = 99 AND watch_progress = 321 AND watch_count = 2"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM favorites WHERE provider_id = 1 AND content_id = 99"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM movie_category_hydration WHERE provider_id = 1 AND category_id = 10 AND last_loaded_page = 1"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_requested_profile_id = 'classic.mag250.generic'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_learned_profile_id = 'classic.mag250.generic' AND stalker_profile_revision = 1"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM providers WHERE id = 1 AND stalker_profile_verification = 'VERIFIED' AND stalker_protocol_family = 'CLASSIC_MAG'"))

        migratedDb.close()
    }

    @Test
    fun migrate64To65_addsScopedTransportAndResetsLegacyStalkerToStrict() {
        migrationTestHelper.createDatabase("streamvault-64-65-test", 64).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers, stalker_mac_address, stalker_device_profile,
                    stalker_device_timezone, stalker_device_locale, stalker_serial_number,
                    stalker_device_id, stalker_device_id2, stalker_signature,
                    stalker_advanced_options_json, stalker_auth_mode, stalker_portal_profile,
                    stalker_portal_fingerprint, stalker_mag_preset, stalker_protocol_preference,
                    stalker_requested_profile_id, stalker_learned_profile_id,
                    stalker_profile_revision, stalker_profile_verification,
                    stalker_protocol_family, stalker_last_bootstrap_recipe,
                    stalker_endpoint_preference, stalker_cookie_mode,
                    stalker_playback_backend_hint, stalker_last_playback_mode,
                    stalker_credentials_required, stalker_mac_required,
                    stalker_uses_temp_links, stalker_module_restricted,
                    stalker_strict_fingerprint_required, stalker_recipe_fallback_used,
                    stalker_recipe_rediscovery_attempts, is_active, max_connections,
                    expiration_date, api_version, allowed_output_formats_json, epg_sync_mode,
                    stalker_catalog_mode, guide_source_policy, channel_logo_source_policy,
                    xtream_fast_sync_enabled, xtream_live_sync_mode,
                    m3u_vod_classification_enabled, status, last_synced_at, created_at
                ) VALUES (
                    1, 'Legacy HTTP Stalker', 'STALKER_PORTAL', 'http://portal.invalid', '', '', '', '',
                    '', '', '00:1A:79:00:00:01', 'MAG250', 'UTC', 'en', '', '', '', '',
                    '', 'AUTO', 'MAG_BASIC', 'BASIC_MAC', 'GENERIC_SAFE', 'CLASSIC_MAG',
                    'classic.mag250.generic', 'classic.mag250.generic', 1, 'VERIFIED',
                    'CLASSIC_MAG', 'GENERIC_SAFE', 'AUTO', 'NONE', 'AUTO', NULL,
                    0, 1, 0, 0, 0, 0, 0, 1, 1,
                    NULL, NULL, '[]', 'BACKGROUND', 'ON_DEMAND', 'AUTO',
                    'SUPPLIER_PREFERRED', 0, 'AUTO', 0, 'ACTIVE', 1234, 5678
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-64-65-test",
            65,
            true,
            FeatureMigrationsV49To75.MIGRATION_64_65
        )

        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_transport_mode'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_tls_spki_sha256'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'stalker_configuration_generation'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'stalker_discovery_staging'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_stalker_discovery_staging_created_at'"))
        assertEquals(
            1,
            countRows(
                migratedDb,
                """
                SELECT COUNT(*) FROM providers
                WHERE id = 1
                  AND stalker_transport_mode = 'AUTO_STRICT'
                  AND stalker_transport_origin = ''
                  AND stalker_tls_spki_sha256 = ''
                  AND stalker_transport_consent_at = 0
                  AND status = 'PARTIAL'
                  AND is_active = 0
                """.trimIndent()
            )
        )
        migratedDb.close()
    }

    @Test
    fun migrate65To66_addsProviderCatalogLayoutAndUnifiedHydration() {
        migrationTestHelper.createDatabase("streamvault-65-66-test", 65).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-65-66-test",
            66,
            true,
            FeatureMigrationsV49To75.MIGRATION_65_66
        )

        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'catalog_layout' AND dflt_value = '''SPLIT'''"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name = 'catalog_layout_detection_version' AND dflt_value = '0'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('categories') WHERE name = 'provider_order' AND dflt_value = '0'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('category_import_stage') WHERE name = 'provider_order' AND dflt_value = '0'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'vod_category_hydration'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_vod_category_hydration_provider_id'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('series') WHERE name = 'catalog_origin' AND dflt_value = '''NATIVE'''"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('series') WHERE name = 'episode_playback_template_url' AND type = 'TEXT'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'vod_catalog_entries'"
            )
        )
        assertEquals(
            1,
            countRows(
                migratedDb,
                "SELECT COUNT(*) FROM pragma_table_info('vod_category_hydration') WHERE name = 'last_successful_page'"
            )
        )
        migratedDb.close()
    }

    @Test
    fun migrate62To72_combinesStalkerAndInnerBugFixMigrations() {
        migrationTestHelper.createDatabase("streamvault-62-72-combined-test", 62).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            "streamvault-62-72-combined-test",
            72,
            true,
            FeatureMigrationsV49To75.MIGRATION_62_63,
            FeatureMigrationsV49To75.MIGRATION_63_64,
            FeatureMigrationsV49To75.MIGRATION_64_65,
            FeatureMigrationsV49To75.MIGRATION_65_66,
            FeatureMigrationsV49To75.MIGRATION_66_67,
            FeatureMigrationsV49To75.MIGRATION_67_68,
            FeatureMigrationsV49To75.MIGRATION_68_69,
            FeatureMigrationsV49To75.MIGRATION_69_70,
            FeatureMigrationsV49To75.MIGRATION_70_71,
            FeatureMigrationsV49To75.MIGRATION_71_72
        )

        listOf(
            "stalker_index_jobs",
            "stalker_portal_state",
            "stalker_remote_identities",
            "provider_deletion_cleanup",
            "plugin_provider_ownership",
            "stalker_discovery_staging",
            "vod_category_hydration",
            "vod_catalog_entries",
            "provider_config_revisions",
            "backup_restore_checkpoints",
            "provider_workflows",
            "provider_workflow_phases"
        ).forEach { table ->
            assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '$table'"))
        }
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('recording_runs') WHERE name = 'exact_alarm_armed'"))
        assertEquals(1, countRows(migratedDb, "SELECT COUNT(*) FROM pragma_table_info('epg_sources') WHERE name = 'timezone_policy'"))
        migratedDb.close()
    }

    @Test
    fun migrate72To73_backfillsTypedSnapshotsForEveryProviderTypeWithoutIdOrFkLoss() {
        val name = "streamvault-72-73-provider-snapshots"
        migrationTestHelper.createDatabase(name, 72).apply {
            insertProvider72(1, "Xtream", "XTREAM_CODES")
            insertProvider72(2, "M3U", "M3U")
            insertProvider72(3, "Stalker", "STALKER_PORTAL")
            insertProvider72(4, "Jellyfin", "JELLYFIN")
            execSQL("UPDATE providers SET server_url='https://x.test',username='alice',password='enc:v1:xtream',is_active=1 WHERE id=1")
            execSQL("UPDATE providers SET server_url='https://m.test/list.m3u',m3u_url='https://m.test/list.m3u',epg_url='https://m.test/epg.xml' WHERE id=2")
            execSQL("UPDATE providers SET server_url='https://s.test',username='bob',password='enc:v1:stalker',stalker_mac_address='00:11:22:33:44:55',stalker_configuration_generation=4 WHERE id=3")
            execSQL("UPDATE providers SET server_url='https://j.test',username='carol',password='enc:v1:jellyfin' WHERE id=4")
            insertChannel72(10, 100, "News", 1)
            insertStalkerPortalState72(3)
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            73,
            true,
            FeatureMigrationsV49To75.MIGRATION_72_73
        )

        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM provider_configs"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM provider_account_runtime"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE length(identity_key)=64"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE provider_id=3 AND configuration_generation=4 AND encrypted_config_json LIKE '%enc:v1:stalker%'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id=10 AND provider_id=1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stalker_portal_state WHERE provider_id=3 AND configuration_generation=4"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stalker_portal_state WHERE provider_id=3 AND learning_json LIKE '%\"portalFingerprint\"%' AND learning_json LIKE '%\"configurationGeneration\":4%'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate72To73_preservesProvidersWhoseNormalizedIdentitiesCollide() {
        val name = "streamvault-72-73-normalized-duplicates"
        migrationTestHelper.createDatabase(name, 72).apply {
            insertProvider72(1, "Original", "XTREAM_CODES")
            insertProvider72(2, "Equivalent legacy URL", "XTREAM_CODES")
            execSQL("UPDATE providers SET server_url='https://host/',username='alice' WHERE id=1")
            execSQL("UPDATE providers SET server_url='https://host:443',username='alice' WHERE id=2")
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            73,
            true,
            FeatureMigrationsV49To75.MIGRATION_72_73
        )

        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM providers"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM provider_configs"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(DISTINCT identity_key) FROM provider_configs"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE length(identity_key)=64"))
        migrated.close()
    }

    @Test
    fun migrate72To73_canonicalizesAliasesAndUnknownLegacyTypes() {
        val name = "streamvault-72-73-provider-aliases"
        migrationTestHelper.createDatabase(name, 72).apply {
            insertProvider72(1, "Xtream alias", "XTREAM_CODES_API")
            insertProvider72(2, "Stalker alias", "STB")
            insertProvider72(3, "Playlist alias", "PLAYLIST")
            insertProvider72(4, "Unknown playlist", "vendor_specific_playlist")
            execSQL("UPDATE providers SET server_url='https://x.test',username='alice' WHERE id=1")
            execSQL("UPDATE providers SET server_url='https://s.test',stalker_mac_address='00:11:22:33:44:55' WHERE id=2")
            execSQL("UPDATE providers SET m3u_url='https://m.test/one.m3u' WHERE id=3")
            execSQL("UPDATE providers SET m3u_url='https://m.test/two.m3u' WHERE id=4")
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            73,
            true,
            FeatureMigrationsV49To75.MIGRATION_72_73
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id=1 AND type='XTREAM_CODES'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id=2 AND type='STALKER_PORTAL'"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id IN (3,4) AND type='M3U'"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM provider_configs"))
        migrated.close()
    }

    @Test
    fun migrate72To74_rebuildsStableProvidersWithoutCatalogOrForeignKeyLoss() {
        val name = "streamvault-72-74-stable-provider-identity"
        migrationTestHelper.createDatabase(name, 72).apply {
            insertProvider72(1, "Xtream", "XTREAM_CODES")
            insertProvider72(2, "M3U", "M3U")
            insertProvider72(3, "Stalker", "STALKER_PORTAL")
            insertProvider72(4, "Jellyfin", "JELLYFIN")
            execSQL("UPDATE providers SET server_url='https://x.test',username='alice',password='enc:v1:xtream',is_active=1,guide_source_policy='EXTERNAL_ONLY',channel_logo_source_policy='EPG_PREFERRED',status='ACTIVE',last_synced_at=123,created_at=456 WHERE id=1")
            execSQL("UPDATE providers SET server_url='https://m.test/list.m3u',m3u_url='https://m.test/list.m3u',epg_url='https://m.test/epg.xml' WHERE id=2")
            execSQL("UPDATE providers SET server_url='https://s.test',username='bob',password='enc:v1:stalker',stalker_mac_address='00:11:22:33:44:55',stalker_configuration_generation=4,status='PARTIAL' WHERE id=3")
            execSQL("UPDATE providers SET server_url='https://j.test',username='carol',password='enc:v1:jellyfin' WHERE id=4")
            insertChannel72(10, 100, "News", 1)
            execSQL("INSERT INTO categories(id,category_id,name,type,provider_id,is_adult,is_user_protected,sync_fingerprint) VALUES(20,200,'Live','LIVE',1,0,0,'category-20')")
            insertStalkerPortalState72(3)
            execSQL("INSERT INTO provider_config_revisions(provider_id,revision,config_json,state,attempt_count,last_error,created_at,updated_at) VALUES(1,7,'{\"legacy\":true}','PENDING',2,NULL,700,701)")
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            74,
            true,
            FeatureMigrationsV49To75.MIGRATION_72_73,
            FeatureMigrationsV49To75.MIGRATION_73_74
        )

        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM providers"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM provider_configs"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id=1 AND is_active=1 AND status='ACTIVE' AND last_synced_at=123 AND created_at=456"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_table_info('providers') WHERE name IN ('server_url','username','password','stalker_mac_address')"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE provider_id=1 AND guide_source_policy='EXTERNAL_ONLY' AND channel_logo_source_policy='EPG_PREFERRED'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id=10 AND provider_id=1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM categories WHERE id=20 AND provider_id=1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stalker_portal_state WHERE provider_id=3 AND configuration_generation=4"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM provider_config_revisions WHERE provider_id=1 AND revision=7 AND state='PENDING' AND config_json='{\"legacy\":true}'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate62To77_preservesPopulatedProviderCatalogAndUserStateAcrossFullChain() {
        val name = "streamvault-62-77-populated-full-chain"
        migrationTestHelper.createDatabase(name, 62).apply {
            execSQL(
                """
                INSERT INTO providers (
                    id, name, type, server_url, username, password, m3u_url, epg_url,
                    http_user_agent, http_headers, stalker_mac_address, stalker_device_profile,
                    stalker_device_timezone, stalker_device_locale, stalker_serial_number,
                    stalker_device_id, stalker_device_id2, stalker_signature, stalker_advanced_options_json,
                    stalker_auth_mode, stalker_portal_profile, stalker_portal_fingerprint,
                    stalker_mag_preset, stalker_last_bootstrap_recipe, stalker_endpoint_preference,
                    stalker_cookie_mode, stalker_playback_backend_hint, stalker_last_playback_mode,
                    stalker_credentials_required, stalker_mac_required, stalker_uses_temp_links,
                    stalker_module_restricted, stalker_strict_fingerprint_required,
                    stalker_recipe_fallback_used, stalker_recipe_rediscovery_attempts,
                    is_active, max_connections, expiration_date, api_version,
                    allowed_output_formats_json, epg_sync_mode, guide_source_policy,
                    channel_logo_source_policy, xtream_fast_sync_enabled, xtream_live_sync_mode,
                    m3u_vod_classification_enabled, status, last_synced_at, created_at
                ) VALUES (
                    1, 'Legacy Stalker', 'STALKER_PORTAL', 'https://portal.invalid', '', '', '', '',
                    '', '', '00:1A:79:00:00:01', 'MAG250', 'Asia/Jerusalem', 'en', '', '', '', '', '',
                    'AUTO', 'MAG_BASIC', 'BASIC_MAC', 'GENERIC_SAFE', 'GENERIC_SAFE', 'AUTO',
                    'NONE', 'AUTO', NULL, 0, 1, 0, 0, 0, 0, 0,
                    1, 1, NULL, NULL, '[]', 'BACKGROUND', 'AUTO', 'SUPPLIER_PREFERRED',
                    0, 'AUTO', 0, 'ACTIVE', 1234, 5678
                )
                """.trimIndent()
            )
            execSQL(
                "INSERT INTO categories (id, category_id, name, parent_id, type, provider_id, is_adult, is_user_protected, sync_fingerprint) " +
                    "VALUES (10, 100, 'Protected category', NULL, 'LIVE', 1, 0, 1, 'category-v62')"
            )
            execSQL(
                """
                INSERT INTO channels (
                    id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days,
                    provider_id, is_adult, is_user_protected, logical_group_id, error_count, sync_fingerprint
                ) VALUES (11, 101, 'Protected channel', 'https://stream.invalid/live', 101, 0, 0, 1, 0, 1, '', 0, 'channel-v62')
                """.trimIndent()
            )
            execSQL(
                "INSERT INTO channel_preferences (id, channel_id, aspect_ratio, audio_video_offset_ms, updated_at) " +
                    "VALUES (12, 11, '16:9', 250, 9000)"
            )
            execSQL(
                """
                INSERT INTO movies (
                    stream_id, name, stream_url, duration_seconds, rating, provider_id,
                    watch_progress, watch_count, last_watched_at, is_adult, is_user_protected,
                    sync_fingerprint, added_at, cache_state, detail_hydrated_at, remote_stale_at
                ) VALUES (99, 'Cached Movie', 'https://stream.invalid/movie', 7200, 8.0, 1, 321, 2, 999, 0, 1, 'movie-v62', 1, 'HYDRATED', 2, 0)
                """.trimIndent()
            )
            execSQL(
                "INSERT INTO virtual_groups (id, provider_id, name, icon_emoji, position, created_at, content_type) " +
                    "VALUES (30, 1, 'Legacy group', '⭐', 4, 1000, 'MOVIE')"
            )
            execSQL(
                "INSERT INTO favorites (id, provider_id, content_id, content_type, position, group_id, group_key, added_at) " +
                    "VALUES (31, 1, 99, 'MOVIE', 2, 30, 30, 100)"
            )
            execSQL(
                """
                INSERT INTO playback_history (
                    id, content_id, content_type, provider_id, title, stream_url,
                    resume_position_ms, total_duration_ms, last_watched_at, watch_count, watched_status
                ) VALUES (40, 99, 'MOVIE', 1, 'Cached Movie', 'https://stream.invalid/movie', 321000, 7200000, 999, 2, 'IN_PROGRESS')
                """.trimIndent()
            )
            execSQL(
                "INSERT INTO search_history (id, query, content_scope, provider_id, used_at, use_count) " +
                    "VALUES (50, 'legacy search', 'MOVIES', 1, 5000, 3)"
            )
            execSQL(
                """
                INSERT INTO sync_metadata (
                    provider_id, last_live_sync, last_live_success, last_movie_sync,
                    last_series_sync, last_series_success, last_epg_sync, last_epg_success,
                    last_movie_attempt, last_movie_success, last_movie_partial, live_count,
                    movie_count, series_count, epg_count, last_sync_status, movie_sync_mode,
                    movie_warnings_count, movie_catalog_stale, live_avoid_full_until,
                    movie_avoid_full_until, series_avoid_full_until,
                    live_sequential_failures_remembered, live_healthy_sync_streak,
                    movie_parallel_failures_remembered, movie_healthy_sync_streak,
                    series_sequential_failures_remembered, series_healthy_sync_streak
                ) VALUES (
                    1, 11, 12, 22, 33, 34, 44, 45, 55, 56, 57, 1, 2, 3, 4,
                    'SUCCESS', 'FULL', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO movie_category_hydration (
                    provider_id, category_id, last_hydrated_at, item_count, last_status,
                    last_error, last_loaded_page, last_attempted_page, last_successful_page,
                    total_pages, is_complete, page_size, retry_after_ms, failure_count,
                    retry_budget_remaining, last_page_fingerprint
                ) VALUES (1, 10, 1000, 1, 'SUCCESS', NULL, 1, 1, 1, 3, 0, 18, 0, 0, 3, 'page-v62')
                """.trimIndent()
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *StreamVaultDatabaseMigrationRegistry.all
                .filter { migration -> migration.startVersion >= 62 }
                .toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id = 1 AND type = 'STALKER_PORTAL'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM categories WHERE id = 10 AND is_user_protected = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id = 11 AND is_user_protected = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences WHERE channel_id = 11 AND audio_video_offset_ms = 250"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM movies WHERE stream_id = 99 AND watch_progress = 321 AND is_user_protected = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM virtual_groups WHERE id = 30 AND name = 'Legacy group'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 31 AND group_id = 30"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 40 AND resume_position_ms = 321000"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM search_history WHERE id = 50 AND use_count = 3"))
        assertEquals(12, countRows(migrated, "SELECT last_live_success FROM sync_metadata WHERE provider_id = 1"))
        assertEquals(45, countRows(migrated, "SELECT last_epg_success FROM sync_metadata WHERE provider_id = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM movie_category_hydration WHERE provider_id = 1 AND category_id = 10 AND last_page_fingerprint = 'page-v62'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'backup_restore_jobs'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'backup_restore_items'"))
        migrated.close()
    }

    @Test
    fun migrate76To77_createsDurableBackupRestoreLedger() {
        val name = "streamvault-76-77-backup-restore-ledger"
        migrationTestHelper.createDatabase(name, 76).close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            77,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='backup_restore_jobs'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='backup_restore_items'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_list('backup_restore_items') WHERE `table`='backup_restore_jobs' AND on_delete='CASCADE'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('backup_restore_items') WHERE name='index_backup_restore_items_job_id_section_stable_reference_key' AND `unique`=1"))
        migrated.close()
    }

    @Test
    fun migrate78To87_preservesSavedImportWithoutGrantingCompletionProof() {
        val name = "streamvault-78-87-live-receipt"
        migrationTestHelper.createDatabase(name, 78).apply {
            execSQL("INSERT INTO providers (id,name,type,is_active,status,last_synced_at,created_at) " +
                "VALUES (1,'Synthetic','XTREAM_CODES',1,'UNKNOWN',0,0)")
            execSQL("""
                INSERT INTO xtream_live_onboarding_state (
                    provider_id, provider_type, content_type, phase, staged_session_id, import_strategy,
                    next_category_index, accepted_row_count, staged_flush_count, sync_profile_tier,
                    sync_profile_batch_size, sync_profile_strategy, sync_profile_low_memory,
                    sync_profile_memory_class_mb, sync_profile_available_mem_mb, last_error,
                    created_at, updated_at, completed_at
                ) VALUES (1, 'XTREAM_CODES', 'LIVE', 'STAGED', 123, 'full', 0, 7, 1,
                    'MID', 250, 'STREAM_ALL', 0, 192, 512, NULL, 100, 200, NULL)
            """.trimIndent())
            close()
        }
        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            80,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id=1 AND name='Synthetic'"))
        assertEquals(1, countRows(migrated, """
            SELECT COUNT(*) FROM xtream_live_onboarding_state WHERE provider_id=1
              AND staged_session_id=123 AND accepted_row_count=7 AND phase='STAGED'
              AND sealed_session_id IS NULL AND sealed_row_count=0
              AND sealed_configuration_generation IS NULL AND sealed_mapping_profile IS NULL
        """.trimIndent()))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()

        val current = migrationTestHelper.runMigrationsAndValidate(
            name,
            81,
            true,
            FeatureMigrationsV80To81.MIGRATION_80_81
        )
        assertEquals(1, countRows(current, "SELECT COUNT(*) FROM providers WHERE id=1 AND name='Synthetic'"))
        assertEquals(1, countRows(current, """
            SELECT COUNT(*) FROM xtream_live_onboarding_state WHERE provider_id=1
              AND staged_session_id=123 AND accepted_row_count=7 AND phase='STAGED'
              AND sealed_session_id IS NULL AND sealed_row_count=0
              AND sealed_configuration_generation IS NULL AND sealed_mapping_profile IS NULL
        """.trimIndent()))
        assertEquals(1, countRows(current, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='stalker_live_category_retries'"))
        assertEquals(0, countRows(current, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        current.close()

        val latest = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.filter { it.startVersion >= 81 }.toTypedArray()
        )
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM providers WHERE id=1 AND name='Synthetic'"))
        assertEquals(1, countRows(latest, """
            SELECT COUNT(*) FROM xtream_live_onboarding_state WHERE provider_id=1
              AND staged_session_id=123 AND accepted_row_count=7 AND phase='STAGED'
              AND sealed_session_id IS NULL AND sealed_row_count=0
              AND sealed_configuration_generation IS NULL AND sealed_mapping_profile IS NULL
        """.trimIndent()))
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='playback_quality_preferences'"))
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='stremio_addons'"))
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='stremio_playback_history'"))
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM pragma_table_info('downloads') WHERE name='request_headers_json'"))
        assertEquals(1, countRows(latest, "SELECT COUNT(*) FROM pragma_table_info('recording_runs') WHERE name='network_profile_json'"))
        assertEquals(0, countRows(latest, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        latest.close()
    }

    @Test
    fun migrate80To81_createsStalkerRetriesAndExpiresSeriesDetails() {
        val name = "streamvault-80-81-stalker-retries"
        migrationTestHelper.createDatabase(name, 80).apply {
            insertProvider78(1, "Stalker", "STALKER_PORTAL")
            insertSeries78(id = 30, seriesId = 3001, providerId = 1, name = "First Series", detailHydratedAt = 555)
            insertSeries78(id = 31, seriesId = 3002, providerId = 1, name = "Second Series", detailHydratedAt = 666)
            insertEpisode78(id = 40, episodeId = 10001, seriesId = 30, providerId = 1, title = "First S01E01")
            insertEpisode78(id = 41, episodeId = 10001, seriesId = 31, providerId = 1, title = "Second S01E01")
            assertEquals(0, countRows(this, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='stalker_live_category_retries'"))
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            81,
            true,
            FeatureMigrationsV80To81.MIGRATION_80_81
        )
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM episodes WHERE provider_id=1 AND episode_id=10001"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM series WHERE id=30 AND detail_hydrated_at=1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM series WHERE id=31 AND detail_hydrated_at=1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('stalker_live_category_retries') WHERE name='index_stalker_live_category_retries_provider_id'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_list('stalker_live_category_retries') WHERE `table`='providers' AND on_delete='CASCADE'"))
        migrated.execSQL("""
            INSERT INTO stalker_live_category_retries (
                provider_id, category_id, category_name, configuration_generation,
                attempt_count, last_attempt_at, last_error
            ) VALUES (1, 7, 'News', 3, 2, 100, 'Retryable failure')
        """.trimIndent())
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stalker_live_category_retries WHERE provider_id=1 AND category_id=7"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.setForeignKeyConstraintsEnabled(true)
        migrated.execSQL("DELETE FROM providers WHERE id=1")
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM stalker_live_category_retries"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate78To79_scopesEpisodeUniquenessToSeriesAndExpiresSeriesDetails() {
        val name = "streamvault-78-79-episode-uniqueness"
        migrationTestHelper.createDatabase(name, 78).apply {
            insertProvider78(1, "Xtream", "XTREAM_CODES")
            insertSeries78(id = 30, seriesId = 3001, providerId = 1, name = "Series With Episodes", detailHydratedAt = 555)
            insertSeries78(id = 31, seriesId = 3002, providerId = 1, name = "Stranded Series", detailHydratedAt = 666)
            insertEpisode78(id = 40, episodeId = 10001, seriesId = 30, providerId = 1, title = "S01E01")
            execSQL("INSERT INTO series (id, series_id, name, rating, last_modified, provider_id, is_adult, is_user_protected, sync_fingerprint, cache_state, detail_hydrated_at, remote_stale_at, catalog_origin) VALUES (32, 3003, 'Summary Series', 0.0, 0, 1, 0, 0, 'fp', 'SUMMARY_ONLY', 0, 0, 'NATIVE')")
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            79,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('episodes') WHERE name='index_episodes_provider_id_episode_id'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('episodes') WHERE name='index_episodes_provider_id_series_id_episode_id' AND `unique`=1"))
        migrated.insertEpisode78(id = 41, episodeId = 10001, seriesId = 31, providerId = 1, title = "S01E01")
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM episodes WHERE provider_id = 1 AND episode_id = 10001"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM series WHERE cache_state = 'DETAIL_HYDRATED' AND detail_hydrated_at = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM series WHERE id = 32 AND cache_state = 'SUMMARY_ONLY' AND detail_hydrated_at = 0"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM episodes WHERE id = 40 AND series_id = 30"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate82To83_createsPlaybackQualityPreferencesTable() {
        val name = "streamvault-82-83-playback-quality"
        migrationTestHelper.createDatabase(name, 82).close()

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            83,
            true,
            *StreamVaultDatabaseMigrationRegistry.v82To83.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='playback_quality_preferences'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('playback_quality_preferences') WHERE name='index_playback_quality_preferences_provider_id'"))
        assertEquals(9, countRows(migrated, "SELECT COUNT(*) FROM pragma_table_info('playback_quality_preferences')"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name IN ('stremio_addons','stremio_playback_history')"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migratePreMergeStremioV83To87_repairsSchemaAndPreservesUserData() {
        val name = "streamvault-premerge-stremio-v83-87"
        migrationTestHelper.createDatabase(name, 83).apply {
            execSQL("DROP INDEX `index_episodes_provider_id_series_id_episode_id`")
            execSQL(
                "CREATE UNIQUE INDEX `index_episodes_provider_id_episode_id` " +
                    "ON `episodes` (`provider_id`, `episode_id`)"
            )
            createPreReceiptXtreamOnboardingStateTable()

            insertProvider78(1, "Synthetic Xtream", "XTREAM_CODES")
            execSQL(
                """
                INSERT INTO xtream_live_onboarding_state (
                    provider_id, provider_type, content_type, phase, staged_session_id,
                    import_strategy, next_category_index, accepted_row_count, staged_flush_count,
                    sync_profile_tier, sync_profile_batch_size, sync_profile_strategy,
                    sync_profile_low_memory, sync_profile_memory_class_mb,
                    sync_profile_available_mem_mb, last_error, created_at, updated_at, completed_at
                ) VALUES (1, 'XTREAM_CODES', 'LIVE', 'STAGED', 123, 'full', 2, 7, 1,
                    'MID', 250, 'STREAM_ALL', 0, 192, 512, NULL, 100, 200, NULL)
                """.trimIndent()
            )
            insertSeries78(30, 3001, 1, "First Series", 555)
            insertSeries78(31, 3002, 1, "Second Series", 666)
            insertEpisode78(40, 10001, 30, 1, "First S01E01")

            // The pre-merge Stremio v83 schema already had these tables, unlike develop v83.
            execSQL(
                """
                CREATE TABLE `stremio_addons` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `install_url` TEXT NOT NULL,
                    `manifest_id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `version` TEXT NOT NULL,
                    `manifest_json` TEXT NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `sort_order` INTEGER NOT NULL,
                    `catalog_settings_json` TEXT NOT NULL,
                    `created_at` INTEGER NOT NULL,
                    `updated_at` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            execSQL("CREATE UNIQUE INDEX `index_stremio_addons_install_url` ON `stremio_addons` (`install_url`)")
            execSQL(
                """
                CREATE TABLE `stremio_playback_history` (
                    `content_key` TEXT NOT NULL,
                    `media_type` TEXT NOT NULL,
                    `exact_video_id` TEXT NOT NULL,
                    `parent_series_id` TEXT,
                    `title` TEXT NOT NULL,
                    `poster_url` TEXT,
                    `resume_position_ms` INTEGER NOT NULL,
                    `total_duration_ms` INTEGER NOT NULL,
                    `is_watched` INTEGER NOT NULL,
                    `last_watched_at` INTEGER NOT NULL,
                    `catalog_origin_key` TEXT NOT NULL,
                    `stream_origin_key_hint` TEXT,
                    PRIMARY KEY(`content_key`)
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO stremio_addons (
                    id, install_url, manifest_id, name, version, manifest_json, enabled,
                    sort_order, catalog_settings_json, created_at, updated_at
                ) VALUES (1, 'https://addon.example/manifest.json', 'fixture.addon', 'Fixture Add-on',
                    '1.2.3', '{}', 1, 0, '{}', 100, 200)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO stremio_playback_history (
                    content_key, media_type, exact_video_id, parent_series_id, title, poster_url,
                    resume_position_ms, total_duration_ms, is_watched, last_watched_at,
                    catalog_origin_key, stream_origin_key_hint
                ) VALUES ('movie:fixture', 'movie', 'fixture', NULL, 'Saved Movie', NULL,
                    12000, 90000, 0, 300, 'fixture.addon', NULL)
                """.trimIndent()
            )
            close()
        }

        val migrationPath = StreamVaultDatabaseMigrationRegistry.all
            .filter { it.startVersion >= 83 }
        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *migrationPath.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id=1 AND name='Synthetic Xtream'"))
        assertEquals(1, countRows(migrated, """
            SELECT COUNT(*) FROM xtream_live_onboarding_state
            WHERE provider_id=1 AND staged_session_id=123 AND next_category_index=2
              AND accepted_row_count=7 AND sealed_session_id IS NULL AND sealed_row_count=0
              AND sealed_configuration_generation IS NULL AND sealed_mapping_profile IS NULL
        """.trimIndent()))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('episodes') WHERE name='index_episodes_provider_id_episode_id'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_index_list('episodes') WHERE name='index_episodes_provider_id_series_id_episode_id' AND `unique`=1"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM series WHERE provider_id=1 AND detail_hydrated_at=1"))
        migrated.insertEpisode78(41, 10001, 31, 1, "Second S01E01")
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM episodes WHERE provider_id=1 AND episode_id=10001"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stremio_addons WHERE id=1 AND name='Fixture Add-on' AND enabled=1 AND manifest_refreshed_at=0"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM stremio_playback_history WHERE content_key='movie:fixture' AND resume_position_ms=12000"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_table_info('recording_runs') WHERE name='network_profile_json'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='playback_quality_preferences'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    private fun SupportSQLiteDatabase.insertProvider78(id: Long, name: String, type: String) {
        execSQL(
            "INSERT INTO providers (id,name,type,is_active,status,last_synced_at,created_at) VALUES (?,?,?,1,'UNKNOWN',0,0)",
            arrayOf<Any?>(id, name, type)
        )
    }

    /** Rebuilds the empty current-schema table as the pre-merge v83 shape. */
    private fun SupportSQLiteDatabase.createPreReceiptXtreamOnboardingStateTable() {
        execSQL("DROP TABLE `xtream_live_onboarding_state`")
        execSQL(
            """
            CREATE TABLE `xtream_live_onboarding_state` (
                `provider_id` INTEGER NOT NULL,
                `provider_type` TEXT NOT NULL,
                `content_type` TEXT NOT NULL,
                `phase` TEXT NOT NULL,
                `staged_session_id` INTEGER,
                `import_strategy` TEXT,
                `next_category_index` INTEGER NOT NULL,
                `accepted_row_count` INTEGER NOT NULL,
                `staged_flush_count` INTEGER NOT NULL,
                `sync_profile_tier` TEXT,
                `sync_profile_batch_size` INTEGER NOT NULL,
                `sync_profile_strategy` TEXT,
                `sync_profile_low_memory` INTEGER NOT NULL,
                `sync_profile_memory_class_mb` INTEGER NOT NULL,
                `sync_profile_available_mem_mb` INTEGER NOT NULL,
                `last_error` TEXT,
                `created_at` INTEGER NOT NULL,
                `updated_at` INTEGER NOT NULL,
                `completed_at` INTEGER,
                PRIMARY KEY(`provider_id`),
                FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        execSQL(
            "CREATE INDEX `index_xtream_live_onboarding_state_provider_id` " +
                "ON `xtream_live_onboarding_state` (`provider_id`)"
        )
        execSQL(
            "CREATE INDEX `index_xtream_live_onboarding_state_phase` " +
                "ON `xtream_live_onboarding_state` (`phase`)"
        )
        execSQL(
            "CREATE INDEX `index_xtream_live_onboarding_state_updated_at` " +
                "ON `xtream_live_onboarding_state` (`updated_at`)"
        )
        execSQL(
            "CREATE INDEX `index_xtream_live_onboarding_state_staged_session_id` " +
                "ON `xtream_live_onboarding_state` (`staged_session_id`)"
        )
    }

    private fun SupportSQLiteDatabase.insertSeries78(
        id: Long,
        seriesId: Long,
        providerId: Long,
        name: String,
        detailHydratedAt: Long
    ) {
        execSQL(
            """
            INSERT INTO series (
                id, series_id, provider_series_id, name, poster_url, backdrop_url, category_id,
                category_name, plot, cast, director, genre, release_date, rating, tmdb_id,
                youtube_trailer, episode_run_time, last_modified, provider_id, is_adult,
                is_user_protected, sync_fingerprint, cache_state, detail_hydrated_at,
                remote_stale_at, catalog_origin, episode_playback_template_url
            ) VALUES (
                ?,?,NULL,?,NULL,NULL,7,'Series',NULL,NULL,NULL,NULL,NULL,0.0,NULL,
                NULL,NULL,0,?,0,0,'series-fp','DETAIL_HYDRATED',?,0,'NATIVE',NULL
            )
            """.trimIndent(),
            arrayOf<Any?>(id, seriesId, name, providerId, detailHydratedAt)
        )
    }

    private fun SupportSQLiteDatabase.insertEpisode78(
        id: Long,
        episodeId: Long,
        seriesId: Long,
        providerId: Long,
        title: String
    ) {
        execSQL(
            """
            INSERT INTO episodes (
                id, episode_id, title, episode_number, season_number, stream_url,
                container_extension, cover_url, plot, duration, duration_seconds, rating,
                release_date, series_id, provider_id, watch_progress, last_watched_at,
                is_adult, is_user_protected
            ) VALUES (?,?,?,1,1,'https://stream.test/episode',NULL,NULL,NULL,NULL,0,0.0,NULL,?,?,0,0,0,0)
            """.trimIndent(),
            arrayOf<Any?>(id, episodeId, title, seriesId, providerId)
        )
    }

    private fun SupportSQLiteDatabase.insertProvider72(id: Long, name: String, type: String) {
        execSQL(
            """
            INSERT INTO providers (
                id,name,type,server_url,username,password,m3u_url,epg_url,http_user_agent,http_headers,
                stalker_mac_address,stalker_device_profile,stalker_device_timezone,stalker_device_locale,
                stalker_serial_number,stalker_device_id,stalker_device_id2,stalker_signature,
                stalker_advanced_options_json,stalker_auth_mode,stalker_portal_profile,
                stalker_portal_fingerprint,stalker_mag_preset,stalker_protocol_preference,
                stalker_transport_mode,stalker_transport_origin,stalker_tls_spki_sha256,
                stalker_transport_consent_at,stalker_configuration_generation,stalker_discovery_summary,
                stalker_capabilities_json,stalker_requested_profile_id,stalker_learned_profile_id,
                stalker_profile_revision,stalker_profile_verification,stalker_protocol_family,
                stalker_last_bootstrap_recipe,stalker_endpoint_preference,stalker_cookie_mode,
                stalker_playback_backend_hint,stalker_last_playback_mode,stalker_credentials_required,
                stalker_mac_required,stalker_uses_temp_links,stalker_module_restricted,
                stalker_strict_fingerprint_required,stalker_recipe_fallback_used,
                stalker_recipe_rediscovery_attempts,is_active,max_connections,expiration_date,api_version,
                allowed_output_formats_json,epg_sync_mode,stalker_catalog_mode,guide_source_policy,
                channel_logo_source_policy,xtream_fast_sync_enabled,xtream_live_sync_mode,
                m3u_vod_classification_enabled,catalog_layout,catalog_layout_detection_version,status,
                last_synced_at,created_at
            ) VALUES (
                ?,?,?,?,?,'','','','','',?,'','','','','','','','','AUTO','MAG_BASIC','BASIC_MAC',
                'GENERIC_SAFE','AUTO','AUTO_STRICT','','',0,0,'','','auto','',0,'UNVERIFIED',
                'CLASSIC_MAG','GENERIC_SAFE','AUTO','NONE','AUTO',NULL,0,1,0,0,0,0,0,0,1,NULL,NULL,
                '[]','BACKGROUND','ON_DEMAND','AUTO','SUPPLIER_PREFERRED',1,'AUTO',0,'SPLIT',0,
                'UNKNOWN',0,0
            )
            """.trimIndent(),
            arrayOf<Any?>(id, name, type, "seed://$id", "seed-$id", "seed-mac-$id")
        )
    }

    private fun SupportSQLiteDatabase.insertChannel72(
        id: Long,
        streamId: Long,
        name: String,
        providerId: Long
    ) {
        execSQL(
            """
            INSERT INTO channels (
                id,stream_id,name,stream_url,number,catch_up_supported,catch_up_days,provider_id,
                is_adult,is_user_protected,logical_group_id,error_count,sync_fingerprint
            ) VALUES (?,?,?,'https://stream.test/live',0,0,0,?,0,0,'',0,'channel-test')
            """.trimIndent(),
            arrayOf<Any?>(id, streamId, name, providerId)
        )
    }

    private fun SupportSQLiteDatabase.insertStalkerPortalState72(providerId: Long) {
        execSQL(
            """
            INSERT INTO stalker_portal_state (
                provider_id,working_endpoint,safe_metadata_concurrency,stress_cooldown_until,
                endpoint_health_json,endpoint_failed_until,validated_at,schema_version
            ) VALUES (?,'https://s.test/load.php',1,0,'{}',0,100,1)
            """.trimIndent(),
            arrayOf(providerId)
        )
    }

    /**
     * Oldest supported origin (v1, the first exported schema) with a populated catalog and user
     * state, through the full production chain to the current version (upgrade-safety check).
     */
    @Test
    fun migrate1ToCurrent_populatedOldestOriginKeepsUserStateAndGetsStableKeys() {
        val name = "streamvault-1-current-populated-oldest-origin"
        migrationTestHelper.createDatabase(name, 1).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, server_url, username, password, m3u_url, epg_url, " +
                    "is_active, max_connections, expiration_date, status, last_synced_at, created_at) VALUES " +
                    "(1, 'Oldest Provider', 'XTREAM_CODES', 'https://provider.invalid', 'oldest-user', 'oldest-pass', " +
                    "'', '', 1, 1, NULL, 'ACTIVE', 10, 20)"
            )
            execSQL(
                "INSERT INTO categories (id, category_id, name, parent_id, type, provider_id) " +
                    "VALUES (10, 100, 'Oldest News', NULL, 'LIVE', 1)"
            )
            execSQL(
                "INSERT INTO channels (id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days, " +
                    "provider_id, category_id) VALUES (11, 101, 'Oldest Channel', 'https://stream.invalid/live/101.ts', " +
                    "101, 0, 0, 1, 100)"
            )
            execSQL(
                "INSERT INTO movies (id, stream_id, name, stream_url, duration_seconds, rating, provider_id, " +
                    "watch_progress, last_watched_at) VALUES (20, 202, 'Oldest Movie', " +
                    "'https://stream.invalid/movie/202.mp4', 5400, 7.5, 1, 1234, 999)"
            )
            execSQL(
                "INSERT INTO series (id, series_id, name, rating, last_modified, provider_id) " +
                    "VALUES (25, 250, 'Oldest Series', 7.0, 1, 1)"
            )
            execSQL(
                "INSERT INTO episodes (id, episode_id, title, episode_number, season_number, stream_url, " +
                    "duration_seconds, rating, series_id, provider_id, watch_progress, last_watched_at) VALUES " +
                    "(26, 260, 'Oldest Episode', 1, 1, 'https://stream.invalid/series/260.mkv', 1800, 0.0, 25, 1, 0, 0)"
            )
            execSQL(
                "INSERT INTO virtual_groups (id, name, icon_emoji, position, created_at) " +
                    "VALUES (30, 'Oldest Group', NULL, 1, 100)"
            )
            execSQL(
                "INSERT INTO favorites (id, content_id, content_type, position, group_id, added_at) VALUES " +
                    "(31, 20, 'MOVIE', 1, NULL, 100), (32, 11, 'LIVE', 2, NULL, 101), " +
                    "(33, 11, 'LIVE', 0, 30, 102), (34, 25, 'SERIES', 3, NULL, 103)"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        // Early rebuilds (v8 -> v9) renumber catalog rows, so user rows are checked by provider key.
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM providers WHERE id = 1 AND name = 'Oldest Provider' AND type = 'XTREAM_CODES'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE provider_id = 1 AND type = 'XTREAM_CODES'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE stream_id = 101 AND provider_id = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM movies WHERE stream_id = 202 AND provider_id = 1"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM series WHERE series_id = 250 AND provider_id = 1"))
        assertEquals(
            1,
            countRows(
                migrated,
                "SELECT COUNT(*) FROM episodes e JOIN series s ON s.id = e.series_id " +
                    "WHERE e.episode_id = 260 AND s.series_id = 250"
            )
        )
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM virtual_groups WHERE name = 'Oldest Group' AND provider_id = 1"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE provider_id = 1"))
        assertEquals(
            1,
            countRows(
                migrated,
                "SELECT COUNT(*) FROM favorites f JOIN movies m ON m.id = f.content_id WHERE f.content_type = 'MOVIE' " +
                    "AND m.stream_id = 202 AND f.remote_content_id = '202' AND f.match_title = 'Oldest Movie'"
            )
        )
        assertEquals(
            2,
            countRows(
                migrated,
                "SELECT COUNT(*) FROM favorites f JOIN channels c ON c.id = f.content_id WHERE f.content_type = 'LIVE' " +
                    "AND c.stream_id = 101 AND f.remote_content_id = '101'"
            )
        )
        assertEquals(
            1,
            countRows(
                migrated,
                "SELECT COUNT(*) FROM favorites f JOIN virtual_groups g ON g.id = f.group_id " +
                    "WHERE f.content_type = 'LIVE' AND g.name = 'Oldest Group' AND f.group_key = g.id"
            )
        )
        assertEquals(
            1,
            countRows(
                migrated,
                "SELECT COUNT(*) FROM favorites f JOIN series s ON s.id = f.content_id WHERE f.content_type = 'SERIES' " +
                    "AND s.series_id = 250 AND f.remote_content_id = '250'"
            )
        )
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE catalog_missing_since IS NOT NULL"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        // FTS indexes were rebuilt for the renumbered rows.
        assertEquals(
            101L,
            firstLong(
                migrated,
                "SELECT stream_id FROM channels WHERE id IN (SELECT docid FROM channels_fts WHERE channels_fts MATCH 'oldest*')"
            )
        )
        migrated.close()
    }

    /** A populated 1.2.6 database (v93) through 93 -> 94 -> 95 -> 96, as installed users upgrade. */
    @Test
    fun migrate93ToCurrent_release126UpgradePreservesUserStateAndKeysIt() {
        val name = "streamvault-93-current-release-126"
        migrationTestHelper.createDatabase(name, 93).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                    "(1, 'Release Xtream', 'XTREAM_CODES', 1, 'ACTIVE', 100, 1), " +
                    "(2, 'Release Playlist', 'M3U', 0, 'ACTIVE', 100, 1)"
            )
            execSQL(
                "INSERT INTO channels (id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days, " +
                    "provider_id, is_adult, is_user_protected, logical_group_id, error_count, sync_fingerprint, " +
                    "catch_up_correction_seconds) VALUES " +
                    "(11, 101, 'Release Sport', 'http://h/live/101.ts', 1, 0, 0, 1, 0, 1, '', 0, 'fp', 0), " +
                    "(12, 987654321, 'Playlist News', 'http://p/news.ts?token=abc', 2, 0, 0, 2, 0, 0, '', 0, 'fp', 0)"
            )
            execSQL(
                "INSERT INTO movies (id, stream_id, name, stream_url, duration_seconds, rating, provider_id, " +
                    "watch_progress, watch_count, last_watched_at, is_adult, is_user_protected, sync_fingerprint, " +
                    "added_at, cache_state, detail_hydrated_at, remote_stale_at) VALUES " +
                    "(20, 202, 'Release Movie', 'http://h/movie/202.mp4', 7200, 8.0, 1, 321000, 2, 999, 0, 0, 'fp', 1, 'DETAIL_HYDRATED', 0, 0)"
            )
            execSQL(
                "INSERT INTO virtual_groups (id, provider_id, name, icon_emoji, position, created_at, content_type, identity_key) " +
                    "VALUES (30, 1, 'Release Group', NULL, 0, 1, 'LIVE', 'group-release')"
            )
            execSQL(
                "INSERT INTO favorites VALUES " +
                    "(31, 1, 11, 'LIVE', 0, NULL, 0, 1), (32, 1, 11, 'LIVE', 4, 30, 30, 2), " +
                    "(33, 1, 20, 'MOVIE', 0, NULL, 0, 3), (34, 1, 99999, 'LIVE', 1, NULL, 0, 4), " +
                    "(35, 2, 12, 'LIVE', 0, NULL, 0, 5)"
            )
            execSQL(
                "INSERT INTO playback_history VALUES " +
                    "(41, 20, 'MOVIE', 1, 'Release Movie', NULL, 'http://h/movie/202.mp4', 321000, 7200000, 999, 2, 'IN_PROGRESS', NULL, NULL, NULL), " +
                    "(42, 12, 'LIVE', 2, 'Playlist News', NULL, 'http://p/news.ts?token=abc', 0, 0, 998, 1, 'IN_PROGRESS', NULL, NULL, NULL)"
            )
            execSQL("INSERT INTO channel_preferences VALUES (51, 11, '4:3', 250, 77), (52, 12, '16:9', NULL, 78)")
            execSQL(
                "INSERT INTO epg_sources (id, name, url, enabled, last_refresh_at, last_success_at, priority, " +
                    "created_at, updated_at, timezone_policy) VALUES " +
                    "(61, 'Playlist EPG 1', 'http://p/epg.xml', 1, 0, 0, 0, 1, 1, 'UTC'), " +
                    "(62, 'My Guide', 'http://u/epg.xml', 1, 0, 0, 0, 1, 1, 'REQUIRE_OFFSET')"
            )
            listOf(1, 2).forEach { providerId ->
                execSQL(
                    "INSERT INTO sync_metadata (provider_id, last_live_sync, last_live_success, last_movie_sync, " +
                        "last_series_sync, last_series_success, last_epg_sync, last_epg_success, last_movie_attempt, " +
                        "last_movie_success, last_movie_partial, live_count, movie_count, series_count, epg_count, " +
                        "last_sync_status, movie_sync_mode, movie_warnings_count, movie_catalog_stale, " +
                        "live_avoid_full_until, movie_avoid_full_until, series_avoid_full_until, " +
                        "live_sequential_failures_remembered, live_healthy_sync_streak, " +
                        "movie_parallel_failures_remembered, movie_healthy_sync_streak, " +
                        "series_sequential_failures_remembered, series_healthy_sync_streak) VALUES " +
                        "($providerId, 11, 12, 22, 33, 34, 44, 45, 55, 56, 57, 1, 1, 0, 4, " +
                        "'SUCCESS', 'FULL', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)"
                )
            }
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.filter { it.startVersion >= 93 }.toTypedArray()
        )

        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM providers"))
        assertEquals(5, countRows(migrated, "SELECT COUNT(*) FROM favorites"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE content_id = 11 AND remote_content_id = '101' AND match_title = 'Release Sport'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 32 AND group_id = 30 AND group_key = 30 AND position = 4"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 33 AND remote_content_id = '202' AND match_url = 'http://h/movie/202.mp4'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 34 AND remote_content_id IS NULL"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE id = 35 AND remote_content_id = '987654321'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM favorites WHERE catalog_missing_since IS NOT NULL"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 41 AND resume_position_ms = 321000 AND remote_content_id = '202'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 42 AND remote_content_id = '987654321'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences WHERE id = 51 AND provider_id = 1 AND channel_id = 11 AND aspect_ratio = '4:3' AND audio_video_offset_ms = 250 AND remote_content_id = '101'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channel_preferences WHERE id = 52 AND provider_id = 2 AND remote_content_id = '987654321'"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM sync_metadata WHERE m3u_identity_version = 1 AND last_live_success = 12"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM movies WHERE id = 20 AND watch_progress = 321000"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM epg_sources WHERE id = 61 AND origin = 'PLAYLIST'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM epg_sources WHERE id = 62 AND origin = 'USER'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    /**
     * 1.2.7 and 1.2.8 (v97) on a real device's SQLite: one filled row in every table keeps every value, and history
     * and configuration rows are converted.
     */
    @Test
    fun migrate97ToCurrent_release128UpgradeKeepsEveryTableAndConvertsLegacyRows() {
        val name = "streamvault-97-current-release-128"
        fun columns(db: SupportSQLiteDatabase, table: String): List<Pair<String, String>> =
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(1) to cursor.getString(2)) }
            }
        fun rowWithOnes(db: SupportSQLiteDatabase, table: String, columns: List<Pair<String, String>>): List<String?> =
            db.query("SELECT ${columns.joinToString { "`${it.first}`" }} FROM `$table` WHERE rowid = 1").use { cursor ->
                assertTrue(table, cursor.moveToFirst())
                List(cursor.columnCount, cursor::getString)
            }

        val before = LinkedHashMap<String, Pair<List<Pair<String, String>>, List<String?>>>()
        migrationTestHelper.createDatabase(name, 97).apply {
            val tables = query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }.filterNot { it.contains("_fts") || it.startsWith("sqlite_") || it in setOf("room_master_table", "android_metadata") }
            tables.forEach { table ->
                val columns = columns(this, table)
                // The value 1 everywhere also satisfies every foreign key.
                execSQL(
                    "INSERT INTO `$table` (${columns.joinToString { "`${it.first}`" }}) VALUES " +
                        columns.joinToString(prefix = "(", postfix = ")") { (_, type) -> if (type == "TEXT") "'1'" else "1" }
                )
                before[table] = columns to rowWithOnes(this, table, columns)
            }
            execSQL("INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES (2, 'X', 'XTREAM_CODES', 0, 'ACTIVE', 1, 1)")
            execSQL(
                "INSERT INTO provider_configs VALUES (2, 'XTREAM_CODES', 1, 7, 'key-2', " +
                    "'{\"password\":\"enc:a/b\",\"epgSyncMode\":\"SKIP\"}', 'AUTO', 'SUPPLIER_PREFERRED', 1)"
            )
            execSQL(
                "INSERT INTO playback_history (id, content_id, content_type, provider_id, title, stream_url, " +
                    "resume_position_ms, total_duration_ms, last_watched_at, watch_count, watched_status) VALUES " +
                    "(12, 26, 'SERIES_EPISODE', 2, 'E', '', 2, 9, 100, 1, 'IN_PROGRESS'), " +
                    "(13, 26, 'EPISODE', 2, 'E', '', 3, 9, 200, 1, 'IN_PROGRESS'), " +
                    "(14, 26, 'MOVIE', 2, 'M', '', 4, 9, 50, 1, 'IN_PROGRESS')"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            StreamVaultDatabaseMigrationRegistry.CURRENT_VERSION,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.filter { it.startVersion >= 97 }.toTypedArray()
        )

        assertTrue(before.size > 50)
        before.forEach { (table, saved) -> assertEquals(table, saved.second, rowWithOnes(migrated, table, saved.first)) }
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 13 AND content_type = 'SERIES_EPISODE' AND resume_position_ms = 3"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 12"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM playback_history WHERE id = 14 AND content_type = 'MOVIE'"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE provider_id = 2 AND guide_source_policy = 'EXTERNAL_ONLY' AND configuration_generation = 7 AND encrypted_config_json LIKE '%BACKGROUND%'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate95To96_addsEpgSourceOriginAndBackfillsLegacyPlaylistNames() {
        val name = "streamvault-95-96-epg-source-origin"
        migrationTestHelper.createDatabase(name, 95).apply {
            execSQL(
                "INSERT INTO epg_sources (id, name, url, enabled, last_refresh_at, last_success_at, priority, " +
                    "created_at, updated_at, timezone_policy) VALUES " +
                    "(1, 'Playlist EPG 1', 'http://p/1.xml', 1, 0, 0, 0, 1, 1, 'UTC'), " +
                    "(2, 'Playlist EPG 12', 'http://p/12.xml', 1, 0, 0, 0, 1, 1, 'UTC'), " +
                    "(3, 'Sports guide', 'http://u/sports.xml', 1, 0, 0, 0, 1, 1, 'REQUIRE_OFFSET'), " +
                    "(4, 'playlist epg 2', 'http://u/lower.xml', 1, 0, 0, 0, 1, 1, 'REQUIRE_OFFSET')"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            96,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM epg_sources WHERE origin = 'PLAYLIST' AND id IN (1, 2)"))
        assertEquals(2, countRows(migrated, "SELECT COUNT(*) FROM epg_sources WHERE origin = 'USER' AND id IN (3, 4)"))
        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM epg_sources"))
        migrated.close()
    }

    @Test
    fun migrate99To100_addsDownloadSeriesNameFromTheCatalog() {
        val name = "streamvault-99-100-download-series-name"
        migrationTestHelper.createDatabase(name, 99).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                    "(1, 'Xtream', 'XTREAM_CODES', 1, 'ACTIVE', 100, 1)"
            )
            execSQL(
                "INSERT INTO series (id, series_id, name, rating, last_modified, provider_id, is_adult, " +
                    "is_user_protected, sync_fingerprint, cache_state, detail_hydrated_at, remote_stale_at, " +
                    "catalog_origin) VALUES (20, 200, 'Harbour Lights', 0, 0, 1, 0, 0, 'fp', 'SUMMARY_ONLY', 0, 0, 'PROVIDER')"
            )
            // Ids: a catalog episode, an add-on episode with a colliding series id, an episode whose
            // series is gone, and a movie.
            listOf(
                "('episode', 1, 'SERIES_EPISODE', 'PROVIDER', 20)",
                "('addon', 1, 'SERIES_EPISODE', 'DIRECT_URL', 20)",
                "('orphan', 1, 'SERIES_EPISODE', 'PROVIDER', 999)",
                "('movie', 1, 'MOVIE', 'PROVIDER', NULL)"
            ).forEach { values ->
                val (id, providerId, contentType, sourceType, seriesId) =
                    values.removeSurrounding("(", ")").split(", ")
                execSQL(
                    "INSERT INTO downloads (id, provider_id, content_type, content_id, content_name, stream_url, " +
                        "source_type, status, bytes_written, supports_resume, retry_count, created_at, owner_epoch, " +
                        "series_id) VALUES ($id, $providerId, $contentType, 1, 'Pilot', 'http://h/1.mp4', " +
                        "$sourceType, 'COMPLETED', 0, 0, 0, 1, 0, $seriesId)"
                )
            }
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            100,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(4, countRows(migrated, "SELECT COUNT(*) FROM downloads"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM downloads WHERE id = 'episode' AND series_name = 'Harbour Lights'"))
        assertEquals(3, countRows(migrated, "SELECT COUNT(*) FROM downloads WHERE series_name IS NULL"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate100To101_addsEpgShiftMinutesToChannelsAndImportStage() {
        val name = "streamvault-100-101-epg-shift"
        migrationTestHelper.createDatabase(name, 100).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                    "(1, 'M3U', 'M3U', 1, 'ACTIVE', 100, 1)"
            )
            execSQL(
                "INSERT INTO channels (id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days, " +
                    "logical_group_id, error_count, provider_id, is_adult, is_user_protected, sync_fingerprint, catch_up_correction_seconds) " +
                    "VALUES (1, 7, 'Eurosport +1', 'http://h/7.ts', 7, 0, 0, '', 0, 1, 0, 0, 'fp', 0)"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            101,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id = 1 AND epg_shift_minutes = 0"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM pragma_table_info('channel_import_stage') WHERE name = 'epg_shift_minutes'"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate101To102_createsCategoryMembershipTables() {
        val name = "streamvault-101-102-category-memberships"
        migrationTestHelper.createDatabase(name, 101).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                    "(1, 'M3U', 'M3U', 1, 'ACTIVE', 100, 1)"
            )
            execSQL(
                "INSERT INTO channels (id, stream_id, name, stream_url, number, catch_up_supported, catch_up_days, " +
                    "logical_group_id, error_count, provider_id, is_adult, is_user_protected, sync_fingerprint, catch_up_correction_seconds, epg_shift_minutes) " +
                    "VALUES (1, 7, 'Eurosport', 'http://h/7.ts', 7, 0, 0, '', 0, 1, 0, 0, 'fp', 0, 0)"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            102,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM channels WHERE id = 1"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM channel_category_memberships"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM channel_category_import_stage"))
        // The cascade only runs with foreign keys on; the helper's connection leaves them off.
        migrated.execSQL("PRAGMA foreign_keys = ON")
        migrated.execSQL("INSERT INTO channel_category_memberships (channel_id, provider_id, category_id) VALUES (1, 1, 9)")
        migrated.execSQL("DELETE FROM channels WHERE id = 1")
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM channel_category_memberships"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate102To103_addsCombinedSourceOptionsAndKeepsExistingProfilesMerging() {
        val name = "streamvault-102-103-combined-source-options"
        migrationTestHelper.createDatabase(name, 102).apply {
            execSQL(
                "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                    "(1, 'Xtream', 'XTREAM_CODES', 1, 'ACTIVE', 100, 1)"
            )
            execSQL(
                "INSERT INTO combined_m3u_profiles (id, identity_key, name, enabled, created_at, updated_at) VALUES " +
                    "(1, 'profile-1', 'Mix', 1, 1, 1)"
            )
            execSQL(
                "INSERT INTO combined_m3u_profile_members (id, profile_id, provider_id, priority, enabled) VALUES " +
                    "(1, 1, 1, 0, 1)"
            )
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            103,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM combined_m3u_profiles WHERE id = 1 AND merge_live_categories = 1 AND include_movies = 0 AND include_series = 0"))
        assertEquals(1, countRows(migrated, "SELECT COUNT(*) FROM combined_m3u_profile_members WHERE profile_id = 1"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    @Test
    fun migrate103To104_retiresEpgSkipForXtreamAndStalkerAndLeavesM3uUntouched() {
        val name = "streamvault-103-104-retire-epg-skip"
        fun xtream(mode: String, policy: String) =
            "{\"serverUrl\":\"http://x.test\",\"username\":\"u\",\"password\":\"enc\",\"epgSyncMode\":\"$mode\"," +
                "\"guideSourcePolicy\":\"$policy\",\"schemaVersion\":1,\"type\":\"XTREAM_CODES\"}"
        fun stalker(mode: String, policy: String) =
            "{\"portalUrl\":\"http://x.test\",\"macAddress\":\"00:1A:79:00:00:01\",\"epgSyncMode\":\"$mode\"," +
                "\"guideSourcePolicy\":\"$policy\",\"schemaVersion\":1,\"type\":\"STALKER_PORTAL\"}"
        fun m3u(mode: String, policy: String) =
            "{\"url\":\"http://x.test/list.m3u\",\"epgSyncMode\":\"$mode\"," +
                "\"guideSourcePolicy\":\"$policy\",\"schemaVersion\":1,\"type\":\"M3U\"}"
        val configs = listOf(
            Triple(1, xtream("SKIP", "AUTO"), "AUTO"),
            Triple(2, xtream("SKIP", "PROVIDER_ONLY"), "PROVIDER_ONLY"),
            Triple(3, xtream("SKIP", "EXTERNAL_ONLY"), "EXTERNAL_ONLY"),
            Triple(4, xtream("SKIP", "DISABLED"), "DISABLED"),
            Triple(5, xtream("UPFRONT", "PROVIDER_ONLY"), "PROVIDER_ONLY"),
            Triple(6, "{\"serverUrl\":\"http://x.test\",\"username\":\"u\",\"password\":\"enc\",\"epgSyncMode\":\"SKIP\",\"schemaVersion\":1}", "AUTO"),
            Triple(7, stalker("SKIP", "AUTO"), "AUTO"),
            Triple(8, m3u("SKIP", "AUTO"), "AUTO"),
            Triple(9, m3u("SKIP", "DISABLED"), "DISABLED")
        )
        val types = mapOf(7 to "STALKER_PORTAL", 8 to "M3U", 9 to "M3U")
        migrationTestHelper.createDatabase(name, 103).apply {
            configs.forEach { (id, json, policy) ->
                execSQL(
                    "INSERT INTO providers (id, name, type, is_active, status, last_synced_at, created_at) VALUES " +
                        "($id, 'P$id', '${types[id] ?: "XTREAM_CODES"}', 1, 'ACTIVE', 100, 1)"
                )
                execSQL(
                    "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                        "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) VALUES " +
                        "($id, '${types[id] ?: "XTREAM_CODES"}', 1, 7, 'key-$id', ?, '$policy', 'SUPPLIER_PREFERRED', 1234)",
                    arrayOf<Any?>(json)
                )
            }
            close()
        }

        val migrated = migrationTestHelper.runMigrationsAndValidate(
            name,
            104,
            true,
            *StreamVaultDatabaseMigrationRegistry.all.toTypedArray()
        )

        fun policy(id: Int) = migrated.query("SELECT guide_source_policy FROM provider_configs WHERE provider_id = $id").use {
            it.moveToFirst(); it.getString(0)
        }
        fun json(id: Int) = migrated.query("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = $id").use {
            it.moveToFirst(); it.getString(0)
        }
        assertEquals("EXTERNAL_ONLY", policy(1))
        assertEquals("DISABLED", policy(2))
        assertEquals("EXTERNAL_ONLY", policy(3))
        assertEquals("DISABLED", policy(4))
        assertEquals("PROVIDER_ONLY", policy(5))
        assertEquals("EXTERNAL_ONLY", policy(6))
        assertEquals("EXTERNAL_ONLY", policy(7))
        assertEquals("AUTO", policy(8))
        assertEquals("DISABLED", policy(9))
        assertEquals(configs[7].second, json(8))
        assertEquals(configs[8].second, json(9))
        listOf(1, 2, 3, 4, 6, 7).forEach { id ->
            assertTrue(json(id).contains("\"epgSyncMode\":\"BACKGROUND\""))
            assertFalse(json(id).contains("SKIP"))
        }
        assertEquals(configs[4].second, json(5))
        assertEquals(9, countRows(migrated, "SELECT COUNT(*) FROM provider_configs WHERE configuration_generation = 7 AND updated_at = 1234"))
        assertEquals(0, countRows(migrated, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
        migrated.close()
    }

    private fun countRows(db: SupportSQLiteDatabase, sql: String): Int {
        val normalizedSql = sql.trim().replace(Regex("\\s+"), " ")
        tableValuedPragmaQuery(normalizedSql, "table_info")?.let { (table, whereClause) ->
            return countPragmaRows(db, "table_info", table, whereClause)
        }
        tableValuedPragmaQuery(normalizedSql, "foreign_key_list")?.let { (table, whereClause) ->
            return countPragmaRows(db, "foreign_key_list", table, whereClause)
        }
        tableValuedPragmaQuery(normalizedSql, "index_list")?.let { (table, whereClause) ->
            return countPragmaRows(db, "index_list", table, whereClause)
        }
        if (normalizedSql.equals("SELECT COUNT(*) FROM pragma_foreign_key_check", ignoreCase = true)) {
            return countPragmaRows(db, "foreign_key_check", null, null)
        }

        db.query(sql).use { cursor ->
            if (!cursor.moveToFirst()) return 0
            return cursor.getInt(0)
        }
    }

    private fun tableValuedPragmaQuery(sql: String, pragma: String): Pair<String, String?>? {
        val match = Regex(
            "SELECT COUNT\\(\\*\\) FROM pragma_$pragma\\('([^']+)'\\)(?: WHERE (.+))?",
            RegexOption.IGNORE_CASE
        ).matchEntire(sql) ?: return null
        return match.groupValues[1] to match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
    }

    private fun countPragmaRows(
        db: SupportSQLiteDatabase,
        pragma: String,
        table: String?,
        whereClause: String?
    ): Int {
        val sql = if (table == null) {
            "PRAGMA $pragma"
        } else {
            "PRAGMA $pragma('$table')"
        }
        var count = 0
        db.query(sql).use { cursor ->
            while (cursor.moveToNext()) {
                if (whereClause == null || matchesPragmaWhere(cursor, whereClause)) {
                    count++
                }
            }
        }
        return count
    }

    private fun matchesPragmaWhere(cursor: Cursor, whereClause: String): Boolean {
        return whereClause.split(Regex("\\s+AND\\s+", RegexOption.IGNORE_CASE)).all { condition ->
            val normalizedCondition = condition.trim()
            val inMatch = Regex(
                "`?([A-Za-z_][A-Za-z0-9_]*)`?\\s+IN\\s*\\((.*)\\)",
                RegexOption.IGNORE_CASE
            ).matchEntire(normalizedCondition)
            if (inMatch != null) {
                val actualValue = pragmaColumnValue(cursor, inMatch.groupValues[1])
                inMatch.groupValues[2]
                    .split(Regex("\\s*,\\s*"))
                    .map(::parseSqlLiteral)
                    .contains(actualValue)
            } else {
                val equalsMatch = Regex(
                    "`?([A-Za-z_][A-Za-z0-9_]*)`?\\s*=\\s*(.+)",
                    RegexOption.IGNORE_CASE
                ).matchEntire(normalizedCondition)
                    ?: error("Unsupported PRAGMA assertion: $condition")
                pragmaColumnValue(cursor, equalsMatch.groupValues[1]) ==
                    parseSqlLiteral(equalsMatch.groupValues[2])
            }
        }
    }

    private fun pragmaColumnValue(cursor: Cursor, columnName: String): String? {
        val columnIndex = cursor.getColumnIndex(columnName)
        if (columnIndex < 0 || cursor.isNull(columnIndex)) return null
        return cursor.getString(columnIndex)
    }

    private fun parseSqlLiteral(rawValue: String): String? {
        val value = rawValue.trim()
        if (value.equals("NULL", ignoreCase = true)) return null
        if (value.length >= 2 && value.first() == '\'' && value.last() == '\'') {
            return value.substring(1, value.length - 1).replace("''", "'")
        }
        return value
    }

    private fun exists(db: androidx.sqlite.db.SupportSQLiteDatabase, sql: String): Boolean {
        db.query(sql).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun firstLong(db: androidx.sqlite.db.SupportSQLiteDatabase, sql: String): Long {
        db.query(sql).use { cursor ->
            cursor.moveToFirst()
            return cursor.getLong(0)
        }
    }
}
