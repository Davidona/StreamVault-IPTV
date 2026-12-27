package com.streamvault.feature.live.home

import android.content.res.Resources
import androidx.compose.runtime.Composable
import com.streamvault.core.ui.localization.allChannelsCategoryName
import com.streamvault.core.ui.localization.favoritesCategoryName
import com.streamvault.core.ui.localization.providerCategoryName
import com.streamvault.core.ui.localization.recentCategoryName
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.util.SearchTextMatcher
import com.streamvault.domain.util.SearchableList

// Virtual names are matched by id, never by text: a user group may legitimately be called "Favorites".
@Composable
fun Category.localizedName(): String = when (id) {
    VirtualCategoryIds.FAVORITES -> favoritesCategoryName()
    VirtualCategoryIds.RECENT -> recentCategoryName()
    ChannelRepository.ALL_CHANNELS_ID -> allChannelsCategoryName()
    else -> providerCategoryName(displayName ?: name)
}

/** [localizedName] for code that cannot compose, such as lists built inside `remember`. */
fun Category.localizedName(resources: Resources): String = when (id) {
    VirtualCategoryIds.FAVORITES -> favoritesCategoryName(resources)
    VirtualCategoryIds.RECENT -> recentCategoryName(resources)
    ChannelRepository.ALL_CHANNELS_ID -> allChannelsCategoryName(resources)
    else -> providerCategoryName(resources, displayName ?: name)
}

/** Matches the stored name and the shown one, so a user can type either "Favorites" or its translation. */
fun categoryMatchesSearch(query: String, storedName: String, displayName: String): Boolean =
    query.isEmpty() || SearchTextMatcher(query).let { it.matches(storedName) || it.matches(displayName) }

/** [categoryMatchesSearch] against the name the category is shown with. */
fun Category.matchesSearch(query: String, resources: Resources): Boolean =
    categoryMatchesSearch(query, name, localizedName(resources))

/** The [categoryMatchesSearch] rule for a whole list. */
fun categorySearch(categories: List<Category>, resources: Resources): suspend (String) -> List<Category> =
    SearchableList(categories, { it.name }, { it.localizedName(resources) })::filter
