package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.model.VodSeriesVariant
import com.streamvault.domain.provider.PlayerCredentialFailure
import com.streamvault.domain.provider.PlayerPlaybackResolutionFailure
import com.streamvault.domain.provider.PlayerPlaybackResolver
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import android.content.Context
import com.streamvault.feature.playback.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * Feature-owned boundary for resolving player content and provider playback URLs.
 *
 * The ViewModel supplies only the current playback context. Repository lookup, provider URL
 * resolution, and credential/provider-specific failure translation stay behind this boundary.
 */
class PlayerContentResolver @Inject constructor(
    private val channelRepository: ChannelRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val playerPlaybackResolver: PlayerPlaybackResolver,
    @ApplicationContext private val appContext: Context
) {
    internal suspend fun withReplayMetadata(channelId: Long, streamInfo: StreamInfo): StreamInfo =
        channelRepository.withReplayMetadata(channelId, streamInfo)

    internal suspend fun resolvePlaybackStream(
        logicalUrl: String,
        internalContentId: Long,
        providerId: Long,
        contentType: ContentType,
        currentTitle: String,
        currentSeries: Series?,
        currentEpisode: Episode?
    ): PlayerPlaybackStreamResolution = resolvePlayerPlaybackStreamInfo(
        logicalUrl = logicalUrl,
        internalContentId = internalContentId,
        providerId = providerId,
        contentType = contentType,
        currentTitle = currentTitle,
        currentSeries = currentSeries,
        currentEpisode = currentEpisode,
        channelRepository = channelRepository,
        movieRepository = movieRepository,
        seriesRepository = seriesRepository,
        playerPlaybackResolver = playerPlaybackResolver,
        unsupportedPlaybackPathMessage = { appContext.getString(R.string.player_portal_playback_path_unsupported) },
        unexpectedResolutionFailureMessage = { appContext.getString(R.string.player_stream_resolution_failed) },
        isReadableLocalMedia = { url -> isReadableLocalMedia(appContext, url) }
    )

    /** Localized episode title ("Title - S1E2") for playback, cast and preload surfaces. */
    internal fun episodePlaybackTitle(episode: Episode): String = buildEpisodePlaybackTitle(appContext, episode)

    internal fun isInternalStreamUrl(url: String?): Boolean = playerPlaybackResolver.isInternalStreamUrl(url)

    internal suspend fun getMovie(movieId: Long): Movie? = movieRepository.getMovie(movieId)

    internal suspend fun getMovieVariants(movieId: Long): List<VodMovieVariant> =
        movieRepository.getMovieVariants(movieId)

    internal suspend fun hasExplicitMovieVariantSelection(movieId: Long): Boolean =
        movieRepository.hasExplicitMovieVariantSelection(movieId)

    internal suspend fun getMovieStreamInfo(movie: Movie): Result<StreamInfo> =
        movieRepository.getStreamInfo(movie)

    internal suspend fun getSeriesDetails(providerId: Long, seriesId: Long): Result<Series> =
        seriesRepository.getSeriesDetails(providerId, seriesId)

    internal suspend fun getRawSeries(seriesId: Long): Series? = seriesRepository.getSeriesById(seriesId)

    internal suspend fun getSeriesVariants(seriesId: Long): List<VodSeriesVariant> =
        seriesRepository.getSeriesVariants(seriesId)

    internal suspend fun hasExplicitSeriesVariantSelection(seriesId: Long): Boolean =
        seriesRepository.hasExplicitSeriesVariantSelection(seriesId)

    internal suspend fun getEpisodeStreamInfo(episode: Episode): Result<StreamInfo> =
        seriesRepository.getEpisodeStreamInfo(episode)

    internal suspend fun resolvePhysicalEpisodeStream(
        source: PhysicalEpisodeSource,
        logicalTitle: String
    ): PlayerPlaybackStreamResolution = resolvePlaybackStream(
        logicalUrl = source.episode.streamUrl,
        internalContentId = source.episode.id,
        providerId = source.episode.providerId,
        contentType = ContentType.SERIES_EPISODE,
        currentTitle = logicalTitle,
        currentSeries = source.series,
        currentEpisode = source.episode
    ).let { resolution -> resolution.copy(streamInfo = resolution.streamInfo?.copy(title = logicalTitle)) }

    internal suspend fun getEpisodeById(episodeId: Long): Episode? =
        seriesRepository.getEpisodeById(episodeId)
}

