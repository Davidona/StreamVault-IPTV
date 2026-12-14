package com.streamvault.feature.provider.setup

import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerCatalogLoadOrder
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerCompatibilityProfileIds

/**
 * The values a new provider starts with on the setup screen. [ProviderSetupState] defaults and
 * the "open Advanced on edit" check both read from here, so they cannot drift apart.
 */
internal object ProviderSetupDefaults {
    val epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND
    val stalkerCatalogMode: StalkerCatalogMode = StalkerCatalogMode.BACKGROUND_INDEX
    val stalkerCatalogLoadOrder: StalkerCatalogLoadOrder = StalkerCatalogLoadOrder.PARALLEL
    val xtreamLiveSyncMode: ProviderXtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO
    val guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO
    val channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED
    val stalkerAuthMode: StalkerAuthMode = StalkerAuthMode.AUTO
    const val m3uVodClassificationEnabled: Boolean = false
}

/**
 * True when an edited provider has any Advanced option that differs from
 * [ProviderSetupDefaults], so the Advanced section should open by itself.
 * Only options shown for [ProviderAdvancedOptions.sourceType] are considered.
 */
internal fun hasNonDefaultAdvancedSelection(options: ProviderAdvancedOptions): Boolean {
    val sourceType = options.sourceType
    val state = options.uiState
    val isXtream = sourceType == SourceType.XTREAM
    val isStalker = sourceType == SourceType.STALKER
    val isM3u = sourceType == SourceType.M3U_URL || sourceType == SourceType.M3U_FILE
    val guideAndLogo = supportsGuideAndLogoPolicy(sourceType)

    if (guideAndLogo && state.epgSyncMode != ProviderSetupDefaults.epgSyncMode) return true
    if (guideAndLogo && state.guideSourcePolicy != ProviderSetupDefaults.guideSourcePolicy) return true
    if (guideAndLogo && state.channelLogoSourcePolicy != ProviderSetupDefaults.channelLogoSourcePolicy) return true
    if (isXtream && state.xtreamLiveSyncMode != ProviderSetupDefaults.xtreamLiveSyncMode) return true
    if (isM3u && state.m3uVodClassificationEnabled != ProviderSetupDefaults.m3uVodClassificationEnabled) return true
    if ((isXtream || isM3u) && options.httpUserAgent.isNotBlank()) return true
    if ((isXtream || isStalker || isM3u) && options.httpHeaders.isNotBlank()) return true
    if (!isStalker) return false

    return state.stalkerCatalogMode != ProviderSetupDefaults.stalkerCatalogMode ||
        state.stalkerCatalogLoadOrder != ProviderSetupDefaults.stalkerCatalogLoadOrder ||
        options.stalkerAuthMode != ProviderSetupDefaults.stalkerAuthMode ||
        options.username.isNotBlank() ||
        options.password.isNotBlank() ||
        options.stalkerMacAddress.isBlank() ||
        options.stalkerDeviceProfile.isNotBlank() ||
        options.stalkerDeviceTimezone.isNotBlank() ||
        options.stalkerDeviceLocale.isNotBlank() ||
        options.stalkerSerialNumber.isNotBlank() ||
        options.stalkerDeviceId.isNotBlank() ||
        options.stalkerDeviceId2.isNotBlank() ||
        options.stalkerSignature.isNotBlank() ||
        options.stalkerHwVersion.isNotBlank() ||
        options.stalkerApiUserAgent.isNotBlank() ||
        options.stalkerPlayerUserAgent.isNotBlank() ||
        options.stalkerPlayerHeaders.isNotBlank() ||
        options.stalkerXUserAgentLink != ProviderStalkerAdvancedOptions.LINK_ETHERNET ||
        options.stalkerProxyEnabled ||
        options.stalkerProxyHost.isNotBlank() ||
        options.stalkerProxyPort.isNotBlank() ||
        options.stalkerRequestRules.isNotEmpty()
}

private val NAMED_STALKER_MODEL_IDS = setOf(
    StalkerCompatibilityProfileIds.CLASSIC_MAG250_GENERIC,
    StalkerCompatibilityProfileIds.CLASSIC_MAG250_LEGACY,
    StalkerCompatibilityProfileIds.CLASSIC_MAG254_STRICT,
    StalkerCompatibilityProfileIds.CLASSIC_MAG322_MODERN
)

/**
 * A named Stalker model sends its own MAG type and ignores the typed one, so the MAG type
 * field is only shown for Auto, Custom or an unknown id. A stored value is never cleared.
 */
internal fun showsStalkerMagTypeField(requestedProfileId: String): Boolean =
    requestedProfileId !in NAMED_STALKER_MODEL_IDS
