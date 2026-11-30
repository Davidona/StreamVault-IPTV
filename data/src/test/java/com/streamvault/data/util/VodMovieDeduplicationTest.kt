package com.streamvault.data.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.MovieBrowseEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import org.junit.Test

class VodMovieDeduplicationTest {

    @Test
    fun `codec labelled counterparts group without merging unrelated titles or years`() {
        for ((hevc, avc) in listOf("HEVC" to "AVC", "H.265" to "H.264", "x265" to "x264", "hvc1" to "avc")) {
            val source = movie(1L, "Resilience Fixture 1080p $hevc", "2026")
            val counterpart = movie(2L, "Resilience Fixture 720p $avc", "2026")
            val unrelated = movie(3L, "Unrelated Fixture 720p $avc", "2026")
            val remake = movie(4L, "Resilience Fixture 720p $avc", "2025")
            val settings = VodPresentationSettings(VodDuplicateHandlingMode.SMART, VodVariantPreferenceMode.BEST_QUALITY)
            val grouped = buildPresentedMovies(listOf(source, counterpart, unrelated, remake), settings)
            assertThat(grouped).hasSize(3)
            assertThat(grouped.single { it.id == 1L }.variants.map { it.rawMovieId }).containsExactly(1L, 2L)
            assertThat(buildPresentedMovies(listOf(source, counterpart), settings.copy(duplicateHandlingMode = VodDuplicateHandlingMode.SHOW_ALL))).hasSize(2)
        }
    }

    @Test
    fun `force latest prefers newest version over older higher quality`() {
        val older4k = movie(
            id = 1L,
            name = "Space Run 4K HDR",
            year = "2021",
            streamUrl = "http://example.test/movie/1.mkv"
        )
        val newerHd = movie(
            id = 2L,
            name = "Space Run HD",
            year = "2024",
            streamUrl = "http://example.test/movie/2.mp4"
        )

        val selected = selectPreferredMovieVariant(
            movies = listOf(older4k, newerHd),
            preferenceMode = VodVariantPreferenceMode.FORCE_LATEST
        )

        assertThat(selected?.id).isEqualTo(2L)
    }

    @Test
    fun `best quality prefers older higher quality version over latest hd`() {
        val older4k = movie(
            id = 1L,
            name = "Space Run 4K HDR Remux",
            year = "2021",
            streamUrl = "http://example.test/movie/1.mkv"
        )
        val newerHd = movie(
            id = 2L,
            name = "Space Run HD",
            year = "2024",
            streamUrl = "http://example.test/movie/2.mp4"
        )

        val selected = selectPreferredMovieVariant(
            movies = listOf(older4k, newerHd),
            preferenceMode = VodVariantPreferenceMode.BEST_QUALITY
        )

        assertThat(selected?.id).isEqualTo(1L)
    }

    @Test
    fun `smart grouping keeps title matches with different years separate`() {
        val original = movie(id = 1L, name = "The Escape", year = "1999")
        val remake = movie(id = 2L, name = "The Escape", year = "2024")

        val presented = buildPresentedMovies(
            movies = listOf(original, remake),
            settings = VodPresentationSettings(
                duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
                preferenceMode = VodVariantPreferenceMode.BALANCED
            )
        )

        assertThat(presented).hasSize(2)
        assertThat(movieDuplicateConfidence(listOf(original, remake))).isEqualTo(VodDuplicateConfidence.WEAK)
    }

    @Test
    fun `smart grouping collapses same title same year into grouped representative`() {
        val sd = movie(id = 1L, name = "Space Run SD", year = "2024")
        val hd = movie(id = 2L, name = "Space Run 1080p", year = "2024")

        val presented = buildPresentedMovies(
            movies = listOf(sd, hd),
            settings = VodPresentationSettings(
                duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
                preferenceMode = VodVariantPreferenceMode.BEST_QUALITY
            )
        )

        assertThat(presented).hasSize(1)
        assertThat(presented.single().selectedVariantId).isEqualTo(2L)
        assertThat(presented.single().variants.map { it.rawMovieId }).containsExactly(2L, 1L).inOrder()
        assertThat(presented.single().duplicateConfidence).isEqualTo(VodDuplicateConfidence.STRONG)
    }

