package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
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
class PreferencesRepositoryLiveRemoteLayoutTest {
    private lateinit var context: Context
    private lateinit var repository: PreferencesRepository

    private val legacyKey = booleanPreferencesKey("invert_live_zap_direction")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.preferencesDataStoreFile("user_preferences").delete()
        repository = PreferencesRepository(
            context = context,
            channelPreferenceDao = mock<ChannelPreferenceDao>(),
            playbackQualityPreferenceDao = mock(),
            searchHistoryDao = mock<SearchHistoryDao>(),
            corruptionRecovery = mock<PreferencesCorruptionRecovery>()
        )
    }

    @After
    fun tearDown() {
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @Test
    fun `no stored keys means the default layout`() {
        assertThat(repository.readLiveRemoteLayout(preferencesOf())).isEqualTo(LiveRemoteLayout.DEFAULT)
    }

    @Test
    fun `legacy reverse toggle maps to swapped zap and channel keys`() {
        assertThat(repository.readLiveRemoteLayout(preferencesOf(legacyKey to true)))
            .isEqualTo(LiveRemoteLayout(swapZap = true, swapChannelKeys = true))
        assertThat(repository.readLiveRemoteLayout(preferencesOf(legacyKey to false)))
            .isEqualTo(LiveRemoteLayout.DEFAULT)
    }

    @Test
    fun `a stored layout wins over the legacy toggle`() {
        val prefs = preferencesOf(
            legacyKey to true,
            stringPreferencesKey("live_remote_first_key_press") to "GUIDE"
        )

        assertThat(repository.readLiveRemoteLayout(prefs))
            .isEqualTo(LiveRemoteLayout(firstKeyPress = LiveKeyAction.GUIDE))
    }

    @Test
    fun `writing a layout stores every field and retires the legacy key`() {
        val prefs = mutablePreferencesOf(legacyKey to true)
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            swapZap = true,
            firstKeyPress = LiveKeyAction.GUIDE,
            firstKeyHold = LiveKeyAction.CATEGORIES,
            secondKeyPress = LiveKeyAction.CHANNEL_LIST,
            secondKeyHold = LiveKeyAction.LAST_CHANNEL,
            swapChannelKeys = true
        )

        repository.writeLiveRemoteLayout(prefs, layout)

        assertThat(prefs.contains(legacyKey)).isFalse()
        assertThat(prefs.asMap()).hasSize(7)
        assertThat(repository.readLiveRemoteLayout(prefs)).isEqualTo(layout)
    }

    @Test
    fun `writing is idempotent`() {
        val prefs = mutablePreferencesOf(legacyKey to true)
        val migrated = repository.readLiveRemoteLayout(prefs)

        repository.writeLiveRemoteLayout(prefs, migrated)
        repository.writeLiveRemoteLayout(prefs, repository.readLiveRemoteLayout(prefs))

        assertThat(repository.readLiveRemoteLayout(prefs)).isEqualTo(LiveRemoteLayout(swapZap = true, swapChannelKeys = true))
    }

    @Test
    fun `unknown stored enum names fall back to the default for that field`() {
        val prefs = preferencesOf(
            stringPreferencesKey("live_remote_zap_axis") to "DIAGONAL",
            stringPreferencesKey("live_remote_second_key_press") to "TELEPORT",
            booleanPreferencesKey("live_remote_swap_zap") to true
        )

        assertThat(repository.readLiveRemoteLayout(prefs)).isEqualTo(LiveRemoteLayout(swapZap = true))
    }

    @Test
    fun `a stored press of none reads as that key's default`() {
        val prefs = preferencesOf(
            stringPreferencesKey("live_remote_first_key_press") to "NONE",
            stringPreferencesKey("live_remote_second_key_press") to "NONE",
            stringPreferencesKey("live_remote_second_key_hold") to "NONE"
        )

        assertThat(repository.readLiveRemoteLayout(prefs))
            .isEqualTo(LiveRemoteLayout(secondKeyHold = LiveKeyAction.NONE))
    }

    @Test
    fun `a remapped layout reads back from the stored key names`() {
        val prefs = preferencesOf(
            stringPreferencesKey("live_remote_first_key_press") to "LAST_CHANNEL",
            stringPreferencesKey("live_remote_first_key_hold") to "CATEGORIES",
            stringPreferencesKey("live_remote_second_key_press") to "SUBTITLES",
            stringPreferencesKey("live_remote_second_key_hold") to "GUIDE"
        )

        assertThat(repository.readLiveRemoteLayout(prefs)).isEqualTo(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.LAST_CHANNEL,
                firstKeyHold = LiveKeyAction.CATEGORIES,
                secondKeyPress = LiveKeyAction.SUBTITLES,
                secondKeyHold = LiveKeyAction.GUIDE
            )
        )
    }

    @Test
    fun `layout round-trips through the data store`() = runBlocking {
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            firstKeyPress = LiveKeyAction.AUDIO_TRACK,
            secondKeyHold = LiveKeyAction.SUBTITLES
        )

        assertThat(repository.liveRemoteLayout.first()).isEqualTo(LiveRemoteLayout.DEFAULT)
        repository.setLiveRemoteLayout(layout)

        assertThat(repository.liveRemoteLayout.first()).isEqualTo(layout)
    }
}
