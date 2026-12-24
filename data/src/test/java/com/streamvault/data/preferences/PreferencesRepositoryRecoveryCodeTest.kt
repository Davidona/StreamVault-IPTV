package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesRepositoryRecoveryCodeTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.preferencesDataStoreFile("user_preferences").delete()
        // The attempt counter and lockout live here and would otherwise carry over between tests.
        context.getSharedPreferences("parental_control_session_fallback", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @Test
    fun `the right code sets the new PIN and is replaced`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")

        assertThat(code).matches("[0-9]{12}")
        assertThat(repository.verifyParentalRecoveryCode(code)).isTrue()
        // Checking does not use the code up.
        val next = repository.resetParentalPin(code, "5678")!!

        assertThat(repository.verifyParentalPin("5678")).isTrue()
        assertThat(repository.verifyParentalPin("1234")).isFalse()
        assertThat(repository.verifyParentalRecoveryCode(code)).isFalse()
        assertThat(repository.verifyParentalRecoveryCode(next)).isTrue()
    }

    @Test
    fun `a grouped code and other digit systems are accepted`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")
        val arabicIndic = code.map { '\u0660' + (it - '0') }.joinToString("")

        assertThat(repository.verifyParentalRecoveryCode(code.chunked(4).joinToString(" "))).isTrue()
        assertThat(repository.verifyParentalRecoveryCode(code.chunked(4).joinToString("-"))).isTrue()
        assertThat(repository.verifyParentalRecoveryCode(arabicIndic)).isTrue()
    }

    @Test
    fun `wrong codes and wrong PINs share one lockout`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")

        repeat(3) { assertThat(repository.verifyParentalRecoveryCode(wrong(code))).isFalse() }
        assertThat(repository.resetParentalPin(wrong(code), "5678")).isNull()
        repository.verifyParentalPin("0000")

        assertThat(repository.parentalPinLockoutRemainingMs()).isGreaterThan(0L)
        assertThat(repository.verifyParentalRecoveryCode(code)).isFalse()
        assertThat(repository.resetParentalPin(code, "5678")).isNull()
    }

    @Test
    fun `a right code clears the attempt counter`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")

        repeat(4) { repository.verifyParentalPin("0000") }
        assertThat(repository.verifyParentalRecoveryCode(code)).isTrue()
        repeat(4) { repository.verifyParentalPin("0000") }

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
    }

    @Test
    fun `without a code nothing is accepted or counted`() = runBlocking<Unit> {
        val repository = repository()
        assertThat(repository.createParentalRecoveryCode()).isNull()
        repository.setParentalPin("1234")

        repeat(6) { assertThat(repository.verifyParentalRecoveryCode("000000000000")).isFalse() }

        assertThat(repository.hasParentalRecoveryCode.first()).isFalse()
        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
    }

    @Test
    fun `changing or removing the PIN ends the code`() = runBlocking<Unit> {
        val repository = repository()
        val first = repository.pinWithCode("1234")

        repository.setParentalPin("5678")
        assertThat(repository.hasParentalRecoveryCode.first()).isFalse()
        assertThat(repository.verifyParentalRecoveryCode(first)).isFalse()

        val second = repository.createParentalRecoveryCode()!!
        repository.removeParentalPin()
        repository.setParentalPin("5678")
        assertThat(repository.verifyParentalRecoveryCode(second)).isFalse()
    }

    @Test
    fun `a restore keeps the code only with the same PIN`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")
        val same = repository.exportParentalPinBackup()!!

        repository.restoreParentalPinBackup(same)
        assertThat(repository.verifyParentalRecoveryCode(code)).isTrue()

        repository.restoreParentalPinBackup(ParentalPinBackupData(hash = "other", saltBase64 = same.saltBase64))
        assertThat(repository.hasParentalRecoveryCode.first()).isFalse()

        repository.setParentalPin("1234")
        repository.createParentalRecoveryCode()
        repository.restoreParentalPinBackup(null)
        repository.setParentalPin("1234")
        assertThat(repository.hasParentalRecoveryCode.first()).isFalse()
    }

    @Test
    fun `neither the code nor the PIN is stored as typed`() = runBlocking<Unit> {
        val repository = repository()
        val code = repository.pinWithCode("1234")

        val stored = context.preferencesDataStoreFile("user_preferences").readBytes().toString(Charsets.ISO_8859_1)

        assertThat(stored).contains("parental_recovery_code_hash")
        assertThat(stored).doesNotContain(code)
    }

    @Test
    fun `migrating a legacy PIN keeps the code`() = runBlocking<Unit> {
        seedLegacyPin("1234")
        val repository = repository()
        val code = repository.createParentalRecoveryCode()!!

        assertThat(repository.verifyParentalPin("1234")).isTrue()

        assertThat(repository.exportParentalPinBackup()).isNotNull()
        assertThat(repository.verifyParentalRecoveryCode(code)).isTrue()
    }

    /** Writes the plain-text PIN of an old install before the repository opens the file. */
    private suspend fun seedLegacyPin(pin: String) {
        val staging = File(context.cacheDir, "recovery-seed-${System.nanoTime()}.preferences_pb")
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { staging }
        store.edit { it[stringPreferencesKey("parental_pin")] = pin }
        job.cancelAndJoin()
        val target = context.preferencesDataStoreFile("user_preferences")
        target.parentFile?.mkdirs()
        staging.copyTo(target, overwrite = true)
        staging.delete()
    }

    private suspend fun PreferencesRepository.pinWithCode(pin: String): String {
        setParentalPin(pin)
        return createParentalRecoveryCode()!!
    }

    private fun wrong(code: String): String = code.dropLast(1) + ((code.last() - '0' + 1) % 10)

    private fun repository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = mock<ChannelPreferenceDao>(),
        playbackQualityPreferenceDao = mock(),
        searchHistoryDao = mock<SearchHistoryDao>(),
        corruptionRecovery = mock<PreferencesCorruptionRecovery>(),
    )
}
