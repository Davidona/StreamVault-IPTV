package com.streamvault.feature.provider.setup

import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType

/** One row of the "Content" block on the add/edit screen (Xtream and Stalker only). */
internal enum class ContentSwitch { LIVE, MOVIES, SERIES, MOVIES_AND_SERIES, GUIDE }

/** Only Xtream and Stalker have content switches; M3U and Jellyfin keep every section on. */
internal fun SourceType.showsContentSwitches(): Boolean =
    this == SourceType.XTREAM || this == SourceType.STALKER

internal fun SourceType.contentProviderType(): ProviderType = when (this) {
    SourceType.XTREAM -> ProviderType.XTREAM_CODES
    SourceType.STALKER -> ProviderType.STALKER_PORTAL
    SourceType.M3U_URL, SourceType.M3U_FILE -> ProviderType.M3U
    SourceType.JELLYFIN -> ProviderType.JELLYFIN
}

/**
 * The rows to show. A unified VOD catalogue gets one "Movies & series" row (D9). A new provider's
 * layout is not known yet, so it always gets separate Movies and Series rows.
 */
internal fun contentSwitches(catalogLayout: CatalogLayout): List<ContentSwitch> =
    if (catalogLayout == CatalogLayout.UNIFIED_VOD) {
        listOf(ContentSwitch.LIVE, ContentSwitch.MOVIES_AND_SERIES, ContentSwitch.GUIDE)
    } else {
        listOf(ContentSwitch.LIVE, ContentSwitch.MOVIES, ContentSwitch.SERIES, ContentSwitch.GUIDE)
    }

internal fun ProviderSetupState.contentPolicy(type: ProviderType): ProviderContentPolicy =
    ProviderContentPolicy(
        type = type,
        catalogLayout = catalogLayout,
        disabled = ProviderContentPolicy.normalize(disabledContentSections),
        guideSourcePolicy = guideSourcePolicy
    )

internal fun ProviderSetupState.originalContentPolicy(type: ProviderType): ProviderContentPolicy =
    ProviderContentPolicy(
        type = type,
        catalogLayout = catalogLayout,
        disabled = ProviderContentPolicy.normalize(originalDisabledContentSections),
        guideSourcePolicy = originalGuideSourcePolicy
    )

internal fun ProviderContentPolicy.isOn(switch: ContentSwitch): Boolean = when (switch) {
    ContentSwitch.LIVE -> liveEnabled
    ContentSwitch.MOVIES -> isEnabled(ProviderContentSection.MOVIES)
    ContentSwitch.SERIES -> isEnabled(ProviderContentSection.SERIES)
    ContentSwitch.MOVIES_AND_SERIES -> vodEnabled
    ContentSwitch.GUIDE -> guideEnabled
}

/** The stored sections a switch writes. Guide is not a section: it is stored in the guide policy (D2). */
internal fun ContentSwitch.sections(): Set<ProviderContentSection> = when (this) {
    ContentSwitch.LIVE -> setOf(ProviderContentSection.LIVE)
    ContentSwitch.MOVIES -> setOf(ProviderContentSection.MOVIES)
    ContentSwitch.SERIES -> setOf(ProviderContentSection.SERIES)
    ContentSwitch.MOVIES_AND_SERIES -> setOf(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)
    ContentSwitch.GUIDE -> emptySet()
}

/** Result of flipping one switch. */
internal sealed interface ContentSwitchChange {
    data class Applied(
        val disabledContentSections: Set<ProviderContentSection>?,
        val guideSourcePolicy: GuideSourcePolicy,
        val guidePolicyWhenOn: GuideSourcePolicy
    ) : ContentSwitchChange

    /** Turning this off would leave no Live TV, Movies or Series (D8): nothing changes. */
    data object LastSectionBlocked : ContentSwitchChange

    /** The Guide cannot be turned on while Live TV is off (D5). */
    data object GuideNeedsLive : ContentSwitchChange
}

internal fun ProviderSetupState.changeContentSwitch(
    type: ProviderType,
    switch: ContentSwitch,
    enabled: Boolean
): ContentSwitchChange {
    if (switch == ContentSwitch.GUIDE) {
        if (enabled && !contentPolicy(type).liveEnabled) return ContentSwitchChange.GuideNeedsLive
        val remembered = guidePolicyWhenOn.takeIf { it != GuideSourcePolicy.DISABLED } ?: GuideSourcePolicy.AUTO
        return ContentSwitchChange.Applied(
            disabledContentSections = disabledContentSections,
            guideSourcePolicy = if (enabled) remembered else GuideSourcePolicy.DISABLED,
            guidePolicyWhenOn = if (enabled) remembered else guideSourcePolicy.takeIf { it != GuideSourcePolicy.DISABLED } ?: remembered
        )
    }
    val current = ProviderContentPolicy.normalize(disabledContentSections)
    val next = if (enabled) current - switch.sections() else current + switch.sections()
    val nextPolicy = contentPolicy(type).copy(disabled = next)
    if (!nextPolicy.hasAnyContentEnabled) return ContentSwitchChange.LastSectionBlocked
    return ContentSwitchChange.Applied(
        disabledContentSections = ProviderContentPolicy.toStored(next),
        guideSourcePolicy = guideSourcePolicy,
        guidePolicyWhenOn = guidePolicyWhenOn
    )
}

/**
 * Switches that were on when the edit started and are off now, in row order. Their data is deleted
 * on save, so the screen asks first (D6). Empty for a new provider.
 */
internal fun ProviderSetupState.contentSwitchesTurnedOff(type: ProviderType): List<ContentSwitch> {
    if (!isEditing) return emptyList()
    val before = originalContentPolicy(type)
    val after = contentPolicy(type)
    if (!after.sectionsSwitchable) return emptyList()
    return contentSwitches(catalogLayout).filter { switch ->
        // Turning Live off removes the guide with it, so the Guide row is only listed on its own.
        val coveredByLive = switch == ContentSwitch.GUIDE && before.liveEnabled && !after.liveEnabled
        before.isOn(switch) && !after.isOn(switch) && !coveredByLive
    }
}
