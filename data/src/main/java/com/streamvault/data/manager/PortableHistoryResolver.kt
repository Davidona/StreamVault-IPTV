package com.streamvault.data.manager

import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import javax.inject.Inject
import javax.inject.Singleton

/** Local row that a provider-scoped history identity points to on this device. */
data class ResolvedHistoryTarget(
    val contentId: Long,
    val seriesId: Long? = null,
    val title: String,
    val posterUrl: String?,
    /** Raw catalog URL. Callers persisting it must run it through XtreamUrlFactory.sanitizePersistedStreamUrl. */
    val streamUrl: String,
)

/** Maps a provider's own content ids (as carried by backups and synced progress) to local catalog rows. */
@Singleton
class PortableHistoryResolver @Inject constructor(
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao,
) {
    /** Resolves by provider ids only (MOVIE and SERIES_EPISODE; null for anything else or when not in the catalog). */
    suspend fun resolve(
        providerId: Long,
        contentType: ContentType,
        remoteContentId: String,
        remoteSeriesId: String?,
    ): ResolvedHistoryTarget? = when (contentType) {
        ContentType.MOVIE -> remoteContentId.toLongOrNull()
            ?.let { movieDao.getByStreamId(providerId, it) }
            ?.let {
                ResolvedHistoryTarget(
                    contentId = it.id,
                    title = it.name,
                    posterUrl = it.posterUrl,
                    streamUrl = it.streamUrl,
                )
            }
        ContentType.SERIES_EPISODE -> {
            val series = remoteSeriesId?.let { resolveSeries(providerId, it) }
            val episodeId = remoteContentId.toLongOrNull()
            if (series == null || episodeId == null) {
                null
            } else {
                episodeDao.getByProviderSeriesAndEpisodeId(providerId, series.id, episodeId)
                    ?.let {
                        ResolvedHistoryTarget(
                            contentId = it.id,
                            seriesId = series.id,
                            title = it.title,
                            posterUrl = it.coverUrl ?: series.posterUrl,
                            streamUrl = it.streamUrl,
                        )
                    }
            }
        }
        else -> null
    }

    /** Series lookup shared with backup import: provider series id string first, then the numeric id. */
    suspend fun resolveSeries(providerId: Long, remoteSeriesId: String): SeriesEntity? =
        seriesDao.getByProviderSeriesId(providerId, remoteSeriesId)
            ?: remoteSeriesId.toLongOrNull()?.let { seriesDao.getBySeriesId(providerId, it) }
}
