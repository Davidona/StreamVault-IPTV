package com.streamvault.feature.live.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.streamvault.core.ui.components.rememberSearchResults
import com.streamvault.domain.util.SearchTextMatcher
import com.streamvault.domain.util.SearchableList
import com.streamvault.domain.util.SearchableText
import java.time.Duration
import java.time.Instant

internal val SportType.discoveryKey: String
    get() = if (this == SportType.UNKNOWN) SportType.OTHER.name else name

/** Some guides send escaped line breaks as literal text. Keep those out of the UI. */
internal fun sportsDescriptionForPresentation(description: String): String = description
    .replace("\\r\\n", "\n")
    .replace("\\n", "\n")
    .replace("\\r", "\n")
    .replace("\r\n", "\n")
    .trim()

/** The events the hub shows. */
internal fun visibleSportsEvents(state: SportsHubUiState): List<SportsEvent> {
    val query = sportsSearchMatchers(state.searchQuery)
    return state.events.filter { it.matchesDiscovery(state, query) }
}

/** One matcher per word, built once per search. */
private fun sportsSearchMatchers(query: String): List<SearchTextMatcher> =
    SportsTextNormalizer.normalize(query).split(' ').filter(String::isNotBlank).map(::SearchTextMatcher)

private fun SportsEvent.matchesDiscovery(state: SportsHubUiState, query: List<SearchTextMatcher>): Boolean {
    if (sport.discoveryKey in state.excludedSports || leagueFilterKey in state.excludedLeagues) return false
    if (!matches(state.selectedSportFilter)) return false
    if (state.selectedLeagueFilter != null && leagueFilterKey != state.selectedLeagueFilter) return false
    if (query.isEmpty()) return true
    val text = SearchableText(SportsTextNormalizer.normalize(buildList {
        add(title)
        league?.let(::add)
        competitors.forEach { add(it.displayName); add(it.canonicalName) }
        provenance.score?.value?.scores?.forEach { add(it.competitor.name) }
        provenance.teamMetadata?.value?.forEach { add(it.team.name) }
    }.joinToString(" ")))
    return query.all { it.matches(text) }
}

/** The leagues of the inclusions dialog by shown name, narrowed by its search box. */
@Composable
internal fun rememberInclusionLeagues(state: SportsHubUiState, query: String): List<Map.Entry<String, String>> {
    val localizedNames = sportsLeagueLabels()
    val leagues = remember(state.excludedLeagues, state.knownLeagues, localizedNames) {
        (state.excludedLeagues.associateWith { it } + state.knownLeagues)
            .mapValues { (id, name) -> localizedNames[id] ?: name }.entries
            .sortedBy { it.value }
    }
    return rememberSearchResults(leagues, SportsTextNormalizer.normalize(query)) {
        SearchableList(it, { league -> SportsTextNormalizer.normalize(league.value) })::filter
    }
}

/** The large card: a match still to be watched comes before one that is already over. */
internal fun sportsFeaturedEvent(events: List<SportsEvent>): SportsEvent =
    events.firstOrNull { it.competitors.size == 2 && !it.isGameOver }
        ?: events.firstOrNull { !it.isGameOver }
        ?: events.first()

/** Keep recent enrichment when a refresh has only partial data, without keeping old fixtures. */
internal fun retainSportsPresentation(event: SportsEvent, previous: SportsEvent?, now: Instant): SportsEvent {
    if (previous == null || previous.id != event.id || previous.sport != event.sport) return event
    if (Duration.ofMillis(event.startTime - previous.startTime).abs() > Duration.ofHours(2)) return event
    val identities = event.competitors.map { it.canonicalName }.toSet()
    if (identities.isEmpty() || identities != previous.competitors.map { it.canonicalName }.toSet()) return event
    val oldScore = previous.provenance.score?.takeIf { score ->
        score.updatedAt?.let { !it.isBefore(now.minus(Duration.ofMinutes(10))) } == true
    }
    val score = event.provenance.score ?: oldScore?.copy(isStale = true)
    val status = event.provenance.status ?: previous.provenance.status?.takeIf { oldScore != null }
    return event.copy(
        competitors = event.competitors.map { competitor ->
            competitor.copy(logoUrl = competitor.logoUrl ?: previous.competitors
                .firstOrNull { it.canonicalName == competitor.canonicalName }?.logoUrl)
        },
        provenance = event.provenance.copy(
            sources = event.provenance.sources + listOfNotNull(score?.source, status?.source),
            score = score,
            status = status,
        ),
    )
}
