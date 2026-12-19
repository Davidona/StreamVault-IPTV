package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.model.Category

/**
 * Stable identity of a VOD browse category (shelf, rail entry, "See all" target).
 *
 * Provider categories are keyed by their provider category id and user groups by their
 * group id, so two categories that share a display name stay separate. Built-in entries
 * (favorites, full library, Trakt lists, uncategorized search results) use reserved keys
 * from [VodBrowseDefaults]. Display text always comes from the category name, never from
 * the key.
 */
@JvmInline
value class VodCategoryKey(val value: String) {
    /** Provider category id for a provider key, null for every other key. */
    val providerCategoryId: Long?
        get() = value.takeIf { it.startsWith(PROVIDER_PREFIX) }
            ?.removePrefix(PROVIDER_PREFIX)
            ?.toLongOrNull()

    /** Stored (negative) custom-group category id for a group key, null otherwise. */
    val customGroupCategoryId: Long?
        get() = value.takeIf { it.startsWith(GROUP_PREFIX) }
            ?.removePrefix(GROUP_PREFIX)
            ?.toLongOrNull()

    override fun toString(): String = value

    companion object {
        private const val PROVIDER_PREFIX = "provider:"
        private const val GROUP_PREFIX = "group:"
        internal const val RESERVED_PREFIX = "virtual:"

        fun provider(categoryId: Long): VodCategoryKey = VodCategoryKey("$PROVIDER_PREFIX$categoryId")

        /** Key for a user group or the built-in favorites entry from the custom-category list. */
        fun custom(category: Category): VodCategoryKey =
            if (category.id == VodBrowseDefaults.FAVORITES_SENTINEL_ID) {
                VodBrowseDefaults.FAVORITES_CATEGORY
            } else {
                VodCategoryKey("$GROUP_PREFIX${category.id}")
            }

        /**
         * Search-result bucket for items that carry a category name but no category id.
         * It only groups those items; it never resolves to a provider category.
         */
        fun unresolvedName(name: String): VodCategoryKey = VodCategoryKey("$NAME_PREFIX$name")

        private const val NAME_PREFIX = "name:"

        /** Key for a category whose origin is only known from the model itself. */
        fun of(category: Category): VodCategoryKey =
            if (category.isVirtual) custom(category) else provider(category.id)
    }
}

/**
 * Resolves the display name of a key from the snapshot labels and the current category lists.
 * Returns null for reserved keys that have no stored name (callers localize those).
 */
fun vodCategoryLabel(
    key: VodCategoryKey,
    snapshotLabels: Map<VodCategoryKey, String>,
    providerCategories: List<Category>,
    customCategories: List<Category>
): String? =
    snapshotLabels[key]
        ?: key.providerCategoryId?.let { id -> providerCategories.firstOrNull { it.id == id }?.oneLineLabel }
        ?: key.customGroupCategoryId?.let { id -> customCategories.firstOrNull { it.id == id }?.name }

/** Finds the provider or custom category a key points at. */
fun vodCategoryForKey(
    key: VodCategoryKey?,
    providerCategories: List<Category>,
    customCategories: List<Category>
): Category? {
    key ?: return null
    key.providerCategoryId?.let { id -> return providerCategories.firstOrNull { it.id == id } }
    key.customGroupCategoryId?.let { id -> return customCategories.firstOrNull { it.id == id } }
    return null
}
