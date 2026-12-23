package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.sports.provider.ProviderGameState
import com.streamvault.domain.sports.provider.SportsEventProvenance
import com.streamvault.domain.sports.provider.ProviderAttribution
import java.time.Instant

internal enum class SportType {
    FOOTBALL,
    BASKETBALL,
    AMERICAN_FOOTBALL,
    BASEBALL,
    HOCKEY,
    TENNIS,
    MOTORSPORT,
    MMA,
    BOXING,
    CRICKET,
    RUGBY,
    GOLF,
    VOLLEYBALL,
    HANDBALL,
    SNOOKER,
    DARTS,
    CYCLING,
    OTHER,
    UNKNOWN,
}

internal enum class SportsTimeRange {
    ON_NOW,
    TODAY,
    UPCOMING,
}

internal enum class SportsSportFilter {
    ALL,
    FOOTBALL,
    BASKETBALL,
    MOTORSPORT,
    OTHER,
}

internal enum class SportsClassificationReason {
    SPORTS_CATEGORY,
    SPORT_TERM,
    LEAGUE,
    SPORTS_CHANNEL,
    MATCHUP,
    COMPETITION_TERM,
    PROGRAMME_SHOW,
}

internal enum class SportsEventType {
    LIVE_EVENT,
    SCHEDULED_EVENT,
    REPLAY,
    HIGHLIGHTS,
    PREVIEW,
    PRE_GAME,
    POST_GAME,
    SPORTS_NEWS,
    SPORTS_SHOW,
    UNKNOWN,
}

internal data class SportsCompetitor(
    val displayName: String,
    val canonicalName: String = SportsAliasRegistry.normalizeTeamName(displayName),
    val logoUrl: String? = null,
)

internal data class SportsClassification(
    val isSports: Boolean,
    val isCompetitiveEvent: Boolean,
    val sport: SportType,
    val displayTitle: String,
    val competitors: List<String>,
    val league: String?,
    val categoryLabel: String?,
    val confidence: Float,
    val reasons: Set<SportsClassificationReason>,
    val eventType: SportsEventType = SportsEventType.UNKNOWN,
    val session: SportsSession? = null,
    val leagueInfo: SportsLeague? = null,
)

internal data class SportsEventCandidate(
    val program: Program,
    val channel: Channel,
    val combinedProfileId: Long?,
    val classification: SportsClassification,
    val eventIdentity: String = SportsProgrammeClassifier.eventIdentity(
        classification = classification,
        sourceKey = channel.providerId.toString() + ":" + channel.id,
    ),
)

internal data class SportsBroadcast(
    val channel: Channel,
    val combinedProfileId: Long?,
    val fallbackMatch: SportsChannelMatch? = null,
)

internal data class SportsEvent(
    val id: String,
    val title: String,
    val league: String?,
    val categoryLabel: String?,
    val description: String,
    val sport: SportType,
    val startTime: Long,
    val endTime: Long,
    val broadcasts: List<SportsBroadcast>,
    val confidence: Float,
    val competitors: List<SportsCompetitor>,
    val session: SportsSession?,
    val eventType: SportsEventType,
    val rawProgrammeRefs: List<Program>,
    val rememberedChannelKey: String? = null,
    val rememberedChannelWasAdded: Boolean = false,
    val leagueInfo: SportsLeague? = null,
    val metadataAttributionName: String? = null,
    val providerAttributions: List<ProviderAttribution> = emptyList(),
    val provenance: SportsEventProvenance = SportsEventProvenance(
        timing = com.streamvault.domain.sports.provider.SportsEventTiming(
            broadcastStart = Instant.ofEpochMilli(startTime),
            broadcastEnd = Instant.ofEpochMilli(endTime),
        ),
    ),
)

internal val SportsEvent.leagueFilterKey: String?
    get() = leagueInfo?.id ?: league?.let { SportsTextNormalizer.normalize(it).replace(' ', '-') }

/** EPG programme-window status, not independently verified match status. */
internal enum class SportsBroadcastStatus {
    UPCOMING,
    ON_AIR,
    ENDED,
}

internal fun SportsEvent.broadcastStatusAt(nowMillis: Long): SportsBroadcastStatus = when {
    nowMillis < startTime -> SportsBroadcastStatus.UPCOMING
    nowMillis < endTime -> SportsBroadcastStatus.ON_AIR
    else -> SportsBroadcastStatus.ENDED
}

