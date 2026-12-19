package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import org.junit.Test

class SettingsProviderUseTest {
    private val mix = CombinedM3uProfile(
        id = 7L, identityKey = "mix", name = "Mix",
        members = listOf(
            CombinedM3uProfileMember(profileId = 7L, providerId = 1L, priority = 0, enabled = true),
            CombinedM3uProfileMember(profileId = 7L, providerId = 2L, priority = 1, enabled = false)
        )
    )

    private fun use(providerId: Long, source: ActiveLiveSource?, activeProviderId: Long?) =
        providerUse(providerId, source, activeProviderId, listOf(mix))

    @Test
    fun `with a combined source only its switched on providers are in use`() {
        val source = ActiveLiveSource.CombinedM3uSource(7L)
        // Provider 3 still holds the database flag: it must not claim to be the source.
        assertThat(use(1L, source, 3L)).isEqualTo(ProviderUse.InCombinedSource)
        assertThat(use(2L, source, 3L)).isEqualTo(ProviderUse.NotInUse)
        assertThat(use(3L, source, 3L)).isEqualTo(ProviderUse.NotInUse)
    }

    @Test
    fun `the live source decides over the database flag`() {
        val source = ActiveLiveSource.ProviderSource(1L)
        assertThat(use(1L, source, 2L)).isEqualTo(ProviderUse.InUse)
        assertThat(use(2L, source, 2L)).isEqualTo(ProviderUse.NotInUse)
    }

    @Test
    fun `without a live source, or with a deleted combined one, the active provider is in use`() {
        assertThat(use(2L, null, 2L)).isEqualTo(ProviderUse.InUse)
        assertThat(use(2L, ActiveLiveSource.CombinedM3uSource(99L), 2L)).isEqualTo(ProviderUse.InUse)
    }

    @Test
    fun `a section that is not combined shows the first provider`() {
        assertThat(combinedSectionProviders(listOf("A", "B"), includesSection = true)).containsExactly("A", "B").inOrder()
        assertThat(combinedSectionProviders(listOf("A", "B"), includesSection = false)).containsExactly("A")
    }

    @Test
    fun `source labels are readable in every theme`() {
        themeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            fun check(what: String, text: Color, surface: Color) {
                val ratio = settingsContrastRatio(text, surface)
                println("$id $what ${"%.2f".format(ratio)}")
                assertWithMessage("$id $what").that(ratio).isAtLeast(4.5)
            }
            check("badge textPrimary on surfaceAccent", palette.textPrimary, palette.surfaceAccent)
            listOf(true, false).forEach { selected ->
                check("tab label, selected=$selected", sourceTabContent(palette, selected), sourceTabContainer(palette, selected))
            }
            check("tab type line at rest", palette.textSecondary, sourceTabContainer(palette, false))
        }
    }

    private val themeIds = listOf(
        "classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage"
    )
}
