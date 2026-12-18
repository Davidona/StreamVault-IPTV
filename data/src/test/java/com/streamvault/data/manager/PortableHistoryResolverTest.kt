package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class PortableHistoryResolverTest {
    private val movieDao: MovieDao = mock()
    private val seriesDao: SeriesDao = mock()
    private val episodeDao: EpisodeDao = mock()
    private val resolver = PortableHistoryResolver(movieDao, seriesDao, episodeDao)

    @Test
    fun `movie resolves by provider stream id`() = runBlocking {
        whenever(movieDao.getByStreamId(3L, 501L)).thenReturn(
            MovieEntity(id = 11, streamId = 501, name = "Heat", posterUrl = "p.jpg", streamUrl = "u://m", providerId = 3)
        )
        val target = resolver.resolve(3L, ContentType.MOVIE, "501", null)
        assertThat(target).isEqualTo(
            ResolvedHistoryTarget(contentId = 11, title = "Heat", posterUrl = "p.jpg", streamUrl = "u://m")
        )
    }

    @Test
    fun `episode resolves by series remote id and episode id`() = runBlocking {
        whenever(seriesDao.getByProviderSeriesId(3L, "77")).thenReturn(
            SeriesEntity(id = 20, seriesId = 77, name = "Show", posterUrl = "series.jpg", providerId = 3)
        )
        whenever(episodeDao.getByProviderSeriesAndEpisodeId(3L, 20L, 900L)).thenReturn(
            EpisodeEntity(
                id = 31, episodeId = 900, title = "Pilot", episodeNumber = 1, seasonNumber = 1,
                streamUrl = "u://e", coverUrl = null, seriesId = 20, providerId = 3
            )
        )
        val target = resolver.resolve(3L, ContentType.SERIES_EPISODE, "900", "77")
        assertThat(target).isEqualTo(
            ResolvedHistoryTarget(
                contentId = 31, seriesId = 20, title = "Pilot", posterUrl = "series.jpg", streamUrl = "u://e"
            )
        )
    }

    @Test
    fun `episode falls back to numeric series id`() = runBlocking {
        whenever(seriesDao.getByProviderSeriesId(3L, "77")).thenReturn(null)
        whenever(seriesDao.getBySeriesId(3L, 77L)).thenReturn(
            SeriesEntity(id = 20, seriesId = 77, name = "Show", providerId = 3)
        )
        whenever(episodeDao.getByProviderSeriesAndEpisodeId(3L, 20L, 900L)).thenReturn(
            EpisodeEntity(
                id = 31, episodeId = 900, title = "Pilot", episodeNumber = 1, seasonNumber = 1,
                coverUrl = "ep.jpg", seriesId = 20, providerId = 3
            )
        )
        val target = resolver.resolve(3L, ContentType.SERIES_EPISODE, "900", "77")
        assertThat(target?.contentId).isEqualTo(31L)
        assertThat(target?.posterUrl).isEqualTo("ep.jpg")
    }

    @Test
    fun `unknown ids resolve to null`() = runBlocking {
        assertThat(resolver.resolve(3L, ContentType.MOVIE, "404", null)).isNull()
        assertThat(resolver.resolve(3L, ContentType.MOVIE, "not-a-number", null)).isNull()
        assertThat(resolver.resolve(3L, ContentType.SERIES_EPISODE, "900", "missing")).isNull()
        assertThat(resolver.resolve(3L, ContentType.SERIES_EPISODE, "900", null)).isNull()
    }

    @Test
    fun `live and other types resolve to null`() = runBlocking {
        assertThat(resolver.resolve(3L, ContentType.LIVE, "501", null)).isNull()
        assertThat(resolver.resolve(3L, ContentType.SERIES, "77", null)).isNull()
    }

    @Test
    fun `row of another provider is not resolved`() = runBlocking {
        whenever(movieDao.getByStreamId(4L, 501L)).thenReturn(null)
        whenever(movieDao.getByStreamId(3L, 501L)).thenReturn(
            MovieEntity(id = 11, streamId = 501, name = "Heat", streamUrl = "u://m", providerId = 3)
        )
        assertThat(resolver.resolve(4L, ContentType.MOVIE, "501", null)).isNull()
    }
}
