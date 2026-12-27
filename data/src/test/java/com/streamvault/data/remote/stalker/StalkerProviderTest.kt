package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.util.FailedPlaybackLinks
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.StalkerPortalStateDao
import com.streamvault.data.local.dao.StalkerRemoteIdentityDao
import com.streamvault.data.local.entity.StalkerPortalStateEntity
import com.streamvault.data.local.entity.StalkerRemoteIdentityEntity
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.provider.toTypedConfiguration
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.PlaybackTransportMode
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SeriesCatalogOrigin
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.provider.GuideRequest
import com.streamvault.domain.model.StalkerBootstrapRecipe
import com.streamvault.domain.model.StalkerTransportGrant
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.model.StalkerTransportOrigin
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.junit.Before
import org.junit.Test
import java.util.Base64

class StalkerProviderTest {

@Before
    fun clearSharedAuthCache() {
        StalkerProvider.clearSharedAuthCacheForTests()
        StalkerProvider.clearResolvedStreamUrlCacheForTests()
    }

    private fun categoryReuseProvider(api: StalkerApiService, key: String? = null) = StalkerProvider(
        providerId = 7L, api = api, portalUrl = "https://portal.example.com/c/",
        macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en",
        resolvedCategoryHandoffKey = key
    )

    @Test
    fun coldUnifiedCategoryLookupsLoadTheCorrectCacheOnlyOnce() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("10", "Mixed"))
        )
        val source = categoryReuseProvider(api)
        val category = (source.getUnifiedVodCategories() as Result.Success).data.single()
        val before = api.vodCategoryCalls
        val cold = categoryReuseProvider(api)
        (1..24).map { async { cold.isWildcardCategory(ContentType.VOD, category.id) } }.awaitAll()
        assertThat(api.vodCategoryCalls - before).isEqualTo(1)
        cold.isWildcardCategory(ContentType.VOD, category.id)
        assertThat(api.vodCategoryCalls - before).isEqualTo(1)
    }

    @Test
    fun projectedCategoryDoesNotHideTheRestOfTheMovieCategoryList() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesCategories = listOf(StalkerCategoryRecord("10", "Series")),
            vodCategories = listOf(StalkerCategoryRecord("10", "Mixed"), StalkerCategoryRecord("11", "Movies"))
        )
        val source = categoryReuseProvider(api)
        val remaining = (source.getVodCategories() as Result.Success).data.single { it.name == "Movies" }
        val target = categoryReuseProvider(api)
        val series = (target.getSeriesCategories() as Result.Success).data.single()
        target.projectSeriesCategoryToVod(series.id)
        assertThat(target.projectVodCategoryToSeries(remaining.id)).isNotNull()
    }

    @Test
    fun layoutDetectionCategoriesAreConsumedOnceWithoutRepeatingDiscovery() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesCategories = listOf(StalkerCategoryRecord("20", "Series"))
        )
        val provider = categoryReuseProvider(api)
        assertThat((provider.authenticate() as Result.Success).data.catalogLayout).isEqualTo(CatalogLayout.SPLIT)
        val probeCalls = api.seriesCategoryCalls
        assertThat((provider.getSeriesCategories() as Result.Success).data.single().name).isEqualTo("Series")
        assertThat(api.seriesCategoryCalls).isEqualTo(probeCalls)
        provider.getSeriesCategories()
        assertThat(api.seriesCategoryCalls).isEqualTo(probeCalls + 1)
    }

    @Test
    fun authenticateWithDerivedIdentityPersistsFlagAndLiteralsButKeepsUserValues() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room", macDerivedIdentity = true)
        )
        val provider = StalkerProvider(
            providerId = 0L, api = api, portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en",
            serialNumber = "MYSERIAL"
        )
        val saved = (provider.authenticate() as Result.Success).data
        assertThat(saved.stalkerSerialNumber).isEqualTo("MYSERIAL")
        assertThat(saved.stalkerDeviceId)
            .isEqualTo("667094E7E8FF0347F6EC27A8E8115BE76E2AA9CD5C8F13C6FA00BCEDFAC02B41")
        assertThat(saved.stalkerDeviceId2)
            .isEqualTo("76BB47AD943CD405AE0D7B464481A95DAE3BF121E88D2C2AD0238B8335BD186D")
        assertThat(StalkerAdvancedOptionsCodec.decode(saved.stalkerAdvancedOptionsJson).macDerivedIdentity).isTrue()
    }

    @Test
    fun authenticateWithoutDerivedIdentityLeavesStoredIdentityBlank() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = StalkerProvider(
            providerId = 0L, api = api, portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en"
        )
        val saved = (provider.authenticate() as Result.Success).data
        assertThat(saved.stalkerSerialNumber).isEmpty()
        assertThat(saved.stalkerDeviceId).isEmpty()
        assertThat(saved.stalkerAdvancedOptionsJson).isEmpty()
    }

    @Test
    fun unifiedLayoutReusesSuccessfulVodProbe() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("10", "Mixed"))
        )
        val provider = categoryReuseProvider(api)
        assertThat((provider.authenticate() as Result.Success).data.catalogLayout).isEqualTo(CatalogLayout.UNIFIED_VOD)
        val probeCalls = api.vodCategoryCalls
        assertThat((provider.getUnifiedVodCategories() as Result.Success).data.single().name).isEqualTo("Mixed")
        assertThat(api.vodCategoryCalls).isEqualTo(probeCalls)
    }

    @Test
    fun categorySnapshotHandoffUsesValidatedSessionAndNormalMapping() = runTest {
        val sourceApi = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesCategories = listOf(StalkerCategoryRecord("20", "Resolved"))
        )
        val source = categoryReuseProvider(sourceApi)
        source.authenticate()
        source.handoffResolvedCategories("handoff")
        val targetApi = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val target = categoryReuseProvider(targetApi, "handoff")
        assertThat((target.getSeriesCategories() as Result.Success).data.single().name).isEqualTo("Resolved")
        assertThat(targetApi.restoreSessionCalls).isEqualTo(1)
        assertThat(targetApi.seriesCategoryCalls).isEqualTo(0)
        target.invalidateAuthentication()
        target.getSeriesCategories()
        assertThat(targetApi.seriesCategoryCalls).isEqualTo(1)
    }

    @Test
    fun categoryHandoffSurvivesNewProviderIdThroughExistingPersistedSession() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesCategories = listOf(StalkerCategoryRecord("20", "Resolved"))
        )
        val source = StalkerProvider(
            providerId = 0L, api = api, portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en"
        )
        val resolved = (source.authenticate() as Result.Success).data.copy(id = 25L, stalkerConfigurationGeneration = 1L)
        val config = resolved.toTypedConfiguration()
        val key = StalkerResolvedCategoryHandoff.key(25L, 1L, config as com.streamvault.domain.model.StalkerConfig)
        val store = StalkerPortalStateStore(FakePortalStateDao(), TestCredentialCrypto())
        val (session, profile) = source.validatedAuthenticationSnapshot()!!
        store.recordAuthentication(25L, session, profile, configurationGeneration = 1L)
        source.handoffResolvedCategories(key)
        val targetApi = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val target = StalkerProvider(
            providerId = 25L, api = targetApi, portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en",
            configurationGeneration = 1L, portalStateStore = store, catalogLayoutHint = resolved.catalogLayout,
            catalogLayoutDetectionVersionHint = resolved.catalogLayoutDetectionVersion,
            resolvedCategoryHandoffKey = key
        )
        assertThat(target.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat((target.getSeriesCategories() as Result.Success).data.single().name).isEqualTo("Resolved")
        assertThat(targetApi.authenticateCalls).isEqualTo(0)
        assertThat(targetApi.seriesCategoryCalls).isEqualTo(0)
    }

    @Test
    fun categoryLookupPreservesFirstMatchWhenIdAndNameDisagree() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            liveCategoryResults = ArrayDeque(listOf(Result.success(listOf(
                StalkerCategoryRecord("10", "News"), StalkerCategoryRecord("20", "Sports"),
                StalkerCategoryRecord("30", "SPORTS")
            )))),
            liveStreams = listOf(
                StalkerItemRecord("1", "Channel", categoryId = "20", categoryName = "NEWS", cmd = "ffmpeg http://localhost/ch/1_"),
                StalkerItemRecord("2", "Channel", categoryId = "30", categoryName = "sports", cmd = "ffmpeg http://localhost/ch/2_")
            )
        )
        val provider = categoryReuseProvider(api)
        provider.getLiveCategories()
        val rows = (provider.getLiveStreams() as Result.Success).data
        assertThat(rows.map { it.categoryName }).containsExactly("News", "Sports").inOrder()
    }

    @Test
    fun truncated_page_is_never_reported_complete() {
        val page = StalkerPagedResult(
            items = listOf("cached"),
            page = 200,
            totalPages = 200,
            advertisedTotalPages = 250,
            isTruncated = true,
            terminationReason = "page_limit",
            pageSize = 14
        )

        assertThat(page.isComplete).isFalse()
    }

    @Test
    fun getLiveStreams_resolves_bare_filename_logo_against_portal_install_root() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                liveStreams = listOf(
                    StalkerItemRecord(
                        id = "536",
                        name = "News One",
                        cmd = "ffmpeg http://localhost/ch/536_",
                        streamUrl = "http://localhost/ch/536_",
                        logoUrl = "536.png"
                    )
                )
            ),
            portalUrl = "http://portal.example/stalker_portal/server/load.php",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getLiveStreams()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.single().logoUrl)
            .isEqualTo("http://portal.example/stalker_portal/misc/logos/120/536.png")
    }

    @Test
    fun shortEpgRequest_triesXmlKeyWhenNumericPortalKeyIsEmpty() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            shortEpgByChannel = mapOf(
                "42" to emptyList(),
                "xml.channel" to listOf(
                    StalkerProgramRecord(
                        id = "1",
                        channelId = "xml.channel",
                        title = "Guide entry",
                        description = "",
                        startTimeMillis = 1_000L,
                        endTimeMillis = 2_000L
                    )
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getShortEpg(GuideRequest(streamId = 42L, epgChannelId = "xml.channel"))

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.single().title).isEqualTo("Guide entry")
    }

    @Test
    fun shortEpgRequest_prefersNumericPortalKeyWhenItHasPrograms() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            shortEpgByChannel = mapOf(
                "42" to listOf(
                    StalkerProgramRecord(
                        id = "1",
                        channelId = "42",
                        title = "Numeric guide entry",
                        description = "",
                        startTimeMillis = 1_000L,
                        endTimeMillis = 2_000L
                    )
                ),
                "xml.channel" to listOf(
                    StalkerProgramRecord(
                        id = "2",
                        channelId = "xml.channel",
                        title = "XML guide entry",
                        description = "",
                        startTimeMillis = 1_000L,
                        endTimeMillis = 2_000L
                    )
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getShortEpg(GuideRequest(streamId = 42L, epgChannelId = "xml.channel"))

        assertThat((result as Result.Success).data.single().title).isEqualTo("Numeric guide entry")
        assertThat(api.shortEpgCalls).containsExactly("42")
    }

    @Test
    fun shortEpgRequest_preservesNumericErrorWhenXmlFallbackIsEmpty() = runTest {
        val numericFailure = Result.error(
            message = "temporary portal failure",
            exception = IllegalStateException("temporary portal failure")
        )
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            shortEpgResultsByChannel = mapOf(
                "42" to numericFailure,
                "xml.channel" to Result.success(emptyList())
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getShortEpg(GuideRequest(streamId = 42L, epgChannelId = "xml.channel"))

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo("temporary portal failure")
        assertThat(api.shortEpgCalls).containsExactly("42", "xml.channel").inOrder()
    }

    @Test
    fun fullEpgRequest_usesNumericPortalKey() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            epgByChannel = mapOf(
                "42" to listOf(
                    StalkerProgramRecord(
                        id = "1",
                        channelId = "42",
                        title = "Full guide entry",
                        description = "",
                        startTimeMillis = 1_000L,
                        endTimeMillis = 2_000L
                    )
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getEpg(GuideRequest(streamId = 42L, epgChannelId = "xml.channel"))

        assertThat((result as Result.Success).data.single().title).isEqualTo("Full guide entry")
        assertThat(api.epgCalls).containsExactly("42")
    }

    @Test
    fun authenticate_treats_status_zero_as_partial_not_expired() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(
                    accountId = "758423",
                    accountName = "Room",
                    statusLabel = "0",
                    authAccess = false
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.status).isEqualTo(ProviderStatus.PARTIAL)
    }

    @Test
    fun authenticate_detects_unifiedVod_when_nativeSeriesIsEmpty_andVodExists() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                vodCategories = listOf(StalkerCategoryRecord("165", "Movies")),
                seriesCategories = emptyList()
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate() as Result.Success

        assertThat(result.data.catalogLayout).isEqualTo(CatalogLayout.UNIFIED_VOD)
        assertThat(result.data.catalogLayoutDetectionVersion)
            .isEqualTo(StalkerProvider.CATALOG_LAYOUT_DETECTION_VERSION)
    }

    @Test
    fun authenticate_detects_split_when_nativeSeriesCategoriesExist() = runTest {
        val provider = StalkerProvider(
            providerId = 8,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                vodCategories = listOf(StalkerCategoryRecord("10", "Movies")),
                seriesCategories = listOf(StalkerCategoryRecord("20", "Series"))
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:57",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate() as Result.Success

        assertThat(result.data.catalogLayout).isEqualTo(CatalogLayout.SPLIT)
    }

    @Test
    fun authenticate_retainsLastLayout_whenSeriesProbeFails() = runTest {
        val provider = StalkerProvider(
            providerId = 10,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                seriesCategoriesResult = Result.error("timeout")
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:59",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            catalogLayoutHint = CatalogLayout.UNIFIED_VOD,
            catalogLayoutDetectionVersionHint = 0
        )

        val result = provider.authenticate() as Result.Success

        assertThat(result.data.catalogLayout).isEqualTo(CatalogLayout.UNIFIED_VOD)
        assertThat(result.data.catalogLayoutDetectionVersion).isEqualTo(0)
    }

    @Test
    fun authenticate_treatsHttp200EmptyBody_asNoNativeSeriesSupport() = runTest {
        val provider = StalkerProvider(
            providerId = 13,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                vodCategories = listOf(StalkerCategoryRecord("10", "VOD")),
                seriesCategoriesResult = Result.error(
                    "Failed to load series categories",
                    StalkerApiError.EmptyBody("Portal returned an empty response for get_categories.")
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:63",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate() as Result.Success

        assertThat(result.data.catalogLayout).isEqualTo(CatalogLayout.UNIFIED_VOD)
        assertThat(result.data.catalogLayoutDetectionVersion)
            .isEqualTo(StalkerProvider.CATALOG_LAYOUT_DETECTION_VERSION)
    }

    @Test
    fun authenticate_keepsProvidersIsolated_whenTheirCatalogCapabilitiesDiffer() = runTest {
        fun provider(id: Long, seriesCategories: List<StalkerCategoryRecord>) = StalkerProvider(
            providerId = id,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                vodCategories = listOf(StalkerCategoryRecord("10", "VOD")),
                seriesCategories = seriesCategories
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:${id.toString().padStart(2, '0')}",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val unified = provider(11, emptyList()).authenticate() as Result.Success
        val split = provider(12, listOf(StalkerCategoryRecord("20", "Series"))).authenticate() as Result.Success

        assertThat(unified.data.catalogLayout).isEqualTo(CatalogLayout.UNIFIED_VOD)
        assertThat(split.data.catalogLayout).isEqualTo(CatalogLayout.SPLIT)
    }

    @Test
    fun vodPaging_classifiesSeriesMarker_withoutLeakingSeriesIntoMovies() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("124", "Anime Movies/Series")),
            vodPageItems = listOf(
                StalkerItemRecord(
                    id = "100",
                    name = "Movie",
                    streamUrl = "https://cdn.example.com/movie.mp4",
                    isSeries = false
                ),
                StalkerItemRecord(
                    id = "200",
                    name = "Series",
                    streamUrl = "https://cdn.example.com/series.mp4",
                    isSeries = true
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 9,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:58",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val movies = provider.getVodStreamsPage(null, 1) as Result.Success
        val series = provider.getSeriesListPage(null, 1) as Result.Success

        assertThat(movies.data.items.map { it.name }).containsExactly("Movie")
        assertThat(series.data.items.map { it.name }).containsExactly("Series")
        assertThat(movies.data.totalPages).isEqualTo(1)
        assertThat(series.data.totalPages).isEqualTo(1)
    }

    @Test
    fun splitVodPage_keepsMixedOrder_andMarksVodDerivedSeries() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("124", "Mixed")),
            vodPageItems = listOf(
                StalkerItemRecord(
                    id = "100",
                    name = "Movie A",
                    streamUrl = "https://cdn.example.com/movie-a.mp4",
                    isSeries = false
                ),
                StalkerItemRecord(
                    id = "200",
                    name = "Derived Series",
                    streamUrl = "https://cdn.example.com/series.mp4",
                    isSeries = true
                ),
                StalkerItemRecord(
                    id = "300",
                    name = "Movie B",
                    streamUrl = "https://cdn.example.com/movie-b.mp4",
                    isSeries = false
                )
            )
        )
        val provider = categoryReuseProvider(api)
        val movieCategory = (provider.getVodCategories() as Result.Success).data.single()
        val seriesCategoryId = checkNotNull(provider.projectVodCategoryToSeries(movieCategory.id))

        val page = (provider.getSplitVodPage(movieCategory.id, seriesCategoryId, 1) as Result.Success).data

        assertThat(page.items.map { it.rawItemId }).containsExactly("100", "200", "300").inOrder()
        assertThat(page.items.map { entry ->
            when (entry.item) {
                is VodCatalogItem.MovieItem -> "movie"
                is VodCatalogItem.SeriesItem -> "series"
            }
        }).containsExactly("movie", "series", "movie").inOrder()
        val derivedSeries = (page.items[1].item as VodCatalogItem.SeriesItem).series
        assertThat(derivedSeries.categoryId).isEqualTo(seriesCategoryId)
        assertThat(derivedSeries.catalogOrigin).isEqualTo(SeriesCatalogOrigin.VOD_DERIVED)
    }

    @Test
    fun seriesPage_fallsBackToVodItemsMarkedAsSeries_whenNativePageIsEmpty() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodItems = listOf(
                StalkerItemRecord(
                    id = "100",
                    name = "Movie",
                    streamUrl = "https://cdn.example.com/movie.mp4",
                    isSeries = false
                ),
                StalkerItemRecord(
                    id = "200",
                    name = "Derived Series",
                    streamUrl = "https://cdn.example.com/series.mp4",
                    isSeries = true
                )
            ),
            vodPageItems = listOf(
                StalkerItemRecord(
                    id = "100",
                    name = "Movie",
                    streamUrl = "https://cdn.example.com/movie.mp4",
                    isSeries = false
                ),
                StalkerItemRecord(
                    id = "200",
                    name = "Derived Series",
                    streamUrl = "https://cdn.example.com/series.mp4",
                    isSeries = true
                )
            )
        )
        val provider = categoryReuseProvider(api)

        val page = (provider.getSeriesListPage(categoryId = null, page = 1) as Result.Success).data

        assertThat(page.items.map { it.name }).containsExactly("Derived Series")
        assertThat(page.items.single().catalogOrigin).isEqualTo(SeriesCatalogOrigin.VOD_DERIVED)

        val listed = (provider.getSeriesList(categoryId = null) as Result.Success).data
        assertThat(listed.map { it.name }).containsExactly("Derived Series")
        assertThat(listed.single().catalogOrigin).isEqualTo(SeriesCatalogOrigin.VOD_DERIVED)
    }

    @Test
    fun unifiedVodPage_keepsMixedProviderOrder_andDefaultsMissingMarkerToMovie() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("124", "Mixed")),
            vodPageItems = listOf(
                StalkerItemRecord(id = "200", name = "Series A", isSeries = true),
                StalkerItemRecord(id = "100", name = "Unmarked Movie", streamUrl = "https://cdn.example.com/movie.mp4"),
                StalkerItemRecord(id = "201", name = "Series B", isSeries = true)
            )
        )
        val provider = StalkerProvider(
            providerId = 14,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:61",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        val category = (provider.getUnifiedVodCategories() as Result.Success).data.single()

        val page = (provider.getUnifiedVodPage(category.id, 1) as Result.Success).data

        assertThat(page.items.map { entry ->
            when (entry.item) {
                is com.streamvault.domain.model.VodCatalogItem.MovieItem -> "movie"
                is com.streamvault.domain.model.VodCatalogItem.SeriesItem -> "series"
            }
        }).containsExactly("series", "movie", "series").inOrder()
        assertThat(page.items.map { it.rawItemId }).containsExactly("200", "100", "201").inOrder()
        assertThat(page.items.map { entry ->
            when (val item = entry.item) {
                is com.streamvault.domain.model.VodCatalogItem.MovieItem -> item.movie.categoryId
                is com.streamvault.domain.model.VodCatalogItem.SeriesItem -> item.series.categoryId
            }
        }).containsExactly(category.id, category.id, category.id)
        assertThat(page.page).isEqualTo(1)
        assertThat(page.isComplete).isTrue()
    }

    @Test
    fun searchVodPage_forwardsQuery_andKeepsMixedResults() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodPageItems = listOf(
                StalkerItemRecord(
                    id = "100",
                    name = "Movie",
                    streamUrl = "https://cdn.example.com/movie.mp4",
                    isSeries = false
                ),
                StalkerItemRecord(id = "200", name = "Series", isSeries = true)
            )
        )
        val provider = StalkerProvider(
            providerId = 15,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:62",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.searchVodPage("  mix  ", 1)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.lastVodSearchQuery).isEqualTo("mix")
        assertThat((result as Result.Success).data.items.map { it.rawItemId })
            .containsExactly("100", "200").inOrder()
    }

    @Test
    fun authenticate_maps_expired_date_to_expired() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(
                    accountName = "Room",
                    expirationDate = 1L
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.status).isEqualTo(ProviderStatus.EXPIRED)
    }

    @Test
    fun past_or_zero_account_expiry_does_not_force_a_new_handshake_per_call() = runTest {
        listOf(0L, 1L).forEachIndexed { index, expiry ->
            val api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room", expirationDate = expiry)
            )
            val provider = StalkerProvider(
                providerId = 9_100L + index,
                api = api,
                portalUrl = "https://portal-expiry$index.example.com/c/",
                macAddress = "00:1A:79:12:91:0$index",
                deviceProfile = "MAG250",
                timezone = "UTC",
                locale = "en"
            )

            assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)
            assertThat(provider.getVodCategories()).isInstanceOf(Result.Success::class.java)
            assertThat(provider.getVodCategories()).isInstanceOf(Result.Success::class.java)

            assertThat(api.authenticateCalls).isEqualTo(1)
        }
    }

    @Test
    fun authenticate_clamps_non_positive_max_connections_to_one() = runTest {
        listOf(0, -3).forEach { reported ->
            val api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room", maxConnections = reported)
            )
            val provider = StalkerProvider(
                providerId = 7,
                api = api,
                portalUrl = "https://portal.example.com/c/",
                macAddress = "00:1A:79:12:34:56",
                deviceProfile = "MAG250",
                timezone = "UTC",
                locale = "en"
            )

            val result = provider.authenticate()

            assertThat(result).isInstanceOf(Result.Success::class.java)
            assertThat((result as Result.Success).data.maxConnections).isEqualTo(1)
        }
    }

    @Test
    fun authenticate_leaves_optional_identity_fields_empty_when_not_configured() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val authProfile = checkNotNull(api.lastAuthenticateProfile)
        assertThat(authProfile.serialNumber).isEmpty()
        assertThat(authProfile.deviceId).isEmpty()
        assertThat(authProfile.deviceId2).isEmpty()
        assertThat(authProfile.signature).isEmpty()
    }

    @Test
    fun authenticate_persistedProvider_disablesCompatibilityDiscovery() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)

        assertThat(checkNotNull(api.lastAuthenticateProfile).allowCompatibilityDiscovery).isFalse()
    }

    @Test
    fun authenticate_recovers_when_saved_endpoint_and_recipe_are_cooling_down() = runTest {
        val dao = FakePortalStateDao()
        val stateStore = StalkerPortalStateStore(dao, TestCredentialCrypto())
        dao.upsert(
            StalkerPortalStateEntity(
                providerId = 7L,
                workingEndpoint = "https://portal.example.com/server/load.php",
                bootstrapRecipe = StalkerBootstrapRecipe.GENERIC_SAFE.name,
                validatedAt = System.currentTimeMillis()
            )
        )
        stateStore.markEndpointUnhealthy(
            providerId = 7L,
            endpoint = "https://portal.example.com/server/load.php"
        )
        stateStore.markRecipeUnhealthy(
            providerId = 7L,
            recipe = StalkerBootstrapRecipe.GENERIC_SAFE.name
        )
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            authenticationFailuresBeforeSuccess = 1
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            portalStateStore = stateStore
        )

        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)
        assertThat(checkNotNull(api.lastAuthenticateProfile).allowCompatibilityDiscovery).isTrue()
    }

    @Test
    fun authenticate_ignores_an_endpoint_saved_for_earlier_settings() = runTest {
        val dao = FakePortalStateDao()
        dao.upsert(
            StalkerPortalStateEntity(
                providerId = 7L,
                workingEndpoint = "https://old.example.com/server/load.php",
                bootstrapRecipe = StalkerBootstrapRecipe.GENERIC_SAFE.name,
                validatedAt = System.currentTimeMillis(),
                configurationGeneration = 1L
            )
        )
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://new.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            configurationGeneration = 2L,
            portalStateStore = StalkerPortalStateStore(dao, TestCredentialCrypto())
        )

        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)

        assertThat(checkNotNull(api.lastAuthenticateProfile).portalUrl).contains("new.example.com")
    }

    @Test
    fun authenticate_unsavedProvider_allowsExplicitCompatibilityDiscovery() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = StalkerProvider(
            providerId = 0,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)

        assertThat(checkNotNull(api.lastAuthenticateProfile).allowCompatibilityDiscovery).isTrue()
    }

    @Test
    fun authenticate_reusesSessionAcrossEquivalentProviderInstances() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val firstProvider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        val secondProvider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(firstProvider.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat(secondProvider.authenticate()).isInstanceOf(Result.Success::class.java)

        assertThat(api.authenticateCalls).isEqualTo(1)
    }

    @Test
    fun authenticate_reusesSessionAcrossInstancesWithDifferentLearnedHints() = runTest {
        val activationApi = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val syncApi = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val activation = StalkerProvider(
            providerId = 21,
            api = activationApi,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(activation.authenticate()).isInstanceOf(Result.Success::class.java)

        val sync = StalkerProvider(
            providerId = 21,
            api = syncApi,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            portalFingerprintHint = com.streamvault.domain.model.StalkerPortalFingerprint.STRICT_MAG,
            magPresetHint = com.streamvault.domain.model.StalkerMagPreset.MAG254_STRICT,
            bootstrapRecipeHint = StalkerBootstrapRecipe.STRICT_MAG,
            endpointPreferenceHint = com.streamvault.domain.model.StalkerEndpointPreference.SERVER_LOAD,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.BOTH,
            deviceProfile = "MAG254",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(sync.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat(activationApi.authenticateCalls).isEqualTo(1)
        assertThat(syncApi.authenticateCalls).isEqualTo(0)
        assertThat(syncApi.restoreSessionCalls).isEqualTo(1)
    }

    @Test
    fun authenticate_resumesPersistedSessionAfterProcessRestartWithoutHandshake() = runTest {
        val dao = FakePortalStateDao()
        val store = StalkerPortalStateStore(dao, TestCredentialCrypto())
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val first = StalkerProvider(
            providerId = 22,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            portalStateStore = store
        )

        assertThat(first.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(1)

        StalkerProvider.clearSharedAuthCacheForTests()
        val restarted = StalkerProvider(
            providerId = 22,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            portalFingerprintHint = com.streamvault.domain.model.StalkerPortalFingerprint.STRICT_MAG,
            deviceProfile = "MAG254",
            timezone = "UTC",
            locale = "en",
            portalStateStore = store
        )

        assertThat(restarted.authenticate()).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(1)
        assertThat(api.restoreSessionCalls).isEqualTo(1)
    }

    @Test
    fun authenticate_skipsEndpointRepairRetryWhenThrottled() = runTest {
        val dao = FakePortalStateDao()
        val store = StalkerPortalStateStore(dao, TestCredentialCrypto())
        store.recordAuthentication(
            providerId = 23,
            session = StalkerSession(
                loadUrl = "https://portal.example.com/server/load.php",
                portalReferer = "https://portal.example.com/c/",
                token = "stale-token"
            ),
            profile = StalkerProviderProfile(accountName = "Room"),
            configurationGeneration = 0L
        )
        store.clearResumableAuth(23)
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            authenticationError = StalkerApiError.RateLimited()
        )
        val provider = StalkerProvider(
            providerId = 23,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            portalStateStore = store
        )

        val result = provider.authenticate()

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(api.authenticateCalls).isEqualTo(1)
    }

    @Test
    fun invalidateAuthenticationClearsSharedSessionForEquivalentProviderInstances() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val firstProvider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        val secondProvider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        assertThat(firstProvider.authenticate()).isInstanceOf(Result.Success::class.java)
        firstProvider.invalidateAuthentication()
        assertThat(secondProvider.authenticate()).isInstanceOf(Result.Success::class.java)

        assertThat(api.authenticateCalls).isEqualTo(2)
    }

    private fun staleTokenError(): Result<List<StalkerCategoryRecord>> = Result.error(
        "Portal token is invalid",
        StalkerApiError.Authorization("Portal token is invalid", portalReason = "not_valid_token")
    )

    private fun raceProvider(api: StalkerApiService) = StalkerProvider(
        providerId = 7,
        api = api,
        portalUrl = "https://portal.example.com/c/",
        macAddress = "00:1A:79:12:34:56",
        deviceProfile = "MAG250",
        timezone = "UTC",
        locale = "en"
    )

    @Test
    fun parallelAuthorizationFailuresOnTheSameStaleSessionCauseOneRehandshake() = runTest {
        val bothInFlight = kotlinx.coroutines.CompletableDeferred<Unit>()
        val arrivals = java.util.concurrent.atomic.AtomicInteger()
        // authenticate() itself probes the category endpoints, so arm the failure afterwards.
        var armed = false
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            uniqueTokens = true,
            categoriesInterceptor = { _, session ->
                if (armed && session.token == "token-1") {
                    if (arrivals.incrementAndGet() == 2) bothInFlight.complete(Unit)
                    bothInFlight.await()
                    staleTokenError()
                } else {
                    null
                }
            }
        )
        val provider = raceProvider(api)
        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)
        // Drain the category snapshot authenticate() hands over so later calls hit the API.
        provider.getVodCategories()
        provider.getLiveCategories()
        armed = true

        val results = listOf(
            async { provider.getVodCategories() },
            async { provider.getLiveCategories() }
        ).awaitAll()

        assertThat(results.all { it is Result.Success }).isTrue()
        // Initial handshake plus exactly one re-handshake for both failed requests.
        assertThat(api.authenticateCalls).isEqualTo(2)
    }

    @Test
    fun staleSessionFailureDoesNotInvalidateNewerSession() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val tokensSeenByVod = mutableListOf<String>()
        var armed = false
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            uniqueTokens = true,
            categoriesInterceptor = { type, session ->
                if (armed && type == ContentType.VOD) tokensSeenByVod += session.token
                if (armed && session.token == "token-1") {
                    // The VOD request stays in flight on the stale session until the live
                    // request has already replaced it.
                    if (type == ContentType.VOD) gate.await()
                    staleTokenError()
                } else {
                    null
                }
            }
        )
        val provider = raceProvider(api)
        assertThat(provider.authenticate()).isInstanceOf(Result.Success::class.java)

        // Drain the category snapshot authenticate() hands over so later calls hit the API.
        provider.getVodCategories()
        provider.getLiveCategories()
        armed = true
        val vod = async { provider.getVodCategories() }
        testScheduler.runCurrent()
        assertThat(provider.getLiveCategories()).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)

        gate.complete(Unit)
        assertThat(vod.await()).isInstanceOf(Result.Success::class.java)

        // The stale failure retried on the fresh session instead of wiping it.
        assertThat(api.authenticateCalls).isEqualTo(2)
        assertThat(tokensSeenByVod).containsExactly("token-1", "token-2").inOrder()
    }

    @Test
    fun getLiveCategories_reauthenticates_onceAfterTypedAuthorizationFailure() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            liveCategoryResults = ArrayDeque(
                listOf(
                    Result.error(
                        "Portal token is invalid",
                        StalkerApiError.Authorization("Portal token is invalid", portalReason = "not_valid_token")
                    ),
                    Result.success(emptyList())
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getLiveCategories()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)
    }

    @Test
    fun getLiveCategories_doesNotReauthenticate_for_non_authorization_errors() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            liveCategoryResults = ArrayDeque(
                listOf(
                    Result.error("Temporary playback link missing")
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getLiveCategories()

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(api.authenticateCalls).isEqualTo(1)
    }

    @Test
    fun getSeriesInfo_resolvesCollidingEpisodeRemoteIdsBeforeMapping() = runTest {
        val identityDao = FakeIdentityDao()
        val resolver = StalkerRemoteIdentityResolver(identityDao, DirectTransactionRunner)
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesDetails = StalkerSeriesDetails(
                series = StalkerItemRecord(id = "series-alpha", name = "Series"),
                seasons = listOf(
                    StalkerSeasonRecord(
                        seasonNumber = 1,
                        name = "Season 1",
                        episodes = listOf(
                            StalkerEpisodeRecord("ba", "Episode A", 1, 1),
                            StalkerEpisodeRecord("a\u0080", "Episode B", 2, 1)
                        )
                    )
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            identityResolver = resolver
        )

        val result = provider.getSeriesInfo("series-alpha")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val episodeIds = (result as Result.Success).data.seasons.single().episodes.map { episode -> episode.id }
        assertThat(episodeIds.toSet()).hasSize(2)
        assertThat(resolver.reverse(7L, ContentType.SERIES_EPISODE, episodeIds[0])).isEqualTo("ba")
        assertThat(resolver.reverse(7L, ContentType.SERIES_EPISODE, episodeIds[1])).isEqualTo("a\u0080")
    }

    @Test
    fun getVodStreamsPage_preservesRequestedCategoryWhenOnlyReverseIdentityIsCached() = runTest {
        val resolver = StalkerRemoteIdentityResolver(FakeIdentityDao(), DirectTransactionRunner)
        resolver.resolveAll(7L, ContentType.MOVIE, listOf("20"))
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                vodPageItems = listOf(
                    StalkerItemRecord(
                        id = "movie-1",
                        name = "Movie",
                        categoryName = "Action",
                        cmd = "ffmpeg http://cdn.example.com/movie.ts"
                    )
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            identityResolver = resolver
        )

        val result = provider.getVodStreamsPage(categoryId = 20L, page = 1)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val movie = (result as Result.Success).data.items.single()
        assertThat(movie.categoryId).isEqualTo(20L)
        assertThat(movie.categoryName).isEqualTo("Action")
    }

    @Test
    fun vodPagingRequestsOneBasedPagesWithoutSamplingPageZero() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodPageResultsByPage = mapOf(
                0 to stalkerVodPage(0, "last", "Last page"),
                1 to stalkerVodPage(1, "first", "First page"),
                2 to stalkerVodPage(2, "second", "Second page")
            )
        )
        val provider = categoryReuseProvider(api)
        val first = provider.getVodStreamsPage(categoryId = null, page = 1) as Result.Success
        val second = provider.getVodStreamsPage(categoryId = null, page = 2) as Result.Success
        assertThat(first.data.items.single().name).isEqualTo("First page")
        assertThat(second.data.items.single().name).isEqualTo("Second page")
        assertThat(api.vodPageRequests).containsExactly(1, 2).inOrder()
    }

    private fun stalkerVodPage(page: Int, id: String, title: String) = StalkerPagedItems(
        items = listOf(
            StalkerItemRecord(
                id = id,
                name = title,
                cmd = "ffmpeg http://cdn.example.com/$id.mp4"
            )
        ),
        page = page,
        totalPages = 3,
        pageSize = 1,
        advertisedTotalItems = 3,
        advertisedTotalPages = 3
    )

    @Test
    fun getSeriesListPage_preservesRequestedCategoryWhenOnlyReverseIdentityIsCached() = runTest {
        val resolver = StalkerRemoteIdentityResolver(FakeIdentityDao(), DirectTransactionRunner)
        resolver.resolveAll(7L, ContentType.SERIES, listOf("30"))
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                seriesPageItems = listOf(
                    StalkerItemRecord(
                        id = "series-1",
                        name = "Series",
                        categoryName = "Drama"
                    )
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            identityResolver = resolver
        )

        val result = provider.getSeriesListPage(categoryId = 30L, page = 1)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val series = (result as Result.Success).data.items.single()
        assertThat(series.categoryId).isEqualTo(30L)
        assertThat(series.categoryName).isEqualTo("Drama")
    }

    @Test
    fun unifiedBulkPagePreservesMovieAndSeriesCategories() = runTest {
        val source = categoryReuseProvider(FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodCategories = listOf(StalkerCategoryRecord("*", "All"), StalkerCategoryRecord("10", "Mixed")),
            vodPageItems = listOf(
                StalkerItemRecord(id = "1", name = "Movie", categoryId = "10", cmd = "http://cdn.example.com/1.mp4"),
                StalkerItemRecord(id = "2", name = "Series", categoryId = "10", isSeries = true)
            )
        ))
        val categories = (source.getUnifiedVodCategories() as Result.Success).data
        val result = source.getUnifiedVodPageUsingItemCategories(categories.first().id, 1) as Result.Success
        assertThat(result.data.items.map { entry -> when (val item = entry.item) {
            is VodCatalogItem.MovieItem -> item.movie.categoryId
            is VodCatalogItem.SeriesItem -> item.series.categoryId
        } }).containsExactly(categories.last().id, categories.last().id)
    }

    @Test
    fun nativeSeriesBulkPagePreservesEachItemsCategory() = runTest {
        val source = categoryReuseProvider(FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            seriesCategories = listOf(StalkerCategoryRecord("*", "All"), StalkerCategoryRecord("10", "Series")),
            seriesPageItems = listOf(StalkerItemRecord(id = "2", name = "Series", categoryId = "10", isSeries = true))
        ))
        val categories = (source.getSeriesCategories() as Result.Success).data
        val result = source.getNativeSeriesListPageUsingItemCategories(categories.first().id, 1) as Result.Success
        assertThat(result.data.items.single().categoryId).isEqualTo(categories.last().id)
    }

    @Test
    fun categoryMappingsSurviveLargeLiveIdentityCacheEviction() = runTest {
        val resolver = StalkerRemoteIdentityResolver(FakeIdentityDao(), DirectTransactionRunner)
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            liveStreams = (1..5_000).map {
                StalkerItemRecord(id = "$it", name = "Channel $it", categoryId = "10", cmd = "http://cdn.example.com/$it.ts")
            },
            vodCategories = (1..600).map { StalkerCategoryRecord("$it", "Movies $it") },
            seriesCategories = listOf(StalkerCategoryRecord("20", "Series"))
        )
        val provider = StalkerProvider(
            providerId = 7, api = api, portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56", deviceProfile = "MAG250", timezone = "UTC", locale = "en",
            identityResolver = resolver
        )
        provider.streamLiveStreams { }
        val categories = (provider.getVodCategories() as Result.Success).data
        assertThat(categories.map { it.id }).containsExactlyElementsIn((1L..600L).toList()).inOrder()
        categories.forEach { assertThat(provider.projectVodCategoryToSeries(it.id)).isNotNull() }
    }

    @Test
    fun streamLiveStreams_resolves_large_catalog_identities_in_batches() = runTest {
        val transactionRunner = CountingTransactionRunner()
        val resolver = StalkerRemoteIdentityResolver(FakeIdentityDao(), transactionRunner)
        val liveStreams = (1..1_001).map { id ->
            StalkerItemRecord(
                id = id.toString(),
                name = "Channel $id",
                categoryId = "10",
                cmd = "ffmpeg http://cdn.example.com/$id.ts"
            )
        }
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                liveStreams = liveStreams
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            identityResolver = resolver
        )
        val emitted = mutableListOf<Long>()

        val result = provider.streamLiveStreams { channel -> emitted += channel.streamId }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(emitted).hasSize(1_001)
        assertThat(transactionRunner.transactionCount).isEqualTo(3)
    }

    @Test
    fun getLiveStreams_maps_archive_capabilities_to_catch_up_fields() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                liveStreams = listOf(
                    StalkerItemRecord(
                        id = "1200",
                        name = "Archive TV",
                        cmd = "ffmpeg http://localhost/ch/1200_",
                        streamUrl = "http://localhost/ch/1200_",
                        portalCapabilities = StalkerPortalCapabilities(
                            archiveAvailable = true,
                            allowLocalTimeshift = true
                        ),
                        archiveAvailable = true
                    )
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.getLiveStreams()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        val channel = success.data.single()
        assertThat(channel.catchUpSupported).isTrue()
        assertThat(channel.catchUpSource).isNotEmpty()
    }

    @Test
    fun buildCatchUpUrls_returns_internal_archive_candidates_for_live_token() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room")),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.PLAY_LIVE,
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        val start = Instant.parse("2024-01-01T10:00:00Z").epochSecond
        val end = Instant.parse("2024-01-01T11:00:00Z").epochSecond
        val sourceStreamUrl = StalkerUrlFactory.buildInternalStreamUrl(
            providerId = 7,
            kind = StalkerStreamKind.LIVE,
            itemId = 1200L,
            cmd = "ffmpeg http://localhost/ch/1200_",
            playbackDescriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(archiveAvailable = true)
                )
            ),
        )

        val urls = provider.buildCatchUpUrls(
            streamId = 1200L,
            start = start,
            end = end,
            sourceStreamUrl = sourceStreamUrl,
            sourceCatchUpSource = sourceStreamUrl
        )

        assertThat(urls).isNotEmpty()
        val token = StalkerUrlFactory.parseInternalStreamUrl(urls.first())
        assertThat(token?.kind).isEqualTo(StalkerStreamKind.ARCHIVE)
        assertThat(token?.archiveStartSeconds).isEqualTo(start)
        assertThat(token?.archiveEndSeconds).isEqualTo(end)
    }

    @Test
    fun catch_up_of_a_recorded_channel_plays_the_portal_recording() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            archiveLinkResult = Result.success("http://storage.example.com/rec/77.ts")
        )
        val provider = plainChannelProvider(api)

        val token = StalkerUrlFactory.parseInternalStreamUrl(
            recordedChannelCatchUpUrls(provider, StalkerPortalCapabilities(archiveAvailable = true)).first()
        )!!
        val result = provider.resolvePlaybackInfo(
            kind = token.kind,
            descriptor = token.playbackDescriptor,
            archiveStartSeconds = token.archiveStartSeconds,
            archiveEndSeconds = token.archiveEndSeconds,
            portalArchiveItemId = token.itemId.takeIf { token.portalArchive }
        )

        assertThat((result as Result.Success).data.url).isEqualTo("http://storage.example.com/rec/77.ts")
        assertThat(api.archiveLinkChannels).containsExactly("1200")
        assertThat(api.createLinkCalls).isEqualTo(0)
    }

    @Test
    fun catch_up_looks_the_recording_up_by_the_portals_own_guide_time() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = plainChannelProvider(api)
        val liveUrl = StalkerUrlFactory.buildInternalStreamUrl(
            providerId = 7,
            kind = StalkerStreamKind.LIVE,
            itemId = 1200L,
            cmd = "ffmpeg http://localhost/ch/1200_",
            playbackDescriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(archiveAvailable = true)
                )
            )
        )

        val urls = provider.buildCatchUpUrls(
            com.streamvault.domain.provider.CatchUpRequest(
                streamId = 1200L,
                start = 10_000L,
                end = 13_600L,
                sourceStreamUrl = liveUrl,
                portalGuideStart = 6_400L
            )
        )
        val token = StalkerUrlFactory.parseInternalStreamUrl(urls.first())!!
        provider.resolvePlaybackInfo(
            kind = token.kind,
            descriptor = token.playbackDescriptor,
            archiveStartSeconds = token.archiveStartSeconds,
            archiveEndSeconds = token.archiveEndSeconds,
            portalArchiveItemId = token.itemId.takeIf { token.portalArchive },
            portalGuideStartSeconds = token.portalGuideStartSeconds
        )

        assertThat(api.archiveLinkStarts).containsExactly(6_400L)
        assertThat(token.archiveStartSeconds).isEqualTo(10_000L)
    }

    @Test
    fun catch_up_falls_back_to_the_rewritten_live_link_when_the_portal_has_no_recording() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        val provider = plainChannelProvider(api)

        val token = StalkerUrlFactory.parseInternalStreamUrl(
            recordedChannelCatchUpUrls(provider, StalkerPortalCapabilities(archiveAvailable = true)).first()
        )!!
        val result = provider.resolvePlaybackInfo(
            kind = token.kind,
            descriptor = token.playbackDescriptor,
            archiveStartSeconds = token.archiveStartSeconds,
            archiveEndSeconds = token.archiveEndSeconds,
            portalArchiveItemId = token.itemId.takeIf { token.portalArchive }
        )

        assertThat((result as Result.Success).data.url).contains("utc=${token.archiveStartSeconds}")
        assertThat(api.archiveLinkChannels).hasSize(1)
        assertThat(api.createLinkCalls).isEqualTo(1)
    }

    @Test
    fun catch_up_of_a_flussonic_channel_keeps_the_rewritten_link_first() = runTest {
        val provider = plainChannelProvider(
            FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        )

        val tokens = recordedChannelCatchUpUrls(
            provider,
            StalkerPortalCapabilities(archiveAvailable = true, flussonicTemporaryLink = true)
        ).map { StalkerUrlFactory.parseInternalStreamUrl(it)!! }

        assertThat(tokens.map { it.portalArchive }).containsExactly(false, true).inOrder()
    }

    private suspend fun recordedChannelCatchUpUrls(
        provider: StalkerProvider,
        capabilities: StalkerPortalCapabilities
    ): List<String> {
        val liveUrl = StalkerUrlFactory.buildInternalStreamUrl(
            providerId = 7,
            kind = StalkerStreamKind.LIVE,
            itemId = 1200L,
            cmd = "ffmpeg http://localhost/ch/1200_",
            playbackDescriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = capabilities
                )
            )
        )
        val start = Instant.parse("2024-01-01T10:00:00Z").epochSecond
        return provider.buildCatchUpUrls(
            streamId = 1200L,
            start = start,
            end = start + 3_600L,
            sourceStreamUrl = liveUrl,
            sourceCatchUpSource = liveUrl
        )
    }

    @Test
    fun buildCatchUpUrls_ignores_tokens_from_other_providers() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room")),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        val foreignToken = StalkerUrlFactory.buildInternalStreamUrl(
            providerId = 99,
            kind = StalkerStreamKind.LIVE,
            itemId = 1200L,
            cmd = "ffmpeg http://localhost/ch/1200_"
        )

        val urls = provider.buildCatchUpUrls(
            streamId = 1200L,
            start = Instant.parse("2024-01-01T10:00:00Z").epochSecond,
            end = Instant.parse("2024-01-01T11:00:00Z").epochSecond,
            sourceStreamUrl = foreignToken,
            sourceCatchUpSource = foreignToken
        )

        assertThat(urls).isEmpty()
    }

    @Test
    fun resolvePlaybackInfo_rejects_invalid_archive_window() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room")),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.ARCHIVE,
            descriptor = buildStalkerPlaybackDescriptor("ffmpeg http://localhost/ch/1200_"),
            archiveStartSeconds = 1_000L,
            archiveEndSeconds = 999L
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        val error = result as Result.Error
        assertThat(error.message).contains("end time after the start time")
    }

    @Test
    fun resolvePlaybackInfo_omits_authorization_for_play_live_temp_links() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=228556&extension=ts&play_token=abc123"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.CREATE_LINK,
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(
                        useHttpTemporaryLink = true,
                        nginxSecureLink = true
                    )
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.headers).doesNotContainKey("Authorization")
        assertThat(success.data.headers).containsKey("Referer")
        assertThat(success.data.headers).containsKey("Cookie")
        assertThat(success.data.headers).containsKey("X-User-Agent")
        assertThat(success.data.cookieMode).isNotEqualTo(com.streamvault.domain.model.StalkerCookieMode.NONE)
    }

    @Test
    fun resolvePlaybackInfo_uses_latest_api_cookie_snapshot_for_playback_headers() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://fdox.org:8080/play/live.php?stream=228556&play_token=abc123",
                currentCookieHeader = "PHPSESSID=fresh-session"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.CREATE_LINK,
            deviceProfile = "MAG322",
            timezone = "Europe/Amsterdam",
            locale = "en us",
            serialNumber = "serial-123",
            deviceId = "device-123",
            deviceId2 = "device-456",
            signature = "signature-789"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.headers["Cookie"]).contains("PHPSESSID=fresh-session")
        assertThat(success.data.headers["Cookie"]).contains("mac=00%3A1A%3A79%3A12%3A34%3A56")
        assertThat(success.data.headers["Cookie"]).contains("stb_lang=en%20us")
        assertThat(success.data.headers["Cookie"]).contains("timezone=Europe%2FAmsterdam")
        assertThat(success.data.headers["Cookie"]).doesNotContain("sn=")
        assertThat(success.data.headers["Cookie"]).doesNotContain("device_id=")
        assertThat(success.data.headers["Cookie"]).doesNotContain("device_id2=")
        assertThat(success.data.headers["Cookie"]).doesNotContain("signature=")
        assertThat(success.data.headers["Accept"]).isEqualTo("*/*")
        assertThat(success.data.headers["Connection"]).isEqualTo("keep-alive")
        assertThat(success.data.headers).doesNotContainKey("Host")
        assertThat(success.data.userAgent).isEqualTo("Lavf53.32.100")
        assertThat(success.data.allowInvalidSsl).isFalse()
        assertThat(success.data.transportPolicy).isNull()
    }

    @Test
    fun resolvePlaybackInfo_uses_mag_style_default_player_headers() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://cdn.example.com/live/stream.ts"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.CREATE_LINK,
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.userAgent).isEqualTo("Lavf53.32.100")
        assertThat(success.data.headers["Accept"]).isEqualTo("*/*")
        assertThat(success.data.headers["Connection"]).isEqualTo("keep-alive")
        assertThat(success.data.headers).doesNotContainKey("Host")
    }

    @Test
    fun resolvePlaybackInfo_applies_custom_header_overrides_and_user_agent_removal() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://fdox.org:8080/play/live.php?stream=228556&play_token=abc123"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            httpHeaders = "User-Agent: | Referer: | X-Test: enabled",
            stalkerAdvancedOptionsJson = StalkerAdvancedOptionsCodec.encode(
                StalkerAdvancedOptions(
                    proxyEnabled = true,
                    proxyHost = "127.0.0.1",
                    proxyPort = 8080
                )
            ),
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.CREATE_LINK,
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.userAgent).isNull()
        assertThat(success.data.allowInvalidSsl).isFalse()
        assertThat(success.data.transportPolicy).isNull()
        assertThat(success.data.proxyHost).isEqualTo("127.0.0.1")
        assertThat(success.data.proxyPort).isEqualTo(8080)
        assertThat(success.data.headers).doesNotContainKey("Referer")
        assertThat(success.data.headers["X-Test"]).isEqualTo("enabled")
    }

    @Test
    fun resolvePlaybackInfo_repairs_blank_live_stream_from_localhost_channel_command() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=&extension=ts&play_token=abc123"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT,
            cookieModeHint = com.streamvault.domain.model.StalkerCookieMode.CREATE_LINK,
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/61523_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.url).isEqualTo(
            "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=61523&extension=ts&play_token=abc123"
        )
    }

    @Test
    fun resolvePlaybackInfo_sends_absolute_portal_channel_commands_through_create_link() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=390414&extension=ts&play_token=abc123"
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://portal.example.com/ch/390414_"
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.url).contains("/play/live.php")
        assertThat(api.createLinkCalls).isEqualTo(1)
    }

    @Test
    fun resolvePlaybackInfo_corrects_stored_direct_mode_for_absolute_portal_channel_commands() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=390414&extension=ts&play_token=abc123"
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )
        val descriptor = StalkerPlaybackDescriptor(
            primaryMode = StalkerPlaybackMode.DIRECT_URL,
            candidates = listOf(
                StalkerCommandVariant(
                    cmd = "ffmpeg http://portal.example.com/ch/390414_",
                    playbackMode = StalkerPlaybackMode.DIRECT_URL
                )
            )
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = descriptor
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.createLinkCalls).isEqualTo(1)
    }

    @Test
    fun resolvePlaybackInfo_preserves_existing_movie_resolution_without_file_lookup() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodFiles = listOf(StalkerItemRecord(id = "3199303", name = "4K"))
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.MOVIE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(primaryCmd = "/media/568068.mpg")
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.vodFileLookupCalls).isEmpty()
        assertThat(api.createLinkCmds).containsExactly("/media/568068.mpg")
    }

    @Test
    fun resolvePlaybackInfo_uses_file_lookup_after_bare_movie_reports_nothing_to_play() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkResultsByCmd = mapOf(
                "/media/568068.mpg" to Result.error(
                    "nothing_to_play",
                    StalkerApiError.ContentUnavailable(portalReason = "nothing_to_play")
                ),
                "/media/file_3199303.mpg" to Result.success("http://cdn.example.com/movie.m3u8")
            ),
            vodFiles = listOf(StalkerItemRecord(id = "3199303", name = "4K"))
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.MOVIE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(primaryCmd = "/media/568068.mpg")
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.vodFileLookupCalls).containsExactly("568068")
        assertThat(api.createLinkCmds)
            .containsExactly("/media/568068.mpg", "/media/file_3199303.mpg")
            .inOrder()
        assertThat((result as Result.Success).data.url)
            .isEqualTo("http://cdn.example.com/movie.m3u8")
    }

    @Test
    fun resolvePlaybackInfo_continues_through_failed_file_rows() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkResultsByCmd = mapOf(
                "/media/568068.mpg" to Result.error(
                    "nothing_to_play",
                    StalkerApiError.ContentUnavailable(portalReason = "nothing_to_play")
                ),
                "/media/file_3199303.mpg" to Result.error(
                    "nothing_to_play",
                    StalkerApiError.ContentUnavailable(portalReason = "nothing_to_play")
                ),
                "/media/file_3199304.mpg" to Result.success("http://cdn.example.com/movie.m3u8")
            ),
            vodFiles = listOf(
                StalkerItemRecord(id = "3199303", name = "Broken 4K"),
                StalkerItemRecord(id = "3199303", name = "Duplicate Broken 4K"),
                StalkerItemRecord(id = "3199304", name = "Working 4K")
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.MOVIE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(primaryCmd = "/media/568068.mpg")
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.createLinkCmds)
            .containsExactly(
                "/media/568068.mpg",
                "/media/file_3199303.mpg",
                "/media/file_3199304.mpg"
            )
            .inOrder()
    }

    @Test
    fun resolvePlaybackInfo_keeps_legacy_variants_before_file_fallback() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkResultsByCmd = mapOf(
                "/media/568068.mpg" to Result.error(
                    "nothing_to_play",
                    StalkerApiError.ContentUnavailable(portalReason = "nothing_to_play")
                ),
                "/media/legacy-568068.mpg" to Result.success("http://cdn.example.com/legacy.m3u8"),
                "/media/file_3199303.mpg" to Result.success("http://cdn.example.com/file.m3u8")
            ),
            vodFiles = listOf(StalkerItemRecord(id = "3199303", name = "4K"))
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.MOVIE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "/media/568068.mpg",
                    alternateCommands = listOf("legacy" to "/media/legacy-568068.mpg")
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.createLinkCmds)
            .containsExactly("/media/568068.mpg", "/media/legacy-568068.mpg")
            .inOrder()
    }

    @Test
    fun resolvePlaybackInfo_retries_authentication_when_file_lookup_is_unauthorized() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            vodFilesResult = Result.error(
                "Portal token is invalid",
                StalkerApiError.Authorization("Portal token is invalid", portalReason = "not_valid_token")
            ),
            createLinkResultsByCmd = mapOf(
                "/media/568068.mpg" to Result.error(
                    "nothing_to_play",
                    StalkerApiError.ContentUnavailable(portalReason = "nothing_to_play")
                )
            )
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.MOVIE,
            descriptor = StalkerPlaybackDescriptor(
                primaryMode = StalkerPlaybackMode.MULTI_CMD,
                candidates = listOf(
                    StalkerCommandVariant(
                        cmd = "/media/568068.mpg",
                        playbackMode = StalkerPlaybackMode.LOCALHOST_CMD
                    )
                )
            )
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)
        assertThat(api.vodFileLookupCalls).containsExactly("568068", "568068")
    }

    @Test
    fun runtime_login_does_not_repeat_the_live_tv_acceptance_test() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))

        plainChannelProvider(api).getAccountProfile()

        assertThat(api.lastAuthenticateProfile?.requireCatalogValidation).isFalse()
    }

    @Test
    fun resolvePlaybackInfo_renews_the_session_once_for_a_plain_channel_with_a_dead_token() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            uniqueTokens = true,
            createLinkResultQueue = ArrayDeque(listOf(rejectedTokenLink()))
        )

        val result = plainChannelProvider(api).resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            cmd = "ffmpeg http://localhost/ch/1_"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)
        assertThat(api.createLinkCalls).isEqualTo(2)
    }

    @Test
    fun resolvePlaybackInfo_gives_up_after_one_session_renewal() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            uniqueTokens = true,
            createLinkResultsByCmd = mapOf("ffmpeg http://localhost/ch/1_" to rejectedTokenLink())
        )

        val result = plainChannelProvider(api).resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            cmd = "ffmpeg http://localhost/ch/1_"
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(api.authenticateCalls).isEqualTo(2)
        assertThat(api.createLinkCalls).isEqualTo(2)
    }

    private fun rejectedTokenLink(): Result<String> = Result.error(
        "Authorization failed.",
        StalkerApiError.Authorization("Authorization failed.")
    )

    @Test
    fun a_session_is_not_shared_between_different_device_serials() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))
        fun provider(serialNumber: String) = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en",
            serialNumber = serialNumber
        )

        provider("SERIAL-A").getAccountProfile()
        provider("SERIAL-B").getAccountProfile()

        assertThat(api.authenticateCalls).isEqualTo(2)
    }

    private fun plainChannelProvider(api: StalkerApiService) = StalkerProvider(
        providerId = 7,
        api = api,
        portalUrl = "https://portal.example.com/c/",
        macAddress = "00:1A:79:12:34:56",
        deviceProfile = "MAG322",
        timezone = "UTC",
        locale = "en"
    )

    @Test
    fun authenticate_persists_effective_learned_mag_identity() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(
                    accountName = "Room",
                    effectiveAuthMode = com.streamvault.domain.model.StalkerAuthMode.MAC_ONLY,
                    portalProfile = com.streamvault.domain.model.StalkerPortalProfile.MODULE_GATED,
                    portalFingerprint = com.streamvault.domain.model.StalkerPortalFingerprint.MODULE_GATED,
                    magPreset = com.streamvault.domain.model.StalkerMagPreset.MINISTRA_MODERN,
                    bootstrapRecipe = com.streamvault.domain.model.StalkerBootstrapRecipe.MODULE_GATED,
                    fingerprintEvidence = StalkerFingerprintEvidence(
                        endpointPreference = com.streamvault.domain.model.StalkerEndpointPreference.PORTAL,
                        cookieMode = com.streamvault.domain.model.StalkerCookieMode.BOTH,
                        playbackBackendHint = com.streamvault.domain.model.StalkerPlaybackBackendHint.TEMP_LINK_STRICT
                    )
                )
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.authenticate()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.stalkerMagPreset).isEqualTo(com.streamvault.domain.model.StalkerMagPreset.MINISTRA_MODERN)
        assertThat(success.data.stalkerDeviceProfile).isEqualTo("MAG322")
        assertThat(success.data.stalkerDeviceId).isEmpty()
        assertThat(success.data.stalkerSignature).isEmpty()
    }

    @Test
    fun resolvePlaybackInfo_dedicatedPlayerUserAgentOverridesCustomHeaderUserAgent() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://cdn.example.com/live.ts"
            ),
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            httpHeaders = "User-Agent: Header Agent/2.0",
            stalkerAdvancedOptionsJson = StalkerAdvancedOptionsCodec.encode(
                StalkerAdvancedOptions(
                    apiUserAgent = "API Agent/9.0",
                    playerUserAgent = "Player Agent/10.0"
                )
            ),
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = buildStalkerPlaybackDescriptor(
                primaryCmd = "ffmpeg http://portal.example.com/ch/390414_"
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.userAgent).isEqualTo("Player Agent/10.0")
        assertThat(success.data.headers).doesNotContainKey("User-Agent")
    }

    @Test
    fun resolvePlaybackInfo_does_not_reuse_cached_link_across_series_numbers() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=390414&extension=ts&play_token=abc123"
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )
        val descriptor = checkNotNull(buildStalkerPlaybackDescriptor("ffmpeg http://portal.example.com/ch/390414_"))

        provider.resolvePlaybackInfo(kind = StalkerStreamKind.LIVE, descriptor = descriptor, seriesNumber = 1)
        provider.resolvePlaybackInfo(kind = StalkerStreamKind.LIVE, descriptor = descriptor, seriesNumber = 2)
        assertThat(api.createLinkCalls).isEqualTo(2)

        // Same episode again is still served from the cache.
        provider.resolvePlaybackInfo(kind = StalkerStreamKind.LIVE, descriptor = descriptor, seriesNumber = 2)
        assertThat(api.createLinkCalls).isEqualTo(2)
    }

    @Test
    fun resolvePlaybackInfo_does_not_reuse_cached_link_across_archive_windows() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkUrl = "http://fdox.org:8080/play/live.php?mac=00:1A:79:BA:73:FA&stream=390414&extension=ts&play_token=abc123"
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = api,
            portalUrl = "https://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "UTC",
            locale = "en"
        )
        val descriptor = checkNotNull(buildStalkerPlaybackDescriptor("ffmpeg http://portal.example.com/ch/390414_"))

        provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.ARCHIVE, descriptor = descriptor,
            archiveStartSeconds = 1_700_000_000L, archiveEndSeconds = 1_700_003_600L
        )
        provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.ARCHIVE, descriptor = descriptor,
            archiveStartSeconds = 1_700_003_600L, archiveEndSeconds = 1_700_007_200L
        )
        assertThat(api.createLinkCalls).isEqualTo(2)
    }

    private class FakeStalkerApiService(
        private val profile: StalkerProviderProfile,
        private val liveStreams: List<StalkerItemRecord> = emptyList(),
        private val createLinkUrl: String = "http://cdn.example.com/stream.ts",
        private val currentCookieHeader: String = "",
        private val liveCategoryResults: ArrayDeque<Result<List<StalkerCategoryRecord>>> = ArrayDeque(),
        private val seriesDetails: StalkerSeriesDetails? = null,
        private val vodCategories: List<StalkerCategoryRecord> = emptyList(),
        private val seriesCategories: List<StalkerCategoryRecord> = emptyList(),
        private val vodCategoriesResult: Result<List<StalkerCategoryRecord>>? = null,
        private val seriesCategoriesResult: Result<List<StalkerCategoryRecord>>? = null,
        private val vodPageItems: List<StalkerItemRecord> = emptyList(),
        private val seriesPageItems: List<StalkerItemRecord> = emptyList(),
        private val vodItems: List<StalkerItemRecord> = emptyList(),
        private val shortEpgByChannel: Map<String, List<StalkerProgramRecord>> = emptyMap(),
        private val shortEpgResultsByChannel: Map<String, Result<List<StalkerProgramRecord>>> = emptyMap(),
        private val epgByChannel: Map<String, List<StalkerProgramRecord>> = emptyMap(),
        private var authenticationFailuresBeforeSuccess: Int = 0,
        private val authenticationError: Throwable? = null,
        private val vodFiles: List<StalkerItemRecord> = emptyList(),
        private val vodFilesResult: Result<List<StalkerItemRecord>>? = null,
        private val createLinkResultsByCmd: Map<String, Result<String>> = emptyMap(),
        private val createLinkResultQueue: ArrayDeque<Result<String>> = ArrayDeque(),
        private val archiveLinkResult: Result<String> = Result.error("no portal recording"),
        private val vodPageResultsByPage: Map<Int, StalkerPagedItems> = emptyMap(),
        private val uniqueTokens: Boolean = false,
        private val categoriesInterceptor: (suspend (ContentType, StalkerSession) -> Result<List<StalkerCategoryRecord>>?)? = null
    ) : StalkerApiService, StalkerRawVodPageApi {
        var createLinkCalls: Int = 0
            private set
        val archiveLinkChannels: MutableList<String> = mutableListOf()
        val archiveLinkStarts = mutableListOf<Long>()
        var seriesCategoryCalls: Int = 0
        var vodCategoryCalls: Int = 0
        var authenticateCalls: Int = 0
            private set
        var restoreSessionCalls: Int = 0
            private set
        var lastAuthenticateProfile: StalkerDeviceProfile? = null
            private set
        val shortEpgCalls: MutableList<String> = mutableListOf()
        val epgCalls: MutableList<String> = mutableListOf()
        val vodFileLookupCalls: MutableList<String> = mutableListOf()
        val vodPageRequests: MutableList<Int> = mutableListOf()
        val createLinkCmds: MutableList<String> = mutableListOf()
        var lastVodSearchQuery: String? = null

        override suspend fun authenticate(profile: StalkerDeviceProfile): Result<Pair<StalkerSession, StalkerProviderProfile>> {
            authenticateCalls += 1
            lastAuthenticateProfile = profile
            if (authenticationFailuresBeforeSuccess > 0) {
                authenticationFailuresBeforeSuccess -= 1
                return Result.error("authentication failed")
            }
            authenticationError?.let { error ->
                return Result.error(error.message.orEmpty(), error)
            }
            return Result.success(
                StalkerSession(
                    loadUrl = "https://portal.example.com/server/load.php",
                    portalReferer = "https://portal.example.com/c/",
                    token = if (uniqueTokens) "token-$authenticateCalls" else "token"
                ) to this.profile
            )
        }

        override suspend fun getLiveCategories(
            session: StalkerSession,
            profile: StalkerDeviceProfile
        ): Result<List<StalkerCategoryRecord>> {
            categoriesInterceptor?.invoke(ContentType.LIVE, session)?.let { return it }
            return liveCategoryResults.removeFirstOrNull() ?: Result.success(emptyList<StalkerCategoryRecord>())
        }

        override suspend fun getLiveStreams(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?
        ) = Result.success(liveStreams)

        override suspend fun streamLiveStreams(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            onItem: suspend (StalkerItemRecord) -> Unit
        ): Result<Int> {
            liveStreams.forEach { item -> onItem(item) }
            return Result.success(liveStreams.size)
        }

        override suspend fun getVodCategories(
            session: StalkerSession,
            profile: StalkerDeviceProfile
        ): Result<List<StalkerCategoryRecord>> {
            vodCategoryCalls++
            categoriesInterceptor?.invoke(ContentType.VOD, session)?.let { return it }
            return vodCategoriesResult ?: Result.success(vodCategories)
        }

        override suspend fun getVodStreams(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?
        ) = Result.success(vodItems)

        override suspend fun getVodStreamsPage(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?,
            page: Int
        ): Result<StalkerPagedItems> {
            vodPageRequests += page
            return Result.success(vodPageResultsByPage[page]?.copy(page = page)
                ?: StalkerPagedItems(vodPageItems, page, page, vodPageItems.size))
        }

        override suspend fun getVodStreamsPage(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?,
            page: Int,
            searchQuery: String?
        ) = run {
            lastVodSearchQuery = searchQuery
            vodPageRequests += page
            Result.success(vodPageResultsByPage[page]?.copy(page = page)
                ?: StalkerPagedItems(vodPageItems, page, page, vodPageItems.size))
        }

        override suspend fun getVodStreamsPageAtPortalPage(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?,
            portalPage: Int,
            searchQuery: String?
        ): Result<StalkerPagedItems> = if (searchQuery == null) {
            getVodStreamsPage(session, profile, categoryId, portalPage)
        } else {
            getVodStreamsPage(session, profile, categoryId, portalPage, searchQuery)
        }

        override suspend fun getVodFiles(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            movieId: String
        ): Result<List<StalkerItemRecord>> {
            vodFileLookupCalls += movieId
            return vodFilesResult ?: Result.success(vodFiles)
        }

        override suspend fun getSeriesCategories(
            session: StalkerSession,
            profile: StalkerDeviceProfile
        ): Result<List<StalkerCategoryRecord>> {
            seriesCategoryCalls++
            return seriesCategoriesResult ?: Result.success(seriesCategories)
        }

        override suspend fun getSeries(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?
        ) = Result.success(emptyList<StalkerItemRecord>())

        override suspend fun getSeriesPage(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            categoryId: String?,
            page: Int
        ) = Result.success(StalkerPagedItems(seriesPageItems, page, page, seriesPageItems.size))

        override suspend fun getSeriesDetails(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            seriesId: String
        ) = Result.success(
            seriesDetails ?: StalkerSeriesDetails(
                series = StalkerItemRecord(id = seriesId, name = "Series"),
                seasons = emptyList()
            )
        )

        override suspend fun getShortEpg(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            channelId: String,
            limit: Int
        ): Result<List<StalkerProgramRecord>> {
            shortEpgCalls += channelId
            return shortEpgResultsByChannel[channelId]
                ?: Result.success(shortEpgByChannel[channelId].orEmpty())
        }

        override suspend fun getEpg(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            channelId: String
        ): Result<List<StalkerProgramRecord>> {
            epgCalls += channelId
            return Result.success(epgByChannel[channelId].orEmpty())
        }

        override suspend fun getBulkEpg(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            periodHours: Int
        ) = Result.success(emptyList<StalkerProgramRecord>())

        override suspend fun streamBulkEpg(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            periodHours: Int,
            onProgram: suspend (StalkerProgramRecord) -> Unit
        ) = Result.success(0)

        override suspend fun streamEpg(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            channelId: String,
            periodHours: Int,
            onProgram: suspend (StalkerProgramRecord) -> Unit
        ) = Result.success(0)

        override suspend fun createArchiveLink(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            channelId: String,
            startSeconds: Long
        ): Result<String> {
            archiveLinkChannels += channelId
            archiveLinkStarts += startSeconds
            return archiveLinkResult
        }

        override suspend fun createLink(
            session: StalkerSession,
            profile: StalkerDeviceProfile,
            kind: StalkerStreamKind,
            cmd: String,
            seriesNumber: Int?,
            archiveStartSeconds: Long?,
            archiveEndSeconds: Long?
        ): Result<String> {
            createLinkCalls += 1
            createLinkCmds += cmd
            createLinkResultQueue.removeFirstOrNull()?.let { return it }
            return createLinkResultsByCmd[cmd] ?: Result.success(createLinkUrl)
        }

        override fun currentCookieHeader(session: StalkerSession): String = currentCookieHeader

        override fun restoreSession(session: StalkerSession, profile: StalkerDeviceProfile) {
            restoreSessionCalls += 1
        }
    }

    private class FakePortalStateDao : StalkerPortalStateDao {
        private val rows = mutableMapOf<Long, StalkerPortalStateEntity>()

        override suspend fun get(providerId: Long): StalkerPortalStateEntity? = rows[providerId]

        override suspend fun upsert(entity: StalkerPortalStateEntity) {
            rows[entity.providerId] = entity
        }

        override suspend fun invalidate(providerId: Long): Int = if (rows.remove(providerId) != null) 1 else 0
    }

    private class TestCredentialCrypto : CredentialCrypto {
        override fun encryptIfNeeded(value: String): String =
            "enc:test:" + Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

        override fun decryptIfNeeded(value: String): String =
            String(Base64.getDecoder().decode(value.removePrefix("enc:test:")), Charsets.UTF_8)
    }

    @Test
    fun resolvePlaybackInfo_applies_accepted_http_only_to_the_granted_origin() = runTest {
        val grant = StalkerTransportGrant(
            mode = StalkerTransportMode.USER_ACCEPTED_HTTP,
            origin = StalkerTransportOrigin("http", "portal.example.com", 8080),
            consentedAt = 42L
        )
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://portal.example.com:8080/live/stream.ts"
            ),
            portalUrl = "http://portal.example.com:8080/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "Europe/Amsterdam",
            locale = "en",
            transportGrant = grant
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        ) as Result.Success

        assertThat(result.data.allowInvalidSsl).isFalse()
        assertThat(result.data.transportPolicy?.mode)
            .isEqualTo(PlaybackTransportMode.USER_ACCEPTED_HTTP)
        assertThat(result.data.transportPolicy?.origin).isEqualTo(grant.origin)
    }

