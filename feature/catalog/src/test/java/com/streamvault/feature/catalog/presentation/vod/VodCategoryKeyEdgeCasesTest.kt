package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import org.junit.Test

class VodCategoryKeyEdgeCasesTest {
    private val action = Category(id = 12L, name = "Action", type = ContentType.MOVIE)
    private val weekend = Category(id = -5L, name = "Weekend", type = ContentType.MOVIE, isVirtual = true)

    @Test
    fun `malformed provider and group keys carry no id`() {
        assertThat(VodCategoryKey("provider:abc").providerCategoryId).isNull()
        assertThat(VodCategoryKey("provider:").providerCategoryId).isNull()
        assertThat(VodCategoryKey("provider:12:extra").providerCategoryId).isNull()
        assertThat(VodCategoryKey("group:").customGroupCategoryId).isNull()
        assertThat(VodCategoryKey("group:x").customGroupCategoryId).isNull()
    }

    @Test
    fun `negative ids round trip for both key kinds`() {
        assertThat(VodCategoryKey.provider(-7L).providerCategoryId).isEqualTo(-7L)
        assertThat(VodCategoryKey("group:-5").customGroupCategoryId).isEqualTo(-5L)
    }

    @Test
    fun `provider and group keys with the same number are different keys`() {
        val provider = VodCategoryKey.provider(5L)
        val group = VodCategoryKey("group:5")

        assertThat(provider).isNotEqualTo(group)
        assertThat(provider.customGroupCategoryId).isNull()
        assertThat(group.providerCategoryId).isNull()
    }

    @Test
    fun `unresolved name keys never resolve to a category even when the name is numeric`() {
        val key = VodCategoryKey.unresolvedName("12")

        assertThat(key.providerCategoryId).isNull()
        assertThat(key.customGroupCategoryId).isNull()
        assertThat(vodCategoryForKey(key, listOf(action), listOf(weekend))).isNull()
    }

    @Test
    fun `key toString is its raw value`() {
        assertThat(VodCategoryKey.provider(12L).toString()).isEqualTo("provider:12")
    }

    @Test
    fun `non virtual category with the favorites sentinel id is still a provider key`() {
        val provider = Category(id = VodBrowseDefaults.FAVORITES_SENTINEL_ID, name = "Odd", type = ContentType.MOVIE)

        assertThat(VodCategoryKey.of(provider))
            .isEqualTo(VodCategoryKey.provider(VodBrowseDefaults.FAVORITES_SENTINEL_ID))
    }

    @Test
    fun `all reserved browse keys are distinct`() {
        val keys = listOf(
            VodBrowseDefaults.FAVORITES_CATEGORY,
            VodBrowseDefaults.UNCATEGORIZED_CATEGORY,
            VodBrowseDefaults.FULL_LIBRARY_CATEGORY,
            VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY,
            VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY,
            VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY,
            VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY,
            VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY
        )

        assertThat(keys.toSet()).hasSize(keys.size)
        assertThat(keys.all { it.value.startsWith(VodCategoryKey.RESERVED_PREFIX) }).isTrue()
    }

    @Test
    fun `label prefers the snapshot then the provider list then the custom list`() {
        val providerKey = VodCategoryKey.provider(12L)
        val groupKey = VodCategoryKey.custom(weekend)

        assertThat(vodCategoryLabel(providerKey, mapOf(providerKey to "Snapshot"), listOf(action), emptyList()))
            .isEqualTo("Snapshot")
        assertThat(vodCategoryLabel(providerKey, emptyMap(), listOf(action), listOf(weekend))).isEqualTo("Action")
        assertThat(vodCategoryLabel(groupKey, emptyMap(), listOf(action), listOf(weekend))).isEqualTo("Weekend")
    }

    @Test
    fun `label is null for reserved keys and categories that disappeared`() {
        assertThat(vodCategoryLabel(VodBrowseDefaults.FAVORITES_CATEGORY, emptyMap(), listOf(action), listOf(weekend)))
            .isNull()
        assertThat(vodCategoryLabel(VodCategoryKey.provider(99L), emptyMap(), listOf(action), listOf(weekend))).isNull()
        assertThat(vodCategoryLabel(VodCategoryKey("group:-77"), emptyMap(), listOf(action), listOf(weekend))).isNull()
    }

    @Test
    fun `reserved snapshot label is returned for a reserved key`() {
        val key = VodBrowseDefaults.UNCATEGORIZED_CATEGORY

        assertThat(vodCategoryLabel(key, mapOf(key to "Other"), emptyList(), emptyList())).isEqualTo("Other")
    }

    @Test
    fun `category for key is null for null reserved and vanished keys`() {
        assertThat(vodCategoryForKey(null, listOf(action), listOf(weekend))).isNull()
        assertThat(vodCategoryForKey(VodBrowseDefaults.FULL_LIBRARY_CATEGORY, listOf(action), listOf(weekend))).isNull()
        assertThat(vodCategoryForKey(VodCategoryKey.provider(404L), listOf(action), listOf(weekend))).isNull()
    }

    @Test
    fun `a provider key never resolves into the custom list`() {
        val clash = Category(id = 12L, name = "Clash", type = ContentType.MOVIE, isVirtual = true)

        assertThat(vodCategoryForKey(VodCategoryKey.provider(12L), emptyList(), listOf(clash))).isNull()
    }
}
