package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.matchesNameSearch

fun matchesLiveGuideMetadataSearch(channel: Channel, searchQuery: String): Boolean =
    channel.matchesNameSearch(searchQuery) ||
        channel.categoryName?.contains(searchQuery, ignoreCase = true) == true
