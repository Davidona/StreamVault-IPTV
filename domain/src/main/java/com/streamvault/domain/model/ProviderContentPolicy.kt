package com.streamvault.domain.model

/** A catalogue section the user can turn off per provider. The guide is controlled by [GuideSourcePolicy]. */
enum class ProviderContentSection { LIVE, MOVIES, SERIES }

/**
 * Effective per-provider content switches: the single source of truth for every sync,
 * hydration and UI gate.
 *
 * - A section the provider type cannot have is never enabled (Jellyfin has no Live TV,
 *   M3U has no separate Series catalogue).
 * - For [CatalogLayout.UNIFIED_VOD] there is one VOD catalogue: it is fetched while Movies or
 *   Series is on, and [seriesEnabled] is false because there is no separate series catalogue.
 * - The guide needs Live TV: [guideEnabled] is false while Live is off, but the stored
 *   [guideSourcePolicy] is kept so turning Live back on restores the user's guide choice.
 */
data class ProviderContentPolicy(
    val type: ProviderType,
    val catalogLayout: CatalogLayout,
    val disabled: Set<ProviderContentSection>,
    val guideSourcePolicy: GuideSourcePolicy
) {
    fun supports(section: ProviderContentSection): Boolean = when (section) {
        ProviderContentSection.LIVE -> type != ProviderType.JELLYFIN
        ProviderContentSection.MOVIES -> true
        ProviderContentSection.SERIES -> type != ProviderType.M3U
    }

    private fun isOn(section: ProviderContentSection): Boolean = supports(section) && section !in disabled

    private val unifiedVod: Boolean get() = catalogLayout == CatalogLayout.UNIFIED_VOD

    val liveEnabled: Boolean get() = isOn(ProviderContentSection.LIVE)

    /** True when the provider's VOD catalogue (movies, series, or the unified catalogue) has any work. */
    val vodEnabled: Boolean
        get() = isOn(ProviderContentSection.MOVIES) || isOn(ProviderContentSection.SERIES)

    val moviesEnabled: Boolean
        get() = if (unifiedVod) vodEnabled else isOn(ProviderContentSection.MOVIES)

    val seriesEnabled: Boolean
        get() = !unifiedVod && isOn(ProviderContentSection.SERIES)

    val guideEnabled: Boolean
        get() = liveEnabled && guideSourcePolicy != GuideSourcePolicy.DISABLED

    /** At least one supported catalogue section is on (decision D8). */
    val hasAnyContentEnabled: Boolean
        get() = ProviderContentSection.entries.any(::isOn)

    fun isEnabled(section: ProviderContentSection): Boolean = when (section) {
        ProviderContentSection.LIVE -> liveEnabled
        ProviderContentSection.MOVIES -> moviesEnabled
        ProviderContentSection.SERIES -> if (unifiedVod) vodEnabled else seriesEnabled
    }

    fun allows(contentType: ContentType): Boolean = when (contentType) {
        ContentType.LIVE -> liveEnabled
        ContentType.MOVIE -> moviesEnabled
        ContentType.VOD -> vodEnabled
        ContentType.SERIES,
        ContentType.SERIES_EPISODE -> if (unifiedVod) vodEnabled else seriesEnabled
    }

    companion object {
        /**
         * Cleans a stored set. Gson decodes a missing key as `null` and an unknown enum name as a
         * `null` element, so both are dropped here; `null` or empty means everything is on.
         */
        fun normalize(stored: Collection<ProviderContentSection?>?): Set<ProviderContentSection> =
            stored.orEmpty().filterIsInstance<ProviderContentSection>().toSet()

        /** The value to store: `null` when everything is on, so configs stay unchanged for most users. */
        fun toStored(disabled: Collection<ProviderContentSection?>?): Set<ProviderContentSection>? =
            normalize(disabled).takeIf { it.isNotEmpty() }
    }
}

fun ProviderConfiguration.contentPolicy(catalogLayout: CatalogLayout): ProviderContentPolicy =
    ProviderContentPolicy(
        type = type,
        catalogLayout = catalogLayout,
        disabled = ProviderContentPolicy.normalize(disabledContentSections),
        guideSourcePolicy = when (this) {
            is XtreamConfig -> guideSourcePolicy
            is M3uConfig -> guideSourcePolicy
            is StalkerConfig -> guideSourcePolicy
            // Jellyfin has no Live TV, so the guide is always off whatever this says.
            is JellyfinConfig -> GuideSourcePolicy.DISABLED
        }
    )

fun ProviderSnapshot.contentPolicy(): ProviderContentPolicy =
    configuration.contentPolicy(accountRuntime.catalogLayout)

fun LegacyProvider.contentPolicy(): ProviderContentPolicy =
    ProviderContentPolicy(
        type = type,
        catalogLayout = catalogLayout,
        disabled = ProviderContentPolicy.normalize(disabledContentSections),
        guideSourcePolicy = if (type == ProviderType.JELLYFIN) GuideSourcePolicy.DISABLED else guideSourcePolicy
    )
