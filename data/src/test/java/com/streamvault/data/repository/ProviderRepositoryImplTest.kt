package com.streamvault.data.repository

import com.streamvault.domain.model.JellyfinConfig
import com.streamvault.data.security.CredentialDecryptionException
import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProgramReminderDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderConfigRevisionDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.ProviderDeletionCleanupDao
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.SeriesCategoryHydrationDao
import com.streamvault.data.local.dao.StalkerIndexJobDao
import com.streamvault.data.local.entity.*
import com.streamvault.data.local.entity.ProviderConfigRevisionState
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.StalkerIndexJobEntity
import com.streamvault.data.local.entity.ProviderDeletionCleanupEntity
import com.streamvault.data.manager.recording.RecordingAlarmScheduler
import com.streamvault.data.manager.reminder.ProgramReminderAlarmScheduler
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.jellyfin.JellyfinHttpException
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.remote.jellyfin.JellyfinQuickConnectAuthenticationResult
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.StalkerApiError
import com.streamvault.data.remote.stalker.StalkerDeviceProfile
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerProviderProfile
import com.streamvault.data.remote.stalker.StalkerSession
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.dto.XtreamAuthResponse
import com.streamvault.data.remote.dto.XtreamServerInfo
import com.streamvault.data.remote.dto.XtreamUserInfo
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.domain.provider.findProviderInputError
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.provider.CatchUpRequest
import com.streamvault.domain.provider.CatchUpSource
import com.streamvault.domain.provider.ProviderCapabilitySet
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.data.remote.stalker.StalkerRemoteIdentityResolver
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.sync.SyncManager
import com.streamvault.data.sync.ProviderSectionDataPurger
import com.streamvault.data.sync.ProviderSectionTransitions
import com.streamvault.data.sync.PurgedSection
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.sync.ProviderWorkflowDisposition
import com.streamvault.data.sync.ProviderWorkflowOutcome
import com.streamvault.data.sync.ProviderWorkflowRunner
import com.streamvault.data.sync.ProviderWorkflowCommitFence
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderSavedWithSyncErrorException
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StalkerIndexState
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerTransportGrant
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.model.StalkerTransportOrigin
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ProviderRepositoryImplTest {

    private val providerDao: ProviderDao = mock()
    private val providerSnapshotDao: ProviderSnapshotDao = mock()
    private val categoryDao: CategoryDao = mock()
    private val channelDao: ChannelDao = mock()
    private val movieDao: MovieDao = mock()
    private val seriesDao: SeriesDao = mock()
    private val programDao: ProgramDao = mock()
    private val recordingRunDao: RecordingRunDao = mock()
    private val recordingManager: com.streamvault.domain.manager.RecordingManager = mock()
    private val programReminderDao: ProgramReminderDao = mock()
    private val stalkerApiService: StalkerApiService = mock()
    private val xtreamApiService: XtreamApiService = mock()
    private val credentialCrypto: CredentialCrypto = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val syncManager: SyncManager = mock()
    private val syncMetadataRepository: SyncMetadataRepository = mock()
    private val recordingAlarmScheduler: RecordingAlarmScheduler = mock()
    private val programReminderAlarmScheduler: ProgramReminderAlarmScheduler = mock()
    private val jellyfinProvider: JellyfinProvider = mock()
    private val stalkerIndexJobDao: StalkerIndexJobDao = mock()
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao = mock()
    private val seriesCategoryHydrationDao: SeriesCategoryHydrationDao = mock()
    private val providerDeletionCleanupDao: ProviderDeletionCleanupDao = mock()
    private val searchHistoryDao: com.streamvault.data.local.dao.SearchHistoryDao = mock()
    private val providerDeletionCleanupEnqueuer: ProviderDeletionCleanupEnqueuer = mock()
    private val providerConfigRevisionDao: ProviderConfigRevisionDao = mock()
    private val providerWorkflowRunner: ProviderWorkflowRunner = mock()
    private val providerCapabilityResolver: ProviderCapabilityResolver = mock()
    private val liveChannelOrderRepository: LiveChannelOrderRepository = mock()
    private val stalkerRemoteIdentityResolver: StalkerRemoteIdentityResolver = mock()
    private val stalkerPortalStateStore: StalkerPortalStateStore = mock()
    private val typedProviderClientFactory = TypedProviderClientFactory(
        xtreamApiService = xtreamApiService,
        stalkerApiService = stalkerApiService,
        jellyfinProvider = jellyfinProvider,
        preferencesRepository = preferencesRepository,
        stalkerRemoteIdentityResolver = stalkerRemoteIdentityResolver,
        stalkerPortalStateStore = stalkerPortalStateStore
    )
    private val gson = Gson()
    private val appContext: Context = mock()
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }

    private fun createRepository(
        transactionRunner: DatabaseTransactionRunner = this.transactionRunner,
        combinedProfiles: com.streamvault.data.local.dao.CombinedM3uProfileDao? = null,
        combinedMembers: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao? = null,
        sectionTransitions: ProviderSectionTransitions? = null
    ) = ProviderRepositoryImpl(
        providerDao = providerDao,
        providerSnapshotDao = providerSnapshotDao,
        categoryDao = categoryDao,
        channelDao = channelDao,
        movieDao = movieDao,
        seriesDao = seriesDao,
        programDao = programDao,
        recordingRunDao = recordingRunDao,
        programReminderDao = programReminderDao,
        stalkerApiService = stalkerApiService,
        credentialCrypto = credentialCrypto,
        providerConfigurationCodec = ProviderConfigurationCodec(gson, credentialCrypto),
        preferencesRepository = preferencesRepository,
        syncManager = syncManager,
        syncMetadataRepository = syncMetadataRepository,
        transactionRunner = transactionRunner,
        recordingAlarmScheduler = recordingAlarmScheduler,
        programReminderAlarmScheduler = programReminderAlarmScheduler,
        jellyfinProvider = jellyfinProvider,
        stalkerIndexJobDao = stalkerIndexJobDao,
        stalkerPortalStateStore = stalkerPortalStateStore,
        movieCategoryHydrationDao = movieCategoryHydrationDao,
        seriesCategoryHydrationDao = seriesCategoryHydrationDao,
        providerDeletionCleanupDao = providerDeletionCleanupDao,
        providerDeletionCleanupEnqueuer = providerDeletionCleanupEnqueuer,
        providerConfigRevisionDao = providerConfigRevisionDao,
        gson = gson,
        providerWorkflowRunner = providerWorkflowRunner,
        providerWorkflowCommitFence = ProviderWorkflowCommitFence(),
        providerCapabilityResolver = providerCapabilityResolver,
        typedProviderClientFactory = typedProviderClientFactory,
        liveChannelOrderRepository = liveChannelOrderRepository,
        searchHistoryDao = searchHistoryDao,
        combinedProfileDao = combinedProfiles,
        combinedMemberDao = combinedMembers,
        sectionTransitions = sectionTransitions,
        recordingManager = { recordingManager },
        appContext = appContext
    )

    private val repository = createRepository()

    init {
        whenever(preferencesRepository.xtreamBase64TextCompatibility).thenReturn(flowOf(false))
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(null))
        kotlinx.coroutines.runBlocking {
            whenever(programDao.deleteByProviderChunk(any(), any())).thenReturn(0)
            whenever(channelDao.deleteByProviderChunk(any(), any())).thenReturn(0)
            whenever(movieDao.deleteByProviderChunk(any(), any())).thenReturn(0)
            whenever(seriesDao.deleteByProviderChunk(any(), any())).thenReturn(0)
            whenever(providerDao.getAllSync()).thenReturn(emptyList())
            whenever(preferencesRepository.setLastActiveProviderId(any())).thenReturn(Unit)
            whenever(preferencesRepository.setActiveLiveSource(anyOrNull())).thenReturn(Unit)
        }
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.getArgument<String>(0)
        }
        runBlocking {
            whenever(providerSnapshotDao.getConfig(any())).thenReturn(null)
            whenever(providerSnapshotDao.commitConfiguration(any())).thenReturn(true)
            whenever(providerConfigRevisionDao.latestRevision(any())).thenReturn(0L)
            whenever(providerConfigRevisionDao.claimForSync(any(), any(), any())).thenReturn(1)
            whenever(providerConfigRevisionDao.getState(any(), any()))
                .thenReturn(ProviderConfigRevisionState.COMMITTED)
            whenever(
                providerWorkflowRunner.execute(any(), any(), any(), any(), any(), any(), any())
            ).thenAnswer { invocation ->
                val block = invocation.getArgument<suspend () -> ProviderWorkflowOutcome>(6)
                when (val outcome = runBlocking { block() }) {
                    ProviderWorkflowOutcome.Deferred -> ProviderWorkflowDisposition.RETRY
                    is ProviderWorkflowOutcome.Success -> ProviderWorkflowDisposition.SUCCEEDED
                    is ProviderWorkflowOutcome.Failure -> if (outcome.retryable) {
                        ProviderWorkflowDisposition.RETRY
                    } else {
                        ProviderWorkflowDisposition.FAILED
                    }
                }
            }
            whenever(
                syncManager.syncWithProviderOverride(
                    any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
                )
            ).thenReturn(Result.success(Unit))
            whenever(categoryDao.getByProviderAndTypeSync(any(), any())).thenReturn(emptyList())
            whenever(programDao.countByProvider(any())).thenReturn(0)
            whenever(channelDao.countByProvider(any())).thenReturn(0)
            whenever(movieDao.countByProvider(any())).thenReturn(0)
            whenever(seriesDao.countByProvider(any())).thenReturn(0)
            whenever(providerDeletionCleanupDao.countByProvider(any())).thenReturn(1)
        }
    }

    @Test
    fun `M3U archive request receives persisted channel metadata and saved query format`() = runTest {
        val channel = ChannelEntity(
            id = 42L,
            streamId = 42L,
            name = "Archive channel",
            streamUrl = "https://live.test/channel.ts",
            catchUpSupported = true,
            catchUpDays = 5,
            catchUpType = "append",
            catchUpCorrectionSeconds = 1_800,
            providerId = 7L
        )
        whenever(providerDao.getById(7L)).thenReturn(ProviderEntity(id = 7L, name = "M3U", type = ProviderType.M3U))
        whenever(channelDao.getById(42L)).thenReturn(channel)
        whenever(preferencesRepository.m3uCatchUpQueryFormat).thenReturn(flowOf("&from={utc}"))

        var captured: CatchUpRequest? = null
        val catchUp = object : CatchUpSource {
            override suspend fun buildCatchUpUrl(streamId: Long, start: Long, end: Long): String? = null

            override suspend fun buildCatchUpUrls(request: CatchUpRequest): List<String> {
                captured = request
                return listOf("https://archive.test/program.m3u8")
            }
        }
        val capabilities = mock<ProviderCapabilitySet>()
        whenever(capabilities.catchUp()).thenReturn(CapabilityResolution.Available(catchUp))
        whenever(providerCapabilityResolver.resolve(7L)).thenReturn(CapabilityResolution.Available(capabilities))

        val urls = repository.buildCatchUpUrls(7L, 42L, 1_710_000_000L, 1_710_003_600L)

        assertThat(urls).containsExactly("https://archive.test/program.m3u8")
        assertThat(captured?.sourceStreamUrl).isEqualTo("https://live.test/channel.ts")
        assertThat(captured?.sourceCatchUpType).isEqualTo("append")
        assertThat(captured?.catchUpCorrectionSeconds).isEqualTo(1_800)
        assertThat(captured?.fallbackCatchUpTemplate).isEqualTo("&from={utc}")
    }

    @Test
    fun `Stalker archive request carries the unshifted time only for the portal guide`() = runTest {
        whenever(providerDao.getById(7L))
            .thenReturn(ProviderEntity(id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL))
        whenever(preferencesRepository.m3uCatchUpQueryFormat).thenReturn(flowOf(""))
        whenever(preferencesRepository.getEpgTimeShiftMinutes(7L)).thenReturn(60)
        whenever(channelDao.hasExternalGuide(7L, 42L)).thenReturn(false)
        whenever(channelDao.hasExternalGuide(7L, 43L)).thenReturn(true)
        val captured = mutableListOf<CatchUpRequest>()
        val catchUp = object : CatchUpSource {
            override suspend fun buildCatchUpUrl(streamId: Long, start: Long, end: Long): String? = null

            override suspend fun buildCatchUpUrls(request: CatchUpRequest): List<String> {
                captured += request
                return emptyList()
            }
        }
        val capabilities = mock<ProviderCapabilitySet>()
        whenever(capabilities.catchUp()).thenReturn(CapabilityResolution.Available(catchUp))
        whenever(providerCapabilityResolver.resolve(7L)).thenReturn(CapabilityResolution.Available(capabilities))

        repository.buildCatchUpUrls(7L, 42L, 1_710_000_000L, 1_710_003_600L)
        repository.buildCatchUpUrls(7L, 43L, 1_710_000_000L, 1_710_003_600L)

        assertThat(captured.map { it.portalGuideStart }).containsExactly(1_709_996_400L, null).inOrder()
        assertThat(captured.map { it.start }).containsExactly(1_710_000_000L, 1_710_000_000L)
    }

    @Test
    fun `redacted settings update preserves the stored typed credential`() = runTest {
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.getArgument<String>(0)
        }
        val codec = ProviderConfigurationCodec(gson, credentialCrypto)
        val storedConfiguration = XtreamConfig(
            serverUrl = "https://example.com",
            username = "user",
            password = "secret"
        )
        val encodedConfiguration = codec.encode(storedConfiguration)
        whenever(providerSnapshotDao.getConfig(7L)).thenReturn(
            ProviderConfigEntity(
                providerId = 7L,
                type = ProviderType.XTREAM_CODES,
                schemaVersion = storedConfiguration.schemaVersion,
                configurationGeneration = 3L,
                identityKey = codec.identityKey(storedConfiguration),
                encryptedConfigJson = encodedConfiguration,
                updatedAt = 1L
            )
        )
        whenever(providerSnapshotDao.commitConfiguration(any())).thenReturn(true)

        val publicProjection = Provider(
            id = 7L,
            name = "Xtream",
            type = ProviderType.XTREAM_CODES,
            serverUrl = storedConfiguration.serverUrl,
            username = storedConfiguration.username,
            password = "",
            guideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY
        )

        val result = repository.updateProvider(publicProjection)

        assertThat(result.isSuccess).isTrue()
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        val decoded = codec.decode(committed.firstValue.type, committed.firstValue.encryptedConfigJson)
            as XtreamConfig
        assertThat(decoded.password).isEqualTo("secret")
        assertThat(decoded.guideSourcePolicy).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
    }

    @Test
    fun `updateProvider writes only the name and leaves sync-owned columns alone`() = runTest {
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.getArgument<String>(0)
        }
        val codec = ProviderConfigurationCodec(gson, credentialCrypto)
        val storedConfiguration = XtreamConfig(serverUrl = "https://example.com", username = "user", password = "secret")
        val encodedConfiguration = codec.encode(storedConfiguration)
        val identityKey = codec.identityKey(storedConfiguration)
        whenever(providerSnapshotDao.getConfig(7L)).thenReturn(
            ProviderConfigEntity(
                providerId = 7L,
                type = ProviderType.XTREAM_CODES,
                schemaVersion = storedConfiguration.schemaVersion,
                configurationGeneration = 3L,
                identityKey = identityKey,
                encryptedConfigJson = encodedConfiguration,
                updatedAt = 1L
            )
        )
        whenever(providerSnapshotDao.commitConfiguration(any())).thenReturn(true)

        // A stale copy: claims to be active with an old status and sync time.
        val staleCopy = Provider(
            id = 7L,
            name = "Renamed",
            type = ProviderType.XTREAM_CODES,
            serverUrl = storedConfiguration.serverUrl,
            username = storedConfiguration.username,
            password = "",
            isActive = true,
            status = ProviderStatus.ERROR,
            lastSyncedAt = 5L
        )

        assertThat(repository.updateProvider(staleCopy).isSuccess).isTrue()

        verify(providerDao).updateName(7L, "Renamed")
        verify(providerDao, never()).update(any())
        verify(providerDao, never()).deactivateAll()
    }

    @Test
    fun `buildStalkerSearchIndexOnce resets terminal crawl progress before queueing fresh jobs`() = runTest {
        whenever(providerDao.getById(7L)).thenReturn(
            ProviderEntity(
                id = 7L,
                name = "Stalker",
                type = ProviderType.STALKER_PORTAL,
                serverUrl = "https://portal.example.com",
                status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerIndexJobDao.get(7L, ContentType.MOVIE.name)).thenReturn(
            StalkerIndexJobEntity(
                providerId = 7L,
                section = ContentType.MOVIE,
                state = StalkerIndexState.TRUNCATED,
                completedCategories = 9,
                indexedRows = 900,
                lastError = "page limit"
            )
        )

        val result = repository.buildStalkerSearchIndexOnce(7L)

        assertThat(result.isSuccess).isTrue()
        verify(movieCategoryHydrationDao).deleteByProvider(7L)
        verify(seriesCategoryHydrationDao).deleteByProvider(7L)
        val jobs = argumentCaptor<StalkerIndexJobEntity>()
        verify(stalkerIndexJobDao, org.mockito.kotlin.times(2)).upsert(jobs.capture())
        assertThat(jobs.allValues.map { it.section }).containsExactly(ContentType.MOVIE, ContentType.SERIES)
        jobs.allValues.forEach { job ->
            assertThat(job.state).isEqualTo(StalkerIndexState.QUEUED)
            assertThat(job.completedCategories).isEqualTo(0)
            assertThat(job.indexedRows).isEqualTo(0)
            assertThat(job.lastError).isNull()
        }
        verify(syncManager).scheduleStalkerIndexSync(7L, force = false)
    }

    private fun stalkerEntityForSearchIndex() = ProviderEntity(
        id = 7L,
        name = "Stalker",
        type = ProviderType.STALKER_PORTAL,
        serverUrl = "https://portal.example.com",
        status = ProviderStatus.ACTIVE
    )

    private fun stalkerWith(vararg off: com.streamvault.domain.model.ProviderContentSection) =
        Provider(
            id = 7L, name = "Stalker", type = ProviderType.STALKER_PORTAL, serverUrl = "https://portal.example.com",
            stalkerMacAddress = "00:11:22:33:44:55", disabledContentSections = off.toSet()
        ).toProviderSnapshot()

    @Test
    fun `buildStalkerSearchIndexOnce skips a disabled section`() = runTest {
        whenever(providerDao.getById(7L)).thenReturn(stalkerEntityForSearchIndex())
        whenever(providerCapabilityResolver.snapshot(7L))
            .thenReturn(stalkerWith(com.streamvault.domain.model.ProviderContentSection.MOVIES))

        val result = repository.buildStalkerSearchIndexOnce(7L)

        assertThat(result.isSuccess).isTrue()
        verify(movieCategoryHydrationDao, org.mockito.kotlin.never()).deleteByProvider(any())
        verify(seriesCategoryHydrationDao).deleteByProvider(7L)
        val jobs = argumentCaptor<StalkerIndexJobEntity>()
        verify(stalkerIndexJobDao).upsert(jobs.capture())
        assertThat(jobs.allValues.map { it.section }).containsExactly(ContentType.SERIES)
        verify(syncManager).scheduleStalkerIndexSync(7L, force = false)
    }

    @Test
    fun `buildStalkerSearchIndexOnce with every VOD section off queues nothing and succeeds`() = runTest {
        whenever(providerDao.getById(7L)).thenReturn(stalkerEntityForSearchIndex())
        whenever(providerCapabilityResolver.snapshot(7L)).thenReturn(
            stalkerWith(
                com.streamvault.domain.model.ProviderContentSection.MOVIES,
                com.streamvault.domain.model.ProviderContentSection.SERIES
            )
        )

        val result = repository.buildStalkerSearchIndexOnce(7L)

        assertThat(result.isSuccess).isTrue()
        verify(movieCategoryHydrationDao, org.mockito.kotlin.never()).deleteByProvider(any())
        verify(seriesCategoryHydrationDao, org.mockito.kotlin.never()).deleteByProvider(any())
        verify(stalkerIndexJobDao, org.mockito.kotlin.never()).upsert(any())
        verify(syncManager, org.mockito.kotlin.never()).scheduleStalkerIndexSync(any(), any(), any(), any(), any())
    }

    @Test
    fun `save without verification requires an inconclusive readiness result and stays inactive`() = runTest {
        StalkerProvider.clearSharedAuthCacheForTests()
        whenever(providerDao.insert(any())).thenReturn(41L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        doAnswer { invocation ->
            val profile = invocation.getArgument<StalkerDeviceProfile>(0)
            if (profile.requireCatalogValidation) {
                Result.error(
                    "Authentication succeeded, but Live TV readiness could not be verified.",
                    StalkerApiError.ReadinessInconclusive(
                        evidenceCode = "LIVE_BUDGET_EXHAUSTED",
                        cause = java.io.IOException("temporary Live timeout")
                    )
                )
            } else {
                Result.success(
                    StalkerSession(
                        loadUrl = "https://portal.example.com/server/load.php",
                        portalReferer = "https://portal.example.com/c/",
                        token = "token"
                    ) to StalkerProviderProfile(
                        accountName = "MAG",
                        statusLabel = "1",
                        authAccess = true
                    )
                )
            }
        }.whenever(stalkerApiService).authenticate(any())

        val result = repository.loginStalker(
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            name = "MAG",
            authMode = StalkerAuthMode.MAC_ONLY,
            transportGrant = StalkerTransportGrant(
                mode = StalkerTransportMode.VERIFIED_HTTPS,
                origin = StalkerTransportOrigin("https", "portal.example.com", 443),
                consentedAt = 0L
            ),
            saveWithoutVerification = true
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        val error = result as Result.Error
        assertThat(error.exception).isInstanceOf(ProviderSavedWithSyncErrorException::class.java)
        val saved = (error.exception as ProviderSavedWithSyncErrorException).provider
        assertThat(saved.id).isEqualTo(41L)
        assertThat(saved.status).isEqualTo(ProviderStatus.PARTIAL)
        assertThat(saved.isActive).isFalse()
        assertThat(saved.stalkerTransportOrigin).isEqualTo("https://portal.example.com:443")
        verify(stalkerApiService, org.mockito.kotlin.times(2)).authenticate(any())
        verify(syncManager, never()).sync(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            any()
        )
        verify(syncManager).scheduleProviderSyncResume(41L, 1L)
    }

    @Test
    fun `setupProvider saves disabled content sections for Stalker`() = runTest {
        StalkerProvider.clearSharedAuthCacheForTests()
        whenever(providerDao.insert(any())).thenReturn(41L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        doAnswer { invocation ->
            val profile = invocation.getArgument<StalkerDeviceProfile>(0)
            if (profile.requireCatalogValidation) {
                Result.error(
                    "Authentication succeeded, but Live TV readiness could not be verified.",
                    StalkerApiError.ReadinessInconclusive(
                        evidenceCode = "LIVE_BUDGET_EXHAUSTED",
                        cause = java.io.IOException("temporary Live timeout")
                    )
                )
            } else {
                Result.success(
                    StalkerSession(
                        loadUrl = "https://portal.example.com/server/load.php",
                        portalReferer = "https://portal.example.com/c/",
                        token = "token"
                    ) to StalkerProviderProfile(accountName = "MAG", statusLabel = "1", authAccess = true)
                )
            }
        }.whenever(stalkerApiService).authenticate(any())

        val result = repository.setupProvider(
            ProviderSetupRequest.Configured(
                name = "MAG",
                configuration = StalkerConfig(
                    portalUrl = "https://portal.example.com/c/",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:56"),
                    authMode = StalkerAuthMode.MAC_ONLY,
                    transportGrant = StalkerTransportGrant(
                        mode = StalkerTransportMode.VERIFIED_HTTPS,
                        origin = StalkerTransportOrigin("https", "portal.example.com", 443),
                        consentedAt = 0L
                    ),
                    disabledContentSections = setOf(ProviderContentSection.MOVIES)
                ),
                saveWithoutVerification = true
            )
        )

        val saved = ((result as Result.Error).exception as ProviderSavedWithSyncErrorException).provider
        assertThat(saved.disabledContentSections).containsExactly(ProviderContentSection.MOVIES)
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao, org.mockito.kotlin.atLeastOnce()).commitConfiguration(committed.capture())
        val storedSections = JsonParser.parseString(committed.lastValue.encryptedConfigJson)
            .asJsonObject
            .getAsJsonArray("disabledContentSections")
            .map { it.asString }
        assertThat(storedSections).containsExactly("MOVIES")
    }

    @Test
    fun `deleteProvider releases recordings and detaches finished ones before the provider row goes`() = runTest {
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(emptyList())

        repository.deleteProvider(7L)

        val order = org.mockito.kotlin.inOrder(recordingManager, recordingRunDao, providerDao)
        order.verify(recordingManager).releaseProviderRecordings(7L)
        order.verify(recordingRunDao).deleteUnfinishedByProvider(7L)
        order.verify(recordingRunDao).detachRunsFromProvider(7L)
        order.verify(recordingRunDao).deleteUnusedSchedulesByProvider(7L)
        order.verify(recordingRunDao).detachSchedulesFromProvider(7L)
        order.verify(providerDao).delete(7L)
    }

    @Test
    fun `deleteProvider remembers the locked recordings before anything is deleted`() = runTest {
        val run = RecordingRunEntity(
            id = "run-1", scheduleId = 1L, providerId = 7L, channelId = 100L, channelName = "Films",
            streamUrl = "http://example.test/100", scheduledStartMs = 1L, scheduledEndMs = 2L,
            status = com.streamvault.domain.model.RecordingStatus.COMPLETED, bytesWritten = 10L
        )
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(listOf("run-1", "run-2"))
        whenever(recordingRunDao.getById("run-1")).thenReturn(run)
        whenever(recordingRunDao.getById("run-2")).thenReturn(run.copy(id = "run-2", channelId = 101L))
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(emptyList())
        val channel = ChannelEntity(id = 100L, streamId = 100L, name = "Films", streamUrl = run.streamUrl,
            categoryId = 5L, providerId = 7L)
        whenever(channelDao.getById(100L)).thenReturn(channel)
        whenever(channelDao.getById(101L)).thenReturn(channel.copy(id = 101L, categoryId = 6L))
        whenever(categoryDao.getByProviderAndTypeSync(eq(7L), any())).thenReturn(emptyList())
        whenever(categoryDao.getByProviderAndTypeSync(7L, "LIVE")).thenReturn(
            listOf(CategoryEntity(categoryId = 5L, name = "Night", type = com.streamvault.domain.model.ContentType.LIVE,
                providerId = 7L, isUserProtected = true))
        )

        repository.deleteProvider(7L)

        val order = org.mockito.kotlin.inOrder(preferencesRepository, recordingManager)
        order.verify(preferencesRepository).addProtectedRecordingIds(setOf("run-1"))
        order.verify(recordingManager).releaseProviderRecordings(7L)
    }

    @Test
    fun `deleteProvider cancels recording and reminder alarms before deleting provider rows`() = runTest {
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(listOf("run-1", "run-2"))
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(listOf(11L, 12L))

        val result = repository.deleteProvider(7L)

        assertThat(result.isSuccess).isTrue()
        val cleanup = argumentCaptor<List<ProviderDeletionCleanupEntity>>()
        verify(providerDeletionCleanupDao).insertAll(cleanup.capture())
        assertThat(cleanup.firstValue.map { it.action }).containsExactly(
            ProviderDeletionCleanupWorker.RECORDING_ALARM,
            ProviderDeletionCleanupWorker.RECORDING_ALARM,
            ProviderDeletionCleanupWorker.REMINDER_ALARM,
            ProviderDeletionCleanupWorker.REMINDER_ALARM,
            ProviderDeletionCleanupWorker.SYNC_RUNTIME,
            ProviderDeletionCleanupWorker.LIVE_USAGE
        ).inOrder()
        verify(programDao).deleteByProviderChunk(eq(7L), any())
        verify(searchHistoryDao).deleteByProvider(7L)
        verify(providerDao).delete(7L)
        verify(providerDeletionCleanupEnqueuer, org.mockito.kotlin.atLeastOnce()).enqueue()
        verify(recordingAlarmScheduler, never()).cancel(any())
        verify(programReminderAlarmScheduler, never()).cancel(any())
        verify(syncManager, never()).onProviderDeleted(any())
        verify(recordingRunDao, org.mockito.kotlin.atLeastOnce()).getIdsByProvider(7L)
        verify(programReminderDao, org.mockito.kotlin.atLeastOnce()).getIdsByProvider(7L)
    }

    @Test
    fun `deleteProvider commits database cleanup before sync side effects`() = runTest {
        val events = mutableListOf<String>()
        val trackedTransactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                events += "transaction:start"
                return try {
                    block()
                } finally {
                    events += "transaction:end"
                }
            }
        }
        val trackedRepository = createRepository(transactionRunner = trackedTransactionRunner)

        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(emptyList())
        doAnswer {
            events += "programs:delete"
            0
        }.whenever(programDao).deleteByProviderChunk(eq(7L), any())
        doAnswer {
            events += "provider:delete"
            Unit
        }.whenever(providerDao).delete(7L)
        doAnswer {
            events += "cleanup:enqueue"
            Unit
        }.whenever(providerDeletionCleanupEnqueuer).enqueue()

        val result = trackedRepository.deleteProvider(7L)

        assertThat(result.isSuccess).isTrue()
        assertThat(events).containsExactly(
            "transaction:start",
            "programs:delete",
            "transaction:end",
            // staging guide rows (-providerId) of an interrupted import
            "transaction:start",
            "transaction:end",
            "transaction:start",
            "transaction:end",
            "transaction:start",
            "transaction:end",
            "transaction:start",
            "transaction:end",
            "transaction:start",
            "provider:delete",
            "transaction:end",
            "cleanup:enqueue"
        ).inOrder()
    }

    @Test
    fun `deleteProvider removes large tables in chunked transactions and deletes the provider row last`() = runTest {
        val events = mutableListOf<String>()
        var open = 0
        val maxChunk = 5_000
        val trackedTransactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                open++
                events += "tx"
                return try { block() } finally { open-- }
            }
            override suspend fun checkpointWal() { events += "checkpoint" }
        }
        val trackedRepository = createRepository(transactionRunner = trackedTransactionRunner)
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(emptyList())
        whenever(programDao.countByProvider(7L)).thenReturn(maxChunk * 2 + 10)
        val remaining = intArrayOf(maxChunk * 2 + 10)
        doAnswer {
            assertThat(open).isEqualTo(1)
            val deleted = minOf(remaining[0], maxChunk)
            remaining[0] -= deleted
            events += "programs:$deleted"
            deleted
        }.whenever(programDao).deleteByProviderChunk(eq(7L), any())
        doAnswer { events += "provider:delete"; Unit }.whenever(providerDao).delete(7L)
        val fractions = mutableListOf<Float>()

        val result = trackedRepository.deleteProvider(7L) { fractions.add(it.fraction!!); Unit }

        assertThat(result.isSuccess).isTrue()
        assertThat(events.filter { it.startsWith("programs:") })
            .containsExactly("programs:5000", "programs:5000", "programs:10").inOrder()
        assertThat(events.count { it == "tx" }).isAtLeast(4)
        assertThat(events.indexOf("provider:delete")).isGreaterThan(events.lastIndexOf("programs:10"))
        assertThat(events.last()).isEqualTo("checkpoint")
        assertThat(fractions.toSet().size).isGreaterThan(3)
    }

    @Test
    fun `deleteProvider runs to completion when its caller is cancelled and clears the staging guide rows`() = runTest {
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(emptyList())
        val chunk = 5_000
        lateinit var deleteJob: kotlinx.coroutines.Job
        var firstChunk = true
        val chunkedProviderIds = mutableListOf<Long>()
        doAnswer { invocation ->
            chunkedProviderIds += invocation.getArgument<Long>(0)
            if (firstChunk) {
                firstChunk = false
                deleteJob.cancel()
                chunk // a full chunk, so the loop yields and continues
            } else {
                0
            }
        }.whenever(programDao).deleteByProviderChunk(any(), any())
        var providerRowDeleted = false
        doAnswer { providerRowDeleted = true; Unit }.whenever(providerDao).delete(7L)

        deleteJob = launch { repository.deleteProvider(7L) }
        deleteJob.join()

        assertThat(providerRowDeleted).isTrue()
        assertThat(chunkedProviderIds).contains(-7L)
    }

    @Test
    fun `addProvider propagates cancellation instead of returning an error result`() = runTest {
        val cancellingRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T =
                throw kotlinx.coroutines.CancellationException("cancelled")
        }
        val cancellingRepository = createRepository(transactionRunner = cancellingRunner)

        try {
            cancellingRepository.addProvider(
                Provider(id = 0, name = "P", type = ProviderType.M3U, serverUrl = "https://x/y.m3u", m3uUrl = "https://x/y.m3u")
            )
            org.junit.Assert.fail("expected cancellation")
        } catch (expected: kotlinx.coroutines.CancellationException) {
            // propagated
        }
    }

    @Test
    fun `deleteProvider keeps success after post commit cleanup failure`() = runTest {
        whenever(recordingRunDao.getIdsByProvider(7L)).thenReturn(listOf("run-1"))
        whenever(programReminderDao.getIdsByProvider(7L)).thenReturn(listOf(11L))
        var cleanupAttempted = false
        doAnswer {
            cleanupAttempted = true
            throw IllegalStateException("cleanup enqueue failed")
        }
            .whenever(providerDeletionCleanupEnqueuer).enqueue()

        val result = repository.deleteProvider(7L)

        assertThat(result.isSuccess).isTrue()
        verify(programDao).deleteByProviderChunk(eq(7L), any())
        verify(providerDao).delete(7L)
        assertThat(cleanupAttempted).isTrue()
        verify(recordingAlarmScheduler, never()).cancel(any())
        verify(programReminderAlarmScheduler, never()).cancel(any())
    }

    @Test
    fun `validateM3u marks provider active only after successful onboarding`() = runTest {
        val existingProvider = Provider(
            id = 5L,
            name = "Playlist",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/list.m3u",
            m3uUrl = "https://example.com/list.m3u",
            status = ProviderStatus.UNKNOWN
        )

        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(existingProvider.id)
        whenever(providerDao.getById(existingProvider.id)).thenReturn(existingProvider.toEntity())
        whenever(providerCapabilityResolver.snapshot(existingProvider.id)).thenReturn(existingProvider.toProviderSnapshot())
        whenever(syncManager.sync(5L, false, null, null, false, true)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(5L)).thenReturn(SyncState.Success(123L))

        val result = repository.validateM3u(
            url = "https://example.com/list.m3u",
            name = "Playlist",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            m3uVodClassificationEnabled = false,
            onProgress = null,
            id = null
        )

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(5L)
        verify(providerDao, never()).deactivateAll()
        verify(providerDao, never()).activate(5L)
    }

    @Test
    fun `validateM3u returns saved provider sync error exception when initial sync fails after save`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("")).thenReturn("")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Playlist",
                type = ProviderType.M3U,
                serverUrl = "https://example.com/list.m3u",
                m3uUrl = "https://example.com/list.m3u",
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(false), eq(true)))
            .thenReturn(Result.error("timeout"))

        val result = repository.validateM3u(
            url = "https://example.com/list.m3u",
            name = "Playlist",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            m3uVodClassificationEnabled = false,
            onProgress = {},
            id = null
        )

        assertThat(result.isError).isTrue()
        val failure = (result as Result.Error).exception as ProviderSavedWithSyncErrorException
        assertThat(failure.provider.id).isEqualTo(9L)
        assertThat(failure.provider.status).isEqualTo(ProviderStatus.PARTIAL)
        assertThat(failure.provider.isActive).isFalse()
        assertThat(failure.message).contains("Playlist saved, but initial sync failed")
        verify(providerDao, never()).setActive(9L)
        verify(syncManager).scheduleProviderSyncResume(9L)
    }

    private suspend fun stubNewM3uCancelledDuringSync(cause: kotlinx.coroutines.CancellationException) {
        whenever(credentialCrypto.encryptIfNeeded("")).thenReturn("")
        whenever(providerDao.insert(any())).thenReturn(9L)
        // deleteProvider reads alarm ids before removing rows; unstubbed suspend lists come back null.
        whenever(recordingRunDao.getIdsByProvider(9L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(9L)).thenReturn(emptyList())
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Playlist",
                type = ProviderType.M3U,
                serverUrl = "https://example.com/list.m3u",
                m3uUrl = "https://example.com/list.m3u",
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(false), eq(true)))
            .thenAnswer { throw cause }
    }

    @Test
    fun `validateM3u rethrows cancellation and discards the new inactive row on explicit user cancel`() = runTest {
        stubNewM3uCancelledDuringSync(com.streamvault.domain.provider.ProviderSetupCancelledException())

        try {
            repository.validateM3u(
                url = "https://example.com/list.m3u",
                name = "Playlist",
                epgSyncMode = ProviderEpgSyncMode.UPFRONT,
                m3uVodClassificationEnabled = false,
                onProgress = {},
                id = null
            )
            org.junit.Assert.fail("expected cancellation")
        } catch (expected: kotlinx.coroutines.CancellationException) {
            // propagated, not converted into an error result
        }

        verify(providerDao).delete(9L)
    }

    @Test
    fun `validateM3u rethrows incidental cancellation and keeps the saved row for resume`() = runTest {
        stubNewM3uCancelledDuringSync(kotlinx.coroutines.CancellationException("screen closed"))

        try {
            repository.validateM3u(
                url = "https://example.com/list.m3u",
                name = "Playlist",
                epgSyncMode = ProviderEpgSyncMode.UPFRONT,
                m3uVodClassificationEnabled = false,
                onProgress = {},
                id = null
            )
            org.junit.Assert.fail("expected cancellation")
        } catch (expected: kotlinx.coroutines.CancellationException) {
            // propagated
        }

        verify(providerDao, never()).delete(any())
    }

    @Test
    fun `validateM3u persists new provider inactive until onboarding succeeds`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("")).thenReturn("")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Playlist",
                type = ProviderType.M3U,
                serverUrl = "https://example.com/list.m3u",
                m3uUrl = "https://example.com/list.m3u",
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(syncManager.sync(9L, false, null, null, false, true)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))

        val result = repository.validateM3u(
            url = "https://example.com/list.m3u",
            name = "Playlist",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            m3uVodClassificationEnabled = false,
            onProgress = null,
            id = null
        )

        assertThat(result.isSuccess).isTrue()
        val insertedProviders = argumentCaptor<ProviderEntity>()
        verify(providerDao).insert(insertedProviders.capture())
        assertThat(insertedProviders.firstValue.isActive).isFalse()
        verify(providerDao).setActive(9L)
    }

    private suspend fun arrangeSuccessfulNewM3uOnboarding(otherProviders: List<ProviderEntity>) {
        whenever(credentialCrypto.encryptIfNeeded("")).thenReturn("")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(providerDao.getAllSync()).thenReturn(otherProviders)
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Playlist",
                type = ProviderType.M3U,
                serverUrl = "https://example.com/list.m3u",
                m3uUrl = "https://example.com/list.m3u",
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(syncManager.sync(9L, false, null, null, false, true)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
    }

    private suspend fun addNewM3u(): Result<Provider> = repository.validateM3u(
        url = "https://example.com/list.m3u",
        name = "Playlist",
        epgSyncMode = ProviderEpgSyncMode.UPFRONT,
        m3uVodClassificationEnabled = false,
        onProgress = null,
        id = null
    )

    @Test
    fun `first provider onboarding activates it and selects its live source`() = runTest {
        arrangeSuccessfulNewM3uOnboarding(otherProviders = emptyList())

        val result = addNewM3u()

        assertThat(result.isSuccess).isTrue()
        assertThat((result as Result.Success).data.isActive).isTrue()
        verify(providerDao).setActive(9L)
        verify(preferencesRepository).setLastActiveProviderId(9L)
        verify(preferencesRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(9L))
    }

    @Test
    fun `adding a provider while another is active leaves active provider and live source untouched`() = runTest {
        val active = ProviderEntity(
            id = 1L,
            name = "Existing",
            type = ProviderType.M3U,
            serverUrl = "https://other.example.com/list.m3u",
            m3uUrl = "https://other.example.com/list.m3u",
            isActive = true,
            status = ProviderStatus.ACTIVE
        )
        arrangeSuccessfulNewM3uOnboarding(otherProviders = listOf(active))

        val result = addNewM3u()

        assertThat(result.isSuccess).isTrue()
        assertThat((result as Result.Success).data.isActive).isFalse()
        verify(providerDao, never()).setActive(any())
        verify(preferencesRepository, never()).setLastActiveProviderId(any())
        verify(preferencesRepository, never()).setActiveLiveSource(anyOrNull())
    }

    @Test
    fun `refreshProviderData leaves xtream provider inactive partial when sync commits no live channels`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                isActive = false,
                status = ProviderStatus.PARTIAL,
                lastSyncedAt = 0L
            )
        )
        whenever(syncManager.sync(9L, false, null, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))

        val result = repository.refreshProviderData(
            providerId = 9L,
            force = false,
            epgSyncModeOverride = null,
            onProgress = null
        )

        assertThat(result.isSuccess).isTrue()
        val updatedProvider = argumentCaptor<ProviderEntity>()
        verify(providerDao).update(updatedProvider.capture())
        assertThat(updatedProvider.firstValue.isActive).isFalse()
        assertThat(updatedProvider.firstValue.status).isEqualTo(ProviderStatus.PARTIAL)
        assertThat(updatedProvider.firstValue.lastSyncedAt).isGreaterThan(0L)
        verify(syncManager).scheduleProviderSyncResume(9L)
        verify(providerDao, never()).setActive(9L)
        verify(liveChannelOrderRepository, never()).reconcileCompleteCatalog(any(), any())
    }

    @Test
    fun `refreshProviderData reconciles order only after a successful complete catalog`() = runTest {
        val provider = Provider(
            id = 9L,
            name = "Xtream",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        whenever(providerDao.getById(9L)).thenReturn(provider.toEntity())
        whenever(providerCapabilityResolver.snapshot(9L)).thenReturn(provider.toProviderSnapshot())
        whenever(syncManager.sync(9L, false, null, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(1))
        whenever(channelDao.getSecondaryMembershipsSync(9L)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(9L)).thenReturn(
            listOf(ChannelEntity(id = 444L, streamId = 800L, name = "News", categoryId = 51L, providerId = 9L))
        )
        whenever(categoryDao.getByProviderAndTypeSync(9L, ContentType.LIVE.name)).thenReturn(
            listOf(CategoryEntity(id = 7L, categoryId = 51L, name = "News", type = ContentType.LIVE, providerId = 9L))
        )

        val result = repository.refreshProviderData(
            providerId = 9L,
            force = false,
            epgSyncModeOverride = null,
            onProgress = null
        )

        assertThat(result.isSuccess).isTrue()
        val allScope = com.streamvault.domain.policy.liveChannelOrderScope(
            provider,
            com.streamvault.domain.model.Category(
                id = com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID,
                name = "",
                type = ContentType.LIVE
            )
        )
        verify(liveChannelOrderRepository).reconcileCompleteCatalog(
            eq(allScope.sourceKey),
            argThat<Map<String, List<String>>> {
                this["live:-1000000"] == listOf("stream:800") && this["live:51"] == listOf("stream:800")
            }
        )
    }

    @Test
    fun `complete provider refresh reconciles combined scope with provider qualified raw members`() = runTest {
        val profiles: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val members: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val provider = Provider(id = 9L, name = "Playlist", type = ProviderType.M3U,
            serverUrl = "https://example.com", createdAt = 123L)
        whenever(providerDao.getById(9L)).thenReturn(provider.toEntity())
        whenever(providerCapabilityResolver.snapshot(9L)).thenReturn(provider.toProviderSnapshot())
        whenever(syncManager.sync(9L, false, null, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(1))
        whenever(channelDao.getSecondaryMembershipsSync(9L)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(9L)).thenReturn(listOf(
            ChannelEntity(id = 444L, streamId = 800L, name = "News", categoryId = 51L, providerId = 9L)))
        whenever(categoryDao.getByProviderAndTypeSync(9L, ContentType.LIVE.name)).thenReturn(listOf(
            CategoryEntity(id = 7L, categoryId = 51L, name = "News", type = ContentType.LIVE, providerId = 9L)))
        whenever(profiles.getAll()).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileEntity(id = 31L, identityKey = "profile-uuid", name = "Combined"))))
        whenever(members.getForProfileSync(31L)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(id = 1L, profileId = 31L,
                providerId = 9L, priority = 0, enabled = true, providerName = "Playlist")))
        val repo = createRepository(combinedProfiles = profiles, combinedMembers = members)
        assertThat(repo.refreshProviderData(9L, false, null, null).isSuccess).isTrue()
        verify(liveChannelOrderRepository).reconcileCompleteCatalog(eq("combined:profile-uuid"), argThat {
            val key = this["live:all"]?.singleOrNull()
            key != null && key.startsWith("provider:") && key.endsWith("|stream:800") &&
                this["live:category:news"] == listOf(key)
        })
        // Split categories are listed, ordered and therefore reconciled as "provider › category".
        whenever(profiles.getAll()).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileEntity(
                id = 31L, identityKey = "profile-uuid", name = "Combined", mergeLiveCategories = false))))
        assertThat(repo.refreshProviderData(9L, false, null, null).isSuccess).isTrue()
        verify(liveChannelOrderRepository).reconcileCompleteCatalog(eq("combined:profile-uuid"), argThat {
            "live:category:news" !in this && this["live:category:playlist › news"]?.size == 1
        })
        clearInvocations(liveChannelOrderRepository)
        whenever(members.getForProfileSync(31L)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(id = 1L, profileId = 31L,
                providerId = 9L, priority = 0, enabled = true, providerName = "Playlist"),
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(id = 2L, profileId = 31L,
                providerId = 10L, priority = 1, enabled = true, providerName = "Other")))
        whenever(syncManager.currentSyncState(10L)).thenReturn(SyncState.Partial("Incomplete"))
        repo.refreshProviderData(9L, false, null, null)
        verify(liveChannelOrderRepository, never()).reconcileCompleteCatalog(eq("combined:profile-uuid"), any())
    }

    @Test
    fun `refreshProviderData activates xtream when sync commits vod despite partial epg`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                isActive = false,
                status = ProviderStatus.PARTIAL,
                lastSyncedAt = 0L
            )
        )
        whenever(syncManager.sync(9L, false, null, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(
            SyncState.Partial("EPG was empty")
        )
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(
            SyncMetadata(providerId = 9L, movieCount = 63, seriesCount = 63)
        )

        val result = repository.refreshProviderData(
            providerId = 9L,
            force = false,
            epgSyncModeOverride = null,
            onProgress = null
        )

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        val updatedProvider = argumentCaptor<ProviderEntity>()
        verify(providerDao).update(updatedProvider.capture())
        assertThat(updatedProvider.firstValue.isActive).isTrue()
        assertThat(updatedProvider.firstValue.status).isEqualTo(ProviderStatus.PARTIAL)
        verify(syncManager, never()).scheduleProviderSyncResume(9L)
    }

    private fun xtreamEntity(id: Long, active: Boolean) = ProviderEntity(
        id = id,
        name = "Xtream $id",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example.com",
        username = "user",
        isActive = active,
        status = ProviderStatus.PARTIAL,
        lastSyncedAt = 0L
    )

    private suspend fun runManualRefreshWithCommittedVod(
        repository: ProviderRepositoryImpl = this.repository
    ): Result<Unit> {
        whenever(syncManager.sync(9L, false, null, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(1L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(
            SyncMetadata(providerId = 9L, movieCount = 63, seriesCount = 63)
        )
        return repository.refreshProviderData(9L, false, null, null)
    }

    @Test
    fun `manual refresh of an inactive provider does not steal the active slot from another provider`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(xtreamEntity(9L, active = false))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(1L, active = true), xtreamEntity(9L, active = false)))

        assertThat(runManualRefreshWithCommittedVod().isSuccess).isTrue()

        verify(providerDao, never()).setActive(any())
        verify(preferencesRepository, never()).setLastActiveProviderId(any())
        verify(preferencesRepository, never()).setActiveLiveSource(anyOrNull())
        val updated = argumentCaptor<ProviderEntity>()
        verify(providerDao).update(updated.capture())
        assertThat(updated.firstValue.isActive).isFalse()
    }

    @Test
    fun `manual refresh activating the only provider also selects its live source`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(xtreamEntity(9L, active = false))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(9L, active = false)))

        assertThat(runManualRefreshWithCommittedVod().isSuccess).isTrue()

        verify(providerDao).setActive(9L)
        verify(preferencesRepository).setLastActiveProviderId(9L)
        verify(preferencesRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(9L))
    }

    private suspend fun repositoryOnCombinedSource(vararg memberEnabled: Boolean): ProviderRepositoryImpl {
        val members = mock<com.streamvault.data.local.dao.CombinedM3uProfileMemberDao>()
        whenever(members.getForProfileSync(7L)).thenReturn(
            memberEnabled.mapIndexed { index, enabled ->
                CombinedM3uProfileMemberWithProvider(index + 1L, 7L, providerId = index + 1L, priority = index, enabled = enabled, providerName = "P$index")
            }
        )
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(ActiveLiveSource.CombinedM3uSource(7L)))
        return createRepository(combinedMembers = members)
    }

    @Test
    fun `manual refresh activating a provider leaves the combined source the user is on`() = runTest {
        val onCombined = repositoryOnCombinedSource(true, false)
        whenever(providerDao.getById(9L)).thenReturn(xtreamEntity(9L, active = false))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(9L, active = false)))

        assertThat(runManualRefreshWithCommittedVod(onCombined).isSuccess).isTrue()

        verify(providerDao).setActive(9L)
        verify(preferencesRepository, never()).setActiveLiveSource(anyOrNull())
    }

    @Test
    fun `manual refresh replaces a combined source that has no enabled provider left`() = runTest {
        val onEmptyCombined = repositoryOnCombinedSource(false, false)
        whenever(providerDao.getById(9L)).thenReturn(xtreamEntity(9L, active = false))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(9L, active = false)))

        assertThat(runManualRefreshWithCommittedVod(onEmptyCombined).isSuccess).isTrue()

        verify(preferencesRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(9L))
    }

    @Test
    fun `startup replaces login based names and leaves names the user chose`() = runTest {
        val profiles: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        fun account(id: Long, name: String, login: String) = Provider(
            id = id, name = name, type = ProviderType.XTREAM_CODES, serverUrl = "http://tv.example.com:8080", username = login
        )
        val accounts = listOf(
            account(1L, "joe@tv.example.com:8080", "joe"),
            account(2L, "ann@tv.example.com:8080", "ann"),
            account(3L, "Living room", "sam")
        )
        val names = accounts.associate { it.id to it.name }.toMutableMap()
        whenever(providerDao.getAllSync()).thenAnswer { accounts.map { it.copy(name = names.getValue(it.id)).toEntity() } }
        accounts.forEach { whenever(providerCapabilityResolver.snapshot(it.id)).thenReturn(it.toProviderSnapshot()) }
        accounts.forEach { whenever(providerDao.getById(it.id)).thenReturn(it.toEntity()) }
        whenever(providerDao.updateName(any(), any())).thenAnswer { names[it.getArgument(0)] = it.getArgument(1); Unit }
        whenever(profiles.getAll()).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileEntity(id = 31L, name = "joe@tv.example.com:8080 + Living room"))))

        createRepository(combinedProfiles = profiles, combinedMembers = mock()).replaceOutdatedAutomaticNames()

        assertThat(names.values).containsExactly("tv.example.com", "tv.example.com (2)", "Living room").inOrder()
        verify(profiles).rename(eq(31L), eq("tv.example.com + Living room"), any())
        verify(liveChannelOrderRepository).migrateCombinedProviderName("joe@tv.example.com:8080", "tv.example.com")
    }

    @Test
    fun `deleting the active provider activates the next one and moves the live source`() = runTest {
        whenever(preferencesRepository.activeLiveSource)
            .thenReturn(flowOf(ActiveLiveSource.ProviderSource(1L)), flowOf(null))
        whenever(recordingRunDao.getIdsByProvider(1L)).thenReturn(emptyList())
        whenever(programReminderDao.getIdsByProvider(1L)).thenReturn(emptyList())
        whenever(providerDao.getById(1L)).thenReturn(xtreamEntity(1L, active = true))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(2L, active = false)))
        whenever(channelDao.getCount(2L)).thenReturn(flowOf(5))

        createRepository().deleteProvider(1L)

        verify(providerDao).setActive(2L)
        verify(preferencesRepository).setLastActiveProviderId(2L)
        verify(preferencesRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(2L))
    }

    @Test
    fun `reconcile moves the active provider to the live source the user is watching`() = runTest {
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(ActiveLiveSource.ProviderSource(1L)))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(1L, active = false), xtreamEntity(2L, active = true)))
        whenever(providerDao.getById(1L)).thenReturn(xtreamEntity(1L, active = false))
        whenever(channelDao.getCount(1L)).thenReturn(flowOf(5))

        repository.reconcileActiveSelection()

        verify(providerDao).setActive(1L)
        verify(preferencesRepository, never()).setActiveLiveSource(anyOrNull())
    }

    @Test
    fun `reconcile moves the live source when its provider is gone`() = runTest {
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(ActiveLiveSource.ProviderSource(1L)))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(2L, active = true)))

        repository.reconcileActiveSelection()

        verify(preferencesRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(2L))
        verify(providerDao, never()).setActive(any())
    }

    @Test
    fun `reconcile leaves a usable combined source and matching selections alone`() = runTest {
        repositoryOnCombinedSource(true).reconcileActiveSelection()
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(ActiveLiveSource.ProviderSource(2L)))
        whenever(providerDao.getAllSync()).thenReturn(listOf(xtreamEntity(2L, active = true)))
        repository.reconcileActiveSelection()

        verify(providerDao, never()).setActive(any())
        verify(preferencesRepository, never()).setActiveLiveSource(anyOrNull())
    }

    @Test
    fun `validateM3u edit path rejects update when new URL already belongs to a different provider`() = runTest {
        val editTarget = Provider(
            id = 5L,
            name = "Playlist A",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/a.m3u",
            m3uUrl = "https://example.com/a.m3u",
            status = ProviderStatus.ACTIVE
        )
        val collision = ProviderEntity(
            id = 9L,
            name = "Playlist B",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/b.m3u",
            m3uUrl = "https://example.com/b.m3u",
            status = ProviderStatus.ACTIVE
        )
        // Provider 9 already owns the URL we want to move provider 5 to.
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(collision.id)
        whenever(providerDao.getById(collision.id)).thenReturn(collision)

        val result = repository.validateM3u(
            url = "https://example.com/b.m3u",
            name = "Playlist A",
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
            m3uVodClassificationEnabled = false,
            onProgress = null,
            id = editTarget.id
        )

        assertThat(result.isError).isTrue()
        assertThat((result as Result.Error).message).contains("already exists")
        verify(providerDao, never()).insert(any())
        verify(providerDao, never()).update(any())
    }

    @Test
    fun `validateM3u edit path allows update when URL belongs to the same provider being edited`() = runTest {
        val editTarget = Provider(
            id = 5L,
            name = "Playlist A",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/a.m3u",
            m3uUrl = "https://example.com/a.m3u",
            status = ProviderStatus.ACTIVE
        )
        // The collision query returns the same provider being edited — that is not a conflict.
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(editTarget.id)
        whenever(providerDao.getById(editTarget.id)).thenReturn(editTarget.toEntity())
        whenever(providerCapabilityResolver.snapshot(editTarget.id)).thenReturn(editTarget.toProviderSnapshot())
        whenever(syncManager.sync(5L, false, null)).thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(5L)).thenReturn(SyncState.Success(123L))

        val result = repository.validateM3u(
            url = "https://example.com/a.m3u",
            name = "Playlist A renamed",
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
            m3uVodClassificationEnabled = false,
            onProgress = null,
            id = editTarget.id
        )

        assertThat(result.isSuccess).isTrue()
    }

    @Test
    fun `edit rejected by the provider is retired instead of scheduled for background recovery`() = runTest {
        val editTarget = Provider(
            id = 5L,
            name = "Playlist A",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/a.m3u",
            m3uUrl = "https://example.com/a.m3u",
            status = ProviderStatus.ACTIVE
        )
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(editTarget.id)
        whenever(providerDao.getById(editTarget.id)).thenReturn(editTarget.toEntity())
        whenever(providerCapabilityResolver.snapshot(editTarget.id)).thenReturn(editTarget.toProviderSnapshot())
        whenever(providerConfigRevisionDao.getState(any(), any())).thenReturn(ProviderConfigRevisionState.SYNCING)
        whenever(
            syncManager.syncWithProviderOverride(
                any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
            )
        ).thenReturn(
            Result.error(
                "Invalid credentials",
                com.streamvault.data.remote.xtream.XtreamAuthenticationException(401, "Invalid credentials")
            )
        )

        val result = repository.validateM3u(
            url = "https://example.com/a.m3u",
            name = "Playlist A renamed",
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
            m3uVodClassificationEnabled = false,
            onProgress = null,
            id = editTarget.id
        )

        assertThat(result.isError).isTrue()
        verify(providerConfigRevisionDao).markRejected(eq(editTarget.id), eq(1L), any(), any())
        verify(providerConfigRevisionDao, never()).markFailed(any(), any(), any(), any())
    }

    @Test
    fun `quick connect signs back into the saved jellyfin account instead of adding it again`() = runTest {
        val saved = Provider(
            id = 5L,
            name = "Home Jellyfin",
            type = ProviderType.JELLYFIN,
            serverUrl = "https://example.com",
            username = "joe",
            status = ProviderStatus.ACTIVE
        )
        whenever(jellyfinProvider.authenticateQuickConnect(any(), anyOrNull(), anyOrNull())).thenReturn(
            Result.success(JellyfinQuickConnectAuthenticationResult("new-token", "u1", "joe"))
        )
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(saved.id)
        whenever(providerDao.getById(saved.id)).thenReturn(saved.toEntity())
        whenever(providerCapabilityResolver.snapshot(saved.id)).thenReturn(saved.toProviderSnapshot())
        whenever(providerConfigRevisionDao.getState(any(), any())).thenReturn(ProviderConfigRevisionState.SYNCING)
        whenever(
            syncManager.syncWithProviderOverride(
                any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
            )
        ).thenReturn(Result.error("offline"))

        repository.loginJellyfinQuickConnect(serverUrl = "https://example.com", name = "")

        val staged = argumentCaptor<Provider>()
        verify(syncManager).syncWithProviderOverride(
            eq(5L), any(), anyOrNull(), anyOrNull(), any(), staged.capture(), anyOrNull()
        )
        assertThat(staged.firstValue.name).isEqualTo("Home Jellyfin")
        verify(providerDao, never()).insert(any())
    }

    @Test
    fun `a jellyfin user without a password is signed in with an empty one`() = runTest {
        whenever(jellyfinProvider.authenticate(any(), any(), any())).thenReturn(
            Result.error("refused", JellyfinHttpException("Jellyfin login failed with HTTP 401", 401))
        )

        val result = repository.loginJellyfin(serverUrl = "https://example.com", username = "kids", password = "", name = "")

        verify(jellyfinProvider).authenticate("https://example.com", "kids", "")
        assertThat((result as Result.Error).exception.findProviderInputError()?.issue)
            .isEqualTo(ProviderInputIssue.JELLYFIN_PASSWORD_ENTRY_REQUIRED)
        verify(providerDao, never()).insert(any())
    }

    @Test
    fun `changing the jellyfin user with an empty password does not keep the old token`() = runTest {
        val saved = Provider(
            id = 5L,
            name = "Home Jellyfin",
            type = ProviderType.JELLYFIN,
            serverUrl = "https://example.com",
            username = "dad",
            password = "dads-token",
            status = ProviderStatus.ACTIVE
        )
        whenever(providerDao.getById(saved.id)).thenReturn(saved.toEntity())
        whenever(providerCapabilityResolver.snapshot(saved.id)).thenReturn(saved.toProviderSnapshot())
        whenever(jellyfinProvider.authenticate(any(), any(), any())).thenReturn(
            Result.error("refused", JellyfinHttpException("Jellyfin login failed with HTTP 401", 401))
        )

        val result = repository.loginJellyfin(
            serverUrl = "https://example.com", username = "kids", password = "", name = "", id = saved.id
        )

        assertThat((result as Result.Error).exception.findProviderInputError()?.issue)
            .isEqualTo(ProviderInputIssue.JELLYFIN_ACCOUNT_CHANGED)
        verify(syncManager, never()).syncWithProviderOverride(
            any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
        )
    }

    private suspend fun stubM3uEditCancelledDuringSync(cause: kotlinx.coroutines.CancellationException) {
        val editTarget = Provider(
            id = 5L,
            name = "Playlist A",
            type = ProviderType.M3U,
            serverUrl = "https://example.com/a.m3u",
            m3uUrl = "https://example.com/a.m3u",
            status = ProviderStatus.ACTIVE
        )
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(editTarget.id)
        whenever(providerDao.getById(editTarget.id)).thenReturn(editTarget.toEntity())
        whenever(providerCapabilityResolver.snapshot(editTarget.id)).thenReturn(editTarget.toProviderSnapshot())
        whenever(
            syncManager.syncWithProviderOverride(
                any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
            )
        ).thenAnswer { throw cause }
    }

    private suspend fun editCancelledM3u() {
        try {
            repository.validateM3u(
                url = "https://example.com/a.m3u",
                name = "Playlist A renamed",
                epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
                m3uVodClassificationEnabled = false,
                onProgress = null,
                id = 5L
            )
            org.junit.Assert.fail("expected cancellation")
        } catch (expected: kotlinx.coroutines.CancellationException) {
            // propagated
        }
    }

    @Test
    fun `an edit the user cancels is rejected and never left for background recovery`() = runTest {
        stubM3uEditCancelledDuringSync(com.streamvault.domain.provider.ProviderSetupCancelledException())

        editCancelledM3u()

        verify(providerConfigRevisionDao).markRejected(eq(5L), eq(1L), any(), any())
        verify(providerConfigRevisionDao, never()).releaseForRetry(any(), any(), any())
    }

    @Test
    fun `an edit interrupted without a user cancel stays recoverable`() = runTest {
        stubM3uEditCancelledDuringSync(kotlinx.coroutines.CancellationException("screen closed"))

        editCancelledM3u()

        verify(providerConfigRevisionDao).releaseForRetry(eq(5L), eq(1L), any())
        verify(providerConfigRevisionDao, never()).markRejected(any(), any(), any(), any())
    }

    // ── Turning sections off on an existing provider (Phase 4) ─────────────────────────

    private val purger: ProviderSectionDataPurger = mock()
    private val xtreamIndexJobDao: XtreamIndexJobDao = mock()
    private val transitionSnapshots: com.streamvault.domain.repository.ProviderSnapshotRepository = mock()

    private fun sectionRepository() = createRepository(
        sectionTransitions = ProviderSectionTransitions(
            purger = purger,
            syncCommands = syncManager,
            xtreamIndexJobDao = xtreamIndexJobDao,
            stalkerIndexJobDao = stalkerIndexJobDao,
            snapshots = transitionSnapshots
        )
    )

    private val xtreamBefore = Provider(
        id = 7L,
        name = "Xtream",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example.com",
        username = "user",
        password = ""
    )

    private suspend fun stubStoredXtreamConfig() {
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.getArgument<String>(0) }
        val codec = ProviderConfigurationCodec(gson, credentialCrypto)
        val stored = XtreamConfig(serverUrl = "https://example.com", username = "user", password = "secret")
        val storedEntity = ProviderConfigEntity(
            providerId = 7L,
            type = ProviderType.XTREAM_CODES,
            schemaVersion = stored.schemaVersion,
            configurationGeneration = 3L,
            identityKey = codec.identityKey(stored),
            encryptedConfigJson = codec.encode(stored),
            updatedAt = 1L
        )
        whenever(providerSnapshotDao.getConfig(7L)).thenReturn(storedEntity)
    }

    @Test
    fun `updateProvider that turns a section off cancels its work, marks its job and purges it`() = runTest {
        stubStoredXtreamConfig()
        val after = xtreamBefore.copy(disabledContentSections = setOf(ProviderContentSection.MOVIES))
        var committed = false
        whenever(providerSnapshotDao.commitConfiguration(any())).thenAnswer { committed = true; true }
        whenever(providerCapabilityResolver.snapshot(7L)).thenAnswer {
            (if (committed) after else xtreamBefore).toProviderSnapshot()
        }

        assertThat(sectionRepository().updateProvider(after).isSuccess).isTrue()

        val order = inOrder(providerSnapshotDao, syncManager, xtreamIndexJobDao, purger)
        order.verify(providerSnapshotDao).commitConfiguration(any())
        order.verify(syncManager).cancelXtreamIndexSync(7L)
        order.verify(xtreamIndexJobDao).disableSection(eq(7L), eq("MOVIE"), any())
        order.verify(purger).purge(7L, setOf(PurgedSection.MOVIES))
        verify(xtreamIndexJobDao, never()).disableSection(any(), eq("LIVE"), any())
        verify(xtreamIndexJobDao, never()).disableSection(any(), eq("SERIES"), any())
        verify(syncManager, never()).cancelBackgroundEpgSync(any())
    }

    @Test
    fun `updateProvider that turns the guide off cancels background guide work and purges the guide only`() = runTest {
        stubStoredXtreamConfig()
        val after = xtreamBefore.copy(guideSourcePolicy = GuideSourcePolicy.DISABLED)
        var committed = false
        whenever(providerSnapshotDao.commitConfiguration(any())).thenAnswer { committed = true; true }
        whenever(providerCapabilityResolver.snapshot(7L)).thenAnswer {
            (if (committed) after else xtreamBefore).toProviderSnapshot()
        }

        assertThat(sectionRepository().updateProvider(after).isSuccess).isTrue()

        verify(syncManager).cancelBackgroundEpgSync(7L)
        verify(purger).purge(7L, setOf(PurgedSection.GUIDE))
        verify(syncManager, never()).cancelXtreamIndexSync(any())
        verify(xtreamIndexJobDao, never()).disableSection(any(), any(), any())
    }

    @Test
    fun `updateProvider with unchanged sections purges nothing`() = runTest {
        stubStoredXtreamConfig()
        whenever(providerCapabilityResolver.snapshot(7L)).thenAnswer { xtreamBefore.toProviderSnapshot() }

        assertThat(sectionRepository().updateProvider(xtreamBefore.copy(name = "Renamed")).isSuccess).isTrue()

        verify(purger, never()).purge(any(), any())
        verify(syncManager, never()).cancelXtreamIndexSync(any())
        verify(syncManager, never()).cancelBackgroundEpgSync(any())
        verify(xtreamIndexJobDao, never()).disableSection(any(), any(), any())
    }

    @Test
    fun `updateProvider that turns a section on purges nothing`() = runTest {
        stubStoredXtreamConfig()
        val before = xtreamBefore.copy(disabledContentSections = setOf(ProviderContentSection.MOVIES))
        var committed = false
        whenever(providerSnapshotDao.commitConfiguration(any())).thenAnswer { committed = true; true }
        whenever(providerCapabilityResolver.snapshot(7L)).thenAnswer {
            (if (committed) xtreamBefore else before).toProviderSnapshot()
        }

        assertThat(sectionRepository().updateProvider(xtreamBefore).isSuccess).isTrue()

        verify(purger, never()).purge(any(), any())
    }

    @Test
    fun `adding a provider never purges anything`() = runTest {
        whenever(providerDao.insert(any())).thenReturn(11L)
        val newProvider = xtreamBefore.copy(
            id = 0L,
            password = "secret",
            disabledContentSections = setOf(ProviderContentSection.MOVIES)
        )

        assertThat(sectionRepository().addProvider(newProvider).isSuccess).isTrue()

        verify(purger, never()).purge(any(), any())
        verify(syncManager, never()).cancelXtreamIndexSync(any())
    }

    private val m3uBefore = Provider(
        id = 5L,
        name = "Playlist A",
        type = ProviderType.M3U,
        serverUrl = "https://example.com/a.m3u",
        m3uUrl = "https://example.com/a.m3u",
        status = ProviderStatus.ACTIVE
    )

    /** Stubs an edit whose edit sync commits the candidate when [commitDuringSync] is true. */
    private suspend fun stubM3uEdit(commitDuringSync: Boolean, after: Provider) {
        var promoted = false
        whenever(providerConfigRevisionDao.markCommitted(any(), any(), any())).thenAnswer { promoted = true; 1 }
        whenever(providerConfigRevisionDao.getState(any(), any())).thenAnswer {
            if (promoted) ProviderConfigRevisionState.COMMITTED else ProviderConfigRevisionState.SYNCING
        }
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(m3uBefore.id)
        whenever(providerDao.getById(m3uBefore.id)).thenReturn(m3uBefore.toEntity())
        whenever(providerCapabilityResolver.snapshot(m3uBefore.id)).thenAnswer {
            (if (promoted) after else m3uBefore).toProviderSnapshot()
        }
        whenever(
            syncManager.syncWithProviderOverride(
                any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
            )
        ).doSuspendableAnswer { invocation ->
            if (commitDuringSync) invocation.getArgument<(suspend () -> Unit)?>(6)?.invoke()
            Result.success(Unit)
        }
    }

    private suspend fun editM3u(disabled: Set<ProviderContentSection>?) = sectionRepository().validateM3u(
        url = "https://example.com/a.m3u",
        name = "Playlist A",
        epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        m3uVodClassificationEnabled = false,
        disabledContentSections = disabled,
        onProgress = null,
        id = m3uBefore.id
    )

    @Test
    fun `an M3U edit with a stored disabled Movies set purges nothing because M3U has no switches`() = runTest {
        val after = m3uBefore.copy(disabledContentSections = setOf(ProviderContentSection.MOVIES))
        stubM3uEdit(commitDuringSync = true, after = after)

        assertThat(editM3u(setOf(ProviderContentSection.MOVIES)).isSuccess).isTrue()

        verify(providerConfigRevisionDao).markCommitted(eq(m3uBefore.id), any(), any())
        verify(purger, never()).purge(any(), any())
        verify(syncManager, never()).cancelXtreamIndexSync(any())
        verify(syncManager, never()).cancelStalkerIndexSync(any())
    }

    @Test
    fun `an edit that never reaches its commit purges nothing`() = runTest {
        val after = m3uBefore.copy(disabledContentSections = setOf(ProviderContentSection.MOVIES))
        stubM3uEdit(commitDuringSync = false, after = after)

        editM3u(setOf(ProviderContentSection.MOVIES))

        verify(purger, never()).purge(any(), any())
    }

    @Test
    fun `adding a saved playlist again keeps the settings the form left alone`() = runTest {
        val saved = m3uBefore.copy(
            lastSyncedAt = 5L,
            httpUserAgent = "Saved agent",
            m3uVodClassificationEnabled = true,
            disabledContentSections = setOf(ProviderContentSection.MOVIES)
        )
        stubM3uEdit(commitDuringSync = true, after = saved)
        whenever(providerCapabilityResolver.snapshot(m3uBefore.id)).thenReturn(saved.toProviderSnapshot())

        sectionRepository().validateM3u(url = m3uBefore.m3uUrl, name = "", httpHeaders = "X-New: 1")

        val candidate = argumentCaptor<Provider>()
        verify(syncManager).syncWithProviderOverride(
            any(), any(), anyOrNull(), anyOrNull(), any(), candidate.capture(), anyOrNull()
        )
        with(candidate.firstValue) {
            assertThat(name).isEqualTo("Playlist A")
            assertThat(httpUserAgent).isEqualTo("Saved agent")
            assertThat(httpHeaders).isEqualTo("X-New: 1")
            assertThat(m3uVodClassificationEnabled).isTrue()
            assertThat(disabledContentSections).containsExactly(ProviderContentSection.MOVIES)
        }
    }

    @Test
    fun `an edit that leaves the sections unchanged purges nothing`() = runTest {
        stubM3uEdit(commitDuringSync = true, after = m3uBefore.copy(name = "Playlist A"))

        assertThat(editM3u(null).isSuccess).isTrue()

        verify(purger, never()).purge(any(), any())
    }

    @Test
    fun `an M3U edit with a stored disabled Live set purges nothing and keeps background guide work`() = runTest {
        val after = m3uBefore.copy(disabledContentSections = setOf(ProviderContentSection.LIVE))
        stubM3uEdit(commitDuringSync = true, after = after)

        assertThat(editM3u(setOf(ProviderContentSection.LIVE)).isSuccess).isTrue()

        verify(syncManager, never()).cancelBackgroundEpgSync(any())
        verify(purger, never()).purge(any(), any())
    }

    @Test
    fun `setActiveProvider uses transactional activation api`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Playlist",
                type = ProviderType.M3U,
                serverUrl = "https://example.com/list.m3u",
                m3uUrl = "https://example.com/list.m3u"
            )
        )

        val result = repository.setActiveProvider(9L)

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        verify(providerDao, never()).deactivateAll()
        verify(providerDao, never()).activate(9L)
    }

    @Test
    fun `setActiveProvider rejects xtream provider while live onboarding is incomplete`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))

        val result = repository.setActiveProvider(9L)

        assertThat(result.isError).isTrue()
        assertThat((result as Result.Error).message).contains("no content has been committed yet")
        verify(providerDao, never()).setActive(9L)
        verify(syncManager).scheduleProviderSyncResume(9L)
    }

    @Test
    fun `setActiveProvider allows xtream provider with committed live channels`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(12))

        val result = repository.setActiveProvider(9L)

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        verify(syncManager, never()).scheduleProviderSyncResume(9L)
    }

    @Test
    fun `setActiveProvider allows xtream provider with no live but committed vod`() = runTest {
        whenever(providerDao.getById(9L)).thenReturn(
            ProviderEntity(
                id = 9L,
                name = "Xtream",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user",
                status = ProviderStatus.PARTIAL
            )
        )
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(
            SyncMetadata(providerId = 9L, movieCount = 7)
        )

        val result = repository.setActiveProvider(9L)

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        verify(syncManager, never()).scheduleProviderSyncResume(9L)
    }

    @Test
    fun `loginXtream refuses a banned or expired account and saves nothing`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        for ((status, issue) in listOf(
            "Banned" to ProviderInputIssue.XTREAM_ACCOUNT_DISABLED,
            "Expired" to ProviderInputIssue.XTREAM_ACCOUNT_EXPIRED
        )) {
            whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
                XtreamAuthResponse(XtreamUserInfo(auth = 1, status = status), XtreamServerInfo())
            )

            val result = repository.loginXtream(
                serverUrl = "https://example.com",
                username = "user",
                password = "pass",
                name = "Xtream",
                httpUserAgent = "",
                httpHeaders = "",
                epgSyncMode = ProviderEpgSyncMode.UPFRONT,
                xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
                onProgress = null,
                id = null
            )

            assertThat((result as Result.Error).exception.findProviderInputError()?.issue).isEqualTo(issue)
        }
        verify(providerDao, never()).insert(any())
    }

    @Test
    fun `an expired account can still be edited while its login stays the same`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.getArgument<String>(0) }
        val saved = Provider(
            id = 5L,
            name = "Xtream",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user",
            password = "pass",
            status = ProviderStatus.EXPIRED
        )
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(saved.id)
        whenever(providerDao.getById(saved.id)).thenReturn(saved.toEntity())
        whenever(providerCapabilityResolver.snapshot(saved.id)).thenReturn(saved.toProviderSnapshot())
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(XtreamUserInfo(auth = 1, status = "Expired"), XtreamServerInfo())
        )

        suspend fun edit(password: String) = repository.loginXtream(
            serverUrl = "https://example.com",
            username = "user",
            password = password,
            name = "Renamed",
            httpUserAgent = "",
            httpHeaders = "",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
            onProgress = null,
            id = saved.id
        )

        // Only the account check matters here, not how far the rest of the edit gets.
        assertThat((edit("pass") as? Result.Error)?.exception?.findProviderInputError()?.issue).isNull()
        assertThat((edit("other") as Result.Error).exception.findProviderInputError()?.issue)
            .isEqualTo(ProviderInputIssue.XTREAM_ACCOUNT_EXPIRED)
    }

    @Test
    fun `loginXtream does not fail onboarding when provider has no live but committed vod`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(
            SyncMetadata(providerId = 9L, movieCount = 3)
        )
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(
                    username = "user",
                    password = "pass",
                    auth = 1,
                    status = "Active"
                ),
                serverInfo = XtreamServerInfo(
                    url = "example.com",
                    port = "80",
                    serverProtocol = "http"
                )
            )
        )

        val result = repository.loginXtream(
            serverUrl = "https://example.com",
            username = "user",
            password = "pass",
            name = "Xtream",
            httpUserAgent = "",
            httpHeaders = "",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
            onProgress = null,
            id = null
        )

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        verify(syncManager, never()).scheduleProviderSyncResume(9L)
    }

    @Test
    fun `setupProvider persists playlist live format preference after Xtream authentication`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(SyncMetadata(providerId = 9L, movieCount = 3))
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(
                    username = "user",
                    password = "pass",
                    auth = 1,
                    status = "Active"
                ),
                serverInfo = XtreamServerInfo(
                    url = "example.com",
                    port = "80",
                    serverProtocol = "http"
                )
            )
        )

        val result = repository.setupProvider(
            ProviderSetupRequest.Configured(
                name = "Xtream",
                configuration = XtreamConfig(
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass",
                    preferredLiveStreamFormat = LiveStreamFormatMode.MPEG_TS
                )
            )
        )

        assertThat(result.isSuccess).isTrue()
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        val storedFormat = JsonParser.parseString(committed.firstValue.encryptedConfigJson)
            .asJsonObject
            .get("preferredLiveStreamFormat")
            ?.asString
        assertThat(storedFormat).isEqualTo(LiveStreamFormatMode.MPEG_TS.name)
    }

    @Test
    fun `setupProvider persists validated Xtream server timezone in account runtime`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(SyncMetadata(providerId = 9L, movieCount = 3))
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(
                    username = "user",
                    password = "pass",
                    auth = 1,
                    status = "Active"
                ),
                serverInfo = XtreamServerInfo(
                    url = "example.com",
                    port = "80",
                    serverProtocol = "http",
                    timezone = "America/New_York"
                )
            )
        )

        val result = repository.setupProvider(
            ProviderSetupRequest.Configured(
                name = "Xtream",
                configuration = XtreamConfig(
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass"
                )
            )
        )

        assertThat(result.isSuccess).isTrue()
        val runtime = argumentCaptor<com.streamvault.data.local.entity.ProviderAccountRuntimeEntity>()
        verify(providerSnapshotDao).upsertRuntime(runtime.capture())
        assertThat(runtime.firstValue.providerId).isEqualTo(9L)
        assertThat(runtime.firstValue.serverTimezone).isEqualTo("America/New_York")
    }

    @Test
    fun `setupProvider saves disabled content sections for Xtream`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(SyncMetadata(providerId = 9L, movieCount = 3))
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(username = "user", password = "pass", auth = 1, status = "Active"),
                serverInfo = XtreamServerInfo(url = "example.com", port = "80", serverProtocol = "http")
            )
        )

        val result = repository.setupProvider(
            ProviderSetupRequest.Configured(
                name = "Xtream",
                configuration = XtreamConfig(
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass",
                    disabledContentSections = setOf(ProviderContentSection.LIVE, ProviderContentSection.SERIES)
                )
            )
        )

        assertThat(result.isSuccess).isTrue()
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        val storedSections = JsonParser.parseString(committed.firstValue.encryptedConfigJson)
            .asJsonObject
            .getAsJsonArray("disabledContentSections")
            .map { it.asString }
        assertThat(storedSections).containsExactly("LIVE", "SERIES")
        assertThat((result as Result.Success).data.disabledContentSections)
            .containsExactly(ProviderContentSection.LIVE, ProviderContentSection.SERIES)
    }

    @Test
    fun `setupProvider stores no sections for Xtream when everything is on`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(SyncMetadata(providerId = 9L, movieCount = 3))
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(username = "user", password = "pass", auth = 1, status = "Active"),
                serverInfo = XtreamServerInfo(url = "example.com", port = "80", serverProtocol = "http")
            )
        )

        val result = repository.setupProvider(
            ProviderSetupRequest.Configured(
                name = "Xtream",
                configuration = XtreamConfig(
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass",
                    disabledContentSections = emptySet()
                )
            )
        )

        assertThat(result.isSuccess).isTrue()
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        val stored = JsonParser.parseString(committed.firstValue.encryptedConfigJson).asJsonObject
        assertThat(stored.has("disabledContentSections") && !stored.get("disabledContentSections").isJsonNull).isFalse()
    }

    @Test
    fun `loginXtream does not fail onboarding when provider has no live but committed vod categories`() = runTest {
        whenever(credentialCrypto.encryptIfNeeded("pass")).thenReturn("pass")
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(syncManager.sync(eq(9L), eq(false), anyOrNull(), anyOrNull(), eq(true), eq(true)))
            .thenReturn(Result.success(Unit))
        whenever(syncManager.currentSyncState(9L)).thenReturn(SyncState.Success(123L))
        whenever(channelDao.getCount(9L)).thenReturn(flowOf(0))
        whenever(syncMetadataRepository.getMetadata(9L)).thenReturn(SyncMetadata(providerId = 9L))
        whenever(categoryDao.getByProviderAndTypeSync(9L, "MOVIE")).thenReturn(
            listOf(
                CategoryEntity(
                    providerId = 9L,
                    categoryId = 42L,
                    name = "Action",
                    parentId = null,
                    type = com.streamvault.domain.model.ContentType.MOVIE
                )
            )
        )
        whenever(categoryDao.getByProviderAndTypeSync(9L, "SERIES")).thenReturn(emptyList())
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(
                userInfo = XtreamUserInfo(
                    username = "user",
                    password = "pass",
                    auth = 1,
                    status = "Active"
                ),
                serverInfo = XtreamServerInfo(
                    url = "example.com",
                    port = "80",
                    serverProtocol = "http"
                )
            )
        )

        val result = repository.loginXtream(
            serverUrl = "https://example.com",
            username = "user",
            password = "pass",
            name = "Xtream",
            httpUserAgent = "",
            httpHeaders = "",
            epgSyncMode = ProviderEpgSyncMode.UPFRONT,
            xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
            onProgress = null,
            id = null
        )

        assertThat(result.isSuccess).isTrue()
        verify(providerDao).setActive(9L)
        verify(syncManager, never()).scheduleProviderSyncResume(9L)
    }

    @Test
    fun `on-demand guide rows do not mark the provider guide as freshly synced`() = runTest {
        stubOnDemandGuide()
        whenever(programDao.getChannelIdsWithProgramsEndingAfter(eq(7L), any(), any())).thenReturn(emptyList())

        val single = repository.getProgramsForLiveStream(7L, streamId = 42L, epgChannelId = "news.test", limit = 6)
        repository.getProgramsForLiveStreams(
            7L,
            listOf(com.streamvault.domain.repository.LiveStreamProgramRequest(streamId = 43L, epgChannelId = "sport.test")),
            limit = 6
        )

        assertThat(single).isInstanceOf(Result.Success::class.java)
        verify(programDao, org.mockito.kotlin.atLeastOnce()).insertAll(any())
        // Stopgap rows must leave lastEpgSuccess alone, or the full XMLTV import is skipped as fresh.
        verify(syncMetadataRepository, never()).updateMetadata(any())
    }

    @Test
    fun `on-demand guide rows never replace a guide that landed while they were in flight`() = runTest {
        stubOnDemandGuide()
        // The full import already wrote news.test while the on-demand request was running.
        whenever(programDao.getChannelIdsWithProgramsEndingAfter(eq(7L), any(), any())).thenAnswer { invocation ->
            invocation.getArgument<List<String>>(1).filter { it == "news.test" }
        }

        val single = repository.getProgramsForLiveStream(7L, streamId = 42L, epgChannelId = "news.test", limit = 6)
        repository.getProgramsForLiveStreams(
            7L,
            listOf(
                com.streamvault.domain.repository.LiveStreamProgramRequest(streamId = 42L, epgChannelId = "news.test"),
                com.streamvault.domain.repository.LiveStreamProgramRequest(streamId = 43L, epgChannelId = "sport.test")
            ),
            limit = 6
        )

        // The caller still gets the on-demand result; only the stored full guide is protected.
        assertThat(single).isInstanceOf(Result.Success::class.java)
        verify(programDao, never()).deleteForChannel(7L, "news.test")
        verify(programDao).deleteForChannel(7L, "sport.test")
        verify(programDao).insertAll(argThat { all { it.channelId == "sport.test" } })
    }

    @Test
    fun `on-demand guide rows are stored unshifted and returned with the guide time shift`() = runTest {
        stubOnDemandGuide()
        whenever(preferencesRepository.getEpgTimeShiftMinutes(7L)).thenReturn(60)
        whenever(programDao.getChannelIdsWithProgramsEndingAfter(eq(7L), any(), any())).thenReturn(emptyList())
        val request = com.streamvault.domain.repository.LiveStreamProgramRequest(streamId = 43L, epgChannelId = "sport.test")

        val single = repository.getProgramsForLiveStream(7L, streamId = 42L, epgChannelId = "news.test", limit = 6)
        val batch = repository.getProgramsForLiveStreams(7L, listOf(request), limit = 6)

        val stored = org.mockito.kotlin.argumentCaptor<List<com.streamvault.data.local.entity.ProgramEntity>>()
        verify(programDao, org.mockito.kotlin.times(2)).insertAll(stored.capture())
        val returned = listOf(single, batch.getValue(request)).map { (it as Result.Success).data.first().startTime }
        assertThat(returned).containsExactlyElementsIn(stored.allValues.map { it.first().startTime + 3_600_000L }).inOrder()
    }

    private suspend fun stubOnDemandGuide() {
        val provider = Provider(
            id = 7L,
            name = "Xtream",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://xtream.test",
            username = "user",
            password = "pass"
        )
        whenever(providerCapabilityResolver.snapshot(7L)).thenReturn(provider.toProviderSnapshot())
        whenever(preferencesRepository.getEpgTimeShiftMinutes(7L)).thenReturn(0)
        val guide = object : com.streamvault.domain.provider.GuideSource {
            override suspend fun getEpg(channelId: String): Result<List<com.streamvault.domain.model.Program>> =
                Result.success(emptyList())

            override suspend fun getShortEpg(
                channelId: String,
                limit: Int
            ): Result<List<com.streamvault.domain.model.Program>> = Result.success(
                listOf(
                    com.streamvault.domain.model.Program(
                        channelId = channelId,
                        title = "News",
                        startTime = 1_000L,
                        endTime = 2_000L,
                        providerId = 7L
                    )
                )
            )
        }
        val capabilities = mock<ProviderCapabilitySet>()
        whenever(capabilities.guide()).thenReturn(CapabilityResolution.Available(guide))
        whenever(providerCapabilityResolver.resolve(7L)).thenReturn(CapabilityResolution.Available(capabilities))
    }

    /** A saved provider whose stored password this device can no longer open. */
    private suspend fun stubUnreadableProvider(saved: Provider) {
        val metadata = saved.copy(password = "").toProviderSnapshot()
        whenever(credentialCrypto.decryptIfNeeded(any())).thenThrow(CredentialDecryptionException())
        whenever(providerSnapshotDao.findProviderIdByIdentityKey(any())).thenReturn(saved.id)
        whenever(providerDao.getById(saved.id)).thenReturn(saved.toEntity())
        whenever(providerDao.getAllSync()).thenReturn(listOf(saved.toEntity()))
        whenever(providerCapabilityResolver.snapshot(saved.id)).thenThrow(CredentialDecryptionException())
        whenever(providerCapabilityResolver.snapshotWithoutCredentials(saved.id)).thenReturn(metadata)
        whenever(providerSnapshotDao.getConfig(saved.id)).thenReturn(
            ProviderConfigEntity(
                providerId = saved.id,
                type = saved.type,
                schemaVersion = metadata.configuration.schemaVersion,
                configurationGeneration = 3L,
                identityKey = "identity",
                encryptedConfigJson = gson.toJson(metadata.configuration).replace("\"password\":\"\"", "\"password\":\"enc:v1:lost\""),
                updatedAt = 1L
            )
        )
        whenever(providerConfigRevisionDao.markCommitted(any(), any(), any())).thenReturn(1)
        whenever(
            syncManager.syncWithProviderOverride(
                any(), any(), anyOrNull(), anyOrNull(), any(), anyOrNull(), anyOrNull()
            )
        ).doSuspendableAnswer { invocation ->
            invocation.getArgument<(suspend () -> Unit)?>(6)?.invoke()
            Result.success(Unit)
        }
    }

    private suspend fun verifyNothingSaved() {
        verify(providerSnapshotDao, never()).commitConfiguration(any())
        verify(providerConfigRevisionDao, never()).upsert(any())
    }

    private val unreadableXtream = Provider(
        id = 5L, name = "Xtream", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com",
        username = "user", password = "lost", status = ProviderStatus.ACTIVE
    )

    private suspend fun editXtream(password: String) = repository.loginXtream(
        serverUrl = "https://example.com", username = "user", password = password, name = "", id = unreadableXtream.id
    )

    @Test
    fun `a new xtream password replaces an unreadable one`() = runTest {
        stubUnreadableProvider(unreadableXtream)
        whenever(xtreamApiService.authenticate(any(), any())).thenReturn(
            XtreamAuthResponse(XtreamUserInfo(auth = 1, status = "Active"), XtreamServerInfo())
        )

        editXtream("new-password")

        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        assertThat(committed.firstValue.providerId).isEqualTo(5L)
        assertThat(committed.firstValue.configurationGeneration).isEqualTo(4L)
        assertThat(gson.fromJson(committed.firstValue.encryptedConfigJson, XtreamConfig::class.java).password)
            .isEqualTo("new-password")
        verify(providerDao, never()).insert(any())
    }

    @Test
    fun `an xtream edit without a password asks for it when the saved one is unreadable`() = runTest {
        stubUnreadableProvider(unreadableXtream)

        val result = editXtream("")

        assertThat((result as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
        verify(xtreamApiService, never()).authenticate(any(), any())
        verifyNothingSaved()
    }

    @Test
    fun `a settings change never replaces an unreadable password with a blank one`() = runTest {
        stubUnreadableProvider(unreadableXtream)

        val result = repository.updateProvider(unreadableXtream.copy(password = "", name = "Renamed"))

        assertThat((result as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
        verifyNothingSaved()
    }

    @Test
    fun `an unreadable password does not stop startup names or the credential export`() = runTest {
        stubUnreadableProvider(unreadableXtream)

        repository.replaceOutdatedAutomaticNames()

        assertThat(repository.getAllProviderCredentials()).isEmpty()
    }

    @Test
    fun `a jellyfin login replaces an unreadable token and a refused blank one asks for the password`() = runTest {
        stubUnreadableProvider(
            Provider(
                id = 6L, name = "Home", type = ProviderType.JELLYFIN, serverUrl = "https://example.com",
                username = "dad", password = "lost", status = ProviderStatus.ACTIVE
            )
        )
        whenever(jellyfinProvider.authenticate(any(), any(), eq(""))).thenReturn(
            Result.error("refused", JellyfinHttpException("Jellyfin login failed with HTTP 401", 401))
        )
        whenever(jellyfinProvider.authenticate(any(), any(), eq("new-password"))).thenReturn(Result.success("new-token"))
        suspend fun edit(password: String) =
            repository.loginJellyfin(serverUrl = "https://example.com", username = "dad", password = password, name = "", id = 6L)

        assertThat((edit("") as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
        verifyNothingSaved()

        edit("new-password")
        val committed = argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(committed.capture())
        assertThat(gson.fromJson(committed.firstValue.encryptedConfigJson, JellyfinConfig::class.java).credential)
            .isEqualTo("new-token")
    }

    @Test
    fun `a stalker edit signs in with a new password and asks for it when left blank`() = runTest {
        StalkerProvider.clearSharedAuthCacheForTests()
        stubUnreadableProvider(
            Provider(
                id = 8L, name = "Portal", type = ProviderType.STALKER_PORTAL, serverUrl = "https://portal.example.com/c/",
                stalkerMacAddress = "00:1A:79:12:34:56", username = "user", password = "lost", status = ProviderStatus.ACTIVE
            )
        )
        whenever(stalkerApiService.authenticate(any())).thenReturn(Result.error("offline"))
        suspend fun edit(password: String) = repository.loginStalker(
            portalUrl = "https://portal.example.com/c/", macAddress = "00:1A:79:12:34:56", name = "Portal",
            username = "user", password = password, id = 8L
        )

        assertThat((edit("") as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
        verify(stalkerApiService, never()).authenticate(any())

        edit("new-password")
        val signIn = argumentCaptor<StalkerDeviceProfile>()
        verify(stalkerApiService, org.mockito.kotlin.atLeastOnce()).authenticate(signIn.capture())
        assertThat(signIn.firstValue.password).isEqualTo("new-password")
        StalkerProvider.clearSharedAuthCacheForTests()
    }
}
