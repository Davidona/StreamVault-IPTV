package com.streamvault.data.mapper

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.remote.xtream.XtreamStreamKind
import com.streamvault.data.remote.xtream.XtreamUrlFactory
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelQualityOption
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import org.junit.Test

/**
 * Unit tests for entity ↔ domain mapper extension functions in [EntityMappers].
 *
 * Validates that every field survives a round-trip through the data layer without
 * mutation, truncation, or silent default substitution.
 */
class EntityMappersTest {

    // ── Provider ──────────────────────────────────────────────────

    @Test
    fun `provider entity roundTrip preserves stable identity fields only`() {
        val legacy = Provider(
            id = 42L,
            name = "My Xtream Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "http://example.com:8080",
            username = "user123",
            password = "p@ssw0rd!",
            m3uUrl = "",
            epgUrl = "http://example.com/epg.xml",
            isActive = true,
            maxConnections = 3,
            expirationDate = 1_798_761_600_000L, // 2027-01-01 UTC as epoch ms
            apiVersion = "2.0.1",
            allowedOutputFormats = listOf("m3u8", "ts"),
            status = ProviderStatus.ACTIVE,
            lastSyncedAt = 1_700_000_000_000L,
            createdAt = 1_600_000_000_000L
        )

        val stableEntity = legacy.toEntity()
        val compatibilityView = stableEntity.toDomain()

        assertThat(compatibilityView.id).isEqualTo(legacy.id)
        assertThat(compatibilityView.name).isEqualTo(legacy.name)
        assertThat(compatibilityView.type).isEqualTo(legacy.type)
        assertThat(compatibilityView.isActive).isEqualTo(legacy.isActive)
        assertThat(compatibilityView.status).isEqualTo(legacy.status)
        assertThat(compatibilityView.lastSyncedAt).isEqualTo(legacy.lastSyncedAt)
        assertThat(compatibilityView.createdAt).isEqualTo(legacy.createdAt)
        assertThat(compatibilityView.serverUrl).isEmpty()
        assertThat(compatibilityView.username).isEmpty()
        assertThat(compatibilityView.password).isEmpty()
        assertThat(compatibilityView.maxConnections).isEqualTo(1)
        assertThat(compatibilityView.toEntity()).isEqualTo(stableEntity)
    }

    @Test
    fun `playbackHistory_unknownWatchedStatus_defaultsToInProgress`() {
        val entity = PlaybackHistoryEntity(
            contentId = 10L,
            contentType = ContentType.MOVIE,
            providerId = 1L,
            watchedStatus = "NOT_A_REAL_STATUS"
        )

        val domain = entity.toDomain()

        assertThat(domain.watchedStatus).isEqualTo(PlaybackWatchedStatus.IN_PROGRESS)
    }

    // ── Channel ───────────────────────────────────────────────────

    @Test
    fun `channel_nullableFields_handledCorrectly`() {
        val channel = Channel(
            id = 99L,
            name = "Test Channel",
            logoUrl = null,        // intentionally null
            groupTitle = "Live",
            categoryId = null,     // intentionally null
            categoryName = "Live",
            streamUrl = "http://stream.example.com/99.ts",
            epgChannelId = null,
            number = 0,
            catchUpSupported = false,
            catchUpDays = 0,
            qualityOptions = listOf(ChannelQualityOption(label = "1080p", height = 1080, url = "http://stream.example.com/99_1080.ts")),
            providerId = 1L
        )

        val roundTripped = channel.toEntity().toDomain()

        assertThat(roundTripped.id).isEqualTo(99L)
        assertThat(roundTripped.logoUrl).isNull()
        assertThat(roundTripped.categoryId).isNull()
        assertThat(roundTripped.epgChannelId).isNull()
        assertThat(roundTripped.name).isEqualTo("Test Channel")
        assertThat(roundTripped.streamUrl).isEqualTo("http://stream.example.com/99.ts")
        assertThat(roundTripped.qualityOptions).containsExactly(
            ChannelQualityOption(label = "1080p", height = 1080, url = "http://stream.example.com/99_1080.ts")
        )
        assertThat(roundTripped.alternativeStreams).containsExactly("http://stream.example.com/99_1080.ts")
    }

    @Test
    fun `channel_toEntity_thinsXtreamLiveRowsWithoutLosingPlaybackKeys`() {
        val directSource = "https://cdn.example.com/live/777/master.m3u8?token=abc"
        val channel = Channel(
            id = 99L,
            name = "Live Channel",
            categoryId = 12L,
            categoryName = "News",
            streamUrl = XtreamUrlFactory.buildInternalStreamUrl(
                providerId = 42L,
                kind = XtreamStreamKind.LIVE,
                streamId = 777L,
                containerExtension = "m3u8",
                directSource = directSource
            ),
            catchUpSource = "unused-live-source",
            providerId = 42L,
            qualityOptions = listOf(
                ChannelQualityOption(label = "HLS", url = "xtream://42/live/777?ext=m3u8"),
                ChannelQualityOption(label = "MPEG-TS", url = "xtream://42/live/777?ext=ts")
            ),
            streamId = 777L
        )

        val entity = channel.toEntity()
        val token = XtreamUrlFactory.parseInternalStreamUrl(entity.streamUrl)

        assertThat(entity.streamUrl).isEqualTo("xtream://42/live/777?ext=m3u8")
        assertThat(entity.streamUrl).doesNotContain("src=")
        assertThat(token?.providerId).isEqualTo(42L)
        assertThat(token?.streamId).isEqualTo(777L)
        assertThat(token?.containerExtension).isEqualTo("m3u8")
        assertThat(entity.streamId).isEqualTo(777L)
        assertThat(entity.categoryName).isEqualTo("News")
        assertThat(entity.catchUpSource).isNull()
        assertThat(entity.qualityOptionsJson).isNull()
    }

