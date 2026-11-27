package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Channel
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Year-less channel dates around New Year and leap days. */
class SportsChannelNewYearDateTest {
    private val utc = ZoneId.of("UTC")

    @Test
    fun decemberEventMatchesJanuaryFirstChannelNearMidnight() {
        val event = teamEvent(LocalDateTime.of(2026, 12, 31, 23, 30))
        val channel = channel(1, "EPL | 1 Jan | Man Utd vs Barcelona")

        val matches = findMatches(event, channel)

        assertEquals(listOf(1L), matches)
    }

    @Test
    fun januaryEventMatchesItsOwnDateAcrossTheYearBoundary() {
        val event = teamEvent(LocalDateTime.of(2027, 1, 1, 0, 30))
        val channel = channel(1, "EPL | 1 Jan | Man Utd vs Barcelona")

        assertEquals(listOf(1L), findMatches(event, channel))
    }

    @Test
    fun neighbouringDayAcrossNewYearIsRejectedAwayFromMidnight() {
        val event = teamEvent(LocalDateTime.of(2027, 1, 1, 12, 0))
        val channel = channel(1, "EPL | 31 Dec | Man Utd vs Barcelona")

        assertTrue(findMatches(event, channel).isEmpty())
    }

    @Test
    fun twoDaysAcrossNewYearIsRejectedEvenNearMidnight() {
        val event = teamEvent(LocalDateTime.of(2027, 1, 1, 0, 30))
        val channel = channel(1, "EPL | 30 Dec | Man Utd vs Barcelona")

        assertTrue(findMatches(event, channel).isEmpty())
    }

    @Test
    fun explicitYearIsNotReinterpretedAsTheNeighbouringYear() {
        val event = teamEvent(LocalDateTime.of(2027, 1, 1, 12, 0))
        val staleYear = channel(1, "EPL | 2025-01-01 | Man Utd vs Barcelona")

        assertTrue(findMatches(event, staleYear).isEmpty())
    }

    @Test
    fun leapDayChannelMatchesALeapDayEvent() {
        val event = teamEvent(LocalDateTime.of(2028, 2, 29, 20, 0))
        val channel = channel(1, "EPL | 29 Feb | Man Utd vs Barcelona")

        assertEquals(listOf(1L), findMatches(event, channel))
    }

    @Test
    fun leapDayChannelDoesNotMatchAnOrdinaryYearEvent() {
        val event = teamEvent(LocalDateTime.of(2027, 3, 1, 1, 0))
        val channel = channel(1, "EPL | 29 Feb | Man Utd vs Barcelona")

        assertTrue(findMatches(event, channel).isEmpty())
    }

    private fun findMatches(event: SportsEvent, candidate: Channel): List<Long> {
        val index = SportsChannelIndex.build(listOf(SportsChannelIndexEntry(candidate, null)))
        return SportsChannelFallbackMatcher.findMatches(event, index, zoneId = utc).map { it.entry.channel.id }
    }

    private fun teamEvent(start: LocalDateTime): SportsEvent = SportsEvent(
        id = "event-ny",
        title = "Manchester United vs Barcelona",
        league = "Premier League",
        categoryLabel = null,
        description = "",
        sport = SportType.FOOTBALL,
        startTime = start.toInstant(ZoneOffset.UTC).toEpochMilli(),
        endTime = start.plusHours(2).toInstant(ZoneOffset.UTC).toEpochMilli(),
        broadcasts = emptyList(),
        confidence = 0.95f,
        competitors = listOf("Manchester United", "Barcelona").map(::SportsCompetitor),
        session = null,
        eventType = SportsEventType.SCHEDULED_EVENT,
        rawProgrammeRefs = emptyList(),
    )

    private fun channel(id: Long, name: String) = Channel(
        id = id,
        name = name,
        canonicalName = name,
        streamUrl = "https://example.invalid/live/$id.m3u8",
        epgChannelId = "epg-$id",
        providerId = 1,
    )
}