@Test
    fun resolvePlaybackInfo_plays_cleartext_cdn_stream_on_a_different_origin_than_the_portal_consent() = runTest {
        val provider = StalkerProvider(
            providerId = 7,
            api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://cdn.example.com/live/stream.ts"
            ),
            portalUrl = "http://portal.example.com/c/",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG322",
            timezone = "Europe/Amsterdam",
            locale = "en",
            transportGrant = StalkerTransportGrant(
                mode = StalkerTransportMode.USER_ACCEPTED_HTTP,
                origin = StalkerTransportOrigin("http", "portal.example.com", 80),
                consentedAt = 42L
            )
        )

        val result = provider.resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://localhost/ch/1200_",
                    capabilities = StalkerPortalCapabilities(useHttpTemporaryLink = true)
                )
            )
        )

        // Cleartext IPTV streams commonly come from a different origin than the (often HTTPS)
        // portal, and the portal already authenticated the resolved URL via create_link, so a
        // matching portal consent is no longer required for playback.
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val success = result as Result.Success
        assertThat(success.data.url).isEqualTo("http://cdn.example.com/live/stream.ts")
    }

    @Test
    fun resolvePlaybackInfo_asks_create_link_first_for_a_flagged_channel_with_a_real_host() = runTest {
        listOf(
            StalkerPortalCapabilities(useHttpTemporaryLink = true),
            StalkerPortalCapabilities(useLoadBalancing = true)
        ).forEachIndexed { index, capabilities ->
            val api = FakeStalkerApiService(
                profile = StalkerProviderProfile(accountName = "Room"),
                createLinkUrl = "http://edge.example.com/token/$index.ts"
            )

            val result = linkTestProvider(api).resolvePlaybackInfo(
                kind = StalkerStreamKind.LIVE,
                descriptor = checkNotNull(
                    buildStalkerPlaybackDescriptor(
                        primaryCmd = "ffmpeg http://stream.example.com:8080/flagged$index",
                        capabilities = capabilities
                    )
                )
            )

            assertThat(api.createLinkCalls).isEqualTo(1)
            assertThat((result as Result.Success).data.url).isEqualTo("http://edge.example.com/token/$index.ts")
        }
    }

    @Test
    fun resolvePlaybackInfo_plays_the_direct_address_when_create_link_fails_for_a_flagged_channel() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkResultQueue = ArrayDeque(listOf(Result.error("link_fault")))
        )

        val result = linkTestProvider(api).resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            descriptor = checkNotNull(
                buildStalkerPlaybackDescriptor(
                    primaryCmd = "ffmpeg http://stream.example.com:8080/fallback",
                    capabilities = StalkerPortalCapabilities(useLoadBalancing = true)
                )
            )
        )

        assertThat(api.createLinkCalls).isEqualTo(1)
        assertThat((result as Result.Success).data.url).isEqualTo("http://stream.example.com:8080/fallback")
    }

    @Test
    fun resolvePlaybackInfo_keeps_an_unflagged_channel_with_a_real_host_direct() = runTest {
        val api = FakeStalkerApiService(profile = StalkerProviderProfile(accountName = "Room"))

        val result = linkTestProvider(api).resolvePlaybackInfo(
            kind = StalkerStreamKind.LIVE,
            cmd = "ffmpeg http://stream.example.com:8080/unflagged"
        )

        assertThat(api.createLinkCalls).isEqualTo(0)
        assertThat((result as Result.Success).data.url).isEqualTo("http://stream.example.com:8080/unflagged")
    }

    @Test
    fun resolvePlaybackInfo_gets_a_new_link_after_the_cached_one_failed() = runTest {
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            createLinkResultQueue = ArrayDeque(
                listOf(
                    Result.success("http://edge.example.com/once.ts?play_token=1"),
                    Result.success("http://edge.example.com/once.ts?play_token=2")
                )
            )
        )
        val provider = linkTestProvider(api)
        suspend fun resolvedUrl() = (
            provider.resolvePlaybackInfo(
                kind = StalkerStreamKind.LIVE,
                cmd = "ffmpeg http://localhost/ch/90909_"
            ) as Result.Success
            ).data.url

        val first = resolvedUrl()
        // Preview and then fullscreen share the link while it works.
        assertThat(resolvedUrl()).isEqualTo(first)
        assertThat(api.createLinkCalls).isEqualTo(1)

        FailedPlaybackLinks.report(first)

        assertThat(resolvedUrl()).isEqualTo("http://edge.example.com/once.ts?play_token=2")
        assertThat(api.createLinkCalls).isEqualTo(2)
    }

    @Test
    fun getLiveStreams_keeps_the_portals_recording_length_as_catch_up_days() = runTest {
        fun channel(id: String, hours: Int?, archive: Boolean = true) = StalkerItemRecord(
            id = id,
            name = "Channel $id",
            cmd = "ffmpeg http://localhost/ch/${id}_",
            archiveAvailable = archive,
            archiveDurationHours = hours
        )
        val api = FakeStalkerApiService(
            profile = StalkerProviderProfile(accountName = "Room"),
            liveStreams = listOf(
                channel("1", 24),
                channel("2", 25),
                channel("3", null),
                channel("4", 0),
                channel("5", 48, archive = false)
            )
        )

        val result = linkTestProvider(api).getLiveStreams()

        assertThat((result as Result.Success).data.map { it.catchUpDays })
            .containsExactly(1, 2, 0, 0, 0).inOrder()
    }

    private fun linkTestProvider(api: StalkerApiService) = StalkerProvider(
        providerId = 7,
        api = api,
        portalUrl = "https://portal.example.com/c/",
        macAddress = "00:1A:79:12:34:56",
        deviceProfile = "MAG322",
        timezone = "UTC",
        locale = "en"
    )

    private object DirectTransactionRunner : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }

    private class CountingTransactionRunner : DatabaseTransactionRunner {
        var transactionCount = 0
            private set

        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            transactionCount += 1
            return block()
        }
    }

    private class FakeIdentityDao : StalkerRemoteIdentityDao {
        private val rows = mutableListOf<StalkerRemoteIdentityEntity>()

        override suspend fun getByRawIds(providerId: Long, contentType: String, rawIds: List<String>) =
            rows.filter { it.providerId == providerId && it.contentType.name == contentType && it.rawId in rawIds }

        override suspend fun getBySurrogateIds(providerId: Long, contentType: String, surrogateIds: List<Long>) =
            rows.filter { it.providerId == providerId && it.contentType.name == contentType && it.surrogateId in surrogateIds }

        override suspend fun insertAll(entities: List<StalkerRemoteIdentityEntity>): List<Long> =
            entities.map { entity ->
                if (rows.any { it.providerId == entity.providerId && it.contentType == entity.contentType &&
                        (it.rawId == entity.rawId || it.surrogateId == entity.surrogateId) }) -1L
                else { insert(entity); rows.size.toLong() }
            }

        override suspend fun getByRawId(providerId: Long, contentType: String, rawId: String) =
            rows.firstOrNull { row ->
                row.providerId == providerId && row.contentType.name == contentType && row.rawId == rawId
            }

        override suspend fun getBySurrogateId(providerId: Long, contentType: String, surrogateId: Long) =
            rows.firstOrNull { row ->
                row.providerId == providerId && row.contentType.name == contentType && row.surrogateId == surrogateId
            }

        override suspend fun maxAllocatedSurrogate(providerId: Long, contentType: String, floor: Long): Long? =
            rows.filter { row ->
                row.providerId == providerId && row.contentType.name == contentType && row.surrogateId >= floor
            }.maxOfOrNull(StalkerRemoteIdentityEntity::surrogateId)

        override suspend fun insert(entity: StalkerRemoteIdentityEntity) {
            check(rows.none { row ->
                row.providerId == entity.providerId && row.contentType == entity.contentType &&
                    (row.rawId == entity.rawId || row.surrogateId == entity.surrogateId)
            })
            rows += entity
        }
    }
}
