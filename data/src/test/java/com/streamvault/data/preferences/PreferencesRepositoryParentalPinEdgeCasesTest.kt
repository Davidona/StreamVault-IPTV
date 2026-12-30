package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.PlaybackQualityPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.domain.model.SearchHistoryScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** PIN lifecycle, backup/restore of the PIN and the preference clear methods. */
@RunWith(RobolectricTestRunner::class)
class PreferencesRepositoryParentalPinEdgeCasesTest {
    private lateinit var context: Context
    private val channelPreferenceDao = mock<ChannelPreferenceDao>()
    private val playbackQualityPreferenceDao = mock<PlaybackQualityPreferenceDao>()
    private val searchHistoryDao = mock<SearchHistoryDao>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @After
    fun tearDown() {
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    // ---- PIN lockout lifecycle ----

    @Test
    fun `setting a new PIN clears an active lockout`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")
        repeat(5) { repository.verifyParentalPin("0000") }
        assertThat(repository.parentalPinLockoutRemainingMs()).isGreaterThan(0L)

        repository.setParentalPin("5678")

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.verifyParentalPin("5678")).isTrue()
        assertThat(repository.verifyParentalPin("1234")).isFalse()
    }

    @Test
    fun `a correct PIN resets the failed attempt counter`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")

        repeat(4) { repository.verifyParentalPin("0000") }
        assertThat(repository.verifyParentalPin("1234")).isTrue()
        repeat(4) { repository.verifyParentalPin("0000") }

        // 4 + 4 wrong attempts in total, but never 5 in a row.
        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.verifyParentalPin("1234")).isTrue()
    }

    @Test
    fun `the lockout counts down and is bounded by fifteen minutes`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")
        repeat(5) { repository.verifyParentalPin("0000") }

        val first = repository.parentalPinLockoutRemainingMs()
        val second = repository.parentalPinLockoutRemainingMs()

        assertThat(first).isAtMost(15L * 60L * 1000L)
        assertThat(first).isGreaterThan(14L * 60L * 1000L)
        assertThat(second).isAtMost(first)
    }

    @Test
    fun `attempts during a lockout are rejected and do not extend it`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")
        repeat(5) { repository.verifyParentalPin("0000") }
        val before = repository.parentalPinLockoutRemainingMs()

        repeat(10) { assertThat(repository.verifyParentalPin("0000")).isFalse() }

        assertThat(repository.parentalPinLockoutRemainingMs()).isAtMost(before)
    }

    @Test
    fun `no PIN means no lockout even before any attempt`() = runBlocking<Unit> {
        val repository = repository()

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.hasParentalPin.first()).isFalse()
    }

    @Test
    fun `hasParentalPin follows the stored PIN`() = runBlocking<Unit> {
        val repository = repository()

        repository.setParentalPin("1234")
        assertThat(repository.hasParentalPin.first()).isTrue()

        repository.restoreParentalPinBackup(null)
        assertThat(repository.hasParentalPin.first()).isFalse()
    }

    // ---- PIN backup ----

    @Test
    fun `export is null without a PIN`() = runBlocking<Unit> {
        assertThat(repository().exportParentalPinBackup()).isNull()
    }

    @Test
    fun `an exported PIN verifies after restore into a clean repository`() = runBlocking<Unit> {
        val source = repository()
        source.setParentalPin("2468")
        val backup = source.exportParentalPinBackup()
        assertThat(backup).isNotNull()
        assertThat(backup!!.hash).doesNotContain("2468")
        source.restoreParentalPinBackup(null)
        assertThat(source.verifyParentalPin("2468")).isFalse()

        source.restoreParentalPinBackup(backup)

        assertThat(source.verifyParentalPin("2468")).isTrue()
        assertThat(source.verifyParentalPin("1357")).isFalse()
    }

    @Test
    fun `restoring a blank backup removes the PIN`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")

        repository.restoreParentalPinBackup(ParentalPinBackupData(hash = "", saltBase64 = "abc"))
        assertThat(repository.hasParentalPin.first()).isFalse()

        repository.setParentalPin("1234")
        repository.restoreParentalPinBackup(ParentalPinBackupData(hash = "abc", saltBase64 = " "))
        assertThat(repository.hasParentalPin.first()).isFalse()
        assertThat(repository.exportParentalPinBackup()).isNull()
    }

    @Test
    fun `restoring a PIN with an undecodable salt never unlocks`() = runBlocking<Unit> {
        val repository = repository()

        repository.restoreParentalPinBackup(ParentalPinBackupData(hash = "deadbeef", saltBase64 = "!!!not base64!!!"))

        assertThat(repository.hasParentalPin.first()).isTrue()
        assertThat(repository.verifyParentalPin("1234")).isFalse()
    }

    @Test
    fun `two PINs hashed from the same digits get different salts`() = runBlocking<Unit> {
        val repository = repository()
        repository.setParentalPin("1234")
        val first = repository.exportParentalPinBackup()!!
        repository.setParentalPin("1234")
        val second = repository.exportParentalPinBackup()!!

        assertThat(first.saltBase64).isNotEqualTo(second.saltBase64)
        assertThat(first.hash).isNotEqualTo(second.hash)
    }

    // ---- clear methods ----

    @Test
    fun `clearing one preferred live variant leaves the others`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredLiveVariant(1L, "news", 10L)
        repository.setPreferredLiveVariant(1L, "sports", 11L)
        repository.setPreferredLiveVariant(2L, "news", 12L)

        repository.clearPreferredLiveVariant(1L, "news")

        assertThat(repository.liveVariantSelections.first().values).containsExactly(11L, 12L)
    }

    @Test
    fun `clearing a provider's live variants leaves other providers`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredLiveVariant(1L, "news", 10L)
        repository.setPreferredLiveVariant(1L, "sports", 11L)
        repository.setPreferredLiveVariant(12L, "news", 13L)

        repository.clearPreferredLiveVariants(1L)

        // Provider 12 shares the digit prefix of provider 1 and must survive.
        assertThat(repository.liveVariantSelections.first().values).containsExactly(13L)
    }

    @Test
    fun `clearing the last live variant empties the stored selection`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredLiveVariant(3L, "group", 9L)

        repository.clearPreferredLiveVariant(3L, "group")

        assertThat(repository.liveVariantSelections.first()).isEmpty()
    }

    @Test
    fun `invalid live variant arguments are ignored`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredLiveVariant(0L, "group", 9L)
        repository.setPreferredLiveVariant(1L, "  ", 9L)
        repository.setPreferredLiveVariant(1L, "group", 0L)
        repository.setPreferredLiveVariant(1L, "keep", 5L)

        repository.clearPreferredLiveVariant(0L, "keep")
        repository.clearPreferredLiveVariant(1L, " ")
        repository.clearPreferredLiveVariants(0L)

        assertThat(repository.liveVariantSelections.first().values).containsExactly(5L)
    }

    @Test
    fun `variant group ids are trimmed when stored and cleared`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredLiveVariant(1L, " news ", 10L)

        repository.clearPreferredLiveVariant(1L, "news")

        assertThat(repository.liveVariantSelections.first()).isEmpty()
    }

    @Test
    fun `clearing one preferred VOD variant leaves the others`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredVodVariant(1L, "movie-a", 10L)
        repository.setPreferredVodVariant(1L, "movie-b", 11L)

        repository.clearPreferredVodVariant(1L, "movie-a")

        assertThat(repository.vodVariantSelections.first().values).containsExactly(11L)
    }

    @Test
    fun `clearing a provider's VOD variants leaves other providers`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredVodVariant(1L, "movie-a", 10L)
        repository.setPreferredVodVariant(11L, "movie-a", 20L)

        repository.clearPreferredVodVariants(1L)

        assertThat(repository.vodVariantSelections.first().values).containsExactly(20L)
    }

    @Test
    fun `clearing an unknown VOD variant is harmless`() = runBlocking<Unit> {
        val repository = repository()
        repository.setPreferredVodVariant(1L, "movie-a", 10L)

        repository.clearPreferredVodVariant(2L, "movie-a")
        repository.clearPreferredVodVariants(5L)

        assertThat(repository.vodVariantSelections.first().values).containsExactly(10L)
    }

    @Test
    fun `clearAllRecentData forgets visited categories and keeps channel settings and searches`() = runBlocking<Unit> {
        val repository = repository()
        repository.setDefaultCategory(7L)
        repository.setLastLiveCategoryId(1L, 9L)

        repository.clearAllRecentData()

        assertThat(repository.getLastLiveCategoryId(1L).first()).isNull()
        assertThat(repository.defaultCategoryId.first()).isEqualTo(7L)
        verify(channelPreferenceDao, never()).deleteAll()
        verify(searchHistoryDao, never()).deleteAll()
    }

    @Test
    fun `clearRecentSearchQueries removes only the requested scope`() = runBlocking<Unit> {
        repository().clearRecentSearchQueries(SearchHistoryScope.ALL, providerId = null)

        verify(searchHistoryDao).deleteByScope(eq(SearchHistoryScope.ALL.name), any())
    }

    @Test
    fun `clearing the audio video offset stores null instead of zero`() = runBlocking<Unit> {
        repository().clearAudioVideoOffsetForChannel(42L)

        verify(channelPreferenceDao).setAudioVideoOffset(42L, null)
    }

    @Test
    fun `audio video offset is clamped to two seconds`() = runBlocking<Unit> {
        val repository = repository()

        repository.setAudioVideoOffsetForChannel(1L, 9_999)
        repository.setAudioVideoOffsetForChannel(2L, -9_999)

        verify(channelPreferenceDao).setAudioVideoOffset(1L, 2_000)
        verify(channelPreferenceDao).setAudioVideoOffset(2L, -2_000)
    }

    @Test
    fun `clearing an invalid playback quality scope does not touch the database`() = runBlocking<Unit> {
        val invalid = PlaybackQualityPreferenceScope(
            providerId = 0L,
            type = PlaybackQualityPreferenceScopeType.MOVIE,
            key = "movie-1"
        )

        repository().clearPlaybackQualityPreference(invalid)

        verify(playbackQualityPreferenceDao, never()).delete(any(), any(), any())
    }

    @Test
    fun `clearing a valid playback quality scope deletes exactly that row`() = runBlocking<Unit> {
        val scope = PlaybackQualityPreferenceScope(
            providerId = 7L,
            type = PlaybackQualityPreferenceScopeType.MOVIE,
            key = "movie-1"
        )

        repository().clearPlaybackQualityPreference(scope)

        verify(playbackQualityPreferenceDao).delete(7L, "movie", "movie-1")
    }

    private fun repository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = channelPreferenceDao,
        playbackQualityPreferenceDao = playbackQualityPreferenceDao,
        searchHistoryDao = searchHistoryDao,
        corruptionRecovery = mock<PreferencesCorruptionRecovery>()
    )
}
