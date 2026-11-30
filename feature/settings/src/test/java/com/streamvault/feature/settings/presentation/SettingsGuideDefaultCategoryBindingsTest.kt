package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.feature.settings.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class SettingsGuideDefaultCategoryBindingsTest {
    private fun category(id: Long, name: String, count: Int = 0) =
        Category(id = id, name = name, type = ContentType.LIVE, count = count)

    @Test
    fun `all channels row uses the supplied localized name and sums physical counts`() {
        val options = buildGuideDefaultCategoryOptions(
            physicalCategories = listOf(category(1, "News", 3), category(2, "Sport", 4)),
            customCategories = emptyList(),
            allChannelsName = "Alle Kanäle"
        )

        assertThat(options.map { it.name }).containsExactly("Alle Kanäle", "News", "Sport").inOrder()
        assertThat(options.first().id).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
        assertThat(options.first().count).isEqualTo(7)
    }

    @Test
    fun `favorites come first then other custom categories then all channels`() {
        val favorites = category(VirtualCategoryIds.FAVORITES, "Favs")
        val custom = category(-5L, "Mine")

        val options = buildGuideDefaultCategoryOptions(
            physicalCategories = listOf(category(1, "News")),
            customCategories = listOf(custom, favorites),
            allChannelsName = "All"
        )

        assertThat(options.map { it.name }).containsExactly("Favs", "Mine", "All", "News").inOrder()
    }

    @Test
    fun `empty inputs still yield the all channels row with zero count`() {
        val options = buildGuideDefaultCategoryOptions(emptyList(), emptyList(), "All")

        assertThat(options).hasSize(1)
        assertThat(options.single().count).isEqualTo(0)
    }

    @Test
    fun `without an active source the fallback options are read from localized resources`() = runTest {
        val combined: CombinedM3uRepository = mock()
        whenever(combined.getActiveLiveSource()).thenReturn(flowOf(null))

        val options = observeGuideDefaultCategoryOptions(
            combinedM3uRepository = combined,
            channelRepository = mock<ChannelRepository>(),
            preferencesRepository = mock<SettingsPreferences>(),
            getCustomCategories = mock<GetCustomCategories>(),
            appContext = fakeSettingsContext()
        ).first()

        assertThat(options.map { it.name }).containsExactly(
            fakeSettingsString(R.string.settings_guide_default_category_favorites),
            fakeSettingsString(R.string.settings_guide_default_category_fallback)
        ).inOrder()
        assertThat(options.first().id).isEqualTo(VirtualCategoryIds.FAVORITES)
        assertThat(options.first().isVirtual).isTrue()
    }
}
