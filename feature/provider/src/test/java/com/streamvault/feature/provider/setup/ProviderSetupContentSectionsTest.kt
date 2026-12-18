package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class ProviderSetupContentSectionsTest {

    private val xtream = ProviderType.XTREAM_CODES

    private fun ProviderSetupState.apply(switch: ContentSwitch, enabled: Boolean): ProviderSetupState =
        when (val change = changeContentSwitch(xtream, switch, enabled)) {
            is ContentSwitchChange.Applied -> copy(
                disabledContentSections = change.disabledContentSections,
                guideSourcePolicy = change.guideSourcePolicy,
                guidePolicyWhenOn = change.guidePolicyWhenOn
            )
            else -> error("refused: $change")
        }

    @Test
    fun `only Xtream and Stalker show content switches`() {
        assertThat(SourceType.entries.filter { it.showsContentSwitches() })
            .containsExactly(SourceType.XTREAM, SourceType.STALKER)
    }

    @Test
    fun `a unified VOD catalogue shows one Movies and series row, other layouts show both`() {
        assertThat(contentSwitches(CatalogLayout.UNIFIED_VOD)).containsExactly(
            ContentSwitch.LIVE, ContentSwitch.MOVIES_AND_SERIES, ContentSwitch.GUIDE
        ).inOrder()
        for (layout in listOf(CatalogLayout.UNKNOWN, CatalogLayout.SPLIT)) {
            assertThat(contentSwitches(layout)).containsExactly(
                ContentSwitch.LIVE, ContentSwitch.MOVIES, ContentSwitch.SERIES, ContentSwitch.GUIDE
            ).inOrder()
        }
    }

    @Test
    fun `turning a section off stores it and turning it back on stores null`() {
        val off = ProviderSetupState().apply(ContentSwitch.MOVIES, enabled = false)
        assertThat(off.disabledContentSections).containsExactly(ProviderContentSection.MOVIES)

        val on = off.apply(ContentSwitch.MOVIES, enabled = true)
        assertThat(on.disabledContentSections).isNull()
    }

    @Test
    fun `Movies and series writes both sections`() {
        val state = ProviderSetupState(catalogLayout = CatalogLayout.UNIFIED_VOD)
            .apply(ContentSwitch.MOVIES_AND_SERIES, enabled = false)
        assertThat(state.disabledContentSections)
            .containsExactly(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)
    }

    @Test
    fun `the last section on cannot be turned off`() {
        val state = ProviderSetupState(
            disabledContentSections = setOf(ProviderContentSection.LIVE, ProviderContentSection.MOVIES)
        )
        assertThat(state.changeContentSwitch(xtream, ContentSwitch.SERIES, enabled = false))
            .isEqualTo(ContentSwitchChange.LastSectionBlocked)
    }

    @Test
    fun `the guide switch writes DISABLED and restores the source it had`() {
        val start = ProviderSetupState(
            guideSourcePolicy = GuideSourcePolicy.PROVIDER_ONLY,
            guidePolicyWhenOn = GuideSourcePolicy.PROVIDER_ONLY
        )
        val off = start.apply(ContentSwitch.GUIDE, enabled = false)
        assertThat(off.guideSourcePolicy).isEqualTo(GuideSourcePolicy.DISABLED)

        val on = off.apply(ContentSwitch.GUIDE, enabled = true)
        assertThat(on.guideSourcePolicy).isEqualTo(GuideSourcePolicy.PROVIDER_ONLY)
    }

    @Test
    fun `a guide that was stored as DISABLED comes back as Auto`() {
        val state = ProviderSetupState(
            guideSourcePolicy = GuideSourcePolicy.DISABLED,
            guidePolicyWhenOn = GuideSourcePolicy.DISABLED
        ).apply(ContentSwitch.GUIDE, enabled = true)
        assertThat(state.guideSourcePolicy).isEqualTo(GuideSourcePolicy.AUTO)
    }

    @Test
    fun `the guide cannot be turned on while Live TV is off, and keeps its source`() {
        val state = ProviderSetupState(
            disabledContentSections = setOf(ProviderContentSection.LIVE),
            guideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY
        )
        assertThat(state.contentPolicy(xtream).isOn(ContentSwitch.GUIDE)).isFalse()
        assertThat(state.changeContentSwitch(xtream, ContentSwitch.GUIDE, enabled = true))
            .isEqualTo(ContentSwitchChange.GuideNeedsLive)

        val liveBack = state.apply(ContentSwitch.LIVE, enabled = true)
        assertThat(liveBack.contentPolicy(xtream).isOn(ContentSwitch.GUIDE)).isTrue()
        assertThat(liveBack.guideSourcePolicy).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
    }

    @Test
    fun `an edit lists the sections it turns off, and Live covers the guide`() {
        val edit = ProviderSetupState(isEditing = true)
        val moviesOff = edit.apply(ContentSwitch.MOVIES, enabled = false)
        assertThat(moviesOff.contentSwitchesTurnedOff(xtream)).containsExactly(ContentSwitch.MOVIES)

        val liveOff = edit.apply(ContentSwitch.LIVE, enabled = false)
        assertThat(liveOff.contentSwitchesTurnedOff(xtream)).containsExactly(ContentSwitch.LIVE)

        val guideOff = edit.apply(ContentSwitch.GUIDE, enabled = false)
        assertThat(guideOff.contentSwitchesTurnedOff(xtream)).containsExactly(ContentSwitch.GUIDE)
    }

    @Test
    fun `nothing is listed for a new provider, a section turned back on, or M3U`() {
        val newProvider = ProviderSetupState().apply(ContentSwitch.MOVIES, enabled = false)
        assertThat(newProvider.contentSwitchesTurnedOff(xtream)).isEmpty()

        val alreadyOff = ProviderSetupState(
            isEditing = true,
            disabledContentSections = setOf(ProviderContentSection.SERIES),
            originalDisabledContentSections = setOf(ProviderContentSection.SERIES)
        )
        assertThat(alreadyOff.contentSwitchesTurnedOff(xtream)).isEmpty()

        val m3u = ProviderSetupState(
            isEditing = true,
            disabledContentSections = setOf(ProviderContentSection.LIVE)
        )
        assertThat(m3u.contentSwitchesTurnedOff(ProviderType.M3U)).isEmpty()
    }
}
