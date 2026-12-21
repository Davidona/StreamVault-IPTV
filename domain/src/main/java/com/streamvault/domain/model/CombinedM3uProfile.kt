package com.streamvault.domain.model

data class CombinedM3uProfile(
    val id: Long = 0,
    /** Portable identity used by combined-source ordering; never use the local Room id. */
    val identityKey: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val members: List<CombinedM3uProfileMember> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Profiles created before these options existed keep merging Live categories by name. */
    val options: CombinedSourceOptions = CombinedSourceOptions(mergeLiveCategories = true)
) {
    init {
        require(name.isNotBlank()) { "Combined profile name must not be blank" }
        require(identityKey.isNotBlank()) { "Combined profile identity must not be blank" }
    }
}

/**
 * Per-profile choices from the create/edit dialog.
 * - [mergeLiveCategories]: true merges same-named Live categories across members; false lists each
 *   member's categories separately as "Provider › Category".
 * - [includeMovies] / [includeSeries]: true combines that section across members; false shows the first
 *   enabled member only.
 */
data class CombinedSourceOptions(
    val mergeLiveCategories: Boolean = false,
    val includeMovies: Boolean = false,
    val includeSeries: Boolean = false
)

data class CombinedM3uProfileMember(
    val id: Long = 0,
    val profileId: Long,
    val providerId: Long,
    val priority: Int,
    val enabled: Boolean = true,
    val providerName: String = ""
)

sealed interface ActiveLiveSource {
    data class ProviderSource(
        val providerId: Long
    ) : ActiveLiveSource

    data class CombinedM3uSource(
        val profileId: Long
    ) : ActiveLiveSource
}

/**
 * One entry of the Live TV source switcher. [providerType] is set for a single provider and null for a combined
 * M3U profile; the UI turns it into a localized label, so the domain carries no display text beyond the user's names.
 */
data class ActiveLiveSourceOption(
    val source: ActiveLiveSource,
    val title: String,
    val providerType: ProviderType? = null,
    val isEnabled: Boolean = true,
    /** A hand-made playlist (see [ManagedPlaylists]): labelled "Playlist" instead of its provider type. */
    val isManagedPlaylist: Boolean = false
)

data class CombinedCategoryBinding(
    val providerId: Long,
    val providerName: String,
    val categoryId: Long
)

data class CombinedCategory(
    val category: Category,
    val bindings: List<CombinedCategoryBinding>
)

val COMBINABLE_PROVIDER_TYPES: Set<ProviderType> =
    setOf(ProviderType.M3U, ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL)

val ProviderType.isCombinable: Boolean get() = this in COMBINABLE_PROVIDER_TYPES

enum class CombinedSourceFailure {
    NAME_REQUIRED,
    NO_PROVIDERS_SELECTED,
    UNSUPPORTED_PROVIDER_TYPE,
    PROFILE_NOT_FOUND,
    PROVIDER_NOT_FOUND,
    MEMBER_NOT_FOUND,
    INVALID_ORDER,
    STORAGE_FAILURE
}

class CombinedSourceException(
    val failure: CombinedSourceFailure,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
