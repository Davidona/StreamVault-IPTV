package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.ExternalItemLink
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.NavigationCommand
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.any
import com.streamvault.app.tv.TvSurfaceParentalGate
import org.mockito.kotlin.whenever
import org.mockito.kotlin.doSuspendableAnswer

class AppNavigationCoordinatorTest {
    @Test
    fun stalledItemLookupTimesOutAndAllowsLaterRequests() = runTest {
        Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val link = ExternalItemLink(ExternalItemType.MOVIE, 42, 7, ExternalItemAction.RESUME)
        val resolver = mock<ExternalItemNavigationResolver>()
        whenever(resolver.resolve(link)).doSuspendableAnswer { CompletableDeferred<NavigationCommand>().await() }
        var nextId = 10L
        val coordinator = coordinator(NavigationCommandIdSource { nextId++ }, externalItemResolver = resolver)
        coordinator.submitExternalRequest(ExternalNavigationRequest.Item(link))
        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))
        advanceTimeBy(15_001)
        runCurrent()
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Home)
        coordinator.acknowledge(10)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
    }

    @Test
    fun externalItemResolutionKeepsLaterRequestsInOrderAndSuppressesStartupAutoplay() = runTest {
        val link = ExternalItemLink(ExternalItemType.MOVIE, 42, 7, ExternalItemAction.RESUME)
        val resolved = CompletableDeferred<NavigationCommand>()
        val resolver = mock<ExternalItemNavigationResolver>()
        whenever(resolver.resolve(link)).doSuspendableAnswer { resolved.await() }
        var nextId = 10L
        val coordinator = coordinator(NavigationCommandIdSource { nextId++ },
            AppLandingDestination.FIRST_FAVORITE_LIVE, externalItemResolver = resolver)
        coordinator.submitExternalRequest(ExternalNavigationRequest.Item(link))
        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))
        coordinator.requestStartupNavigation(AppDestination.Welcome)
        assertThat(coordinator.pendingCommand.value).isNull()
        resolved.complete(NavigationCommand.Navigate(AppDestination.MovieDetail(42)))
        runCurrent()
        assertThat(coordinator.pendingCommand.value?.command).isEqualTo(coldStartHomeCommand)
        coordinator.acknowledge(10)
        assertThat(coordinator.pendingCommand.value?.command)
            .isEqualTo(NavigationCommand.Navigate(AppDestination.MovieDetail(42)))
        coordinator.acknowledge(11)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
        coordinator.acknowledge(12)
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        assertThat(coordinator.pendingCommand.value).isNull()
    }

    @Test
    fun failingItemResolutionReturnsHomeAndDoesNotBlockSubsequentRequests() = runTest {
        val link = ExternalItemLink(ExternalItemType.MOVIE, 42, 7, ExternalItemAction.RESUME)
        val resolver = mock<ExternalItemNavigationResolver>()
        whenever(resolver.resolve(link)).thenThrow(IllegalStateException("catalogue unavailable"))
        var nextId = 10L
        val coordinator = coordinator(NavigationCommandIdSource { nextId++ }, externalItemResolver = resolver)
        coordinator.submitExternalRequest(ExternalNavigationRequest.Item(link))
        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Home)
        coordinator.acknowledge(10)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun commandIsClearedOnlyAfterMatchingAcknowledgement() = runTest {
        val ids = sequenceOf(10L, 11L).iterator()
        val coordinator = coordinator(NavigationCommandIdSource { ids.next() })
        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))

        val pending = coordinator.pendingCommand.value
        assertThat(pending?.id).isEqualTo(10L)
        coordinator.acknowledge(11L)
        assertThat(coordinator.pendingCommand.value).isEqualTo(pending)
        coordinator.acknowledge(10L)
        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
        coordinator.acknowledge(11L)
        assertThat(coordinator.pendingCommand.value).isNull()
    }

    @Test
    fun queuedCommandsArePublishedInSubmissionOrder() = runTest {
        val ids = sequenceOf(10L, 11L, 12L).iterator()
        val coordinator = coordinator(NavigationCommandIdSource { ids.next() })
        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))
        coordinator.submitExternalRequest(ExternalNavigationRequest.Destination(AppDestination.Home))

        assertThat(coordinator.pendingCommand.value?.command).isEqualTo(coldStartHomeCommand)
        coordinator.acknowledge(10L)
        val first = coordinator.pendingCommand.value
        assertThat(first?.id).isEqualTo(11L)
        assertThat((first?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
        coordinator.acknowledge(11L)
        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(12L)
        assertThat(coordinator.pendingCommand.value?.command)
            .isEqualTo(
                ExternalNavigationRequest.Destination(AppDestination.Home).toNavigationCommand()
            )
    }

    @Test
    fun coldStartExternalRequestReplacesWelcomeWithHomeOnlyOnce() = runTest {
        var nextId = 10L
        val coordinator = coordinator(NavigationCommandIdSource { nextId++ })
        coordinator.submitExternalRequest(
            ExternalNavigationRequest.Destination(AppDestination.MovieDetail(42))
        )
        coordinator.requestStartupNavigation(AppDestination.Welcome)

        assertThat(coordinator.pendingCommand.value?.command).isEqualTo(coldStartHomeCommand)
        coordinator.acknowledge(10L)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.MovieDetail(42))
        coordinator.acknowledge(11L)

        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))
        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(12L)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
    }

    @Test
    fun externalRequestAfterStartupNavigationDoesNotInsertHome() = runTest {
        var nextId = 10L
        val coordinator = coordinator(NavigationCommandIdSource { nextId++ })
        runCurrent()
        coordinator.requestStartupNavigation(AppDestination.Welcome)
        coordinator.acknowledge(10L)

        coordinator.submitExternalRequest(ExternalNavigationRequest.Search("news"))

        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
        assertThat((coordinator.pendingCommand.value?.command as NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Search("news"))
    }

    @Test
    fun repeatedStartupRequestsSubmitOnlyOneCommandAndOpenPlayerAfterLiveResumes() = runTest {
        val ids = sequenceOf(10L, 11L, 12L).iterator()
        val coordinator = coordinator(
            NavigationCommandIdSource { ids.next() },
            AppLandingDestination.FIRST_FAVORITE_LIVE
        )
        coordinator.requestStartupNavigation(AppDestination.Welcome)
        coordinator.requestStartupNavigation(AppDestination.Welcome)

        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(10L)
        coordinator.acknowledge(10L)
        coordinator.onDestinationResumed(AppDestination.Home)
        assertThat(coordinator.pendingCommand.value).isNull()
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
    }

    @Test
    fun nothingToPlayAtStartNeverOpensThePlayerLater() = runTest {
        val ids = sequenceOf(10L, 11L).iterator()
        val activeLiveSource = kotlinx.coroutines.flow.MutableStateFlow<ActiveLiveSource?>(null)
        val activeProvider = kotlinx.coroutines.flow.MutableStateFlow<LegacyProvider?>(null)
        val coordinator = coordinator(
            ids = NavigationCommandIdSource { ids.next() },
            startupLanding = AppLandingDestination.FIRST_FAVORITE_LIVE,
            activeLiveSource = activeLiveSource,
            activeProvider = activeProvider
        )
        runCurrent()
        coordinator.requestStartupNavigation(AppDestination.Welcome)
        coordinator.acknowledge(10L)
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        assertThat(coordinator.pendingCommand.value).isNull()

        activeLiveSource.value = ActiveLiveSource.ProviderSource(7L)
        activeProvider.value = LegacyProvider(7L, "TV", ProviderType.XTREAM_CODES, "https://provider.example")
        runCurrent()

        assertThat(coordinator.pendingCommand.value).isNull()
    }

    @Test
    fun liveLandingResumedBeforeStartupAcknowledgementStillOpensPlayer() = runTest {
        val ids = sequenceOf(10L, 11L).iterator()
        val coordinator = coordinator(
            ids = NavigationCommandIdSource { ids.next() },
            startupLanding = AppLandingDestination.FIRST_FAVORITE_LIVE
        )
        runCurrent()

        coordinator.requestStartupNavigation(AppDestination.Welcome)
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        coordinator.acknowledge(10L)

        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
        assertThat(coordinator.pendingCommand.value?.command)
            .isInstanceOf(com.streamvault.core.navigation.NavigationCommand.OpenPlayer::class.java)
    }

    @Test
    fun liveLandingBecomesNavigableBeforeOptionalPlayerLookupCompletes() = runTest {
        val activeLiveSource = CompletableDeferred<ActiveLiveSource?>()
        val coordinator = coordinator(
            ids = NavigationCommandIdSource { 10L },
            startupLanding = AppLandingDestination.FIRST_FAVORITE_LIVE,
            activeLiveSource = kotlinx.coroutines.flow.flow {
                emit(activeLiveSource.await())
            }
        )

        runCurrent()

        assertThat(coordinator.state.value.startupTarget?.destination)
            .isEqualTo(AppDestination.LiveTv())
        activeLiveSource.complete(null)
    }

    @Test
    fun deferredPlayerLookupCompletesAfterLiveResumesAndOpensPlayer() = runTest {
        val ids = sequenceOf(10L, 11L).iterator()
        val activeLiveSource = CompletableDeferred<ActiveLiveSource?>()
        val coordinator = coordinator(
            ids = NavigationCommandIdSource { ids.next() },
            startupLanding = AppLandingDestination.FIRST_FAVORITE_LIVE,
            activeLiveSource = kotlinx.coroutines.flow.flow {
                emit(activeLiveSource.await())
            }
        )
        runCurrent()

        coordinator.requestStartupNavigation(AppDestination.Welcome)
        coordinator.acknowledge(10L)
        coordinator.onDestinationResumed(AppDestination.LiveTv())
        assertThat(coordinator.pendingCommand.value).isNull()

        activeLiveSource.complete(ActiveLiveSource.ProviderSource(7L))
        runCurrent()

        assertThat(coordinator.pendingCommand.value?.id).isEqualTo(11L)
        assertThat(coordinator.pendingCommand.value?.command)
            .isInstanceOf(com.streamvault.core.navigation.NavigationCommand.OpenPlayer::class.java)
    }

    @Test
    fun unifiedCatalogNavigationRewritesMoviesRequestToVod() = runTest {
        val coordinator = coordinator(
            ids = NavigationCommandIdSource { 10L },
            activeProvider = kotlinx.coroutines.flow.flowOf(
                LegacyProvider(
                    id = 7L,
                    name = "Provider",
                    type = ProviderType.M3U,
                    serverUrl = "https://example.com",
                    catalogLayout = CatalogLayout.UNIFIED_VOD
                )
            )
        )
        runCurrent()

        coordinator.requestTopLevelNavigation(AppDestination.Movies)

        val command = coordinator.pendingCommand.value?.command
        assertThat(command).isInstanceOf(com.streamvault.core.navigation.NavigationCommand.Navigate::class.java)
        assertThat((command as com.streamvault.core.navigation.NavigationCommand.Navigate).destination)
            .isEqualTo(AppDestination.Vod)
    }

    @Test
    fun topLevelNavigationPopsUpToRootInsteadOfWelcome() = runTest {
        val coordinator = coordinator(ids = NavigationCommandIdSource { 11L })
        runCurrent()

        coordinator.requestTopLevelNavigation(AppDestination.Series)

        val command = coordinator.pendingCommand.value?.command
            as com.streamvault.core.navigation.NavigationCommand.Navigate
        assertThat(command.options.popUpToRoot).isTrue()
        assertThat(command.options.popUpTo).isNull()
        assertThat(command.options.saveState).isTrue()
        assertThat(command.options.restoreState).isTrue()
    }

    private val coldStartHomeCommand = NavigationCommand.Navigate(
        AppDestination.Home,
        com.streamvault.core.navigation.NavigationOptions(
            launchSingleTop = true,
            popUpTo = AppDestination.Welcome,
            inclusive = true,
            onlyFromPopUpTo = true
        )
    )

    private fun coordinator(
        ids: NavigationCommandIdSource,
        startupLanding: AppLandingDestination = AppLandingDestination.HOME,
        activeLiveSource: kotlinx.coroutines.flow.Flow<ActiveLiveSource?> =
            flowOf(ActiveLiveSource.ProviderSource(7L)),
        activeProvider: kotlinx.coroutines.flow.Flow<LegacyProvider?> =
            flowOf(null),
        externalItemResolver: ExternalItemNavigationResolver = mock()
    ): AppNavigationCoordinator {
        val preferencesRepository = mock<PreferencesRepository>()
        whenever(preferencesRepository.appLandingDestination)
            .thenReturn(flowOf(startupLanding))
        whenever(preferencesRepository.appTopLevelDestinations)
            .thenReturn(flowOf(AppTopLevelDestination.defaultOrder))
        whenever(preferencesRepository.showFavoritesCategory).thenReturn(flowOf(true))
        whenever(preferencesRepository.getLastSplitCatalogType(7L)).thenReturn(flowOf(ContentType.MOVIE))
        val providerRepository = mock<ProviderRepository>()
        whenever(providerRepository.getActiveProvider()).thenReturn(activeProvider)
        whenever(providerRepository.getProviders()).thenReturn(flowOf(emptyList()))
        val combinedM3uRepository = mock<CombinedM3uRepository>()
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            activeLiveSource
        )
        val favoriteRepository = mock<FavoriteRepository>()
        whenever(favoriteRepository.getFavorites(7L, ContentType.LIVE)).thenReturn(
            flowOf(listOf(Favorite(providerId = 7L, contentId = 42L, contentType = ContentType.LIVE)))
        )
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(emptySet()))
        val channelRepository = mock<ChannelRepository>()
        runBlocking {
            whenever(channelRepository.getChannel(42L)).thenReturn(
                Channel(
                    id = 42L,
                    name = "News",
                    streamUrl = "https://example.com/live.m3u8",
                    providerId = 7L
                )
            )
        }
        val startupResolver = StartupNavigationResolver(
            preferencesRepository = preferencesRepository,
            combinedM3uRepository = combinedM3uRepository,
            favoriteRepository = favoriteRepository,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            channelRepository = channelRepository,
            providerRepository = providerRepository,
            parentalGate = mock<TvSurfaceParentalGate> { onBlocking { allowsChannel(any()) } doReturn true }
        )
        return AppNavigationCoordinator(
            commandIds = ids,
            startupResolver = startupResolver,
            preferencesRepository = preferencesRepository,
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            externalItemResolver = dagger.Lazy { externalItemResolver }
        )
    }
}
