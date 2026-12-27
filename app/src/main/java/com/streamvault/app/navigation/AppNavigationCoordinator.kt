package com.streamvault.app.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.NavigationCommand
import com.streamvault.core.navigation.NavigationOptions
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.VodSectionSource
import com.streamvault.domain.usecase.ObserveVodSectionSource
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.contentPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.Lazy
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

data class PendingNavigationCommand(
    val id: Long,
    val command: NavigationCommand
)

@HiltViewModel
class AppNavigationCoordinator @Inject constructor(
    private val commandIds: NavigationCommandIdSource,
    private val startupResolver: StartupNavigationResolver,
    private val preferencesRepository: PreferencesRepository,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val externalItemResolver: Lazy<ExternalItemNavigationResolver>
) : ViewModel() {
    private val observeVodSectionSource = ObserveVodSectionSource(providerRepository, combinedM3uRepository)
    private val commandQueue = ArrayDeque<PendingNavigationCommand>()
    private val _pendingCommand = MutableStateFlow<PendingNavigationCommand?>(null)
    val pendingCommand: StateFlow<PendingNavigationCommand?> = _pendingCommand.asStateFlow()
    private val foreignProviderNoticeChannel = Channel<ForeignProviderNotice>(Channel.BUFFERED)
    /** One-off notices for external links that target a provider other than the active one (delivered once, even on cold start). */
    val foreignProviderNotices: Flow<ForeignProviderNotice> = foreignProviderNoticeChannel.receiveAsFlow()
    private val _state = MutableStateFlow(AppNavigationState())
    val state: StateFlow<AppNavigationState> = _state.asStateFlow()

    private var activeProviderId: Long? = null
    private var startupNavigationRequested = false
    private var externalNavigationRequested = false
    private var coldStartExternalHandled = false
    private val externalRequests = Channel<ExternalNavigationRequest>(Channel.UNLIMITED)
    private var startupNavigationAcknowledged = false
    private var startupNavigationCommandId: Long? = null
    private var startupPlayerRequest: PlayerNavigationRequest? = null
    private var startupPlayerEnqueued = false
    // Whether the lookup for the latest startup inputs has finished.
    private var startupPlayerResolved = false
    // The first lookup answered after startup was requested is final, also when it found nothing to play.
    private var startupPlayerDecided = false
    private var startupLiveDestinationResumed = false
    private var resolvedStartupKey: StartupResolutionKey? = null
    private var startupResolutionKey: StartupResolutionKey? = null

    init {
        viewModelScope.launch {
            for (request in externalRequests) {
                val command = try {
                    if (request is ExternalNavigationRequest.Item) withTimeout(15_000) {
                        val resolver = externalItemResolver.get()
                        val resolved = resolver.resolve(request.link)
                        // Never let the notice lookup turn a resolved command into a Home fallback.
                        try {
                            resolver.foreignProviderNotice(request.link)
                                ?.let { foreignProviderNoticeChannel.trySend(it) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                        }
                        resolved
                    }
                    else requireNotNull(request.toNavigationCommand())
                } catch (_: TimeoutCancellationException) {
                    NavigationCommand.Navigate(AppDestination.Home, NavigationOptions(launchSingleTop = true))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    NavigationCommand.Navigate(AppDestination.Home, NavigationOptions(launchSingleTop = true))
                }
                submitExternalCommand(command)
            }
        }
        observeStartupState()
        observeCatalogState()
    }

    private fun observeStartupState() {
        viewModelScope.launch {
            combine(
                preferencesRepository.appLandingDestination,
                preferencesRepository.appTopLevelDestinations,
                activeProviderWithHiddenTabs()
            ) { preferredLanding, topLevelDestinations, (provider, hidden) ->
                StartupInputs(
                    preferredLanding = preferredLanding,
                    topLevelDestinations = topLevelDestinations,
                    providerId = provider?.id,
                    catalogLayout = provider?.catalogLayout,
                    hiddenDestinations = hidden
                )
            }
                .distinctUntilChanged()
                .collectLatest { inputs ->
                    activeProviderId = inputs.providerId
                    // A tab the provider has no content for is not a landing choice: the next available one is used.
                    val landingDestination = AppTopLevelDestination.resolveLandingDestination(
                        preferred = inputs.preferredLanding,
                        destinations = inputs.topLevelDestinations - inputs.hiddenDestinations
                    )
                    val resolutionKey = StartupResolutionKey(landingDestination)
                    val landingRoute = startupResolver.destinationFor(landingDestination)
                    if (!startupNavigationRequested) {
                        resolvedStartupKey = resolutionKey
                    }
                    _state.update {
                        if (!startupNavigationRequested) {
                            it.copy(
                                startupTarget = StartupNavigationTarget(landingRoute),
                                topLevelDestinations = inputs.topLevelDestinations,
                                catalogLayout = inputs.catalogLayout,
                                hiddenTopLevelDestinations = inputs.hiddenDestinations
                            )
                        } else {
                            it.copy(
                                topLevelDestinations = inputs.topLevelDestinations,
                                catalogLayout = inputs.catalogLayout,
                                hiddenTopLevelDestinations = inputs.hiddenDestinations
                            )
                        }
                    }
                    startupPlayerResolved = false
                    val playerRequest = startupResolver.resolvePlayerRequest(landingDestination)
                    startupPlayerResolved = true
                    if (startupPlayerDecided) return@collectLatest
                    startupPlayerDecided = startupNavigationRequested
                    if (!startupNavigationRequested || startupResolutionKey == resolutionKey) {
                        startupPlayerRequest = playerRequest
                        _state.update {
                            it.copy(
                                startupTarget = it.startupTarget?.copy(playerRequest = playerRequest)
                                    ?: StartupNavigationTarget(landingRoute, playerRequest)
                            )
                        }
                        enqueueStartupPlayerIfReady()
                    }
                }
        }
    }

    /**
     * The active provider and the tabs the content switches hide. The Live TV source is read only when some
     * provider has a section off (a combined M3U profile then decides the tabs), so startup never waits on it.
     */
    private fun activeProviderWithHiddenTabs(): Flow<Pair<LegacyProvider?, Set<AppTopLevelDestination>>> =
        providerRepository.getActiveProvider().flatMapLatest { provider ->
            providerRepository.getProviders().flatMapLatest { providers ->
                val policy = provider?.contentPolicy()
                if ((providers + listOfNotNull(provider)).none { it.contentPolicy().hasSectionOff() }) {
                    flowOf(provider to hiddenTopLevelDestinations(policy, combinedLiveSource = false))
                } else {
                    combine(
                        combinedM3uRepository.getActiveLiveSource(),
                        observeVodSectionSource(ContentType.MOVIE),
                        observeVodSectionSource(ContentType.SERIES)
                    ) { liveSource, movies, series ->
                        fun policiesOf(source: VodSectionSource?): List<ProviderContentPolicy> {
                            val ids = source?.members?.map { it.providerId }.orEmpty()
                            return providers.filter { it.id in ids }.map { it.contentPolicy() }
                                .ifEmpty { listOfNotNull(policy) }
                        }
                        provider to hiddenTopLevelDestinations(
                            policy,
                            combinedLiveSource = liveSource is ActiveLiveSource.CombinedM3uSource,
                            movieSources = policiesOf(movies),
                            seriesSources = policiesOf(series)
                        )
                    }
                }
            }
        }

    private fun ProviderContentPolicy.hasSectionOff(): Boolean =
        sectionsSwitchable && !(liveEnabled && guideEnabled && moviesEnabled &&
            isEnabled(ProviderContentSection.SERIES))

    private fun observeCatalogState() {
        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .flatMapLatest { provider ->
                    if (provider == null) {
                        flowOf(CatalogState(null, null, ContentType.MOVIE, ready = false))
                    } else {
                        preferencesRepository.getLastSplitCatalogType(provider.id).map { lastSplitType ->
                            CatalogState(
                                providerId = provider.id,
                                layout = provider.catalogLayout,
                                lastSplitType = lastSplitType,
                                ready = true
                            )
                        }
                    }
                }
                .collectLatest { catalogState ->
                    activeProviderId = catalogState.providerId
                    _state.update {
                        it.copy(
                            catalogLayout = catalogState.layout,
                            lastSplitCatalogType = catalogState.lastSplitType,
                            splitPreferenceReady = catalogState.ready
                        )
                    }
                }
        }
    }

    fun submitExternalRequest(request: ExternalNavigationRequest) {
        externalNavigationRequested = true
        externalRequests.trySend(request)
    }

    fun submit(command: NavigationCommand) {
        enqueue(command)
    }

    /**
     * On a cold start the external request arrives while Welcome is still the root and the
     * startup navigation (which pops Welcome) is suppressed. Replace Welcome with Home first so
     * Back from the external target returns to Home instead of a Welcome screen that can no
     * longer navigate away. Without a startup request the app can also be past Welcome already
     * (first-run setup, restore after process death); then no Home is added.
     */
    private fun submitExternalCommand(command: NavigationCommand) {
        if (!startupNavigationRequested && !coldStartExternalHandled) {
            coldStartExternalHandled = true
            val opensHome = command is NavigationCommand.Navigate && command.destination == AppDestination.Home
            enqueue(
                NavigationCommand.Navigate(
                    destination = AppDestination.Home,
                    options = NavigationOptions(
                        launchSingleTop = true,
                        popUpTo = AppDestination.Welcome,
                        inclusive = true,
                        // A request for Home itself still has to get there.
                        onlyFromPopUpTo = !opensHome
                    )
                )
            )
            if (opensHome) return
        }
        submit(command)
    }

    fun requestStartupNavigation(popUpTo: AppDestination) {
        if (startupNavigationRequested || externalNavigationRequested) return
        val target = state.value.startupTarget ?: return
        startupNavigationRequested = true
        startupResolutionKey = resolvedStartupKey
        startupPlayerRequest = target.playerRequest
        startupPlayerDecided = startupPlayerResolved
        startupLiveDestinationResumed = false
        startupNavigationCommandId = enqueue(
            NavigationCommand.Navigate(
                destination = target.destination,
                options = NavigationOptions(popUpTo = popUpTo, inclusive = true)
            )
        ).id
    }

    fun onDestinationResumed(destination: AppDestination) {
        if (destination !is AppDestination.LiveTv) return
        startupLiveDestinationResumed = true
        enqueueStartupPlayerIfReady()
    }

    private fun enqueueStartupPlayerIfReady() {
        if (externalNavigationRequested || !startupNavigationAcknowledged || !startupLiveDestinationResumed || startupPlayerEnqueued) {
            return
        }
        val request = startupPlayerRequest ?: return
        startupPlayerEnqueued = true
        submit(NavigationCommand.OpenPlayer(request))
    }

    fun requestTopLevelNavigation(requested: AppDestination) {
        val currentState = state.value
        val destination = resolveCatalogDestination(
            layout = currentState.catalogLayout,
            requested = requested,
            lastSplitCatalogType = currentState.lastSplitCatalogType,
            splitPreferenceReady = currentState.splitPreferenceReady
        )
        val splitType = when (requested) {
            AppDestination.Movies -> ContentType.MOVIE
            AppDestination.Series -> ContentType.SERIES
            else -> null
        }
        if (currentState.catalogLayout == CatalogLayout.SPLIT && splitType != null) {
            _state.update { it.copy(lastSplitCatalogType = splitType, splitPreferenceReady = true) }
            activeProviderId?.let { providerId ->
                viewModelScope.launch {
                    preferencesRepository.setLastSplitCatalogType(providerId, splitType)
                }
            }
        }
        submit(
            NavigationCommand.Navigate(
                destination = destination,
                options = NavigationOptions(
                    launchSingleTop = true,
                    restoreState = true,
                    saveState = true,
                    popUpToRoot = true
                )
            )
        )
    }

    private fun enqueue(command: NavigationCommand): PendingNavigationCommand {
        val pending = PendingNavigationCommand(commandIds.next(), command)
        commandQueue += pending
        if (_pendingCommand.value == null) {
            _pendingCommand.value = pending
        }
        return pending
    }

    fun acknowledge(id: Long) {
        val pending = commandQueue.firstOrNull() ?: return
        if (pending.id != id) return
        commandQueue.removeFirst()
        if (startupNavigationCommandId == id) {
            startupNavigationAcknowledged = true
            startupNavigationCommandId = null
            enqueueStartupPlayerIfReady()
        }
        _pendingCommand.value = commandQueue.firstOrNull()
    }

    private data class StartupInputs(
        val preferredLanding: AppLandingDestination,
        val topLevelDestinations: List<AppTopLevelDestination>,
        val providerId: Long?,
        val catalogLayout: CatalogLayout?,
        val hiddenDestinations: Set<AppTopLevelDestination>
    )

    private data class StartupResolutionKey(
        val landingDestination: AppLandingDestination
    )

    private data class CatalogState(
        val providerId: Long?,
        val layout: CatalogLayout?,
        val lastSplitType: ContentType,
        val ready: Boolean
    )
}

