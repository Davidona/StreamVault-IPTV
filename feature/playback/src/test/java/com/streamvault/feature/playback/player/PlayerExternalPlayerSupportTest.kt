package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.ExternalPlaybackMode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.feature.playback.api.ExternalPlayerLaunchOutcome
import org.junit.Test

class PlayerExternalPlayerSupportTest {

    @Test
    fun `a stream that needs the app's connection settings stays inside`() {
        val url = "https://example.com/live.m3u8"

        assertThat(canHandToExternalPlayer(StreamInfo(url = url, proxyHost = "proxy.local", proxyPort = 8080))).isFalse()
        assertThat(canHandToExternalPlayer(StreamInfo(url = url, allowInvalidSsl = true))).isFalse()
        // No certificate to overlook on plain http.
        assertThat(
            canHandToExternalPlayer(StreamInfo(url = "http://example.com/live.m3u8", allowInvalidSsl = true))
        ).isTrue()
    }

    @Test
    fun `http and https urls are launchable`() {
        assertThat(isExternalPlayerLaunchableUrl("http://example.com/live.ts")).isTrue()
        assertThat(isExternalPlayerLaunchableUrl("  HTTPS://example.com/a.m3u8 ")).isTrue()
    }

    @Test
    fun `blank null and logical urls are not launchable`() {
        assertThat(isExternalPlayerLaunchableUrl(null)).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("  ")).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("xtream://provider/live/1")).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("file:///sdcard/a.mp4")).isFalse()
    }

    @Test
    fun `only a successful automatic handoff leaves the player`() {
        assertThat(leavesPlayerAfterExternalLaunch(ExternalPlayerLaunchOutcome.LAUNCHED, true)).isTrue()
        assertThat(leavesPlayerAfterExternalLaunch(ExternalPlayerLaunchOutcome.LAUNCHED, false)).isFalse()
        assertThat(leavesPlayerAfterExternalLaunch(ExternalPlayerLaunchOutcome.NO_HANDLER, true)).isFalse()
        assertThat(leavesPlayerAfterExternalLaunch(ExternalPlayerLaunchOutcome.FAILED, true)).isFalse()
    }

    @Test
    fun `only a playing movie or episode has a position to return to`() {
        assertThat(externalReturnPositionMs(ContentType.MOVIE, true, 90_000L)).isEqualTo(90_000L)
        assertThat(externalReturnPositionMs(ContentType.LIVE, true, 90_000L)).isNull()
        assertThat(externalReturnPositionMs(ContentType.MOVIE, false, 90_000L)).isNull()
        assertThat(externalReturnPositionMs(ContentType.SERIES_EPISODE, true, 0L)).isNull()
    }

    @Test
    fun `an external start never replaces a stored position with nothing`() {
        val started = PlaybackHistory(
            contentId = 1L,
            contentType = ContentType.MOVIE,
            providerId = 2L,
            title = "Movie",
            streamUrl = "https://example.test/new.mp4"
        )
        val stored = started.copy(
            streamUrl = "https://example.test/old.mp4",
            resumePositionMs = 90_000L,
            totalDurationMs = 600_000L
        )

        assertThat(externalStartHistory(stored, started))
            .isEqualTo(stored.copy(streamUrl = started.streamUrl))
        assertThat(externalStartHistory(null, started)).isEqualTo(started)
    }

    @Test
    fun `progress of another copy of a title is taken over without reusing its entry`() {
        val started = PlaybackHistory(
            contentId = 1L, contentType = ContentType.MOVIE, providerId = 2L, title = "Movie",
            streamUrl = "https://example.test/this.mp4"
        )
        val sibling = started.copy(
            id = 7L, contentId = 3L, streamUrl = "https://example.test/other.mp4",
            resumePositionMs = 90_000L, totalDurationMs = 600_000L
        )

        assertThat(externalStartHistory(sibling, started))
            .isEqualTo(started.copy(resumePositionMs = 90_000L, totalDurationMs = 600_000L))
    }

    @Test
    fun `a stremio title handed to another app keeps its stored progress`() {
        val stored = StremioPlaybackHistory(
            contentKey = "movie:tt1", mediaType = "movie", exactVideoId = "tt1", title = "Old",
            resumePositionMs = 60_000L, totalDurationMs = 600_000L, lastWatchedAt = 1L,
            catalogOriginKey = "origin", dismissedAtMs = 5L
        )
        val started = stored.copy(
            title = "New", resumePositionMs = 0L, totalDurationMs = 0L, lastWatchedAt = 9L, dismissedAtMs = 0L
        )

        assertThat(externalStartStremioHistory(stored, started))
            .isEqualTo(stored.copy(title = "New", lastWatchedAt = 9L, dismissedAtMs = 0L))
        assertThat(externalStartStremioHistory(null, started)).isEqualTo(started)
    }

    @Test
    fun `drm streams stay in the app`() {
        val url = "https://example.com/a.mpd"
        assertThat(canHandToExternalPlayer(StreamInfo(url = url))).isTrue()
        assertThat(canHandToExternalPlayer(StreamInfo(url = url, drmInfo = DrmInfo(DrmScheme.WIDEVINE, useManifestLicenseUrl = true)))).isFalse()
        assertThat(canHandToExternalPlayer(StreamInfo(url = "rtsp://example.com/live"))).isFalse()
    }

    @Test
    fun `the stream's user agent replaces a header of the same name`() {
        val streamInfo = StreamInfo(
            url = "https://example.com/a.ts",
            headers = mapOf("user-agent" to "old", "Referer" to "r"),
            userAgent = "Box/1"
        )

        assertThat(externalPlayerHeaders(streamInfo)).containsExactly("Referer", "r", "User-Agent", "Box/1")
        assertThat(externalPlayerHeaders(null)).isEmpty()
    }

    @Test
    fun `only internal mode keeps playback in the app`() {
        assertThat(ExternalPlaybackMode.INTERNAL_PLAYER.defersPlaybackToExternalPlayer()).isFalse()
        assertThat(ExternalPlaybackMode.EXTERNAL_PLAYER.defersPlaybackToExternalPlayer()).isTrue()
        assertThat(ExternalPlaybackMode.ASK_EVERY_TIME.defersPlaybackToExternalPlayer()).isTrue()
    }

    @Test
    fun `chooser is shown only for ask every time`() {
        assertThat(ExternalPlaybackMode.ASK_EVERY_TIME.showsExternalPlayerChooser()).isTrue()
        assertThat(ExternalPlaybackMode.EXTERNAL_PLAYER.showsExternalPlayerChooser()).isFalse()
        assertThat(ExternalPlaybackMode.INTERNAL_PLAYER.showsExternalPlayerChooser()).isFalse()
    }
}
