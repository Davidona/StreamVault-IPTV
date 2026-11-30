package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class DomainModelInvariantTest {
    @Test
    fun `movie accepts rating boundaries`() {
        assertThat(Movie(id = 1, name = "a", rating = 0f).rating).isEqualTo(0f)
        assertThat(Movie(id = 1, name = "a", rating = 10f).rating).isEqualTo(10f)
    }

    @Test
    fun `movie rejects out of range rating`() {
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", rating = 10.01f) }
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", rating = -0.1f) }
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", rating = Float.NaN) }
    }

    @Test
    fun `movie rejects negative duration progress and last watched`() {
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", durationSeconds = -1) }
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", watchProgress = -1L) }
        assertThrows(IllegalArgumentException::class.java) { Movie(id = 1, name = "a", lastWatchedAt = -1L) }
    }

    @Test
    fun `series accepts rating boundaries and rejects outside values`() {
        assertThat(Series(id = 1, name = "s", rating = 10f).rating).isEqualTo(10f)
        assertThrows(IllegalArgumentException::class.java) { Series(id = 1, name = "s", rating = 11f) }
        assertThrows(IllegalArgumentException::class.java) { Series(id = 1, name = "s", rating = -1f) }
        assertThrows(IllegalArgumentException::class.java) { Series(id = 1, name = "s", rating = Float.NaN) }
    }

    @Test
    fun `series rejects negative last modified`() {
        assertThrows(IllegalArgumentException::class.java) { Series(id = 1, name = "s", lastModified = -1L) }
        assertThat(Series(id = 1, name = "s", lastModified = 0L).lastModified).isEqualTo(0L)
    }

    @Test
    fun `playback history rejects negative and zero invalid fields`() {
        fun history(
            resume: Long = 0,
            total: Long = 0,
            count: Int = 1,
            watched: Long = 0,
            season: Int? = null,
            episode: Int? = null
        ) = PlaybackHistory(
            contentId = 1L,
            contentType = ContentType.MOVIE,
            providerId = 1L,
            title = "t",
            streamUrl = "https://example.com/a",
            resumePositionMs = resume,
            totalDurationMs = total,
            watchCount = count,
            lastWatchedAt = watched,
            seasonNumber = season,
            episodeNumber = episode
        )
        assertThat(history().watchCount).isEqualTo(1)
        assertThrows(IllegalArgumentException::class.java) { history(resume = -1) }
        assertThrows(IllegalArgumentException::class.java) { history(total = -1) }
        assertThrows(IllegalArgumentException::class.java) { history(count = 0) }
        assertThrows(IllegalArgumentException::class.java) { history(watched = -1) }
        assertThrows(IllegalArgumentException::class.java) { history(season = -1) }
        assertThrows(IllegalArgumentException::class.java) { history(episode = -1) }
        assertThat(history(season = 0, episode = 0).seasonNumber).isEqualTo(0)
    }

    @Test
    fun `drm info using manifest license url needs no separate license`() {
        val info = DrmInfo(scheme = DrmScheme.WIDEVINE, useManifestLicenseUrl = true)

        assertThat(info.licenseUrl).isEmpty()
        assertThat(info.toString()).contains("<manifest>")
    }

    @Test
    fun `drm info rejects manifest license combined with another source`() {
        assertThrows(IllegalArgumentException::class.java) {
            DrmInfo(
                scheme = DrmScheme.WIDEVINE,
                licenseUrl = "https://license.example.com/w",
                useManifestLicenseUrl = true
            )
        }
    }

    @Test
    fun `drm info rejects no license source at all`() {
        assertThrows(IllegalArgumentException::class.java) { DrmInfo(scheme = DrmScheme.WIDEVINE) }
        assertThrows(IllegalArgumentException::class.java) {
            DrmInfo(scheme = DrmScheme.WIDEVINE, licenseUrl = "   ")
        }
    }

    @Test
    fun `drm info with blank license and manifest flag counts only the manifest source`() {
        val info = DrmInfo(scheme = DrmScheme.PLAYREADY, licenseUrl = " ", useManifestLicenseUrl = true)

        assertThat(info.useManifestLicenseUrl).isTrue()
    }
}