    // ── Movie ─────────────────────────────────────────────────────

    @Test
    fun `movie_watchProgress_preserved`() {
        val movie = Movie(
            id = 1001L,
            name = "Inception",
            posterUrl = "http://poster.example.com/inception.jpg",
            categoryId = 5L,
            categoryName = "Sci-Fi",
            streamUrl = "http://vod.example.com/inception.mp4",
            providerId = 2L,
            watchProgress = 4_800_000L,   // 80 minutes into the film
            lastWatchedAt = 1_700_000_000_000L
        )

        val roundTripped = movie.toEntity().toDomain()

        assertThat(roundTripped.id).isEqualTo(1001L)
        assertThat(roundTripped.name).isEqualTo("Inception")
        assertThat(roundTripped.watchProgress).isEqualTo(4_800_000L)
        assertThat(roundTripped.lastWatchedAt).isEqualTo(1_700_000_000_000L)
    }

    // ── Stable content identity (schema v95) ─────────────────────

    @Test
    fun `favorite roundTrip keeps the stable remote key`() {
        val entity = com.streamvault.data.local.entity.FavoriteEntity(
            id = 3L,
            providerId = 7L,
            contentId = 100L,
            contentType = ContentType.LIVE,
            position = 2,
            addedAt = 11L,
            remoteContentId = "5001"
        )

        val domain = entity.toDomain()
        assertThat(domain.remoteContentId).isEqualTo("5001")
        assertThat(domain.toEntity()).isEqualTo(entity)
    }

    @Test
    fun `playback history roundTrip keeps the remote key and the parent series key`() {
        val entity = PlaybackHistoryEntity(
            id = 4L,
            contentId = 400L,
            contentType = ContentType.SERIES_EPISODE,
            providerId = 7L,
            title = "Pilot",
            streamUrl = "http://h/ep/9001.mkv",
            seriesId = 300L,
            seasonNumber = 1,
            episodeNumber = 1,
            remoteContentId = "9001",
            parentRemoteContentId = "jf-guid"
        )

        val domain = entity.toDomain()
        assertThat(domain.remoteContentId).isEqualTo("9001")
        assertThat(domain.remoteSeriesId).isEqualTo("jf-guid")
        assertThat(domain.toEntity()).isEqualTo(entity)
        val lite = com.streamvault.data.local.entity.PlaybackHistoryLiteEntity(
            contentId = 400L,
            contentType = ContentType.SERIES_EPISODE,
            providerId = 7L,
            remoteContentId = "9001",
            parentRemoteContentId = "jf-guid"
        ).toDomain()
        assertThat(lite.remoteContentId).isEqualTo("9001")
        assertThat(lite.remoteSeriesId).isEqualTo("jf-guid")
    }

    // ── EPG source origin ─────────────────────────────────────────

    @Test
    fun `epg source origin round trips and an old backup without it restores as a user source`() {
        val playlist = com.streamvault.domain.model.EpgSource(
            name = "Header guide",
            url = "http://p/epg.xml",
            origin = com.streamvault.domain.model.EpgSourceOrigin.PLAYLIST
        )
        assertThat(playlist.toEntity().toDomain().origin).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.PLAYLIST)

        // Backups are read with Gson, which leaves fields absent from the JSON null.
        val legacy = com.google.gson.Gson().fromJson(
            """{"id":3,"name":"Old","url":"http://u/epg.xml","timezonePolicy":"UTC"}""",
            com.streamvault.domain.model.EpgSource::class.java
        )
        assertThat(legacy.toEntity().origin).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.USER)
    }

    @Test
    fun `an old backup's playlist epg sources restore as playlist by the v96 migration name rule`() {
        fun legacy(name: String) = com.google.gson.Gson().fromJson(
            """{"id":4,"name":"$name","url":"http://p/epg.xml","timezonePolicy":"UTC"}""",
            com.streamvault.domain.model.EpgSource::class.java
        ).toEntity().origin

        assertThat(legacy("Playlist EPG 1")).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.PLAYLIST)
        assertThat(legacy("Playlist EPG 12")).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.PLAYLIST)
        // Same case-sensitive prefix as the migration's GLOB: anything else stays a user source.
        assertThat(legacy("playlist epg 1")).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.USER)
        assertThat(legacy("My Playlist EPG 1")).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.USER)
        // An origin carried by the backup always wins over the name.
        val explicitUser = com.google.gson.Gson().fromJson(
            """{"id":5,"name":"Playlist EPG 1","url":"http://p/epg.xml","timezonePolicy":"UTC","origin":"USER"}""",
            com.streamvault.domain.model.EpgSource::class.java
        )
        assertThat(explicitUser.toEntity().origin).isEqualTo(com.streamvault.domain.model.EpgSourceOrigin.USER)
    }
}
