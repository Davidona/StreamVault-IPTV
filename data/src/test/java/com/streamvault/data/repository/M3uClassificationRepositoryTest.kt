package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.M3uClassificationTarget
import com.streamvault.domain.repository.M3uSeriesAssignment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class M3uClassificationRepositoryTest {

    private lateinit var database: StreamVaultDatabase
    private lateinit var repository: M3uClassificationRepositoryImpl

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StreamVaultDatabase::class.java
        ).allowMainThreadQueries().build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(
                    id = PROVIDER_ID,
                    name = "M3U fixture",
                    type = ProviderType.M3U
                )
            )
        }
        repository = M3uClassificationRepositoryImpl(
            providerDao = database.providerDao(),
            channelDao = database.channelDao(),
            movieDao = database.movieDao(),
            seriesDao = database.seriesDao(),
            episodeDao = database.episodeDao(),
            favoriteDao = database.favoriteDao(),
            playbackHistoryDao = database.playbackHistoryDao(),
            categoryDao = database.categoryDao(),
            classificationDao = database.m3uClassificationDao(),
            transactionRunner = com.streamvault.data.local.RoomDatabaseTransactionRunner(database)
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `movie move is atomic and migrates history and favorite back to live`() = runTest {
        insertLiveCategory()
        val channelId = database.channelDao().insert(channel(501L, "Movie source"))
        database.favoriteDao().insert(
            FavoriteEntity(
                providerId = PROVIDER_ID,
                contentId = channelId,
                contentType = ContentType.LIVE
            )
        )
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = channelId,
                contentType = ContentType.LIVE,
                providerId = PROVIDER_ID,
                title = "Movie source",
                streamUrl = "https://cdn.example/movie.m3u8",
                resumePositionMs = 12_000L,
                totalDurationMs = 60_000L
            )
        )

        assertThat(repository.classifyChannel(PROVIDER_ID, channelId, M3uClassificationTarget.MOVIE).isSuccess)
            .isTrue()
        assertThat(database.channelDao().getByProviderSync(PROVIDER_ID)).isEmpty()
        val movie = checkNotNull(database.movieDao().getByStreamId(PROVIDER_ID, 501L))
        assertThat(database.playbackHistoryDao().get(movie.id, ContentType.MOVIE.name, PROVIDER_ID)).isNotNull()
        assertThat(database.favoriteDao().get(PROVIDER_ID, movie.id, ContentType.MOVIE.name, null)).isNotNull()
        assertThat(database.m3uClassificationDao().getByStreamId(PROVIDER_ID, 501L)?.targetType)
            .isEqualTo(M3uClassificationTarget.MOVIE.name)

        assertThat(repository.moveMovieBackToLive(PROVIDER_ID, movie.id).isSuccess).isTrue()
        val restored = database.channelDao().getByProviderSync(PROVIDER_ID).single()
        assertThat(restored.streamId).isEqualTo(501L)
        assertThat(database.movieDao().getByStreamId(PROVIDER_ID, 501L)).isNull()
        assertThat(database.playbackHistoryDao().get(restored.id, ContentType.LIVE.name, PROVIDER_ID)).isNotNull()
        assertThat(database.favoriteDao().get(PROVIDER_ID, restored.id, ContentType.LIVE.name, null)).isNotNull()
        assertThat(database.m3uClassificationDao().getByStreamId(PROVIDER_ID, 501L)?.targetType)
            .isEqualTo(M3uClassificationTarget.LIVE.name)
    }

    @Test
    fun `moving an item that is a global favorite and a group member succeeds`() = runTest {
        insertLiveCategory()
        val channelId = database.channelDao().insert(channel(510L, "Grouped movie source"))
        val groupId = database.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = PROVIDER_ID, name = "News", contentType = ContentType.LIVE)
        )
        database.favoriteDao().insert(
            FavoriteEntity(providerId = PROVIDER_ID, contentId = channelId, contentType = ContentType.LIVE)
        )
        database.favoriteDao().insert(
            FavoriteEntity(
                providerId = PROVIDER_ID,
                contentId = channelId,
                contentType = ContentType.LIVE,
                groupId = groupId
            )
        )

        assertThat(repository.classifyChannel(PROVIDER_ID, channelId, M3uClassificationTarget.MOVIE).isSuccess)
            .isTrue()
        val movie = checkNotNull(database.movieDao().getByStreamId(PROVIDER_ID, 510L))
        assertThat(database.favoriteDao().getPartitionSnapshot(PROVIDER_ID, ContentType.MOVIE.name, null).map { it.contentId })
            .containsExactly(movie.id)
        assertThat(database.favoriteDao().getPartitionSnapshot(PROVIDER_ID, ContentType.LIVE.name, groupId)).isEmpty()
    }

    @Test
    fun `keeping an empty category live restores its existing movie projections`() = runTest {
        insertLiveCategory()
        database.channelDao().insert(channel(502L, "Category movie"))

        assertThat(
            repository.classifyCategory(PROVIDER_ID, LIVE_CATEGORY_ID, M3uClassificationTarget.MOVIE)
                .getOrNull()
        ).isEqualTo(1)
        assertThat(database.channelDao().getByProviderSync(PROVIDER_ID)).isEmpty()
        assertThat(database.movieDao().getByStreamId(PROVIDER_ID, 502L)).isNotNull()

        assertThat(
            repository.classifyCategory(PROVIDER_ID, LIVE_CATEGORY_ID, M3uClassificationTarget.LIVE)
                .getOrNull()
        ).isEqualTo(1)
        assertThat(database.movieDao().getByStreamId(PROVIDER_ID, 502L)).isNull()
        assertThat(database.channelDao().getByProviderSync(PROVIDER_ID).single().streamId)
            .isEqualTo(502L)
    }

    @Test
    fun `series category creates separate seasons and episodes and moves the parent back atomically`() = runTest {
        insertLiveCategory()
        database.channelDao().insert(channel(601L, "Example Show S01E01"))
        database.channelDao().insert(channel(602L, "Example Show S02E03"))

        val suggestions = repository.getCategoryItems(PROVIDER_ID, LIVE_CATEGORY_ID).getOrNull()
        assertThat(suggestions).hasSize(2)
        assertThat(suggestions!!.map { it.suggestedAssignment.episodeNumber })
            .containsExactly(1, 3)

        assertThat(
            repository.classifyCategory(PROVIDER_ID, LIVE_CATEGORY_ID, M3uClassificationTarget.SERIES)
                .getOrNull()
        ).isEqualTo(2)

        val series = database.seriesDao().getByProviderSync(PROVIDER_ID).single()
        val episodes = database.episodeDao().getEntitiesBySeriesSync(series.id)
        assertThat(series.name).isEqualTo("Example Show")
        assertThat(episodes.map { it.seasonNumber to it.episodeNumber })
            .containsExactly(1 to 1, 2 to 3)
            .inOrder()
        assertThat(database.channelDao().getByProviderSync(PROVIDER_ID)).isEmpty()

        assertThat(repository.moveSeriesBackToLive(PROVIDER_ID, series.id).isSuccess).isTrue()
        assertThat(database.seriesDao().getByProviderSync(PROVIDER_ID)).isEmpty()
        assertThat(database.episodeDao().getEntitiesBySeriesSync(series.id)).isEmpty()
        assertThat(database.channelDao().getByProviderSync(PROVIDER_ID).map { it.streamId })
            .containsExactly(601L, 602L)
    }

    @Test
    fun `unresolved episode title is surfaced without inventing an episode number`() = runTest {
        insertLiveCategory()
        database.channelDao().insert(channel(603L, "Mystery Show Tập Cuối"))

        val suggestion = repository.getCategoryItems(PROVIDER_ID, LIVE_CATEGORY_ID)
            .getOrNull()!!
            .single()

        assertThat(suggestion.suggestedAssignment.seriesName).isEqualTo("Mystery Show")
        assertThat(suggestion.suggestedAssignment.episodeNumber).isEqualTo(0)
        assertThat(suggestion.suggestedAssignment.episodeTitle).isEqualTo("Mystery Show Tập Cuối")
    }

    @Test
    fun `category review assignments can create multiple manually named series`() = runTest {
        insertLiveCategory()
        val firstId = database.channelDao().insert(channel(604L, "Part one"))
        val secondId = database.channelDao().insert(channel(605L, "Part two"))

        assertThat(
            repository.classifyCategory(
                providerId = PROVIDER_ID,
                categoryId = LIVE_CATEGORY_ID,
                target = M3uClassificationTarget.SERIES,
                seriesAssignments = mapOf(
                    firstId to M3uSeriesAssignment("First series", seasonNumber = 1, episodeNumber = 7),
                    secondId to M3uSeriesAssignment("Second series", seasonNumber = 3, episodeNumber = 2)
                )
            ).getOrNull()
        ).isEqualTo(2)

        val seriesByName = database.seriesDao().getByProviderSync(PROVIDER_ID).associateBy { it.name }
        assertThat(seriesByName.keys)
            .containsExactly("First series", "Second series")
        assertThat(database.episodeDao().getEntitiesBySeriesSync(seriesByName.getValue("First series").id).single().episodeNumber)
            .isEqualTo(7)
        assertThat(database.episodeDao().getEntitiesBySeriesSync(seriesByName.getValue("Second series").id).single().seasonNumber)
            .isEqualTo(3)
    }

    @Test
    fun `reclassifying a stream into another series moves its episode`() = runTest {
        insertLiveCategory()
        val firstId = database.channelDao().insert(channel(606L, "Show S01E01"))
        repository.classifyChannel(PROVIDER_ID, firstId, M3uClassificationTarget.SERIES, M3uSeriesAssignment("Show", seasonNumber = 1, episodeNumber = 1))
        // A later playlist sync re-creates the channel and it is classified under a different name.
        val secondId = database.channelDao().insert(channel(606L, "Show S01E01"))
        repository.classifyChannel(PROVIDER_ID, secondId, M3uClassificationTarget.SERIES, M3uSeriesAssignment("Show (2020)", seasonNumber = 1, episodeNumber = 1))

        val episodes = database.episodeDao().getByProviderSync(PROVIDER_ID).filter { it.episodeId == 606L }
        val target = database.seriesDao().getByProviderSync(PROVIDER_ID).single { it.name == "Show (2020)" }
        assertThat(episodes.map { it.seriesId }).containsExactly(target.id)
    }

    @Test
    fun `reclassifying onto an episode keeps its history and favorites when the source has none`() = runTest {
        insertLiveCategory()
        val assignment = M3uSeriesAssignment("Show", seasonNumber = 1, episodeNumber = 2)
        val firstId = database.channelDao().insert(channel(700L, "Show S01E02"))
        repository.classifyChannel(PROVIDER_ID, firstId, M3uClassificationTarget.SERIES, assignment)
        val episode = database.episodeDao().getByProviderSync(PROVIDER_ID).single { it.episodeId == 700L }
        val groupId = database.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = PROVIDER_ID, name = "Eps", contentType = ContentType.SERIES_EPISODE)
        )
        database.favoriteDao().insert(
            FavoriteEntity(providerId = PROVIDER_ID, contentId = episode.id, contentType = ContentType.SERIES_EPISODE)
        )
        database.favoriteDao().insert(
            FavoriteEntity(
                providerId = PROVIDER_ID,
                contentId = episode.id,
                contentType = ContentType.SERIES_EPISODE,
                groupId = groupId
            )
        )
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = episode.id,
                contentType = ContentType.SERIES_EPISODE,
                providerId = PROVIDER_ID,
                title = "Show S01E02",
                resumePositionMs = 30_000L,
                totalDurationMs = 60_000L,
                lastWatchedAt = 5_000L,
                watchCount = 3
            )
        )

        val secondId = database.channelDao().insert(channel(700L, "Show S01E02"))
        assertThat(repository.classifyChannel(PROVIDER_ID, secondId, M3uClassificationTarget.SERIES, assignment).isSuccess)
            .isTrue()

        val history = checkNotNull(
            database.playbackHistoryDao().get(episode.id, ContentType.SERIES_EPISODE.name, PROVIDER_ID)
        )
        assertThat(history.resumePositionMs).isEqualTo(30_000L)
        assertThat(history.watchCount).isEqualTo(3)
        assertThat(database.favoriteDao().get(PROVIDER_ID, episode.id, ContentType.SERIES_EPISODE.name, null)).isNotNull()
        assertThat(database.favoriteDao().get(PROVIDER_ID, episode.id, ContentType.SERIES_EPISODE.name, groupId)).isNotNull()
    }

    @Test
    fun `reclassifying merges history with the latest watch and highest count and keeps target group membership`() = runTest {
        insertLiveCategory()
        val assignment = M3uSeriesAssignment("Show", seasonNumber = 1, episodeNumber = 3)
        val firstId = database.channelDao().insert(channel(710L, "Show S01E03"))
        repository.classifyChannel(PROVIDER_ID, firstId, M3uClassificationTarget.SERIES, assignment)
        val episode = database.episodeDao().getByProviderSync(PROVIDER_ID).single { it.episodeId == 710L }
        val groupId = database.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = PROVIDER_ID, name = "Eps", contentType = ContentType.SERIES_EPISODE)
        )
        database.favoriteDao().insert(
            FavoriteEntity(
                providerId = PROVIDER_ID,
                contentId = episode.id,
                contentType = ContentType.SERIES_EPISODE,
                groupId = groupId
            )
        )
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = episode.id,
                contentType = ContentType.SERIES_EPISODE,
                providerId = PROVIDER_ID,
                title = "Show S01E03",
                resumePositionMs = 10_000L,
                totalDurationMs = 60_000L,
                lastWatchedAt = 1_000L,
                watchCount = 7
            )
        )

        val secondId = database.channelDao().insert(channel(710L, "Show S01E03"))
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = secondId,
                contentType = ContentType.LIVE,
                providerId = PROVIDER_ID,
                title = "Show S01E03",
                resumePositionMs = 45_000L,
                totalDurationMs = 60_000L,
                lastWatchedAt = 9_000L,
                watchCount = 2
            )
        )
        database.favoriteDao().insert(
            FavoriteEntity(providerId = PROVIDER_ID, contentId = secondId, contentType = ContentType.LIVE)
        )
        assertThat(repository.classifyChannel(PROVIDER_ID, secondId, M3uClassificationTarget.SERIES, assignment).isSuccess)
            .isTrue()

        val history = checkNotNull(
            database.playbackHistoryDao().get(episode.id, ContentType.SERIES_EPISODE.name, PROVIDER_ID)
        )
        assertThat(history.lastWatchedAt).isEqualTo(9_000L)
        assertThat(history.watchCount).isEqualTo(7)
        assertThat(history.resumePositionMs).isEqualTo(45_000L)
        assertThat(database.favoriteDao().get(PROVIDER_ID, episode.id, ContentType.SERIES_EPISODE.name, groupId)).isNotNull()
        assertThat(database.favoriteDao().get(PROVIDER_ID, episode.id, ContentType.SERIES_EPISODE.name, null)).isNotNull()
    }

    @Test
    fun `series classification stores plot on series and episode and preserves existing series plot`() = runTest {
        insertLiveCategory()
        val firstId = database.channelDao().insert(channel(610L, "Plot Show S01E01"))
        assertThat(
            repository.classifyChannel(
                PROVIDER_ID,
                firstId,
                M3uClassificationTarget.SERIES,
                M3uSeriesAssignment(
                    seriesName = "Plot Show",
                    seasonNumber = 1,
                    episodeNumber = 1,
                    episodeTitle = "Plot Show S01E01",
                    plot = "First episode plot"
                )
            ).isSuccess
        ).isTrue()

        val secondId = database.channelDao().insert(channel(611L, "Plot Show S01E02"))
        assertThat(
            repository.classifyChannel(
                PROVIDER_ID,
                secondId,
                M3uClassificationTarget.SERIES,
                M3uSeriesAssignment(
                    seriesName = "Plot Show",
                    seasonNumber = 1,
                    episodeNumber = 2,
                    episodeTitle = "Plot Show S01E02",
                    plot = "Second episode plot"
                )
            ).isSuccess
        ).isTrue()

        val series = database.seriesDao().getByProviderSync(PROVIDER_ID).single()
        assertThat(series.name).isEqualTo("Plot Show")
        assertThat(series.plot).isEqualTo("First episode plot")
        val episodes = database.episodeDao().getEntitiesBySeriesSync(series.id)
        assertThat(episodes.map { it.episodeNumber to it.plot }).containsExactly(
            1 to "First episode plot",
            2 to "Second episode plot"
        ).inOrder()
    }

    private suspend fun insertLiveCategory() {
        database.categoryDao().insertAll(
            listOf(
                CategoryEntity(
                    categoryId = LIVE_CATEGORY_ID,
                    name = "Fixture Group",
                    type = ContentType.LIVE,
                    providerId = PROVIDER_ID
                )
            )
        )
    }

    private fun channel(streamId: Long, name: String) = ChannelEntity(
        streamId = streamId,
        name = name,
        groupTitle = "Fixture Group",
        categoryId = LIVE_CATEGORY_ID,
        categoryName = "Fixture Group",
        streamUrl = "https://cdn.example/$streamId.m3u8",
        providerId = PROVIDER_ID
    )

    private companion object {
        const val PROVIDER_ID = 7L
        const val LIVE_CATEGORY_ID = 70L
    }
}
