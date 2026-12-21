package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.getPlaybackQualityPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
class PreferencesRepositoryPlaybackQualityTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var database: StreamVaultDatabase
    private lateinit var repository: PreferencesRepository

    @Before
    fun setUp() {
        context.preferencesDataStoreFile("user_preferences").delete()
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = PreferencesRepository(
            context = context,
            channelPreferenceDao = mock(),
            playbackQualityPreferenceDao = database.playbackQualityPreferenceDao(),
            searchHistoryDao = mock(),
            corruptionRecovery = mock()
        )
    }

    @After
    fun tearDown() {
        database.close()
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    private fun height(value: Int) =
        ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(value))

    @Test
    fun `custom starts from the previous profile the first time`() = runBlocking<Unit> {
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.BALANCED)
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.CUSTOM)

        assertThat(repository.playbackQualityPreferences.first().customLimit)
            .isEqualTo(PlaybackQualityLimit(720, 4_000_000L))
    }

    @Test
    fun `custom values survive trying another profile`() = runBlocking<Unit> {
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.CUSTOM)
        repository.updatePlaybackQualityPreferences { it.copy(customLimit = PlaybackQualityLimit(2160)) }
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.DATA_SAVER)
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.CUSTOM)

        assertThat(repository.playbackQualityPreferences.first().customLimit).isEqualTo(PlaybackQualityLimit(2160))
    }

    @Test
    fun `a custom profile without limits stays without limits`() = runBlocking<Unit> {
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.CUSTOM)
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.DATA_SAVER)
        repository.selectPlaybackQualityProfile(PlaybackQualityProfile.CUSTOM)

        assertThat(repository.playbackQualityPreferences.first().customLimit).isEqualTo(PlaybackQualityLimit.NONE)
    }

    @Test
    fun `changes made at the same time are all kept`() = runBlocking<Unit> {
        repeat(5) {
            repository.updatePlaybackQualityPreferences { current ->
                current.copy(
                    customLimit = PlaybackQualityLimit.NONE,
                    wifiLimit = PlaybackQualityLimit.NONE,
                    ethernetLimit = PlaybackQualityLimit.NONE
                )
            }
            listOf(
                async(Dispatchers.IO) {
                    repository.updatePlaybackQualityPreferences { it.copy(customLimit = PlaybackQualityLimit(2160)) }
                },
                async(Dispatchers.IO) {
                    repository.updatePlaybackQualityPreferences { it.copy(wifiLimit = PlaybackQualityLimit(1080)) }
                },
                async(Dispatchers.IO) {
                    repository.updatePlaybackQualityPreferences { it.copy(ethernetLimit = PlaybackQualityLimit(720)) }
                }
            ).awaitAll()

            val saved = repository.playbackQualityPreferences.first()
            assertThat(saved.customLimit.maxVideoHeight).isEqualTo(2160)
            assertThat(saved.wifiLimit.maxVideoHeight).isEqualTo(1080)
            assertThat(saved.ethernetLimit.maxVideoHeight).isEqualTo(720)
        }
    }

    @Test
    fun `a version uses its own limit, then the older one for all versions`() = runBlocking<Unit> {
        insertProviderAndChannel()
        val version = PlaybackQualityPreferenceScope.liveChannel(7L, 42L)!!
        val group = PlaybackQualityPreferenceScope.liveChannelGroup(7L, "7_bein1")!!
        repository.setPlaybackQualityPreference(group, height(720))
        assertThat(repository.getPlaybackQualityPreference(version, group).first()).isEqualTo(height(720))

        repository.setPlaybackQualityPreference(version, height(2160))
        assertThat(repository.getPlaybackQualityPreference(version, group).first()).isEqualTo(height(2160))

        repository.clearPlaybackQualityPreference(version)
        repository.clearPlaybackQualityPreference(group)
        assertThat(repository.getPlaybackQualityPreference(version, group).first()).isNull()
    }

    @Test
    fun `saved limits are listed with their provider and channel names`() = runBlocking<Unit> {
        insertProviderAndChannel()
        repository.setPlaybackQualityPreference(PlaybackQualityPreferenceScope.providerDefault(7L), height(1080))
        repository.setPlaybackQualityPreference(PlaybackQualityPreferenceScope.liveChannel(7L, 42L)!!, height(720))
        repository.setPlaybackQualityPreference(
            PlaybackQualityPreferenceScope.liveChannelGroup(7L, "7_bein1")!!, height(480)
        )
        repository.setPlaybackQualityPreference(PlaybackQualityPreferenceScope.liveChannel(7L, 99L)!!, height(720))

        val limits = repository.savedPlaybackQualityLimits.first()

        assertThat(limits.map { Triple(it.scope.key, it.providerName, it.contentName) }).containsExactly(
            Triple("default", "Panel", null),
            Triple("42", "Panel", "beIN 1 4K"),
            Triple("bein1", "Panel", "beIN 1 4K"),
            Triple("99", "Panel", null)
        )
    }

    private suspend fun insertProviderAndChannel() {
        database.providerDao().insert(
            ProviderEntity(id = 7L, name = "Panel", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.org")
        )
        database.channelDao().insertAll(
            listOf(
                ChannelEntity(
                    id = 1L, streamId = 42L, name = "beIN 1 4K", providerId = 7L, logicalGroupId = "7_bein1"
                )
            )
        )
    }
}
