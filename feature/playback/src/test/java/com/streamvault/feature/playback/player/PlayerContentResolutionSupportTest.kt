package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SidecarSubtitle
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.provider.PlayerPlaybackResolutionFailure
import com.streamvault.domain.provider.PlayerPlaybackResolver
import com.streamvault.domain.provider.ResolvedPlayback
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class PlayerContentResolutionSupportTest {

    @Test
    fun shouldUseStoredLiveStreamInfo_usesStoredInfoForPrimaryLiveUrl() {
        val primaryUrl = "https://provider.test/live/61351.m3u8"

        assertThat(
            shouldUseStoredLiveStreamInfo(
                logicalUrl = primaryUrl,
                storedStreamUrl = primaryUrl
            )
        ).isTrue()
    }

    @Test
    fun shouldUseStoredLiveStreamInfo_bypassesStoredInfoForTransportFallback() {
        val primaryUrl = "https://provider.test/live/61351.m3u8"
        val fallbackUrl = "https://provider.test/live/61351.ts"

        assertThat(
            shouldUseStoredLiveStreamInfo(
                logicalUrl = fallbackUrl,
                storedStreamUrl = primaryUrl
            )
        ).isFalse()
    }

    @Test
    fun shouldStartLiveTimeshiftForStreamClass_skipsMpegTsFallback() {
        assertThat(shouldStartLiveTimeshiftForStreamClass("MPEG-TS fallback")).isFalse()
    }

    @Test
    fun shouldStartLiveTimeshiftForStreamClass_allowsPrimaryLivePlayback() {
        assertThat(shouldStartLiveTimeshiftForStreamClass("Primary")).isTrue()
    }

    @Test
    fun `playback stream resolution keeps its failure message with the result`() {
        val resolution = PlayerPlaybackStreamResolution(
            streamInfo = null,
            resolutionFailureMessage = "The provider returned no playable stream."
        )

        assertThat(resolution.failureMessage)
            .isEqualTo("The provider returned no playable stream.")
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo plays a readable local file instead of the catalog stream`() = runBlocking<Unit> {
        val movieRepository: MovieRepository = mock()

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = "content://downloads/movie",
            internalContentId = 42L,
            providerId = 7L,
            contentType = ContentType.MOVIE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = movieRepository,
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" },
            isReadableLocalMedia = { true }
        )

        assertThat(result.streamInfo?.url).isEqualTo("content://downloads/movie")
        assertThat(result.streamInfo?.title).isEqualTo("Current Title")
        assertThat(result.streamInfo?.playbackContentKind).isEqualTo(PlaybackContentKind.ON_DEMAND)
        verifyNoInteractions(movieRepository)
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo streams an episode whose local file is gone`() = runBlocking<Unit> {
        val episode = episode(id = 21L, stableEpisodeId = 321L)
        val seriesRepository: SeriesRepository = mock()
        whenever(seriesRepository.getEpisodeById(21L)).thenReturn(episode)
        whenever(seriesRepository.getEpisodeStreamInfo(eq(episode)))
            .thenReturn(Result.success(StreamInfo(url = "https://example.test/episode.mkv")))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = "content://downloads/deleted",
            internalContentId = 21L,
            providerId = episode.providerId,
            contentType = ContentType.SERIES_EPISODE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = seriesRepository,
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" },
            isReadableLocalMedia = { false }
        )

        assertThat(result.streamInfo?.url).isEqualTo("https://example.test/episode.mkv")
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo uses the stored episode before the series is loaded`() = runBlocking<Unit> {
        val episode = episode(id = 21L, stableEpisodeId = 321L)
        val seriesRepository: SeriesRepository = mock()
        whenever(seriesRepository.getEpisodeById(21L)).thenReturn(episode)
        whenever(seriesRepository.getEpisodeStreamInfo(eq(episode)))
            .thenReturn(Result.success(StreamInfo(url = episode.streamUrl, userAgent = "PlaylistAgent")))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = episode.streamUrl,
            internalContentId = 21L,
            providerId = episode.providerId,
            contentType = ContentType.SERIES_EPISODE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = seriesRepository,
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.userAgent).isEqualTo("PlaylistAgent")
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo uses current episode playback identity`() = runBlocking {
        val episode = episode(id = 21L, stableEpisodeId = 321L)
        val expected = StreamInfo(
            url = "https://example.test/episode.m3u8",
            headers = mapOf("Cookie" to "session=abc")
        )
        val seriesRepository: SeriesRepository = mock()
        whenever(seriesRepository.getEpisodeStreamInfo(eq(episode))).thenReturn(Result.success(expected))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = episode.streamUrl,
            internalContentId = 321L,
            providerId = episode.providerId,
            contentType = ContentType.SERIES_EPISODE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = episode,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = seriesRepository,
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.url).isEqualTo(expected.url)
        assertThat(result.streamInfo?.headers).containsEntry("Cookie", "session=abc")
        assertThat(result.streamInfo?.title).isEqualTo("Current Title")
        assertThat(result.streamInfo?.playbackContentKind).isEqualTo(PlaybackContentKind.ON_DEMAND)
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo keeps sidecar subtitles from the episode stream info`() = runBlocking<Unit> {
        val episode = episode(id = 21L, stableEpisodeId = 321L)
        val subtitle = SidecarSubtitle(url = "https://media.test/Videos/a/a/Subtitles/0/Stream.srt", mimeType = "application/x-subrip", language = "ara")
        val seriesRepository: SeriesRepository = mock()
        whenever(seriesRepository.getEpisodeStreamInfo(eq(episode)))
            .thenReturn(Result.success(StreamInfo(url = "https://example.test/episode.mkv", sidecarSubtitles = listOf(subtitle))))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = episode.streamUrl,
            internalContentId = 321L,
            providerId = episode.providerId,
            contentType = ContentType.SERIES_EPISODE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = episode,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = seriesRepository,
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.sidecarSubtitles).containsExactly(subtitle)
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo carries sidecar subtitles from the provider resolver`() = runBlocking<Unit> {
        val subtitle = SidecarSubtitle(url = "https://media.test/Videos/a/a/Subtitles/0/Stream.srt", mimeType = "application/x-subrip", language = "ara")
        val playerPlaybackResolver: PlayerPlaybackResolver = mock()
        whenever(playerPlaybackResolver.resolveAndCommitMetadata("https://media.test/Videos/a/stream", null, null, ContentType.MOVIE, null, false))
            .thenReturn(
                Result.success(
                    com.streamvault.domain.provider.ResolvedPlayback(
                        url = "https://media.test/Videos/a/stream?static=true",
                        sidecarSubtitles = listOf(subtitle)
                    )
                )
            )

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = "https://media.test/Videos/a/stream",
            internalContentId = 0L,
            providerId = 0L,
            contentType = ContentType.MOVIE,
            currentTitle = "Film",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = playerPlaybackResolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.sidecarSubtitles).containsExactly(subtitle)
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo finds series episode by playback identity`() = runBlocking {
        val episode = episode(id = 21L, stableEpisodeId = 321L)
        val expected = StreamInfo(
            url = "https://example.test/episode.m3u8",
            userAgent = "StreamVault"
        )
        val seriesRepository: SeriesRepository = mock()
        whenever(seriesRepository.getEpisodeStreamInfo(eq(episode))).thenReturn(Result.success(expected))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = episode.streamUrl,
            internalContentId = 321L,
            providerId = episode.providerId,
            contentType = ContentType.SERIES_EPISODE,
            currentTitle = "Current Title",
            currentSeries = series(episode),
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = seriesRepository,
            playerPlaybackResolver = mock<PlayerPlaybackResolver>(),
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.url).isEqualTo(expected.url)
        assertThat(result.streamInfo?.userAgent).isEqualTo("StreamVault")
        assertThat(result.streamInfo?.title).isEqualTo("Current Title")
        assertThat(result.streamInfo?.playbackContentKind).isEqualTo(PlaybackContentKind.ON_DEMAND)
    }

    @Test
    fun `movie intent wins over misleading live path in the resolved URL`() = runBlocking {
        val url = "https://example.test/live/movie.m3u8"
        val resolver: PlayerPlaybackResolver = mock()
        whenever(
            resolver.resolveAndCommitMetadata(
                url = url,
                fallbackProviderId = null,
                fallbackStreamId = null,
                fallbackContentType = ContentType.MOVIE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(Result.success(null))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = url,
            internalContentId = 0L,
            providerId = 0L,
            contentType = ContentType.MOVIE,
            currentTitle = "Movie",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.playbackContentKind).isEqualTo(PlaybackContentKind.ON_DEMAND)
    }

    @Test
    fun `provider-resolved playback keeps its sidecar subtitles`(): Unit = runBlocking {
        val url = "https://media.test/Videos/abc123/stream?static=true"
        val subtitle = SidecarSubtitle(url = "https://media.test/Videos/abc123/abc123/Subtitles/3/Stream.srt", mimeType = "application/x-subrip", language = "ara")
        val resolver: PlayerPlaybackResolver = mock()
        whenever(
            resolver.resolveAndCommitMetadata(
                url = url,
                fallbackProviderId = 4L,
                fallbackStreamId = null,
                fallbackContentType = ContentType.MOVIE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(Result.success(ResolvedPlayback(url = url, sidecarSubtitles = listOf(subtitle))))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = url,
            internalContentId = 0L,
            providerId = 4L,
            contentType = ContentType.MOVIE,
            currentTitle = "Movie",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.sidecarSubtitles).containsExactly(subtitle)
    }

    @Test
    fun `live DASH keeps live intent even when container was previously treated as VOD`() = runBlocking {
        val url = "https://example.test/live/channel.mpd"
        val resolver: PlayerPlaybackResolver = mock()
        whenever(
            resolver.resolveAndCommitMetadata(
                url = url,
                fallbackProviderId = null,
                fallbackStreamId = null,
                fallbackContentType = ContentType.LIVE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(Result.success(null))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = url,
            internalContentId = 0L,
            providerId = 0L,
            contentType = ContentType.LIVE,
            currentTitle = "Live Channel",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo?.playbackContentKind).isEqualTo(PlaybackContentKind.LIVE)
    }

    @Test
    fun `internal logical url failure uses supplied unsupported path message`() = runBlocking {
        val url = "stalker://7/live/cmd"
        val resolver: PlayerPlaybackResolver = mock()
        whenever(resolver.isInternalStreamUrl(url)).thenReturn(true)
        whenever(
            resolver.resolveAndCommitMetadata(
                url = url,
                fallbackProviderId = null,
                fallbackStreamId = null,
                fallbackContentType = ContentType.LIVE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(Result.success(null))

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = url,
            internalContentId = 0L,
            providerId = 0L,
            contentType = ContentType.LIVE,
            currentTitle = "Live Channel",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "localized-unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo).isNull()
        assertThat(result.failureMessage).isEqualTo("localized-unsupported")
    }

    @Test
    fun `unexpected resolution failure shows the localized message, not the exception text`() = runBlocking {
        val url = "http://provider.example/live/1.ts"
        val resolver: PlayerPlaybackResolver = mock()
        whenever(
            resolver.resolveAndCommitMetadata(
                url = url,
                fallbackProviderId = null,
                fallbackStreamId = null,
                fallbackContentType = ContentType.LIVE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(
            Result.error(
                "Unexpected playback resolution failure: IOException",
                PlayerPlaybackResolutionFailure("Unexpected playback resolution failure: IOException", isUnexpected = true)
            )
        )

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = url,
            internalContentId = 0L,
            providerId = 0L,
            contentType = ContentType.LIVE,
            currentTitle = "Live Channel",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "localized-unexpected" }
        )

        assertThat(result.streamInfo).isNull()
        assertThat(result.failureMessage).isEqualTo("localized-unexpected")
    }

    @Test
    fun `resolvePlayerPlaybackStreamInfo preserves provider resolution failures`() = runBlocking {
        val resolver: PlayerPlaybackResolver = mock()
        whenever(
            resolver.resolveAndCommitMetadata(
                url = "xtream://7/live/61351?ext=m3u8",
                fallbackProviderId = 7L,
                fallbackStreamId = null,
                fallbackContentType = ContentType.LIVE,
                fallbackContainerExtension = null,
                preferStableUrl = false
            )
        ).thenReturn(
            Result.error(
                "stalker unavailable",
                PlayerPlaybackResolutionFailure("stalker unavailable")
            )
        )

        val result = resolvePlayerPlaybackStreamInfo(
            logicalUrl = "xtream://7/live/61351?ext=m3u8",
            internalContentId = 0L,
            providerId = 7L,
            contentType = ContentType.LIVE,
            currentTitle = "Current Title",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = mock<ChannelRepository>(),
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )

        assertThat(result.streamInfo).isNull()
        assertThat(result.resolutionFailureMessage).isEqualTo("stalker unavailable")
    }

    @Test
    fun `switching to another version plays it with its own headers`() = runBlocking<Unit> {
        // The group still has FHD as its preferred version while HD is being opened.
        val result = resolveGroupedLive(contentId = HD_ID, logicalUrl = HD_URL)

        assertThat(result.streamInfo?.url).isEqualTo(HD_URL)
        assertThat(result.streamInfo?.headers).containsExactly("Referer", "https://hd.example/")
        assertThat(result.streamInfo?.livePlaybackIdentity).isEqualTo(LivePlaybackIdentity(1L, HD_ID))
    }

    @Test
    fun `the preferred version keeps its own headers`() = runBlocking<Unit> {
        val result = resolveGroupedLive(contentId = FHD_ID, logicalUrl = FHD_URL)

        assertThat(result.streamInfo?.url).isEqualTo(FHD_URL)
        assertThat(result.streamInfo?.headers).containsExactly("Referer", "https://fhd.example/")
    }

    @Test
    fun `opening a grouped channel without a link plays the preferred version`() = runBlocking<Unit> {
        val result = resolveGroupedLive(contentId = HD_ID, logicalUrl = "")

        assertThat(result.streamInfo?.url).isEqualTo(FHD_URL)
    }

    @Test
    fun `a format switch uses the headers of the version that has the link`() = runBlocking<Unit> {
        // The open channel stays FHD; only the link belongs to HD.
        val result = resolveGroupedLive(contentId = FHD_ID, logicalUrl = HD_URL)

        assertThat(result.streamInfo?.url).isEqualTo(HD_URL)
        assertThat(result.streamInfo?.headers).containsExactly("Referer", "https://hd.example/")
        assertThat(result.streamInfo?.livePlaybackIdentity).isEqualTo(LivePlaybackIdentity(1L, FHD_ID))
    }

    @Test
    fun `versions sharing a link each keep their own headers`() = runBlocking<Unit> {
        val result = resolveGroupedLive(contentId = HD_ID, logicalUrl = FHD_URL, hdUrl = FHD_URL)

        assertThat(result.streamInfo?.headers).containsExactly("Referer", "https://hd.example/")
    }

    @Test
    fun `a link no version has still goes to the provider resolver`() = runBlocking<Unit> {
        val fallbackUrl = "https://example.test/hd.ts"
        val result = resolveGroupedLive(contentId = HD_ID, logicalUrl = fallbackUrl)

        assertThat(result.streamInfo?.url).isEqualTo(fallbackUrl)
        assertThat(result.streamInfo?.headers).isEmpty()
    }

    /** A channel with an FHD (preferred) and an HD version; the repository gives each its own Referer. */
    private suspend fun resolveGroupedLive(
        contentId: Long,
        logicalUrl: String,
        hdUrl: String = HD_URL
    ): PlayerPlaybackStreamResolution {
        fun version(id: Long, name: String, url: String) = LiveChannelVariant(
            rawChannelId = id,
            logicalGroupId = "news",
            providerId = 1L,
            originalName = name,
            canonicalName = "News",
            streamUrl = url,
            streamId = id
        )
        val grouped = Channel(
            id = FHD_ID,
            name = "News",
            providerId = 1L,
            streamUrl = FHD_URL,
            logicalGroupId = "news",
            streamId = FHD_ID,
            variants = listOf(version(FHD_ID, "News FHD", FHD_URL), version(HD_ID, "News HD", hdUrl))
        )
        val channelRepository: ChannelRepository = mock()
        whenever(channelRepository.getChannel(any())).thenReturn(grouped)
        whenever(channelRepository.getStreamInfo(any(), any())).thenAnswer { call ->
            val channel = call.getArgument<Channel>(0)
            val referer = if (channel.selectedVariantId == HD_ID) "https://hd.example/" else "https://fhd.example/"
            Result.success(
                StreamInfo(
                    url = channel.streamUrl,
                    headers = mapOf("Referer" to referer),
                    livePlaybackIdentity = LivePlaybackIdentity(channel.providerId, channel.id)
                )
            )
        }
        // Like the real one: it knows the provider, not the channel's playlist headers.
        val resolver: PlayerPlaybackResolver = mock()
        whenever(resolver.resolveAndCommitMetadata(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), any()))
            .thenAnswer { call -> Result.success(ResolvedPlayback(url = call.getArgument(0))) }

        return resolvePlayerPlaybackStreamInfo(
            logicalUrl = logicalUrl,
            internalContentId = contentId,
            providerId = 1L,
            contentType = ContentType.LIVE,
            currentTitle = "News",
            currentSeries = null,
            currentEpisode = null,
            channelRepository = channelRepository,
            movieRepository = mock<MovieRepository>(),
            seriesRepository = mock<SeriesRepository>(),
            playerPlaybackResolver = resolver,
            unsupportedPlaybackPathMessage = { "unsupported" },
            unexpectedResolutionFailureMessage = { "unexpected" }
        )
    }

    private companion object {
        const val FHD_ID = 11L
        const val HD_ID = 12L
        const val FHD_URL = "https://example.test/fhd.m3u8"
        const val HD_URL = "https://example.test/hd.m3u8"

        fun series(episode: Episode) = Series(
            id = 30L,
            name = "Series",
            providerId = episode.providerId,
            seasons = listOf(Season(seasonNumber = episode.seasonNumber, episodes = listOf(episode)))
        )

        fun episode(
            id: Long = 21L,
            stableEpisodeId: Long = 321L
        ) = Episode(
            id = id,
            title = "Episode 2",
            episodeNumber = 2,
            seasonNumber = 1,
            streamUrl = "https://example.test/direct.m3u8",
            providerId = 1L,
            seriesId = 30L,
            episodeId = stableEpisodeId
        )
    }
}
