package com.streamvault.feature.playback.player

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.PlaybackStartMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerProcessRestoreTest {

    private val routeKey = Triple(
        buildPlayerPrepareIdentity(
            streamUrl = "xtream://1/live/10",
            epgChannelId = "news.uk",
            internalChannelId = 10L,
            categoryId = 4L,
            providerId = 1L,
            isVirtual = false,
            combinedProfileId = null,
            combinedSourceFilterProviderId = null,
            contentType = "LIVE",
            archiveStartMs = null,
            archiveEndMs = null,
            stremioMediaRequestHeaders = mapOf("Authorization" to "Bearer secret")
        ),
        PlaybackStartMode.PROMPT,
        0L
    )

    private val zappedChannel = PlayerProcessRestoreSnapshot(
        routeDigest = playerRouteDigest(routeKey),
        streamUrl = "xtream://1/live/12",
        epgChannelId = "sport.uk",
        internalChannelId = 12L,
        categoryId = 4L,
        providerId = 1L,
        isVirtual = false,
        combinedProfileId = null,
        combinedSourceFilterProviderId = 7L,
        contentType = "LIVE",
        title = "Sport",
        artworkUrl = null,
        seriesId = null,
        seasonNumber = null,
        episodeNumber = null,
        episodeId = null,
        remoteContentId = null,
        remoteSeriesId = null,
        positionMs = 0L
    )

    @Test
    fun `snapshot survives a saved-state bundle round trip`() {
        val episode = zappedChannel.copy(
            contentType = "SERIES_EPISODE",
            seriesId = 3L,
            seasonNumber = 2,
            episodeNumber = 5,
            episodeId = 99L,
            remoteSeriesId = "tt1",
            positionMs = 754_000L
        )

        assertThat(PlayerProcessRestoreSnapshot.fromBundle(zappedChannel.toBundle())).isEqualTo(zappedChannel)
        assertThat(PlayerProcessRestoreSnapshot.fromBundle(episode.toBundle())).isEqualTo(episode)
    }

    @Test
    fun `snapshot restores through a SavedStateHandle recreated from saved state`() {
        val handle = SavedStateHandle(mapOf(PLAYER_PROCESS_RESTORE_KEY to zappedChannel.toBundle()))

        val restored = PlayerProcessRestoreSnapshot.fromBundle(handle.get<Bundle>(PLAYER_PROCESS_RESTORE_KEY))

        assertThat(restored?.internalChannelId).isEqualTo(12L)
        assertThat(restored?.streamUrl).isEqualTo("xtream://1/live/12")
    }

    @Test
    fun `empty or foreign bundles restore nothing`() {
        assertThat(PlayerProcessRestoreSnapshot.fromBundle(null)).isNull()
        assertThat(PlayerProcessRestoreSnapshot.fromBundle(Bundle())).isNull()
        val missingUrl = zappedChannel.toBundle().apply { putString("streamUrl", "") }
        assertThat(PlayerProcessRestoreSnapshot.fromBundle(missingUrl)).isNull()
    }

    @Test
    fun `snapshot only matches the route that saved it`() {
        val otherRoute = routeKey.copy(third = 1L)

        assertThat(zappedChannel.matchingRoute(routeKey)).isEqualTo(zappedChannel)
        assertThat(zappedChannel.matchingRoute(otherRoute)).isNull()
        assertThat((null as PlayerProcessRestoreSnapshot?).matchingRoute(routeKey)).isNull()
    }

    @Test
    fun `route digest is stable and does not leak request headers`() {
        val digest = playerRouteDigest(routeKey)

        assertThat(digest).isEqualTo(playerRouteDigest(routeKey.copy()))
        assertThat(digest).hasLength(64)
        assertThat(digest).doesNotContain("secret")
    }

    @Test
    fun `live restores the channel and VOD resumes at the saved position`() {
        assertThat(zappedChannel.restorePositionMs).isNull()
        assertThat(zappedChannel.startMode).isEqualTo(PlaybackStartMode.PROMPT)

        val movie = zappedChannel.copy(contentType = "MOVIE", positionMs = 60_000L)
        assertThat(movie.restorePositionMs).isEqualTo(60_000L)
        assertThat(movie.startMode).isEqualTo(PlaybackStartMode.RESUME)
        assertThat(movie.copy(positionMs = 0L).restorePositionMs).isNull()
    }
}
