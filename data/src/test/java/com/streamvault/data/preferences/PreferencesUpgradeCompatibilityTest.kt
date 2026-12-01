package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.platform.DataSyncQuotaAcquireResult
import com.streamvault.data.platform.DataSyncQuotaOwner
import com.streamvault.data.platform.DataSyncServiceOwner
import com.streamvault.domain.model.LibrarySortBy
import java.io.File
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Upgrade safety for on-disk preference state written by 1.2.6 (commit 2c908bbe6).
 *
 * Each test writes the exact key names and value types 1.2.6 used (DataStore "user_preferences",
 * the parental-session SharedPreferences and the "foreground_service_quota" dataSync ledger), then
 * reads them through the current code. No key was renamed or retyped on this branch; what changed
 * is the meaning of the parental PIN lockout state, the new clear... methods and the ledger
 * accounting, so those are exercised against legacy values here.
 *
 * Robolectric has no AndroidKeyStore, so the parental session store falls back to the plain
 * "parental_control_session_fallback" file (the same fallback 1.2.6 used on Keystore-broken
 * devices); lockout state is seeded there.
 */
@RunWith(RobolectricTestRunner::class)
class PreferencesUpgradeCompatibilityTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        clearAll()
    }

    @After
    fun tearDown() = clearAll()

    @Test
    fun `display settings and hashed PIN written by 1_2_6 are read unchanged`() = runBlocking<Unit> {
        val salt = ByteArray(16) { (it * 7 + 3).toByte() }
        seedUserPreferences {
            it[stringPreferencesKey("parental_pin_hash")] = legacyHash("2468", salt)
            it[stringPreferencesKey("parental_pin_salt")] = Base64.getEncoder().encodeToString(salt)
            it[stringPreferencesKey("app_language")] = "he"
            it[stringPreferencesKey("live_tv_channel_mode")] = "COMFORTABLE"
            it[stringPreferencesKey("vod_view_mode")] = "GRID"
            it[stringPreferencesKey("movie_featured_mode")] = "RECENT"
            it[stringPreferencesKey("series_featured_mode")] = "OFF"
            it[stringPreferencesKey("guide_density")] = "COMPACT"
            it[stringPreferencesKey("guide_channel_mode")] = "FAVORITES"
            it[stringPreferencesKey("multiview_performance_mode")] = "BALANCED"
        }
        val repository = repository()

        assertThat(repository.appLanguage.first()).isEqualTo("he")
        assertThat(repository.liveTvChannelMode.first()).isEqualTo("COMFORTABLE")
        assertThat(repository.vodViewMode.first()).isEqualTo("GRID")
        assertThat(repository.movieFeaturedMode.first()).isEqualTo("RECENT")
        assertThat(repository.seriesFeaturedMode.first()).isEqualTo("OFF")
        assertThat(repository.guideDensity.first()).isEqualTo("COMPACT")
        assertThat(repository.guideChannelMode.first()).isEqualTo("FAVORITES")
        assertThat(repository.multiViewPerformanceMode.first()).isEqualTo("BALANCED")
        assertThat(repository.hasParentalPin.first()).isTrue()
        assertThat(repository.verifyParentalPin("0000")).isFalse()
        assertThat(repository.verifyParentalPin("2468")).isTrue()
        // "Recent Activity" kept the WATCH_COUNT constant name, so stored/backed-up names still resolve.
        assertThat(LibrarySortBy.valueOf("WATCH_COUNT")).isEqualTo(LibrarySortBy.WATCH_COUNT)
    }

    @Test
    fun `missing 1_2_6 values fall back to the defaults`() = runBlocking<Unit> {
        seedUserPreferences { it[stringPreferencesKey("unrelated_key")] = "x" }
        val repository = repository()

        assertThat(repository.appLanguage.first()).isEqualTo("system")
        assertThat(repository.guideDensity.first()).isNull()
        assertThat(repository.vodViewMode.first()).isNull()
        assertThat(repository.hasParentalPin.first()).isFalse()
        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
    }

    @Test
    fun `legacy plaintext PIN from an old install still unlocks and is migrated to a hash`() = runBlocking<Unit> {
        seedUserPreferences { it[stringPreferencesKey("parental_pin")] = "4321" }
        val repository = repository()

        assertThat(repository.hasParentalPin.first()).isTrue()
        assertThat(repository.verifyParentalPin("1111")).isFalse()
        assertThat(repository.verifyParentalPin("4321")).isTrue()
        assertThat(repository.exportParentalPinBackup()).isNotNull()
        assertThat(repository.verifyParentalPin("4321")).isTrue()
        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
    }

    @Test
    fun `lockout left by 1_2_6 on a device without a PIN does not block creating one`() = runBlocking<Unit> {
        // 1.2.6 counted attempts even without a stored PIN, so such devices can carry a lockout.
        session().edit()
            .putLong(PIN_LOCKOUT_UNTIL_MS, System.currentTimeMillis() + 10 * 60 * 1000L)
            .commit()
        val repository = repository()

        assertThat(repository.verifyParentalPin("1234")).isFalse()
        repository.setParentalPin("1234")

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.verifyParentalPin("1234")).isTrue()
    }

    @Test
    fun `an active 1_2_6 lockout is honoured and resets once it expires`() = runBlocking<Unit> {
        val salt = ByteArray(16) { it.toByte() }
        seedUserPreferences {
            it[stringPreferencesKey("parental_pin_hash")] = legacyHash("1357", salt)
            it[stringPreferencesKey("parental_pin_salt")] = Base64.getEncoder().encodeToString(salt)
        }
        session().edit()
            .putLong(PIN_LOCKOUT_UNTIL_MS, System.currentTimeMillis() + 10 * 60 * 1000L)
            .commit()
        val repository = repository()

        assertThat(repository.verifyParentalPin("1357")).isFalse()
        assertThat(repository.parentalPinLockoutRemainingMs()).isIn(Range.closed(1L, 15 * 60 * 1000L))

        session().edit().putLong(PIN_LOCKOUT_UNTIL_MS, System.currentTimeMillis() - 1L).commit()

        assertThat(repository.verifyParentalPin("1357")).isTrue()
        assertThat(session().contains(PIN_LOCKOUT_UNTIL_MS)).isFalse()
        assertThat(session().contains(PIN_FAILED_ATTEMPTS)).isFalse()
    }

    @Test
    fun `failed-attempt counter left by 1_2_6 counts toward the limit and odd values degrade safely`() = runBlocking<Unit> {
        val salt = ByteArray(16) { 9 }
        seedUserPreferences {
            it[stringPreferencesKey("parental_pin_hash")] = legacyHash("8642", salt)
            it[stringPreferencesKey("parental_pin_salt")] = Base64.getEncoder().encodeToString(salt)
        }
        // 1.2.6 reset the counter before every check, so 1 is the most it could leave behind.
        session().edit().putInt(PIN_FAILED_ATTEMPTS, 1).commit()
        val repository = repository()

        repeat(3) { assertThat(repository.verifyParentalPin("0000")).isFalse() }
        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.verifyParentalPin("0000")).isFalse()
        assertThat(repository.parentalPinLockoutRemainingMs()).isGreaterThan(0L)

        // A corrupt, oversized counter locks out on the next miss instead of crashing or overflowing.
        session().edit().clear().putInt(PIN_FAILED_ATTEMPTS, Int.MAX_VALUE - 1).commit()
        assertThat(repository.verifyParentalPin("8642")).isTrue()
        session().edit().putInt(PIN_FAILED_ATTEMPTS, 99).commit()
        assertThat(repository.verifyParentalPin("0000")).isFalse()
        assertThat(repository.parentalPinLockoutRemainingMs()).isIn(Range.closed(1L, 15 * 60 * 1000L))
    }

    @Test
    fun `new clear methods remove only the 1_2_6 value they own`() = runBlocking<Unit> {
        seedUserPreferences {
            it[stringPreferencesKey("app_language")] = "fr"
            it[stringPreferencesKey("live_tv_channel_mode")] = "COMFORTABLE"
            it[stringPreferencesKey("vod_view_mode")] = "GRID"
            it[stringPreferencesKey("movie_featured_mode")] = "RECENT"
            it[stringPreferencesKey("series_featured_mode")] = "OFF"
            it[stringPreferencesKey("guide_density")] = "COMPACT"
            it[stringPreferencesKey("guide_channel_mode")] = "FAVORITES"
            it[stringPreferencesKey("multiview_performance_mode")] = "BALANCED"
        }
        val repository = repository()

        repository.clearGuideDensity()
        assertThat(repository.guideDensity.first()).isNull()
        assertThat(repository.guideChannelMode.first()).isEqualTo("FAVORITES")

        repository.clearVodFeaturedMode(series = false)
        assertThat(repository.movieFeaturedMode.first()).isNull()
        assertThat(repository.seriesFeaturedMode.first()).isEqualTo("OFF")

        repository.clearLiveTvChannelMode()
        repository.clearVodViewMode()
        repository.clearGuideChannelMode()
        repository.clearMultiViewPerformanceMode()
        repository.clearVodFeaturedMode(series = true)
        assertThat(repository.liveTvChannelMode.first()).isNull()
        assertThat(repository.vodViewMode.first()).isNull()
        assertThat(repository.guideChannelMode.first()).isNull()
        assertThat(repository.multiViewPerformanceMode.first()).isNull()
        assertThat(repository.seriesFeaturedMode.first()).isNull()
        assertThat(repository.appLanguage.first()).isEqualTo("fr")
    }

    @Test
    fun `1_2_6 dataSync ledger session from a dead process is charged once and then dropped`() {
        val now = 50_000_000L
        quota().edit()
            .putLong("window_started_at", now - HOUR)
            .putLong("consumed_ms", 2 * HOUR)
            .putString(
                "sessions",
                JSONArray().put(
                    JSONObject()
                        .put("token", "legacy-token")
                        .put("owner", "RECORDING")
                        .put("started_at", now - 30 * MINUTE)
                        .put("process_id", "process-from-1.2.6")
                ).toString()
            )
            .commit()
        val owner = DataSyncQuotaOwner(context)

        val first = owner.snapshot(now)
        assertThat(first.windowStartedAtMs).isEqualTo(now - HOUR)
        assertThat(first.consumedMs).isEqualTo(2 * HOUR + 30 * MINUTE)
        assertThat(first.activeOwners).isEmpty()

        // The abandoned session is gone, so later snapshots no longer charge it.
        assertThat(owner.snapshot(now + HOUR).consumedMs).isEqualTo(2 * HOUR + 30 * MINUTE)
    }

    @Test
    fun `1_2_6 ledger with an unknown owner keeps the window and still grants a lease`() {
        val now = 80_000_000L
        quota().edit()
            .putLong("window_started_at", now - HOUR)
            .putLong("consumed_ms", HOUR)
            .putString("sessions", """[{"token":"t","owner":"LEGACY_OWNER","started_at":1,"process_id":"p"}]""")
            .commit()
        val owner = DataSyncQuotaOwner(context)

        val snapshot = owner.snapshot(now)
        assertThat(snapshot.consumedMs).isEqualTo(HOUR)
        assertThat(snapshot.activeOwners).isEmpty()
        assertThat(owner.acquire(DataSyncServiceOwner.DOWNLOAD, now))
            .isInstanceOf(DataSyncQuotaAcquireResult.Granted::class.java)
        assertThat(owner.onAppForegrounded(now + MINUTE).consumedMs).isEqualTo(0L)
    }

    private fun legacyHash(pin: String, salt: ByteArray): String {
        // 1.2.6 PBKDF2WithHmacSHA256, 120 000 iterations, 256-bit key (unchanged on this branch).
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return Base64.getEncoder().encodeToString(
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        )
    }

    /** Writes a real DataStore file elsewhere, then moves it into place before the repository opens it. */
    private suspend fun seedUserPreferences(block: (MutablePreferences) -> Unit) {
        val staging = File(context.cacheDir, "upgrade-seed-${System.nanoTime()}.preferences_pb")
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { staging }
        store.edit { block(it) }
        job.cancelAndJoin()
        val target = context.preferencesDataStoreFile(DATASTORE_NAME)
        target.parentFile?.mkdirs()
        staging.copyTo(target, overwrite = true)
        staging.delete()
    }

    private fun session() = context.getSharedPreferences(SESSION_FALLBACK_FILE, Context.MODE_PRIVATE)

    private fun quota() = context.getSharedPreferences(QUOTA_FILE, Context.MODE_PRIVATE)

    private fun clearAll() {
        context.preferencesDataStoreFile(DATASTORE_NAME).delete()
        session().edit().clear().commit()
        quota().edit().clear().commit()
    }

    private fun repository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = mock<ChannelPreferenceDao>(),
        playbackQualityPreferenceDao = mock(),
        searchHistoryDao = mock<SearchHistoryDao>(),
        corruptionRecovery = mock<PreferencesCorruptionRecovery>()
    )

    private companion object {
        const val DATASTORE_NAME = "user_preferences"
        const val SESSION_FALLBACK_FILE = "parental_control_session_fallback"
        const val QUOTA_FILE = "foreground_service_quota"
        const val PIN_FAILED_ATTEMPTS = "pin_failed_attempts"
        const val PIN_LOCKOUT_UNTIL_MS = "pin_lockout_until_ms"
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
