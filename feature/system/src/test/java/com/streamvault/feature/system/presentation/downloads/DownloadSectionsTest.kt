package com.streamvault.feature.system.presentation.downloads

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import org.junit.Test

class DownloadSectionsTest {

    @Test
    fun episodesAreGroupedBySeriesInWatchingOrderAndMoviesComeLast() {
        val sections = groupDownloads(
            listOf(
                movie("film"),
                episode("b2", "Bravo", season = 1, number = 2),
                episode("a-s2", "Alpha", season = 2, number = 1),
                episode("b1", "Bravo", season = 1, number = 1),
                episode("a-s1", "Alpha", season = 1, number = 9)
            )
        )

        assertThat(sections.map { it.javaClass.simpleName })
            .containsExactly("Series", "Series", "Movies").inOrder()
        assertThat((sections[0] as DownloadSection.Series).name).isEqualTo("Bravo")
        assertThat(sections[0].items.map { it.id }).containsExactly("b1", "b2").inOrder()
        assertThat(sections[1].items.map { it.id }).containsExactly("a-s1", "a-s2").inOrder()
        assertThat(sections[2].items.map { it.id }).containsExactly("film")
    }

    @Test
    fun theSameSeriesNameFromTwoSourcesSharesOneSection() {
        val sections = groupDownloads(
            listOf(
                episode("one", "Alpha", season = 1, number = 1),
                episode("two", " alpha ", season = 1, number = 2)
            )
        )

        assertThat(sections).hasSize(1)
        assertThat(sections.single().items).hasSize(2)
    }

    @Test
    fun episodesWithoutASeriesNameShareOneSection() {
        val sections = groupDownloads(
            listOf(
                episode("unnamed", null, season = 1, number = 1),
                episode("blank", "  ", season = 1, number = 2)
            )
        )

        assertThat(sections.single()).isInstanceOf(DownloadSection.OtherEpisodes::class.java)
        assertThat(sections.single().items).hasSize(2)
    }

    private fun movie(id: String) = DownloadItem(
        id = id,
        providerId = 1L,
        contentType = DownloadContentType.MOVIE,
        contentId = 1L,
        contentName = id,
        streamUrl = "https://example.test/$id.mp4"
    )

    private fun episode(id: String, series: String?, season: Int, number: Int) = movie(id).copy(
        contentType = DownloadContentType.SERIES_EPISODE,
        seriesName = series,
        seasonNumber = season,
        episodeNumber = number
    )
}
