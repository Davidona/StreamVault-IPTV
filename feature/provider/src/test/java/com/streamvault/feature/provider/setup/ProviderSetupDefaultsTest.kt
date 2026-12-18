package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerCatalogLoadOrder
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerCompatibilityProfileIds
import org.junit.Test

class ProviderSetupDefaultsTest {

    @Test
    fun `a fresh setup state matches the shared defaults`() {
        val state = ProviderSetupState()
        assertThat(state.epgSyncMode).isEqualTo(ProviderSetupDefaults.epgSyncMode)
        assertThat(state.stalkerCatalogMode).isEqualTo(ProviderSetupDefaults.stalkerCatalogMode)
        assertThat(state.stalkerCatalogLoadOrder).isEqualTo(ProviderSetupDefaults.stalkerCatalogLoadOrder)
        assertThat(state.xtreamLiveSyncMode).isEqualTo(ProviderSetupDefaults.xtreamLiveSyncMode)
        assertThat(state.guideSourcePolicy).isEqualTo(ProviderSetupDefaults.guideSourcePolicy)
        assertThat(state.channelLogoSourcePolicy).isEqualTo(ProviderSetupDefaults.channelLogoSourcePolicy)
        assertThat(state.m3uVodClassificationEnabled).isEqualTo(ProviderSetupDefaults.m3uVodClassificationEnabled)
    }

    @Test
    fun `untouched providers of every type do not open Advanced`() {
        for (type in SourceType.entries) {
            assertThat(hasNonDefaultAdvancedSelection(options(type))).isFalse()
        }
    }

    @Test
    fun `background EPG, background index and VOD classification off are defaults, not customizations`() {
        // Regression: the old check treated BACKGROUND (Xtream/M3U), BACKGROUND_INDEX (Stalker)
        // and VOD classification off (M3U) as customized, so Advanced opened on almost every edit.
        val state = ProviderSetupState(
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
            stalkerCatalogMode = StalkerCatalogMode.BACKGROUND_INDEX,
            m3uVodClassificationEnabled = false
        )
        for (type in SourceType.entries) {
            assertThat(hasNonDefaultAdvancedSelection(options(type, state))).isFalse()
        }
    }

    @Test
    fun `each changed option opens Advanced for the source types that show it`() {
        val cases = listOf(
            ProviderSetupState(epgSyncMode = ProviderEpgSyncMode.UPFRONT) to
                setOf(SourceType.XTREAM, SourceType.STALKER, SourceType.M3U_URL, SourceType.M3U_FILE),
            ProviderSetupState(guideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY) to
                setOf(SourceType.XTREAM, SourceType.STALKER, SourceType.M3U_URL, SourceType.M3U_FILE),
            ProviderSetupState(channelLogoSourcePolicy = ChannelLogoSourcePolicy.EPG_ONLY) to
                setOf(SourceType.XTREAM, SourceType.STALKER, SourceType.M3U_URL, SourceType.M3U_FILE),
            ProviderSetupState(xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.STREAM_ALL) to
                setOf(SourceType.XTREAM),
            ProviderSetupState(m3uVodClassificationEnabled = true) to
                setOf(SourceType.M3U_URL, SourceType.M3U_FILE),
            ProviderSetupState(stalkerCatalogMode = StalkerCatalogMode.ON_DEMAND) to
                setOf(SourceType.STALKER),
            ProviderSetupState(stalkerCatalogLoadOrder = StalkerCatalogLoadOrder.MOVIES_FIRST) to
                setOf(SourceType.STALKER)
        )
        for ((state, openFor) in cases) {
            for (type in SourceType.entries) {
                assertThat(hasNonDefaultAdvancedSelection(options(type, state)))
                    .isEqualTo(type in openFor)
            }
        }
    }

