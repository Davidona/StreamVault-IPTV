package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3uSeriesDetectorTest {

    @Test
    fun `common series group titles are detected ignoring case and punctuation`() {
        listOf("Series", "TV Shows", "tv series", "Shows", "Séries", "SERIEN", "Diziler", "Phim Bộ")
            .forEach { group ->
                assertThat(M3uSeriesDetector.isSeriesGroup(group)).isTrue()
            }
        listOf("Movies", "News", "Documentaries", null, "").forEach { group ->
            assertThat(M3uSeriesDetector.isSeriesGroup(group)).isFalse()
        }
    }

    @Test
    fun `episode title patterns are detected`() {
        listOf(
            "Bonanza - S01E19 - The Gunmen",
            "Show S1E2",
            "Another Show 1x02",
            "Third Show Season 3 Episode 4",
            "Fourth Show Phần 2 - Tập 5",
            "Fifth Show Episode 6"
        ).forEach { name ->
            assertThat(M3uSeriesDetector.hasEpisodePattern(name)).isTrue()
        }
        listOf("Nosferatu (1922)", "The Matrix", "Bonanza").forEach { name ->
            assertThat(M3uSeriesDetector.hasEpisodePattern(name)).isFalse()
        }
    }

    @Test
    fun `live stream extensions are never auto series candidates`() {
        val live = M3uParser.M3uEntry(
            name = "Show S01E01",
            groupTitle = "Series",
            tvgId = null,
            tvgName = null,
            tvgLogo = null,
            tvgChno = null,
            tvgLanguage = null,
            tvgCountry = null,
            catchUp = null,
            catchUpDays = null,
            catchUpSource = null,
            timeshift = null,
            url = "https://stream.example.com/live/index.m3u8"
        )
        val tsLive = live.copy(url = "https://stream.example.com/live/1.ts")
        val vod = live.copy(url = "https://stream.example.com/show-s01e01.mp4")

        assertThat(M3uSeriesDetector.isAutoSeriesCandidate(live, isVod = true)).isFalse()
        assertThat(M3uSeriesDetector.isAutoSeriesCandidate(tsLive, isVod = true)).isFalse()
        assertThat(M3uSeriesDetector.isAutoSeriesCandidate(vod, isVod = true)).isTrue()
        assertThat(M3uSeriesDetector.isAutoSeriesCandidate(vod, isVod = false)).isFalse()
    }
}
