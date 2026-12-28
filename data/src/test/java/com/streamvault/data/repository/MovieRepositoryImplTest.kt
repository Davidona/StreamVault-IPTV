package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.VodGroupingRow
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.XtreamContentIndexDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.MovieBrowseEntity
import com.streamvault.data.local.entity.MovieCategoryHydrationEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryLiteEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.util.movieLogicalGroupId
import com.streamvault.data.remote.stalker.StalkerDeviceProfile
import com.streamvault.data.remote.stalker.StalkerProviderProfile
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerSession
import com.streamvault.data.remote.stalker.StalkerCategoryRecord
import com.streamvault.data.remote.stalker.StalkerItemRecord
import com.streamvault.data.remote.stalker.StalkerPagedItems
import com.streamvault.data.remote.stalker.StalkerRemoteIdentityResolver
import com.streamvault.data.remote.stalker.stalkerStableHashId
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.dto.XtreamStream
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.delegateSortedPagingToBasicStubs
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.xtream.ResolvedStreamUrl
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.data.sync.SyncManager
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibraryFilterBy
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.MovieDetailPresentationHint
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SidecarSubtitle
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.model.VodSyncMode
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.provider.CapabilityResolution
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.timeout
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MovieRepositoryImplTest {

    private val movieDao: MovieDao = mock()
    private val categoryDao: CategoryDao = mock()
    private val providerDao: ProviderDao = mock()
    private val stalkerApiService: StalkerApiService = mock()
    private val xtreamApiService: XtreamApiService = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val favoriteDao: FavoriteDao = mock()
    private val playbackHistoryDao: PlaybackHistoryDao = mock()
    private val playbackHistoryRepository: PlaybackHistoryRepository = mock()
    private val xtreamStreamUrlResolver: XtreamStreamUrlResolver = mock()
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao = mock()
    private val syncMetadataRepository: SyncMetadataRepository = mock()

    @Before
    fun hideNothing() {
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
    }
    private val xtreamContentIndexDao: XtreamContentIndexDao = mock()
    private val xtreamIndexJobDao: XtreamIndexJobDao = mock()
    private val syncManager: SyncManager = mock()
    private val providerCapabilityResolver: ProviderCapabilityResolver = mock()
    private val typedProviderClientFactory: TypedProviderClientFactory = mock()
    private val stalkerRemoteIdentityResolver: StalkerRemoteIdentityResolver = mock()
    private val credentialCrypto = object : CredentialCrypto {
        override fun encryptIfNeeded(value: String): String = value
        override fun decryptIfNeeded(value: String): String = value
    }
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }

    @Test
    fun `explicit provider variant preference is reported for its movie group`() = runTest {
        val movie = movieRecord(
            id = 10L,
            name = "Space Run (2024) 4K HEVC",
            genre = "Action",
            categoryId = 3L,
            rating = 8f
        )
        whenever(movieDao.getById(movie.id)).thenReturn(movie)
        val logicalGroupId = movieLogicalGroupId(movie.toDomain())
        val repository = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            preferredVariants = mapOf("${movie.providerId}|$logicalGroupId" to 11L)
        )

        assertThat(repository.hasExplicitMovieVariantSelection(movie.id)).isTrue()
    }

    @Test
    fun `missing provider variant preference is not treated as a manual choice`() = runTest {
        val movie = movieRecord(
            id = 10L,
            name = "Space Run (2024) 4K HEVC",
            genre = "Action",
            categoryId = 3L,
            rating = 8f
        )
        whenever(movieDao.getById(movie.id)).thenReturn(movie)
        val repository = createRepository(duplicateHandlingMode = VodDuplicateHandlingMode.SMART)

        assertThat(repository.hasExplicitMovieVariantSelection(movie.id)).isFalse()
    }

    @Test
    fun `movie preview contains background credential decryption failure`() = runTest {
        val uncaughtExceptionLatch = CountDownLatch(1)
        var uncaughtException: Throwable? = null
        val previousUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error ->
            uncaughtException = error
            uncaughtExceptionLatch.countDown()
        }

        try {
            whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
            whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
                flowOf(listOf(CategoryEntity(providerId = 7L, categoryId = 42L, name = "Action", type = ContentType.MOVIE)))
            )
            whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))

            val provider = Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
            whenever(providerCapabilityResolver.snapshot(7L))
                .thenReturn(provider.toProviderSnapshot())
                .thenThrow(CredentialDecryptionException())

            val result = createRepository().getCategoryPreviewRows(7L, listOf(42L), 18).first()

            assertThat(result).containsKey(42L)
            verify(providerCapabilityResolver, timeout(1_000).times(2)).snapshot(7L)
            assertThat(uncaughtExceptionLatch.await(300, TimeUnit.MILLISECONDS)).isFalse()
            assertThat(uncaughtException).isNull()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousUncaughtExceptionHandler)
        }
    }

    @Test
    fun `getRecommendations prioritizes movies similar to recent history`() = runTest {
        val watchedMovie = movieEntity(
            id = 1L,
            name = "Space Run",
            genre = "Action, Sci-Fi",
            categoryId = 10L,
            rating = 7.2f
        )
        val recommendedMovie = movieEntity(
            id = 2L,
            name = "Galaxy Pursuit",
            genre = "Sci-Fi Action",
            categoryId = 10L,
            rating = 8.8f
        )
        val unrelatedMovie = movieEntity(
            id = 3L,
            name = "Quiet Tea",
            genre = "Drama",
            categoryId = 11L,
            rating = 9.5f
        )

    whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
    whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE)).thenReturn(flowOf(emptySet()))
        whenever(movieDao.getTopRatedPreview(7L, 48)).thenReturn(flowOf(listOf(recommendedMovie, unrelatedMovie, watchedMovie)))
        whenever(movieDao.getFreshPreview(7L, 48)).thenReturn(flowOf(listOf(recommendedMovie, unrelatedMovie, watchedMovie)))
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryDao.getRecentlyWatchedByProvider(eq(7L), eq(24))).thenReturn(
            flowOf(
                listOf(
                    PlaybackHistoryLiteEntity(
                        contentId = watchedMovie.id,
                        contentType = ContentType.MOVIE,
                        providerId = 7L,
                        title = watchedMovie.name,
                        lastWatchedAt = 1_000L,
                        resumePositionMs = 1_000L,
                        totalDurationMs = 10_000L
                    )
                )
            )
        )

        val repository = createRepository()

        val result = repository.getRecommendations(7L, limit = 5).first()

        assertThat(result.map { it.name }).containsExactly("Galaxy Pursuit", "Quiet Tea").inOrder()
    }

    @Test
    fun `getRecommendations ranks a similar movie ahead of one added later`() = runTest {
        val watched = movieEntity(id = 1L, name = "Space Run", genre = "Sci-Fi", categoryId = 10L, rating = 7f)
        val similar = movieEntity(id = 2L, name = "Galaxy Pursuit", genre = "Sci-Fi", categoryId = 10L, rating = 7f)
        val newlyAdded = movieEntity(id = 3L, name = "Quiet Tea", genre = "Drama", categoryId = 11L, rating = 7f)
            .copy(addedAt = 1_700_000_000_000L)
        val movies = listOf(newlyAdded, similar, watched)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE)).thenReturn(flowOf(emptySet()))
        whenever(movieDao.getTopRatedPreview(7L, 48)).thenReturn(flowOf(movies))
        whenever(movieDao.getFreshPreview(7L, 48)).thenReturn(flowOf(movies))
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryDao.getRecentlyWatchedByProvider(eq(7L), eq(24))).thenReturn(
            flowOf(
                listOf(
                    PlaybackHistoryLiteEntity(
                        contentId = watched.id,
                        contentType = ContentType.MOVIE,
                        providerId = 7L,
                        title = watched.name,
                        lastWatchedAt = 1_000L,
                        resumePositionMs = 1_000L,
                        totalDurationMs = 10_000L
                    )
                )
            )
        )

        val result = createRepository().getRecommendations(7L, limit = 5).first()

        assertThat(result.map { it.name }).containsExactly("Galaxy Pursuit", "Quiet Tea").inOrder()
    }

    @Test
    fun `getRelatedContent ranks shared genre ahead of category only matches`() = runTest {
        val targetMovie = movieEntity(
            id = 1L,
            name = "Space Run",
            genre = "Action, Sci-Fi",
            categoryId = 10L,
            rating = 7.2f
        )
        val closeMatch = movieEntity(
            id = 2L,
            name = "Galaxy Pursuit",
            genre = "Sci-Fi Action",
            categoryId = 10L,
            rating = 8.8f
        )
        val categoryOnly = movieEntity(
            id = 3L,
            name = "Harbor Escape",
            genre = "Thriller",
            categoryId = 10L,
            rating = 9.0f
        )

        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE)).thenReturn(flowOf(emptySet()))
        whenever(movieDao.getCountByCategory(7L, 10L)).thenReturn(flowOf(1))
        whenever(movieDao.getById(targetMovie.id)).thenReturn(
            movieRecord(
                id = targetMovie.id,
                name = targetMovie.name,
                genre = targetMovie.genre.orEmpty(),
                categoryId = targetMovie.categoryId ?: 0L,
                rating = targetMovie.rating
            )
        )
        whenever(movieDao.getByCategoryPreview(7L, 10L, 48)).thenReturn(flowOf(listOf(targetMovie, closeMatch, categoryOnly)))
        whenever(movieDao.getTopRatedPreview(7L, 32)).thenReturn(flowOf(listOf(closeMatch, categoryOnly)))

        val repository = createRepository()

        val result = repository.getRelatedContent(7L, targetMovie.id, limit = 5).first()

        assertThat(result.map { it.name }).containsExactly("Galaxy Pursuit", "Harbor Escape").inOrder()
    }

    @Test
    fun `getTopRatedPreviewExcludingHiddenCategories queries dao with hidden ids`() = runTest {
        val visible = movieEntity(id = 2L, name = "Visible", genre = "Drama", categoryId = 11L, rating = 8f)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getTopRatedPreviewExcludingHiddenCategories(7L, listOf(10L), 10))
            .thenReturn(flowOf(listOf(visible)))

        val result = createRepository()
            .getTopRatedPreviewExcludingHiddenCategories(7L, setOf(10L), 10)
            .first()

        assertThat(result.map { it.name }).containsExactly("Visible")
        verify(movieDao, never()).getTopRatedPreview(any(), any())
    }

    @Test
    fun `getFreshPreviewExcludingHiddenCategories filters in SQL past the bind limit`() = runTest {
        val visible = movieEntity(id = 2L, name = "Visible", genre = "Drama", categoryId = 5_000L, rating = 8f)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.observeLibraryRows(any())).thenReturn(flowOf(listOf(visible)))

        val result = createRepository()
            .getFreshPreviewExcludingHiddenCategories(7L, (1L..1_000L).toSet(), 10)
            .first()

        assertThat(result.map { it.name }).containsExactly("Visible")
        verify(movieDao, never()).getFreshPreviewExcludingHiddenCategories(any(), any(), any())
    }

    @Test
    fun `getRecommendations excludes movies from hidden categories`() = runTest {
        val visible = movieEntity(id = 2L, name = "Visible", genre = "Drama", categoryId = 11L, rating = 8f)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE)).thenReturn(flowOf(setOf(10L)))
        whenever(movieDao.getTopRatedPreviewExcludingHiddenCategories(7L, listOf(10L), 48))
            .thenReturn(flowOf(listOf(visible)))
        whenever(movieDao.getFreshPreviewExcludingHiddenCategories(7L, listOf(10L), 48))
            .thenReturn(flowOf(listOf(visible)))
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryDao.getRecentlyWatchedByProvider(eq(7L), eq(24))).thenReturn(flowOf(emptyList()))

        val result = createRepository().getRecommendations(7L, limit = 5).first()

        assertThat(result.map { it.name }).containsExactly("Visible")
        verify(movieDao, never()).getTopRatedPreview(any(), any())
        verify(movieDao, never()).getFreshPreview(any(), any())
    }

    @Test
    fun `getMoviesByCategory does not hydrate xtream category when local cache is empty`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(
            Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )
        val repository = createRepository()

        val result = repository.getMoviesByCategory(7L, 42L).first()

        assertThat(result).isEmpty()
        verify(syncManager).prioritizeXtreamIndexCategory(7L, ContentType.MOVIE, 42L)
        verify(movieDao, never()).replaceCategory(eq(7L), eq(42L), any())
        verify(xtreamApiService, never()).getVodStreams(any(), any())
    }

    @Test
    fun `getMoviesByCategory skips legacy xtream empty retry hydration`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(syncMetadataRepository.getMetadata(7L)).thenReturn(
            SyncMetadata(providerId = 7L, movieSyncMode = VodSyncMode.LAZY_BY_CATEGORY)
        )
        stubProvider(
            Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )
        val repository = createRepository()

        repository.getMoviesByCategory(7L, 42L).first()

        verify(syncManager).prioritizeXtreamIndexCategory(7L, ContentType.MOVIE, 42L)
        verify(movieDao, never()).replaceCategory(eq(7L), eq(42L), any())
        verify(movieCategoryHydrationDao, never()).upsert(any())
        verify(xtreamApiService, never()).getVodStreams(any(), any())
    }

    @Test
    fun `getMoviesByCategory directly hydrates stalker category even when background fetch is running`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(xtreamIndexJobDao.get(7L, ContentType.MOVIE.name)).thenReturn(
            XtreamIndexJobEntity(providerId = 7L, section = ContentType.MOVIE.name, state = "RUNNING")
        )
        stubProvider(
            Provider(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "http://example.com",
                username = "",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerApiService.authenticate(any())).thenReturn(
            Result.success(StalkerSession("http://example.com/portal.php", "http://example.com/", "token") to StalkerProviderProfile())
        )
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord("42", "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), any())).thenReturn(
            Result.success(StalkerPagedItems(emptyList(), page = 1, totalPages = 1, pageSize = 20))
        )
        val repository = createRepository()

        val result = repository.getMoviesByCategory(7L, 42L).first()

        assertThat(result).isEmpty()
        verify(syncManager, never()).prioritizeStalkerIndexCategory(any(), any(), any())
        verify(stalkerApiService).getVodStreamsPage(any(), any(), anyOrNull(), eq(1))
    }

    @Test
    fun `getMovieDetails returns the stored movie when provider credentials are unreadable`() = runTest {
        whenever(movieDao.getById(99L)).thenReturn(
            movieRecord(id = 99L, name = "Stored Movie", genre = "Drama", categoryId = 42L, rating = 7.1f)
        )
        whenever(providerCapabilityResolver.snapshot(7L)).thenThrow(CredentialDecryptionException())

        val result = createRepository().getMovieDetails(7L, 99L)

        assertThat(result.getOrNull()?.name).isEqualTo("Stored Movie")
        verify(xtreamApiService, never()).getVodInfo(any(), any())
    }

    @Test
    fun `movie preview and category hydration survive unreadable provider credentials`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(listOf(CategoryEntity(providerId = 7L, categoryId = 42L, name = "Action", type = ContentType.MOVIE)))
        )
        whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))
        whenever(providerCapabilityResolver.snapshot(7L)).thenThrow(CredentialDecryptionException())
        val repository = createRepository()

        assertThat(repository.getCategoryPreviewRows(7L, listOf(42L), 18).first()).containsKey(42L)
        val hydration = repository.requestCategoryHydration(7L, 42L, VodCategoryHydrationRequest.OPEN)
        assertThat((hydration as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
    }

    @Test
    fun `getMovieDetails uses fresh xtream hydrated cache without refetching`() = runTest {
        val hydratedAt = System.currentTimeMillis()
        whenever(movieDao.getById(99L)).thenReturn(
            movieRecord(
                id = 99L,
                name = "Cached Movie",
                genre = "Drama",
                categoryId = 42L,
                rating = 7.1f
            ).copy(
                cacheState = "DETAIL_HYDRATED",
                detailHydratedAt = hydratedAt
            )
        )
        stubProvider(
            Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )

        val result = createRepository().getMovieDetails(7L, 99L)

        assertThat(result.getOrNull()?.name).isEqualTo("Cached Movie")
        verify(xtreamApiService, never()).getVodInfo(any(), any())
        verify(xtreamContentIndexDao, never()).markDetailHydrated(any(), any(), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `getMovieDetails with duplicate handling uses narrow tmdb candidates instead of full provider scan`() = runTest {
        val hydratedAt = System.currentTimeMillis()
        val rawMovie = movieRecord(
            id = 99L,
            name = "Cached Movie HD",
            genre = "Drama",
            categoryId = 42L,
            rating = 7.1f
        ).copy(
            tmdbId = 777L,
            year = "2024",
            cacheState = "DETAIL_HYDRATED",
            detailHydratedAt = hydratedAt
        )
        val alternateMovie = movieRecord(
            id = 100L,
            name = "Cached Movie 4K",
            genre = "Drama",
            categoryId = 42L,
            rating = 7.1f
        ).copy(
            tmdbId = 777L,
            year = "2024"
        )
        whenever(movieDao.getById(99L)).thenReturn(rawMovie)
        whenever(movieDao.getByProviderAndTmdbIdSync(7L, 777L)).thenReturn(listOf(rawMovie, alternateMovie))
        stubProvider(
            Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )

        val result = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            variantPreferenceMode = VodVariantPreferenceMode.BEST_QUALITY
        ).getMovieDetails(7L, 99L)

        assertThat(result.getOrNull()?.selectedVariantId).isEqualTo(99L)
        assertThat(result.getOrNull()?.variants?.map { it.rawMovieId }).containsExactly(99L, 100L)
        verify(movieDao).getByProviderAndTmdbIdSync(7L, 777L)
        verify(movieDao, never()).getByProvider(7L)
        verify(movieDao, never()).getByProviderSync(7L)
    }

    @Test
    fun `getMovieDetails reuses known presentation hint instead of loading duplicate candidates`() = runTest {
        val hydratedAt = System.currentTimeMillis()
        val rawMovie = movieRecord(
            id = 99L,
            name = "Cached Movie HD",
            genre = "Drama",
            categoryId = 42L,
            rating = 7.1f
        ).copy(
            tmdbId = 777L,
            year = "2024",
            cacheState = "DETAIL_HYDRATED",
            detailHydratedAt = hydratedAt
        )
        whenever(movieDao.getById(99L)).thenReturn(rawMovie)
        stubProvider(
            Provider(
                id = 7L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://example.com",
                username = "user",
                password = "pass",
                status = ProviderStatus.ACTIVE
            )
        )

        val result = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            variantPreferenceMode = VodVariantPreferenceMode.BEST_QUALITY
        ).getMovieDetails(
            7L,
            99L,
            MovieDetailPresentationHint(
                providerId = 7L,
                logicalGroupId = "movie:7:tmdb:777",
                variants = listOf(
                    VodMovieVariant(
                        rawMovieId = 100L,
                        name = "Cached Movie 4K",
                        streamUrl = "https://example.com/100.m3u8",
                        streamId = 100L,
                        containerExtension = null,
                        releaseDate = "2024-01-01",
                        year = "2024",
                        durationSeconds = 0,
                        rating = 7.1f,
                        addedAt = 0L,
                        qualityScore = 2160,
                        recencyScore = 20240101L,
                        reliabilityScore = 0,
                        label = "4K 2024"
                    ),
                    VodMovieVariant(
                        rawMovieId = 99L,
                        name = "Cached Movie HD",
                        streamUrl = "https://example.com/99.m3u8",
                        streamId = 99L,
                        containerExtension = null,
                        releaseDate = "2024-01-01",
                        year = "2024",
                        durationSeconds = 0,
                        rating = 7.1f,
                        addedAt = 0L,
                        qualityScore = 1080,
                        recencyScore = 20240101L,
                        reliabilityScore = 0,
                        label = "1080p 2024"
                    )
                ),
                duplicateConfidence = VodDuplicateConfidence.EXACT
            )
        )

        assertThat(result.getOrNull()?.selectedVariantId).isEqualTo(99L)
        assertThat(result.getOrNull()?.variants?.map { it.rawMovieId }).containsExactly(100L, 99L).inOrder()
        verify(movieDao, never()).getByProviderAndTmdbIdSync(any(), any())
        verify(movieDao, never()).getByProviderAndYearSync(any(), any())
        verify(movieDao, never()).getByProviderAndReleaseYearPrefixSync(any(), any())
    }

    @Test
    fun `getMoviesByCategory lazily hydrates stalker category when local cache is empty`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(
            Provider(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "http://example.com",
                stalkerMacAddress = "00:11:22:33:44:55",
                status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerApiService.authenticate(any())).thenReturn(
            Result.success(
                StalkerSession(
                    loadUrl = "http://example.com/stalker_portal/server/load.php",
                    portalReferer = "http://example.com/stalker_portal/c/",
                    token = "token"
                ) to StalkerProviderProfile(accountName = "Stalker")
            )
        )
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).thenReturn(
            Result.success(
                StalkerPagedItems(
                    items = listOf(
                        StalkerItemRecord(
                            id = "101",
                            name = "Movie",
                            categoryId = "42",
                            cmd = "ffmpeg http://example.com/movie.mp4",
                            containerExtension = "mp4"
                        )
                    ),
                    page = 1,
                    totalPages = 1,
                    pageSize = 1
                )
            )
        )

        val repository = createRepository()

        repository.getMoviesByCategory(7L, 42L).first()

        verify(movieDao).upsertCategoryPage(eq(7L), any())
        verify(movieDao, never()).replaceCategory(eq(7L), eq(42L), any())
    }

    @Test
    fun `stalker movie preview loads only first page`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0), flowOf(18))
        whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(listOf(com.streamvault.data.local.entity.CategoryEntity(providerId = 7L, categoryId = 42L, name = "Action", type = ContentType.MOVIE)))
        )
        stubProvider(
            Provider(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "http://example.com",
                stalkerMacAddress = "00:11:22:33:44:55",
                status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerApiService.authenticate(any())).thenReturn(
            Result.success(
                StalkerSession(
                    loadUrl = "http://example.com/stalker_portal/server/load.php",
                    portalReferer = "http://example.com/stalker_portal/c/",
                    token = "token"
                ) to StalkerProviderProfile(accountName = "Stalker")
            )
        )
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).thenReturn(
            Result.success(
                StalkerPagedItems(
                    items = (1..18).map { index ->
                        StalkerItemRecord(id = "10$index", name = "Movie $index", categoryId = "42")
                    },
                    page = 1,
                    totalPages = 2,
                    pageSize = 50
                )
            )
        )

        val repository = createRepository()

        repository.getCategoryPreviewRows(7L, listOf(42L), 18).first()

        verify(stalkerApiService, timeout(1_000)).getVodStreamsPage(any(), any(), anyOrNull(), eq(1))
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), eq(2))
    }

    @Test
    fun `stalker preview keeps wildcard-only movie category`() = runTest {
        val wildcardId = stalkerStableHashId(7L, ContentType.MOVIE, "*")
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(
                listOf(
                    CategoryEntity(
                        providerId = 7L,
                        categoryId = wildcardId,
                        name = "*",
                        type = ContentType.MOVIE
                    )
                )
            )
        )
        whenever(movieDao.getCountByCategory(7L, wildcardId)).thenReturn(flowOf(18))
        whenever(movieCategoryHydrationDao.get(7L, wildcardId)).thenReturn(null)
        whenever(movieDao.getByCategoryPreview(7L, wildcardId, 18)).thenReturn(
            flowOf(
                listOf(
                    MovieBrowseEntity(
                        id = 1L,
                        streamId = 1L,
                        name = "Movie",
                        categoryId = wildcardId,
                        providerId = 7L
                    )
                )
            )
        )
        stubProvider(stalkerProvider())

        val result = createRepository().getCategoryPreviewRows(7L, listOf(wildcardId), 18).first()

        assertThat(result[wildcardId]).hasSize(1)
    }

    @Test
    fun `stalker preview hydration survives preview flow cancellation`() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        val releaseRequest = CompletableDeferred<Unit>()
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0), flowOf(18))
        whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(
                listOf(
                    com.streamvault.data.local.entity.CategoryEntity(
                        providerId = 7L,
                        categoryId = 42L,
                        name = "Action",
                        type = ContentType.MOVIE
                    )
                )
            )
        )
        stubProvider(stalkerProvider())
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).doSuspendableAnswer {
            requestStarted.complete(Unit)
            releaseRequest.await()
            Result.success(stalkerMoviePage(page = 1, itemCount = 18, totalPages = 1))
        }

        createRepository().getCategoryPreviewRows(7L, listOf(42L), 18).first()
        requestStarted.await()
        releaseRequest.complete(Unit)

        verify(movieDao, timeout(1_000)).upsertCategoryPage(eq(7L), any())
    }

    @Test
    fun `stalker movie hydration restarts at page one when successful pages produced no category rows`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0), flowOf(18))
        whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(
            MovieCategoryHydrationEntity(
                providerId = 7L,
                categoryId = 42L,
                itemCount = 0,
                lastStatus = "TRUNCATED",
                lastLoadedPage = 2,
                lastAttemptedPage = 2,
                lastSuccessfulPage = 2,
                totalPages = 10,
                pageSize = 14
            )
        )
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(
                listOf(
                    com.streamvault.data.local.entity.CategoryEntity(
                        providerId = 7L,
                        categoryId = 42L,
                        name = "Action",
                        type = ContentType.MOVIE
                    )
                )
            )
        )
        stubProvider(stalkerProvider())
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).thenReturn(
            Result.success(stalkerMoviePage(page = 1, itemCount = 18))
        )

        createRepository().getCategoryPreviewRows(7L, listOf(42L), 18).first()

        verify(stalkerApiService, timeout(1_000)).getVodStreamsPage(any(), any(), anyOrNull(), eq(1))
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), eq(3))
    }

    @Test
    fun `opening stalker movie category fills at least forty items across natural pages`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0), flowOf(14), flowOf(28), flowOf(42))
        whenever(movieDao.getByCategoryPage(7L, 42L, 60, 0)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(stalkerProvider())
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        (1..3).forEach { page ->
            whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(page))).thenReturn(
                Result.success(stalkerMoviePage(page = page, itemCount = 14))
            )
        }

        createRepository().getMoviesByCategoryPage(7L, 42L, limit = 60, offset = 0).first()

        (1..3).forEach { page ->
            verify(stalkerApiService).getVodStreamsPage(any(), any(), anyOrNull(), eq(page))
        }
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), eq(4))
    }

    @Test
    fun `complete request opens one page and leaves remaining pages to background indexing`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(
            flowOf(0),
            flowOf(14),
            flowOf(28),
            flowOf(42)
        )
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(stalkerProvider())
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        (1..3).forEach { page ->
            whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(page))).thenReturn(
                Result.success(stalkerMoviePage(page = page, itemCount = 14, totalPages = 3))
            )
        }
        whenever(movieDao.getFreshByCategoryCursorPage(7L, 42L, 40)).thenReturn(emptyList())
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        createRepository().requestCategoryHydration(
            7L,
            42L,
            VodCategoryHydrationRequest.COMPLETE
        )

        verify(stalkerApiService).getVodStreamsPage(any(), any(), anyOrNull(), eq(1))
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), eq(2))
        verify(syncManager).prioritizeStalkerIndexCategory(7L, ContentType.MOVIE, 42L)
    }

    @Test
    fun `scrolling cached stalker movie category appends exactly one natural page`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(42), flowOf(56))
        whenever(movieDao.getByCategoryPage(7L, 42L, 60, 60)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(
            MovieCategoryHydrationEntity(
                providerId = 7L,
                categoryId = 42L,
                itemCount = 42,
                lastStatus = "SUCCESS",
                lastLoadedPage = 3,
                lastAttemptedPage = 3,
                lastSuccessfulPage = 3,
                totalPages = 10,
                pageSize = 14
            )
        )
        stubProvider(stalkerProvider())
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(4))).thenReturn(
            Result.success(stalkerMoviePage(page = 4, itemCount = 14))
        )

        createRepository().requestCategoryHydration(7L, 42L, VodCategoryHydrationRequest.NEXT_PAGE)

        verify(stalkerApiService).getVodStreamsPage(any(), any(), anyOrNull(), eq(4))
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), eq(5))
    }

    @Test
    fun `stalker movie category hydration preserves requested category when portal omits item category fields`() = runTest {
        val actionCategoryId = ("7/${ContentType.MOVIE.name}/42".hashCode().toLong() and 0x7fff_ffffL)
            .coerceAtLeast(1L)
        whenever(
            stalkerRemoteIdentityResolver.resolveCategories(eq(7L), eq(ContentType.MOVIE), any())
        ).thenReturn(mapOf("42" to actionCategoryId))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, actionCategoryId)).thenReturn(flowOf(0), flowOf(1))
        whenever(movieDao.getByCategory(7L, actionCategoryId)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, actionCategoryId)).thenReturn(null)
        stubProvider(
            Provider(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "http://example.com",
                stalkerMacAddress = "00:11:22:33:44:55",
                status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerApiService.authenticate(any())).thenReturn(
            Result.success(
                StalkerSession(
                    loadUrl = "http://example.com/stalker_portal/server/load.php",
                    portalReferer = "http://example.com/stalker_portal/c/",
                    token = "token"
                ) to StalkerProviderProfile(accountName = "Stalker")
            )
        )
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).thenReturn(
            Result.success(
                StalkerPagedItems(
                    items = listOf(
                        StalkerItemRecord(
                            id = "101",
                            name = "Movie",
                            cmd = "ffmpeg http://example.com/movie.mp4",
                            containerExtension = "mp4"
                        )
                    ),
                    page = 1,
                    totalPages = 1,
                    pageSize = 1
                )
            )
        )

        val repository = createRepository()

        repository.getMoviesByCategory(7L, actionCategoryId).first()

        val movieCaptor = argumentCaptor<List<MovieEntity>>()
        verify(movieDao).upsertCategoryPage(eq(7L), movieCaptor.capture())
        assertThat(movieCaptor.firstValue).hasSize(1)
        assertThat(movieCaptor.firstValue.single().categoryId).isEqualTo(actionCategoryId)
        assertThat(movieCaptor.firstValue.single().categoryName).isEqualTo("Action")
    }

    @Test
    fun `getMovieDetails returns local data for stalker without full remote fetch`() = runTest {
        whenever(movieDao.getById(101L)).thenReturn(
            movieRecord(
                id = 101L,
                name = "Stored Movie",
                genre = "Action",
                categoryId = 42L,
                rating = 8.5f
            )
        )
        stubProvider(
            Provider(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "http://example.com",
                stalkerMacAddress = "00:11:22:33:44:55",
                status = ProviderStatus.ACTIVE
            )
        )

        val repository = createRepository()

        val result = repository.getMovieDetails(7L, 101L)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.name).isEqualTo("Stored Movie")
        verify(stalkerApiService, never()).authenticate(any())
    }

    @Test
    fun `searchMovies falls back to paged browse rows when fts query throws`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.search(eq(7L), any(), any())).thenReturn(
            flow { throw SQLiteException("malformed MATCH expression") }
        )
        whenever(movieDao.getSearchCandidatesByProviderAfter(eq(7L), any(), any())).thenReturn(
            listOf(com.streamvault.data.local.dao.MovieSearchCandidate(id = 101L, name = "Matrix Reloaded", genre = "Action"))
        )
        whenever(movieDao.getBrowseByIds(eq(7L), any())).thenReturn(
            listOf(
                movieEntity(
                    id = 101L,
                    name = "Matrix Reloaded",
                    genre = "Action",
                    categoryId = 42L,
                    rating = 8.0f
                )
            )
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.searchMovies(7L, "matrix").first()

        assertThat(result.map { it.name }).containsExactly("Matrix Reloaded")
    }

    @Test
    fun `search leaves out the categories a combined source hides for this provider`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.search(eq(7L), any(), any())).thenReturn(
            flowOf(listOf(
                movieEntity(id = 103L, name = "Matrix", genre = "Action", categoryId = 42L, rating = 9.0f),
                movieEntity(id = 104L, name = "Matrix Reloaded", genre = "Action", categoryId = 43L, rating = 8.0f)
            ))
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val result = createRepository().searchMoviesExcludingCombined(
            7L, "matrix", setOf(com.streamvault.domain.model.CombinedVodScope.categoryId(7L, 42L))
        ).first()

        assertThat(result.map { it.id }).containsExactly(104L)
    }

    @Test
    fun `movie searches match a name FTS cannot express as written`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.searchByName(eq(7L), anyOrNull(), eq("C+"), eq("C+%"), eq("%C+%"), any())).thenReturn(
            flowOf(listOf(movieEntity(id = 105L, name = "C+ Story", genre = "Action", categoryId = 42L, rating = 6.0f)))
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryDao.getByProvider(7L)).thenReturn(flowOf(emptyList()))
        val repository = createRepository()

        val searched = repository.searchMovies(7L, "C+").first()
        val browsed = repository.browseMovies(
            LibraryBrowseQuery(providerId = 7L, searchQuery = "C+", offset = 0, limit = 20)
        ).first()

        assertThat(searched.map { it.name }).containsExactly("C+ Story")
        assertThat(browsed.items.map { it.name }).containsExactly("C+ Story")
        verify(movieDao, never()).searchPage(eq(7L), any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `searchMovies returns empty without like fallback when fts has no rows`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.search(eq(7L), any(), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.searchMovies(7L, "matrix").first()

        assertThat(result).isEmpty()
        verify(movieDao, never()).searchFallback(eq(7L), any(), any())
    }

    @Test
    fun `searchMovies marks only global favorites, not custom-group-only rows`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.search(eq(7L), any(), any())).thenReturn(
            flowOf(listOf(
                movieEntity(id = 103L, name = "Matrix", genre = "Action", categoryId = 42L, rating = 9.0f),
                movieEntity(id = 104L, name = "Matrix Reloaded", genre = "Action", categoryId = 42L, rating = 8.0f)
            ))
        )
        val groupOnly = FavoriteEntity(providerId = 7L, contentId = 103L, contentType = ContentType.MOVIE, groupId = 9L)
        val global = FavoriteEntity(providerId = 7L, contentId = 104L, contentType = ContentType.MOVIE, groupId = null)
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(listOf(groupOnly, global)))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(listOf(global)))

        val result = createRepository().searchMovies(7L, "matrix").first()

        assertThat(result.first { it.id == 103L }.isFavorite).isFalse()
        assertThat(result.first { it.id == 104L }.isFavorite).isTrue()
    }

    @Test
    fun `searchMovies does not run like fallback when fts returns rows`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.search(eq(7L), any(), any())).thenReturn(
            flowOf(
                listOf(
                    movieEntity(
                        id = 103L,
                        name = "Matrix",
                        genre = "Action",
                        categoryId = 42L,
                        rating = 9.0f
                    )
                )
            )
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.searchMovies(7L, "matrix").first()

        assertThat(result.map { it.name }).containsExactly("Matrix")
        verify(movieDao, never()).searchFallback(eq(7L), any(), any())
    }

    @Test
    fun `getMoviesByCategory show all preserves raw movie variants`() = runTest {
        val hdVersion = movieEntity(
            id = 101L,
            name = "Arrival HD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016")
        val fhdVersion = movieEntity(
            id = 102L,
            name = "Arrival FHD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016")
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(2))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(listOf(hdVersion, fhdVersion)))

        val result = createRepository().getMoviesByCategory(7L, 42L).first()

        assertThat(result.map { it.id }).containsExactly(101L, 102L).inOrder()
        assertThat(result.all { it.variants.isEmpty() }).isTrue()
    }

    @Test
    fun `getMoviesByCategory smart groups same movie variants and prefers latest`() = runTest {
        val hdVersion = movieEntity(
            id = 101L,
            name = "Arrival HD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016", addedAt = 1_000L)
        val fhdVersion = movieEntity(
            id = 102L,
            name = "Arrival FHD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016", addedAt = 2_000L)
        val remake = movieEntity(
            id = 103L,
            name = "Arrival",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 6.5f
        ).copy(releaseDate = "2024-01-01", year = "2024", addedAt = 3_000L)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(3))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(listOf(remake, fhdVersion, hdVersion)))

        val result = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            variantPreferenceMode = VodVariantPreferenceMode.FORCE_LATEST
        ).getMoviesByCategory(7L, 42L).first()

        assertThat(result.map { it.id }).containsExactly(103L, 102L).inOrder()
        val groupedArrival = result.single { it.id == 102L }
        assertThat(groupedArrival.variants.map { it.rawMovieId }).containsExactly(102L, 101L).inOrder()
        assertThat(groupedArrival.selectedVariantId).isEqualTo(102L)
    }

    @Test
    fun `getMoviesByIds stays raw when vod grouping is enabled`() = runTest {
        val hdVersion = movieEntity(
            id = 101L,
            name = "Arrival HD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016")
        val fhdVersion = movieEntity(
            id = 102L,
            name = "Arrival FHD",
            genre = "Sci-Fi",
            categoryId = 42L,
            rating = 7.9f
        ).copy(releaseDate = "2016-11-11", year = "2016")
        whenever(movieDao.getByIds(listOf(101L, 102L))).thenReturn(flowOf(listOf(hdVersion, fhdVersion)))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))

        val result = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            variantPreferenceMode = VodVariantPreferenceMode.FORCE_LATEST
        ).getMoviesByIds(listOf(101L, 102L)).first()

        assertThat(result.map { it.id }).containsExactly(101L, 102L).inOrder()
        assertThat(result.all { it.variants.isEmpty() }).isTrue()
    }

    @Test
    fun `hidden level drops adult and locked movies from id lists and previews`() = runTest {
        val open = movieEntity(id = 101L, name = "Open", genre = "Drama", categoryId = 42L, rating = 7f)
        val adult = movieEntity(id = 102L, name = "Adult", genre = "Drama", categoryId = 42L, rating = 8f)
            .copy(isAdult = true)
        val locked = movieEntity(id = 103L, name = "Locked", genre = "Drama", categoryId = 42L, rating = 9f)
            .copy(isUserProtected = true)
        val rows = listOf(open, adult, locked)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(3))
        whenever(movieDao.getByIds(listOf(101L, 102L, 103L))).thenReturn(flowOf(rows))
        whenever(movieDao.getTopRatedPreviewUnprotected(7L, 10)).thenReturn(flowOf(rows.take(1)))
        val repository = createRepository()

        val byIds = repository.getMoviesByIds(listOf(101L, 102L, 103L)).first()
        val topRated = repository.getTopRatedPreview(7L, 10).first()

        assertThat(byIds.map { it.id }).containsExactly(101L)
        assertThat(topRated.map { it.id }).containsExactly(101L)
    }

    @Test
    fun `browseMovies search uses bounded page query`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.searchPage(eq(7L), any(), any(), any(), any(), any(), any())).thenReturn(
            listOf(
                movieEntity(id = 101L, name = "Matrix", genre = "Action", categoryId = 42L, rating = 9.0f),
                movieEntity(id = 102L, name = "Matrix Reloaded", genre = "Action", categoryId = 42L, rating = 7.5f)
            )
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val result = createRepository().browseMovies(
            LibraryBrowseQuery(
                providerId = 7L,
                searchQuery = "matrix",
                offset = 0,
                limit = 1
            )
        ).first()

        assertThat(result.totalCount).isEqualTo(2)
        assertThat(result.items.map { it.name }).containsExactly("Matrix")
        verify(movieDao, times(1)).searchPage(eq(7L), any(), any(), any(), any(), eq(2), eq(0))
        verify(movieDao, never()).search(eq(7L), any(), any())
        verify(movieDao, never()).searchFallback(eq(7L), any(), any())
    }

    @Test
    fun `browseMovies library order uses added at freshness instead of title order`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(movieDao.getCount(7L)).thenReturn(flowOf(2))
        whenever(movieDao.getFreshCursorPage(7L, 40)).thenReturn(
            listOf(
                MovieBrowseEntity(id = 2L, streamId = 102L, name = "Zulu Movie", providerId = 7L, addedAt = 20_000L),
                MovieBrowseEntity(id = 1L, streamId = 101L, name = "Alpha Movie", providerId = 7L, addedAt = 10_000L)
            )
        )
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.browseMovies(
            LibraryBrowseQuery(
                providerId = 7L,
                sortBy = LibrarySortBy.LIBRARY,
                offset = 0,
                limit = 20
            )
        ).first()

        assertThat(result.totalCount).isEqualTo(2)
        assertThat(result.items.map { it.name }).containsExactly("Zulu Movie", "Alpha Movie").inOrder()
        verify(movieDao).getFreshCursorPage(7L, 40)
        verify(movieDao, never()).getByProviderCursorPage(any(), any())
    }

    @Test
    fun `browseMovies groups duplicates before paging`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCount(7L)).thenReturn(flowOf(2))
        val versions = listOf(
            movieEntity(id = 101L, name = "Arrival HD", genre = "Sci-Fi", categoryId = 42L, rating = 7.9f)
                .copy(year = "2016", releaseDate = "2016-11-11", addedAt = 20L),
            movieEntity(id = 102L, name = "Arrival 4K", genre = "Sci-Fi", categoryId = 42L, rating = 7.9f)
                .copy(year = "2016", releaseDate = "2016-11-11", addedAt = 10L)
        )
        whenever(movieDao.getGroupingRows(7L, null, false, "LIBRARY")).thenReturn(
            versions.map { VodGroupingRow(it.id, it.name, it.categoryId, it.tmdbId, it.releaseDate, it.year, it.durationSeconds, null) }
        )
        whenever(movieDao.getByIds(listOf(101L, 102L))).thenReturn(flowOf(versions))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE)).thenReturn(flowOf(emptySet()))
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))

        val result = createRepository(
            duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
            variantPreferenceMode = VodVariantPreferenceMode.BEST_QUALITY
        ).browseMovies(
            LibraryBrowseQuery(
                providerId = 7L,
                sortBy = LibrarySortBy.LIBRARY,
                offset = 0,
                limit = 20
            )
        ).first()

        assertThat(result.totalCount).isEqualTo(1)
        assertThat(result.items).hasSize(1)
        assertThat(result.items.single().selectedVariantId).isEqualTo(102L)
        verify(movieDao, never()).getFreshCursorPage(7L, 40)
        verify(movieDao, never()).getByProviderPage(any(), any(), any())
    }

    @Test
    fun `movie stream info carries the resolved sidecar subtitles`() = runTest {
        val subtitle = SidecarSubtitle(
                url = "https://media.test/Videos/a/a/Subtitles/0/Stream.srt",
                mimeType = "application/x-subrip",
                language = "ara"
            )
        whenever(
            xtreamStreamUrlResolver.resolveAndCommitMetadata(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), any())
        ).thenReturn(ResolvedStreamUrl(url = "https://media.test/Videos/a/stream?static=true", sidecarSubtitles = listOf(subtitle)))
        val movie = movieRecord(id = 10L, name = "Film", genre = "Drama", categoryId = 3L, rating = 7f).toDomain()

        val result = createRepository().getStreamInfo(movie)

        assertThat((result as Result.Success).data.sidecarSubtitles).containsExactly(subtitle)
    }

    // ── Movies switched off for the provider: stored data only, no network ──

    private fun moviesOffStalker() =
        stalkerProvider().copy(disabledContentSections = setOf(com.streamvault.domain.model.ProviderContentSection.MOVIES))

    @Test
    fun `movies off requestCategoryHydration makes no request and succeeds`() = runTest {
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(moviesOffStalker())

        val result = createRepository().requestCategoryHydration(7L, 42L, VodCategoryHydrationRequest.NEXT_PAGE)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), any())
        verify(syncManager, never()).prioritizeStalkerIndexCategory(any(), any(), any())
        verify(syncManager, never()).hydrateSplitVodCategory(any(), any(), any(), any())
    }

    @Test
    fun `movies off getMoviesByCategory returns stored rows without hydrating`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategory(7L, 42L)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(moviesOffStalker())

        val result = createRepository().getMoviesByCategory(7L, 42L).first()

        assertThat(result).isEmpty()
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), any())
        verify(syncManager, never()).prioritizeStalkerIndexCategory(any(), any(), any())
    }

    @Test
    fun `movies off preview rows show stored previews and trigger no hydration`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        whenever(movieDao.getByCategoryPreview(7L, 42L, 18)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(categoryDao.getByProviderAndType(7L, ContentType.MOVIE.name)).thenReturn(
            flowOf(listOf(com.streamvault.data.local.entity.CategoryEntity(providerId = 7L, categoryId = 42L, name = "Action", type = ContentType.MOVIE)))
        )
        stubProvider(moviesOffStalker())

        val result = createRepository().getCategoryPreviewRows(7L, listOf(42L), 18).first()

        assertThat(result[42L]).isEmpty()
        verify(stalkerApiService, org.mockito.Mockito.after(300).never()).getVodStreamsPage(any(), any(), anyOrNull(), any())
    }

    @Test
    fun `movies off browseMovies reads stored rows and requests no hydration or priority`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(movieDao.searchPage(eq(7L), any(), any(), any(), any(), any(), any())).thenReturn(emptyList())
        whenever(favoriteDao.getAllByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.MOVIE.name)).thenReturn(flowOf(emptyList()))
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        stubProvider(moviesOffStalker())

        val result = createRepository().browseMovies(
            LibraryBrowseQuery(providerId = 7L, categoryId = 42L, searchQuery = "matrix", offset = 0, limit = 10)
        ).first()

        assertThat(result.items).isEmpty()
        verify(syncManager, never()).prioritizeStalkerIndexCategory(any(), any(), any())
        verify(syncManager, never()).prioritizeXtreamIndexCategory(any(), any(), any())
        verify(stalkerApiService, never()).getVodStreamsPage(any(), any(), anyOrNull(), any())
    }

    @Test
    fun `movies off getMovieDetails returns the stored movie without a detail fetch`() = runTest {
        whenever(movieDao.getById(99L)).thenReturn(
            movieRecord(id = 99L, name = "Stored Movie", genre = "Drama", categoryId = 42L, rating = 7.1f)
        )
        stubProvider(
            Provider(
                id = 7L, name = "Xtream", type = ProviderType.XTREAM_CODES, serverUrl = "http://example.com",
                username = "user", password = "pass", status = ProviderStatus.ACTIVE,
                disabledContentSections = setOf(com.streamvault.domain.model.ProviderContentSection.MOVIES)
            )
        )

        val result = createRepository().getMovieDetails(7L, 99L)

        assertThat(result.getOrNull()?.name).isEqualTo("Stored Movie")
        verify(xtreamApiService, never()).getVodInfo(any(), any())
        verify(providerCapabilityResolver, never()).resolve(any())
    }

    @Test
    fun `live off does not gate on-demand movie hydration`() = runTest {
        // Turning Live off must not gate on-demand movie hydration.
        whenever(movieCategoryHydrationDao.get(7L, 42L)).thenReturn(null)
        whenever(movieDao.getCountByCategory(7L, 42L)).thenReturn(flowOf(0))
        stubProvider(stalkerProvider().copy(disabledContentSections = setOf(com.streamvault.domain.model.ProviderContentSection.LIVE)))
        whenever(stalkerApiService.authenticate(any())).thenReturn(stalkerSessionResult())
        whenever(stalkerApiService.getVodCategories(any(), any())).thenReturn(
            Result.success(listOf(StalkerCategoryRecord(id = "42", name = "Action")))
        )
        whenever(stalkerApiService.getVodStreamsPage(any(), any(), anyOrNull(), eq(1))).thenReturn(
            Result.success(stalkerMoviePage(page = 1, itemCount = 14, totalPages = 3))
        )

        createRepository().requestCategoryHydration(7L, 42L, VodCategoryHydrationRequest.OPEN)

        verify(stalkerApiService).getVodStreamsPage(any(), any(), anyOrNull(), eq(1))
        verify(syncManager).prioritizeStalkerIndexCategory(7L, ContentType.MOVIE, 42L)
    }

    private fun createRepository(
        duplicateHandlingMode: VodDuplicateHandlingMode = VodDuplicateHandlingMode.SHOW_ALL,
        variantPreferenceMode: VodVariantPreferenceMode = VodVariantPreferenceMode.BALANCED,
        preferredVariants: Map<String, Long> = emptyMap(),
        variantObservations: Map<Long, VodVariantObservation> = emptyMap()
    ): MovieRepositoryImpl {
        whenever(preferencesRepository.vodDuplicateHandlingMode).thenReturn(flowOf(duplicateHandlingMode))
        whenever(preferencesRepository.vodVariantPreferenceMode).thenReturn(flowOf(variantPreferenceMode))
        whenever(preferencesRepository.vodVariantSelections).thenReturn(flowOf(preferredVariants))
        whenever(preferencesRepository.vodVariantObservations).thenReturn(flowOf(variantObservations))
        whenever(preferencesRepository.preferredAudioLanguage).thenReturn(flowOf(null))
        return MovieRepositoryImpl(
            movieDao = movieDao,
            categoryDao = categoryDao,
            providerDao = providerDao,
            preferencesRepository = preferencesRepository,
            favoriteDao = favoriteDao,
            playbackHistoryDao = playbackHistoryDao,
            playbackHistoryRepository = playbackHistoryRepository,
            xtreamStreamUrlResolver = xtreamStreamUrlResolver,
            movieCategoryHydrationDao = movieCategoryHydrationDao,
            syncMetadataRepository = syncMetadataRepository,
            xtreamContentIndexDao = xtreamContentIndexDao,
            xtreamIndexJobDao = xtreamIndexJobDao,
            syncManager = syncManager,
            transactionRunner = transactionRunner,
            stalkerRequestCoordinator = com.streamvault.data.remote.stalker.StalkerRequestCoordinator(),
            providerCapabilityResolver = providerCapabilityResolver,
            typedProviderClientFactory = typedProviderClientFactory,
            vodGroupIndex = VodGroupIndex.Unavailable,
            foldedSearch = foldedSearchStillFilling()
        )
    }

    private suspend fun stubProvider(provider: Provider) {
        stalkerApiService.delegateSortedPagingToBasicStubs()
        whenever(providerDao.getById(provider.id)).thenReturn(provider.toEntity())
        val snapshot = provider.toProviderSnapshot()
        whenever(providerCapabilityResolver.snapshot(provider.id)).thenReturn(snapshot)
        if (provider.type == ProviderType.STALKER_PORTAL) {
            whenever(typedProviderClientFactory.stalker(snapshot)).thenReturn(
                CapabilityResolution.Available(
                    StalkerProvider(
                        providerId = provider.id,
                        api = stalkerApiService,
                        portalUrl = provider.serverUrl,
                        macAddress = provider.stalkerMacAddress,
                        deviceProfile = provider.stalkerDeviceProfile,
                        timezone = provider.stalkerDeviceTimezone,
                        locale = provider.stalkerDeviceLocale,
                        identityResolver = stalkerRemoteIdentityResolver,
                        portalStateStore = mock()
                    )
                )
            )
        }
    }

    private fun stalkerProvider() = Provider(
        id = 7L,
        name = "Stalker",
        type = ProviderType.STALKER_PORTAL,
        serverUrl = "http://example.com",
        stalkerMacAddress = "00:11:22:33:44:55",
        status = ProviderStatus.ACTIVE
    )

    private fun stalkerSessionResult(): Result<Pair<StalkerSession, StalkerProviderProfile>> =
        Result.success(
            StalkerSession(
                loadUrl = "http://example.com/stalker_portal/server/load.php",
                portalReferer = "http://example.com/stalker_portal/c/",
                token = "token"
            ) to StalkerProviderProfile(accountName = "Stalker")
        )

    private fun stalkerMoviePage(page: Int, itemCount: Int, totalPages: Int = 10): StalkerPagedItems =
        StalkerPagedItems(
            items = (1..itemCount).map { index ->
                StalkerItemRecord(
                    id = "${page}00$index",
                    name = "Movie $page-$index",
                    categoryId = "42",
                    cmd = "ffmpeg http://example.com/movie-$page-$index.mp4",
                    containerExtension = "mp4"
                )
            },
            page = page,
            totalPages = totalPages,
            pageSize = itemCount
        )

    private fun movieEntity(
        id: Long,
        name: String,
        genre: String,
        categoryId: Long,
        rating: Float
    ) = MovieBrowseEntity(
        id = id,
        streamId = id,
        name = name,
        genre = genre,
        categoryId = categoryId,
        providerId = 7L,
        rating = rating,
        streamUrl = "https://example.com/$id.m3u8"
    )

    private fun movieRecord(
        id: Long,
        name: String,
        genre: String,
        categoryId: Long,
        rating: Float
    ) = MovieEntity(
        id = id,
        streamId = id,
        name = name,
        genre = genre,
        categoryId = categoryId,
        providerId = 7L,
        rating = rating,
        streamUrl = "https://example.com/$id.m3u8"
    )
}