internal suspend fun resolvePlayerPlaybackStreamInfo(
    logicalUrl: String,
    internalContentId: Long,
    providerId: Long,
    contentType: ContentType,
    currentTitle: String,
    currentSeries: Series?,
    currentEpisode: Episode?,
    channelRepository: ChannelRepository,
    movieRepository: MovieRepository,
    seriesRepository: SeriesRepository,
    playerPlaybackResolver: PlayerPlaybackResolver,
    unsupportedPlaybackPathMessage: () -> String,
    unexpectedResolutionFailureMessage: () -> String,
    isReadableLocalMedia: suspend (String) -> Boolean = { false }
): PlayerPlaybackStreamResolution {
    var fallbackStreamId: Long? = null
    var fallbackContainerExtension: String? = null

    // A file on the device (a download or a recording) plays as it is. The catalog lookup below would
    // swap it for the provider's online stream. A file that is gone falls through to that stream.
    if (contentType != ContentType.LIVE && isReadableLocalMedia(logicalUrl)) {
        return PlayerPlaybackStreamResolution(
            streamInfo = StreamInfo(
                url = logicalUrl,
                title = currentTitle,
                playbackContentKind = PlaybackContentKind.ON_DEMAND
            )
        )
    }

    if (providerId > 0L && internalContentId > 0L) {
        when (contentType) {
            ContentType.LIVE -> {
                channelRepository.getChannel(internalContentId)?.let { channel ->
                    val version = selectLiveVersionToPlay(channel, internalContentId, logicalUrl)
                    val streamIdSource = version ?: channel.withSelectedVariant(internalContentId) ?: channel
                    fallbackStreamId = streamIdSource.streamId.takeIf { it > 0L }
                        ?: streamIdSource.epgChannelId?.toLongOrNull()
                    if (version != null) {
                        channelRepository.getStreamInfo(version).getOrNull()?.let { resolved ->
                            return PlayerPlaybackStreamResolution(
                                streamInfo = resolved.copy(
                                    title = resolved.title ?: currentTitle,
                                    playbackContentKind = PlaybackContentKind.LIVE,
                                    // A format switch plays another version's link as the open channel.
                                    livePlaybackIdentity = livePlaybackIdentityOrNull(
                                        providerId,
                                        internalContentId,
                                        contentType
                                    )
                                )
                            )
                        }
                    }
                }
            }

            ContentType.MOVIE,
            ContentType.VOD -> {
                movieRepository.getMovie(internalContentId)?.let { movie ->
                    fallbackStreamId = movie.streamId.takeIf { it > 0L }
                    fallbackContainerExtension = movie.containerExtension
                    val streamInfoResult = movieRepository.getStreamInfo(movie)
                    if (streamInfoResult.isSuccess) {
                        streamInfoResult.getOrNull()?.let { resolved ->
                            return PlayerPlaybackStreamResolution(
                                streamInfo = resolved.copy(
                                    title = resolved.title ?: currentTitle,
                                    playbackContentKind = PlaybackContentKind.ON_DEMAND
                                )
                            )
                        }
                    } else {
                        (streamInfoResult as? Result.Error)?.message?.let { errorMsg ->
                            return PlayerPlaybackStreamResolution(
                                streamInfo = null,
                                resolutionFailureMessage = errorMsg
                            )
                        }
                    }
                }
            }

            ContentType.SERIES,
            ContentType.SERIES_EPISODE -> {
                val episode = when {
                    currentEpisode?.id == internalContentId ||
                        currentEpisode?.playbackEpisodeIdentity() == internalContentId -> currentEpisode
                    else -> currentSeries
                        ?.seasons
                        .sanitizedForPlayer()
                        .asSequence()
                        .flatMap { it.episodes.asSequence() }
                        .firstOrNull {
                            it.id == internalContentId ||
                                it.playbackEpisodeIdentity() == internalContentId
                        }
                // The series isn't loaded yet when playback starts, or when resuming a deleted download
                // whose URL leads nowhere. Only the episode knows its playlist headers and DRM.
                } ?: seriesRepository.getEpisodeById(internalContentId)?.takeIf {
                    isLocalMediaUrl(logicalUrl) || (it.providerId == providerId && it.streamUrl == logicalUrl)
                }
                episode?.let {
                    fallbackStreamId = it.episodeId.takeIf { episodeId -> episodeId > 0L } ?: it.id
                    fallbackContainerExtension = it.containerExtension
                    val streamInfoResult = seriesRepository.getEpisodeStreamInfo(it)
                    if (streamInfoResult.isSuccess) {
                        streamInfoResult.getOrNull()?.let { resolved ->
                            return PlayerPlaybackStreamResolution(
                                streamInfo = resolved.copy(
                                    title = resolved.title ?: currentTitle,
                                    playbackContentKind = PlaybackContentKind.ON_DEMAND
                                )
                            )
                        }
                    } else {
                        (streamInfoResult as? Result.Error)?.message?.let { errorMsg ->
                            return PlayerPlaybackStreamResolution(
                                streamInfo = null,
                                resolutionFailureMessage = errorMsg
                            )
                        }
                    }
                }
            }
        }
    }

    when (val resolution = playerPlaybackResolver.resolveAndCommitMetadata(
            url = logicalUrl,
            fallbackProviderId = providerId.takeIf { it > 0 },
            fallbackStreamId = fallbackStreamId,
            fallbackContentType = contentType,
            fallbackContainerExtension = fallbackContainerExtension
        )) {
        is Result.Success -> resolution.data?.let { resolved ->
            val ext = resolved.containerExtension ?: fallbackContainerExtension
            return PlayerPlaybackStreamResolution(
                streamInfo = StreamInfo(
                    url = resolved.url,
                    title = currentTitle,
                    headers = resolved.headers,
                    userAgent = resolved.userAgent,
                    playbackTransportPolicy = resolved.playbackTransportPolicy,
                    allowInvalidSsl = resolved.allowInvalidSsl,
                    proxyHost = resolved.proxyHost,
                    proxyPort = resolved.proxyPort,
                    streamType = StreamType.fromContainerExtension(ext),
                    containerExtension = ext,
                    expirationTime = resolved.expirationTime,
                    playbackContentKind = contentType.toPlaybackContentKind(),
                    livePlaybackIdentity = livePlaybackIdentityOrNull(providerId, internalContentId, contentType),
                    sidecarSubtitles = resolved.sidecarSubtitles
                )
            )
        }
        is Result.Error -> return when (val failure = resolution.exception) {
            is PlayerCredentialFailure -> PlayerPlaybackStreamResolution(
                streamInfo = null,
                credentialFailureMessage = resolution.message
            )
            is PlayerPlaybackResolutionFailure -> PlayerPlaybackStreamResolution(
                streamInfo = null,
                resolutionFailureMessage = if (failure.isUnexpected) {
                    unexpectedResolutionFailureMessage()
                } else {
                    resolution.message
                }
            )
            else -> PlayerPlaybackStreamResolution(
                streamInfo = null,
                resolutionFailureMessage = resolution.message
            )
        }
        Result.Loading -> Unit
    }

    val isLogicalInternalUrl = playerPlaybackResolver.isInternalStreamUrl(logicalUrl)
    if (isLogicalInternalUrl) {
        return PlayerPlaybackStreamResolution(
            streamInfo = null,
            resolutionFailureMessage = unsupportedPlaybackPathMessage()
        )
    }

    return PlayerPlaybackStreamResolution(
        streamInfo = logicalUrl.takeIf { it.isNotBlank() }?.let {
            StreamInfo(
                url = it,
                title = currentTitle,
                streamType = StreamType.fromContainerExtension(fallbackContainerExtension),
                containerExtension = fallbackContainerExtension,
                playbackContentKind = contentType.toPlaybackContentKind(),
                livePlaybackIdentity = livePlaybackIdentityOrNull(providerId, internalContentId, contentType)
            )
        }
    )
}

private fun livePlaybackIdentityOrNull(
    providerId: Long,
    channelId: Long,
    contentType: ContentType
): LivePlaybackIdentity? = if (contentType == ContentType.LIVE && providerId > 0L && channelId > 0L) {
    LivePlaybackIdentity(providerId, channelId)
} else {
    null
}

private fun ContentType.toPlaybackContentKind(): PlaybackContentKind =
    if (this == ContentType.LIVE) PlaybackContentKind.LIVE else PlaybackContentKind.ON_DEMAND
