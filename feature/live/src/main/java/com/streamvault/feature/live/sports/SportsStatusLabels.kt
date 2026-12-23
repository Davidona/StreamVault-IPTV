package com.streamvault.feature.live.sports

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.sports.provider.ProviderGameState
import com.streamvault.domain.sports.provider.ProviderGameStatus
import com.streamvault.feature.live.R

/** Periods that read the same on scoreboards everywhere; anything longer is a provider code. */
private val scoreboardPeriodPattern = Regex("Q[1-4]|P[1-3]|OT|HT|ET")

/** What a card says about a match: a localized [label], then [providerText] as the provider wrote it. */
internal data class SportsStatusLine(@StringRes val label: Int?, val providerText: List<String>)

/**
 * Provider status codes are not shown: the state has its own label. A scheduled match needs none (the
 * time says it) and neither does a live one (the LIVE badge says it). Only for an unknown state is the
 * provider's own wording all there is.
 */
internal fun sportsStatusLine(status: ProviderGameStatus): SportsStatusLine {
    val label = when (status.state) {
        ProviderGameState.SCHEDULED, ProviderGameState.LIVE, ProviderGameState.UNKNOWN -> null
        ProviderGameState.STARTED_UNCONFIRMED -> R.string.live_sports_status_unconfirmed
        ProviderGameState.SUSPENDED -> R.string.live_sports_status_suspended
        ProviderGameState.DELAYED -> R.string.live_sports_status_delayed
        ProviderGameState.POSTPONED -> R.string.live_sports_status_postponed
        ProviderGameState.CANCELLED -> R.string.live_sports_status_cancelled
        ProviderGameState.FINAL -> R.string.live_sports_status_finished
    }
    val providerText = when (status.state) {
        ProviderGameState.LIVE, ProviderGameState.SUSPENDED ->
            listOf(status.period?.trim()?.takeIf(scoreboardPeriodPattern::matches), status.clock)
        ProviderGameState.UNKNOWN -> listOf(status.period, status.clock, status.detail)
        else -> emptyList()
    }
    return SportsStatusLine(label, providerText.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct())
}

/** The line beside the league that says how the match stands; empty when there is nothing to add. */
@Composable
internal fun sportsStatusText(status: ProviderGameStatus): String {
    val line = sportsStatusLine(status)
    val label = line.label?.let { stringResource(it) }
    return (listOfNotNull(label) + line.providerText).joinToString(" · ")
}
