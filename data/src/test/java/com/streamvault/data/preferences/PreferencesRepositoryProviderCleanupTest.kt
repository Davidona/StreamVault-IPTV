package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.domain.model.ContentType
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
class PreferencesRepositoryProviderCleanupTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @After
    fun tearDown() {
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @Test
    fun `clearing a provider removes its settings and keeps those of others`() = runBlocking {
        val repository = PreferencesRepository(
            context = context,
            channelPreferenceDao = mock<ChannelPreferenceDao>(),
            playbackQualityPreferenceDao = mock(),
            searchHistoryDao = mock<SearchHistoryDao>(),
            corruptionRecovery = mock<PreferencesCorruptionRecovery>(),
        )
        // 70 starts with 7: its keys must not be taken for 7's.
        for (id in listOf(7L, 70L)) {
            repository.setHiddenCategoryIds(id, ContentType.LIVE, setOf(1L))
            repository.setChannelHidden(id, 2L, true)
            repository.setLastLiveCategoryId(id, 3L)
            repository.setEpgTimeShiftMinutes(id, 60)
            repository.setPreferredLiveVariant(id, "news", 4L)
            repository.saveSportsEventChannelPick("event-$id", id, 5L, expiresAtMillis = 2_000L)
        }

        repository.clearProviderPreferences(7L)

        for ((id, kept) in listOf(7L to false, 70L to true)) {
            assertThat(repository.getHiddenCategoryIds(id, ContentType.LIVE).first().isNotEmpty()).isEqualTo(kept)
            assertThat(repository.getHiddenChannelIds(id).first().isNotEmpty()).isEqualTo(kept)
            assertThat(repository.getLastLiveCategoryId(id).first() != null).isEqualTo(kept)
            assertThat(repository.getEpgTimeShiftMinutes(id) != 0).isEqualTo(kept)
            assertThat("$id|news" in repository.liveVariantSelections.first()).isEqualTo(kept)
            assertThat(repository.getSportsEventChannelPicks(setOf("event-$id"), 1_000L).isNotEmpty()).isEqualTo(kept)
        }
    }
}
