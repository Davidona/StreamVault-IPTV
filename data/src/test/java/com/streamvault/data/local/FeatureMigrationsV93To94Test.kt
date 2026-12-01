package com.streamvault.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV93To94Test {
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(93) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // Exact v93 DDL from schemas/.../93.json (providers reduced to the referenced key).
                        db.execSQL("CREATE TABLE providers (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `provider_account_runtime` (`provider_id` INTEGER NOT NULL, " +
                                "`max_connections` INTEGER NOT NULL, `expiration_date` INTEGER, `api_version` TEXT, " +
                                "`allowed_output_formats_json` TEXT NOT NULL, `catalog_layout` TEXT NOT NULL, " +
                                "`catalog_layout_detection_version` INTEGER NOT NULL, `observed_at` INTEGER NOT NULL, " +
                                "PRIMARY KEY(`provider_id`), FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) " +
                                "ON UPDATE NO ACTION ON DELETE CASCADE )"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        db = helper.writableDatabase
    }

    @After
    fun tearDown() = helper.close()

    @Test
    fun `migration adds nullable server_timezone and preserves existing runtime rows`() {
        db.execSQL("INSERT INTO providers (id) VALUES (7)")
        db.execSQL(
            "INSERT INTO provider_account_runtime VALUES (7, 2, NULL, '2.0', '[]', 'SPLIT', 1, 99)"
        )

        StreamVaultDatabaseMigrationRegistry.v93To94.single().migrate(db)

        db.query("PRAGMA table_info(provider_account_runtime)").use { cursor ->
            val columns = buildMap {
                while (cursor.moveToNext()) {
                    put(cursor.getString(1), cursor.getString(2) to cursor.getInt(3))
                }
            }
            assertThat(columns["server_timezone"]).isEqualTo("TEXT" to 0)
        }
        db.query(
            "SELECT max_connections, observed_at, server_timezone FROM provider_account_runtime WHERE provider_id = 7"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(2)
            assertThat(cursor.getLong(1)).isEqualTo(99L)
            assertThat(cursor.isNull(2)).isTrue()
        }
        db.execSQL("UPDATE provider_account_runtime SET server_timezone = 'Europe/Amsterdam' WHERE provider_id = 7")
        db.query("SELECT server_timezone FROM provider_account_runtime WHERE provider_id = 7").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("Europe/Amsterdam")
        }
    }
}
