package com.streamvault.feature.live.sports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.Channel
import com.streamvault.domain.streamcheck.ChannelStreamChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
internal class SportsHubViewModel @Inject constructor(
    private val repository: SportsHubRepository,
    private val streamChecker: ChannelStreamChecker,
) : ViewModel() {
    init {
        repository.refreshPresentationNow()
        streamChecker.dropStaleResults()
    }

    val channelChecks = streamChecker.states
    val channelCheckProgress = streamChecker.progress
    val channelCheckRanking = streamChecker.ranking

    fun checkChannels(channels: List<Channel>) = streamChecker.start(viewModelScope, channels)
    fun stopChannelCheck() = streamChecker.stop()

    val uiState = repository.uiState

    fun setSearchQuery(query: String) = repository.setSearchQuery(query)
    fun setSportIncluded(sport: SportType, included: Boolean) = repository.setSportIncluded(sport, included)
    fun setLeagueIncluded(league: String, included: Boolean) = repository.setLeagueIncluded(league, included)
    fun resetInclusions() = repository.resetInclusions()
    fun retry() = repository.retry()
    fun selectTimeRange(range: SportsTimeRange) = repository.selectTimeRange(range)
    fun selectSportFilter(filter: SportsSportFilter) = repository.selectSportFilter(filter)
    fun selectLeagueFilter(league: String?) = repository.selectLeagueFilter(league)
    suspend fun searchChannels(event: SportsEvent, query: String) = repository.searchChannels(event, query)
    suspend fun rememberChannelForEvent(event: SportsEvent, broadcast: SportsBroadcast) =
        repository.rememberChannelForEvent(event, broadcast)
    suspend fun forgetChannelForEvent(event: SportsEvent) = repository.forgetChannelForEvent(event)
    suspend fun loadStandings(event: SportsEvent) = repository.loadStandings(event)
    suspend fun loadExtraDetails(event: SportsEvent) = repository.loadExtraDetails(event)
}