/** The provider says the game is finished or will not be played, whatever its time window says. */
internal val SportsEvent.isGameOver: Boolean
    get() = when (provenance.status?.value?.state) {
        ProviderGameState.FINAL, ProviderGameState.CANCELLED, ProviderGameState.POSTPONED -> true
        else -> false
    }

internal fun SportsEvent.isLiveAt(nowMillis: Long): Boolean = when {
    isGameOver -> false
    provenance.status?.value?.state == ProviderGameState.LIVE -> true
    // Without a guide programme, nothing says that an unconfirmed game is on.
    provenance.status?.value?.state == ProviderGameState.STARTED_UNCONFIRMED && rawProgrammeRefs.isEmpty() -> false
    else -> broadcastStatusAt(nowMillis) == SportsBroadcastStatus.ON_AIR
}

/** Live, or inside its window and waiting for the provider to confirm it: worth asking again. */
internal fun SportsEvent.needsRefreshAt(nowMillis: Long): Boolean = isLiveAt(nowMillis) ||
    provenance.status?.value?.state == ProviderGameState.STARTED_UNCONFIRMED &&
    broadcastStatusAt(nowMillis) == SportsBroadcastStatus.ON_AIR

/**
 * Whether the event belongs to the selected tab. A finished, cancelled or postponed game stays in
 * "Today" all day with its state; in "On now" it stays only while a guide programme for it is on.
 */
internal fun SportsEvent.isInRange(
    range: SportsTimeRange,
    now: Long,
    startOfToday: Long,
    windowStart: Long,
    windowEnd: Long,
): Boolean = when {
    isGameOver && range == SportsTimeRange.TODAY ->
        startTime < windowEnd && (startTime >= startOfToday || endTime > now)
    isGameOver && range == SportsTimeRange.ON_NOW && rawProgrammeRefs.isEmpty() -> false
    else -> sportsTimeInRange(startTime, endTime, range, now, windowStart, windowEnd)
}

internal fun sportsTimeInRange(
    startTime: Long,
    endTime: Long,
    range: SportsTimeRange,
    now: Long,
    windowStart: Long,
    windowEnd: Long,
): Boolean = when (range) {
    SportsTimeRange.ON_NOW -> startTime <= now && endTime > now
    SportsTimeRange.TODAY -> endTime > now && startTime < windowEnd
    SportsTimeRange.UPCOMING -> startTime >= windowStart && startTime < windowEnd
}

/** False when the provider gave no end and [SportsEvent.endTime] is only the app's assumption. */
internal val SportsEvent.hasKnownEnd: Boolean
    get() = rawProgrammeRefs.isNotEmpty() || provenance.timing.eventEnd != null ||
        provenance.timing.broadcastEnd != null

/**
 * The end assumed for a provider's game that has none: the usual length of the sport. A game the
 * provider still reports as going on (extra time, a delay) keeps running a little past [now].
 */
internal fun assumedSportsEndTime(start: Long, sport: SportType, state: ProviderGameState?, now: Long): Long {
    val minutes = when (sport) {
        SportType.FOOTBALL, SportType.RUGBY, SportType.HANDBALL -> 150L
        SportType.BASKETBALL, SportType.HOCKEY, SportType.VOLLEYBALL, SportType.MOTORSPORT -> 180L
        SportType.AMERICAN_FOOTBALL, SportType.BASEBALL, SportType.TENNIS -> 240L
        SportType.MMA, SportType.BOXING, SportType.SNOOKER, SportType.DARTS -> 300L
        SportType.CYCLING -> 360L
        SportType.CRICKET, SportType.GOLF -> 480L
        SportType.OTHER, SportType.UNKNOWN -> 240L
    }
    val usualEnd = start + minutes * 60_000L
    val stillGoing = state == ProviderGameState.LIVE || state == ProviderGameState.SUSPENDED ||
        state == ProviderGameState.DELAYED
    // A state that was never closed must not keep a game on for days.
    return if (stillGoing && now - start < 12 * 60 * 60_000L) maxOf(usualEnd, now + 30 * 60_000L) else usualEnd
}

internal fun SportsEvent.matches(filter: SportsSportFilter): Boolean = when (filter) {
    SportsSportFilter.ALL -> true
    SportsSportFilter.FOOTBALL -> sport == SportType.FOOTBALL
    SportsSportFilter.BASKETBALL -> sport == SportType.BASKETBALL
    SportsSportFilter.MOTORSPORT -> sport == SportType.MOTORSPORT
    SportsSportFilter.OTHER -> sport !in setOf(
        SportType.FOOTBALL,
        SportType.BASKETBALL,
        SportType.MOTORSPORT,
    )
}
