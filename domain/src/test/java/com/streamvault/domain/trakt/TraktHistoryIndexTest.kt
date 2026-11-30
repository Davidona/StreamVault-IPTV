package com.streamvault.domain.trakt

import org.junit.Assert.*
import org.junit.Test

class TraktHistoryIndexTest {
    @Test fun contains_compares_local_completion_at_trakt_minute_precision() {
        val movie = TraktMediaIdentity.MovieId(603)
        val index = TraktHistoryIndex(listOf(TraktHistoryEntry(1, movie, 120_000)))

        assertTrue(index.contains(movie, 120_001))
        assertTrue(index.contains(movie, 179_999))
        assertFalse(index.contains(movie, 180_000))
        assertFalse(index.contains(TraktMediaIdentity.MovieId(604), 120_001))
    }

    @Test fun contains_with_tolerance_covers_a_play_scrobbled_before_the_local_completion() {
        val movie = TraktMediaIdentity.MovieId(603)
        val scrobbledAt = 1_700_000_000_000L / 60_000 * 60_000
        val index = TraktHistoryIndex(listOf(TraktHistoryEntry(1, movie, scrobbledAt)))
        val duration = 2L * 60 * 60_000
        val localCompletion = scrobbledAt + 25L * 60_000 // credits and exit after the STOP
        val tolerance = TraktHistoryIndex.scrobbleCoverageToleranceMs(duration)

        assertFalse(index.contains(movie, localCompletion))
        assertTrue(index.contains(movie, localCompletion, tolerance))
        assertFalse(index.contains(movie, scrobbledAt + duration + 32L * 60_000, tolerance))
    }
}
