package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.sports.provider.ProviderGameState
import com.streamvault.domain.sports.provider.ProviderGameStatus
import com.streamvault.domain.sports.provider.SourcedValue
import com.streamvault.domain.sports.provider.SportsEventProvenance
import com.streamvault.domain.sports.provider.SportsSourceRef
import org.junit.Test

class SportsBroadcastStatusTest {
    @Test
    fun derivesStatusOnlyFromTheEpgProgrammeWindow() {
        val event = SportsEvent(
            id = "event",
            title = "Arsenal vs Liverpool",
            league = null,
            categoryLabel = "Football",
            description = "",
            sport = SportType.FOOTBALL,
            startTime = 100L,
            endTime = 200L,
            broadcasts = emptyList(),
            confidence = 1f,
            competitors = emptyList(),
            session = null,
            eventType = SportsEventType.SCHEDULED_EVENT,
            rawProgrammeRefs = emptyList(),
        )

        assertThat(event.broadcastStatusAt(99L)).isEqualTo(SportsBroadcastStatus.UPCOMING)
        assertThat(event.broadcastStatusAt(100L)).isEqualTo(SportsBroadcastStatus.ON_AIR)
        assertThat(event.broadcastStatusAt(199L)).isEqualTo(SportsBroadcastStatus.ON_AIR)
        assertThat(event.broadcastStatusAt(200L)).isEqualTo(SportsBroadcastStatus.ENDED)
    }

    @Test
    fun aGameThatIsOverIsNeverLiveAndStaysInTodayOnly() {
        for (state in listOf(ProviderGameState.FINAL, ProviderGameState.CANCELLED, ProviderGameState.POSTPONED)) {
            val game = providerOnly(start = 1_000L, end = 1_100L, state = state)

            assertThat(game.isLiveAt(1_050L)).isFalse()
            // Hours after its made-up end it is still today's game.
            assertThat(game.inRange(SportsTimeRange.TODAY, now = 5_000L)).isTrue()
            assertThat(game.inRange(SportsTimeRange.ON_NOW, now = 1_050L)).isFalse()
            // Yesterday's result does not stay.
            assertThat(game.inRange(SportsTimeRange.TODAY, now = 20_000L, startOfToday = 10_000L)).isFalse()
        }
        assertThat(providerOnly(1_000L, 1_100L, ProviderGameState.LIVE).isLiveAt(5_000L)).isTrue()
        assertThat(providerOnly(1_000L, 1_100L, ProviderGameState.SCHEDULED)
            .inRange(SportsTimeRange.TODAY, now = 5_000L)).isFalse()
    }

    @Test
    fun aMissingEndIsAssumedBySportAndNotPresentedAsKnown() {
        val hour = 3_600_000L
        assertThat(assumedSportsEndTime(0L, SportType.FOOTBALL, ProviderGameState.SCHEDULED, 0L))
            .isEqualTo(5 * hour / 2)
        // Extra time: still live past the usual end.
        assertThat(assumedSportsEndTime(0L, SportType.FOOTBALL, ProviderGameState.LIVE, 3 * hour))
            .isGreaterThan(3 * hour)
        assertThat(assumedSportsEndTime(0L, SportType.FOOTBALL, ProviderGameState.LIVE, 24 * hour))
            .isEqualTo(5 * hour / 2)
        assertThat(providerOnly(1_000L, 1_100L, ProviderGameState.SCHEDULED).hasKnownEnd).isFalse()
    }

    private fun SportsEvent.inRange(range: SportsTimeRange, now: Long, startOfToday: Long = 0L) =
        isInRange(range, now, startOfToday, windowStart = now, windowEnd = startOfToday + 100_000L)

    private fun providerOnly(start: Long, end: Long, state: ProviderGameState) = SportsEvent(
        id = "provider",
        title = "Arsenal vs Liverpool",
        league = null,
        categoryLabel = null,
        description = "",
        sport = SportType.FOOTBALL,
        startTime = start,
        endTime = end,
        broadcasts = emptyList(),
        confidence = 1f,
        competitors = emptyList(),
        session = null,
        eventType = SportsEventType.UNKNOWN,
        rawProgrammeRefs = emptyList(),
        provenance = SportsEventProvenance(
            status = SourcedValue(ProviderGameStatus(state), SportsSourceRef.Provider("account", "type", "1")),
        ),
    )
}