    @Test
    fun `typed advanced fields open Advanced only where they are shown`() {
        val userAgent = options(SourceType.XTREAM).copy(httpUserAgent = "UA")
        assertThat(hasNonDefaultAdvancedSelection(userAgent)).isTrue()
        assertThat(hasNonDefaultAdvancedSelection(userAgent.copy(sourceType = SourceType.STALKER))).isFalse()

        val headers = options(SourceType.STALKER).copy(httpHeaders = "X-A: 1")
        assertThat(hasNonDefaultAdvancedSelection(headers)).isTrue()

        val stalker = options(SourceType.STALKER)
        assertThat(hasNonDefaultAdvancedSelection(stalker.copy(stalkerAuthMode = StalkerAuthMode.MAC_ONLY))).isTrue()
        assertThat(hasNonDefaultAdvancedSelection(stalker.copy(stalkerSerialNumber = "SN1"))).isTrue()
        assertThat(hasNonDefaultAdvancedSelection(stalker.copy(stalkerProxyEnabled = true))).isTrue()
        assertThat(hasNonDefaultAdvancedSelection(stalker.copy(stalkerSerialNumber = "SN1", sourceType = SourceType.XTREAM))).isFalse()
    }

    @Test
    fun `MAG type field shows only when no named model overrides it`() {
        assertThat(showsStalkerMagTypeField(StalkerCompatibilityProfileIds.AUTO)).isTrue()
        assertThat(showsStalkerMagTypeField(StalkerCompatibilityProfileIds.CUSTOM)).isTrue()
        assertThat(showsStalkerMagTypeField("")).isTrue()
        assertThat(showsStalkerMagTypeField("unknown.profile")).isTrue()
        for (named in listOf(
            StalkerCompatibilityProfileIds.CLASSIC_MAG250_GENERIC,
            StalkerCompatibilityProfileIds.CLASSIC_MAG250_LEGACY,
            StalkerCompatibilityProfileIds.CLASSIC_MAG254_STRICT,
            StalkerCompatibilityProfileIds.CLASSIC_MAG322_MODERN
        )) {
            assertThat(showsStalkerMagTypeField(named)).isFalse()
        }
    }

    private fun options(type: SourceType, state: ProviderSetupState = ProviderSetupState()) = ProviderAdvancedOptions(
        sourceType = type,
        uiState = state,
        httpUserAgent = "",
        onHttpUserAgentChange = {},
        httpHeaders = "",
        onHttpHeadersChange = {},
        onToggleM3uVodClassification = {},
        onSelectEpgSyncMode = {},
        onSelectStalkerCatalogMode = {},
        onSelectXtreamLiveSyncMode = {},
        onSelectGuideSourcePolicy = {},
        onSelectChannelLogoSourcePolicy = {},
        username = "",
        onUsernameChange = {},
        password = "",
        onPasswordChange = {},
        stalkerAuthMode = StalkerAuthMode.AUTO,
        onStalkerAuthModeChange = {},
        stalkerMacAddress = "00:1A:79:00:00:01",
        stalkerDeviceProfile = "",
        onStalkerDeviceProfileChange = {},
        stalkerDeviceTimezone = "",
        onStalkerDeviceTimezoneChange = {},
        stalkerDeviceLocale = "",
        onStalkerDeviceLocaleChange = {},
        stalkerSerialNumber = "",
        onStalkerSerialNumberChange = {},
        stalkerDeviceId = "",
        onStalkerDeviceIdChange = {},
        stalkerDeviceId2 = "",
        onStalkerDeviceId2Change = {},
        stalkerSignature = "",
        onStalkerSignatureChange = {},
        stalkerHwVersion = "",
        onStalkerHwVersionChange = {},
        stalkerApiUserAgent = "",
        onStalkerApiUserAgentChange = {},
        stalkerPlayerUserAgent = "",
        onStalkerPlayerUserAgentChange = {},
        stalkerPlayerHeaders = "",
        onStalkerPlayerHeadersChange = {}
    )
}
