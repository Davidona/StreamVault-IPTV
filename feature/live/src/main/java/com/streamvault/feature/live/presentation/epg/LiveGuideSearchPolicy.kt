package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.searchNames
import com.streamvault.domain.util.SearchableList

/** The channels whose name or category matches the guide search. */
fun liveGuideMetadataSearch(channels: List<Channel>): SearchableList<Channel> =
    SearchableList.ofNames(channels) { it.searchNames + listOfNotNull(it.categoryName) }
