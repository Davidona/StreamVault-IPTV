package com.streamvault.domain.model

import kotlin.math.abs

/**
 * Ids that let a combined source stand in for one provider in the Movies and Series repositories.
 *
 * A combined source that includes Movies or Series is browsed through [scopeId]: the repositories see an id that no
 * provider has and fan out to the source's enabled members. Each member category gets a stable [categoryId] in that
 * scope, so hidden, pinned and selected categories survive restarts. Both ranges are far below every other id
 * (virtual categories, combined Live categories, real rows), so they never collide.
 */
object CombinedVodScope {
    private const val SCOPE_BASE = -9_000_000_000_000L
    private const val SCOPE_SPAN = 1_000_000_000_000L
    private const val CATEGORY_BASE = -6_000_000_000_000L
    private const val CATEGORY_SPAN = 1_000_000_000_000L

    fun scopeId(profileId: Long): Long {
        require(profileId in 1 until SCOPE_SPAN) { "profileId out of range: $profileId" }
        return SCOPE_BASE - profileId
    }

    /** The combined profile a scope id stands for, or null for a provider id. */
    fun profileIdOf(id: Long): Long? =
        if (id <= SCOPE_BASE - 1 && id > SCOPE_BASE - SCOPE_SPAN) SCOPE_BASE - id else null

    fun isScope(id: Long): Boolean = profileIdOf(id) != null

    /** Stable combined id for [categoryId] of member [providerId]; the repository keeps the reverse mapping. */
    fun categoryId(providerId: Long, categoryId: Long): Long {
        var mix = providerId * 0x9E3779B97F4A7C15uL.toLong() xor categoryId
        mix = mix xor (mix ushr 31)
        mix *= 0xBF58476D1CE4E5B9uL.toLong()
        mix = mix xor (mix ushr 29)
        return CATEGORY_BASE - abs(mix % CATEGORY_SPAN)
    }

    fun isCategory(id: Long): Boolean = id <= CATEGORY_BASE && id > CATEGORY_BASE - CATEGORY_SPAN
}

/** Whether [hiddenCombinedIds], a combined source's hidden categories, include [categoryId] of member [providerId]. */
fun isHiddenInCombined(providerId: Long, categoryId: Long?, hiddenCombinedIds: Set<Long>): Boolean =
    categoryId != null && hiddenCombinedIds.isNotEmpty() &&
        CombinedVodScope.categoryId(providerId, categoryId) in hiddenCombinedIds

/** One enabled member of the combined source behind a [VodSectionSource], highest priority first. */
data class VodSectionMember(
    val providerId: Long,
    val providerName: String,
    val providerType: ProviderType
)

/**
 * What a Movies or Series screen browses (decision 8 of the combined-sources plan).
 *
 * - [scopeId]: pass to the Movie/Series repository and to category preferences. A provider id, or a
 *   [CombinedVodScope.scopeId] when the active combined source includes this section.
 * - [provider]: the provider behind single-provider features (provider type checks, provider-only actions).
 *   For a combined source, its highest-priority enabled member.
 * - [members]: the providers whose favorites, groups and history belong to this section. One entry for a provider.
 * - [combinedProfile]: the combined source, when [scopeId] is its scope.
 */
data class VodSectionSource(
    val scopeId: Long,
    val provider: LegacyProvider,
    val members: List<VodSectionMember>,
    val combinedProfile: CombinedM3uProfile? = null
) {
    val isCombined: Boolean get() = combinedProfile != null
    val memberProviderIds: List<Long> get() = members.map(VodSectionMember::providerId)

    /**
     * [provider] as the screens' "active provider": for a combined source, its id is [scopeId] and its name the
     * combined source's. Its type is Xtream Codes, the type with no provider-specific browse handling, so M3U-only
     * actions and Stalker category heuristics stay off for a mix of providers. Favorites, groups and history must use
     * [memberProviderIds] instead, because they belong to real providers.
     */
    fun scopeProvider(): LegacyProvider = if (combinedProfile == null) provider else provider.copy(
        id = scopeId,
        name = combinedProfile.name,
        type = ProviderType.XTREAM_CODES
    )

    /** Provider name to show on a tile, only when the section spans more than one provider. */
    fun providerLabelFor(providerId: Long): String? =
        if (members.size > 1) members.firstOrNull { it.providerId == providerId }?.providerName else null
}