internal fun ExternalNavigationRequest.toNavigationCommand(): NavigationCommand? = when (this) {
    is ExternalNavigationRequest.Item -> null // Requires the asynchronous catalogue resolver.
    is ExternalNavigationRequest.StremioItem -> NavigationCommand.StremioItem(route)
    is ExternalNavigationRequest.Search -> NavigationCommand.Navigate(
        destination = AppDestination.Search(query),
        options = NavigationOptions(launchSingleTop = true)
    )
    is ExternalNavigationRequest.Player -> NavigationCommand.OpenPlayer(request)
    is ExternalNavigationRequest.Destination -> NavigationCommand.Navigate(
        destination = destination,
        options = NavigationOptions(launchSingleTop = true)
    )
    is ExternalNavigationRequest.ImportM3u -> NavigationCommand.Navigate(
        destination = AppDestination.ProviderSetup(importUri = uri),
        options = NavigationOptions(launchSingleTop = true)
    )
    is ExternalNavigationRequest.UnsupportedFile -> null // Only a notice; MainActivity shows it.
    is ExternalNavigationRequest.ImportBackup -> NavigationCommand.Navigate(
        destination = AppDestination.Settings(backupUri = uri),
        options = NavigationOptions(launchSingleTop = true)
    )
}

fun interface NavigationCommandIdSource {
    fun next(): Long
}

internal class AtomicNavigationCommandIdSource @Inject constructor() : NavigationCommandIdSource {
    private val nextId = AtomicLong(0L)
    override fun next(): Long = nextId.incrementAndGet()
}