    @Test
    fun `accented title still groups with its ascii equivalent`() {
        val accented = movie(id = 1L, name = "Café Society", year = "2024")
        val ascii = movie(id = 2L, name = "Cafe Society", year = "2024")

        val presented = buildPresentedMovies(
            movies = listOf(accented, ascii),
            settings = VodPresentationSettings(
                duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
                preferenceMode = VodVariantPreferenceMode.BALANCED
            )
        )

        assertThat(presented).hasSize(1)
        assertThat(presented.single().duplicateConfidence).isEqualTo(VodDuplicateConfidence.STRONG)
    }

    @Test
    fun templeGrandinGroupsThroughBrowseProjection() {
        val versions = listOf(
            "AR-SUBS - Temple Grandin (2010)", "EN - Temple Grandin (2010)", "NF - Temple Grandin"
        ).mapIndexed { index, name ->
            MovieBrowseEntity(id = (index + 1).toLong(), name = name, providerId = 7L, tmdbId = 33602L).toDomain()
        }

        val grouped = buildPresentedMovies(versions, settings)
        assertThat(grouped.single().variants.map { it.rawMovieId }).containsExactly(1L, 2L, 3L)
        assertThat(grouped.single().duplicateConfidence).isEqualTo(VodDuplicateConfidence.EXACT)
    }

    @Test
    fun titleGuardsKeepBroadcastsAndSubtitleTitlesSeparate() {
        val movies = listOf(
            movie(1L, "EN - WWE SmackDown (11/07/2025)").copy(durationSeconds = 7_200),
            movie(2L, "EN - WWE SmackDown (04/07/2025)").copy(durationSeconds = 7_200),
            movie(3L, "EN - Same Name").copy(durationSeconds = 6_000),
            movie(4L, "NF - Same Name").copy(durationSeconds = 6_000),
            movie(5L, "Mission Impossible - Fallout (2018)"),
            movie(6L, "Fallout (2018)")
        )

        assertThat(buildPresentedMovies(movies, settings).map { it.id }).containsExactlyElementsIn(movies.map { it.id })
    }

    @Test
    fun unicodeWithReliableYearGroupsAndSourceTagsRespectAudioAndQuality() {
        val arabic = "\u0627\u0633\u062f"
        val movies = listOf(
            movie(1L, "4K-AR-DO - " + arabic + " (2026)"),
            movie(2L, "EN - " + arabic + " (2026)"),
            movie(3L, "4K-EN-CAM - " + arabic + " (2026)"),
            movie(4L, "AR-SUBS - " + arabic + " (2026)")
        )

        val result = buildPresentedMovies(movies, settings.copy(preferredAudioLanguage = "en-US")).single()
        assertThat(result.selectedVariantId).isEqualTo(2L)
        assertThat(result.variants.single { it.rawMovieId == 4L }.metadata.subtitleLanguage).isEqualTo("ar")
        assertThat(result.variants.single { it.rawMovieId == 4L }.metadata.audioLanguage).isNull()
        assertThat(result.variants.single { it.rawMovieId == 3L }.metadata.lowQualityTag).isEqualTo("CAM")
        assertThat(result.variants.single { it.rawMovieId == 1L }.metadata.source).isEqualTo("DO")
    }

    private val settings = VodPresentationSettings(VodDuplicateHandlingMode.GROUPED, VodVariantPreferenceMode.BEST_QUALITY)

    @Test
    fun versionOrderMatchesTheAutomaticPickAndKeepsCamLast() {
        val copies = listOf("4K-AR-CAM - Rocky (1976)", "FR - Rocky (1976)", "NF - Rocky (1976)", "EN - Rocky (1976)")
            .mapIndexed { index, name -> movie((index + 1).toLong(), name, year = "1976").copy(tmdbId = 1366L) }

        val presented = buildPresentedMovies(
            copies,
            VodPresentationSettings(VodDuplicateHandlingMode.GROUPED, VodVariantPreferenceMode.BEST_QUALITY, preferredAudioLanguage = "en")
        ).single()

        assertThat(presented.id).isEqualTo(4L)
        assertThat(presented.variants.map { it.rawMovieId }).containsExactly(4L, 3L, 2L, 1L).inOrder()
    }

    private fun movie(
        id: Long,
        name: String,
        year: String? = null,
        streamUrl: String = "http://example.test/movie/$id.mp4"
    ): Movie = Movie(
        id = id,
        streamId = id,
        name = name,
        year = year,
        streamUrl = streamUrl,
        providerId = 7L,
        containerExtension = streamUrl.substringAfterLast('.', "mp4"),
        addedAt = id
    )
}
