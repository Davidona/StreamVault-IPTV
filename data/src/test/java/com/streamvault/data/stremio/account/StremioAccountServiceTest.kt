package com.streamvault.data.stremio.account

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.*
import com.streamvault.domain.repository.*
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import org.mockito.kotlin.*

class StremioAccountServiceTest {
    private val now=1_800_000_000_000L
    private val addon=StremioAddon(1,"https://metadata.test/manifest.json","fixture","Fixture","1")
    private val addonFlow=MutableStateFlow(listOf(addon))
    private val history=MutableStateFlow<List<StremioPlaybackHistory>>(emptyList())
    private val addons=mock<StremioAddonRepository>()
    private val histories=mock<StremioPlaybackHistoryRepository>()
    private val server=MockWebServer()
    private val store=MemoryStore()
    private var cloud=JsonArray()
    private var collection=JsonArray()
    private var uploadFailure=false
    private var readFailure=false
    private var privateMode=false
    private var clearedAt=0L
    private var accountId="account-one"
    private val uploaded=mutableListOf<JsonObject>()
    private lateinit var service:StremioAccountService

    private class MemoryStore:StremioAccountStore {
        var value=JsonObject()
        override fun read()=value.deepCopy()
        override fun write(value:JsonObject) { this.value=value.deepCopy() }
        override fun clear() { value=JsonObject() }
    }

    @Before fun before()=runBlocking {
        whenever(addons.observeAddons()).thenReturn(addonFlow)
        whenever(histories.observeHistory()).thenReturn(history)
        whenever(addons.getAddon(any())).thenAnswer { addonFlow.value.firstOrNull { a -> a.id==it.getArgument<Long>(0) } }
        whenever(addons.getManifest(any())).thenReturn(StremioManifest("fixture","Fixture","1",
            resources=listOf(StremioManifestResource(StremioResourceKind.META))))
        whenever(addons.setCatalogEnabled(any(),any(),any())).thenAnswer { call ->
            val key=call.getArgument<String>(1);val enabled=call.getArgument<Boolean>(2)
            addonFlow.value=addonFlow.value.map { it.copy(catalogSettings=it.catalogSettings+(key to enabled)) };Result.success(Unit)
        }
        whenever(histories.get(any())).thenAnswer { call -> history.value.firstOrNull { it.contentKey==call.getArgument<String>(0) } }
        whenever(histories.saveAll(any())).thenAnswer { call ->
            val rows=call.getArgument<List<StremioPlaybackHistory>>(0)
            history.value=(history.value+rows).associateBy { it.contentKey }.values.toList();Result.success(Unit)
        }
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                return when(request.requestUrl!!.encodedPath.substringAfterLast('/')) {
                    "create" -> ok(jsonObject("code" to "device-code","link" to "https://link.stremio.com/?code=device-code"))
                    "read" -> if(readFailure) MockResponse().setResponseCode(503) else ok(jsonObject("authKey" to "transfer-token"))
                    "loginWithToken" -> ok(jsonObject("authKey" to "own-token","user" to jsonObject("_id" to accountId,"email" to "fixture@example.test")))
                    "addonCollectionGet" -> ok(jsonObject("addons" to collection))
                    "datastoreGet" -> ok(cloud)
                    "datastorePut" -> {
                        val body=JsonParser.parseString(request.body.readUtf8()).asJsonObject
                        uploaded+=body.getAsJsonArray("changes").map { it.asJsonObject }
                        if(uploadFailure) MockResponse().setResponseCode(503) else ok(jsonObject("success" to true))
                    }
                    "logout" -> ok(jsonObject("success" to true))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        service=StremioAccountService(StremioAccountApi(OkHttpClient(),server.url("/api/").toString(),server.url("/link/").toString()),store,addons,histories,{now},{!privateMode},{clearedAt})
    }
    @After fun after() { server.shutdown() }
    private fun ok(value:com.google.gson.JsonElement)=MockResponse().setBody(jsonObject("result" to value).toString())
    private fun session(baseline:JsonObject=JsonObject(),remote:JsonObject=JsonObject()) {
        store.value=jsonObject("authKey" to "own-token","userId" to "account-one","connectedAt" to now-10_000,"baseline" to baseline,"remote" to remote)
    }
    private fun movie(position:Long=15_000)=StremioPlaybackHistory("stremio:global:movie:tt123","movie","tt123",title="Movie",
        resumePositionMs=position,totalDurationMs=60_000,lastWatchedAt=now,catalogOriginKey=addon.installFingerprint())
    private fun cloudMovie(modified:Long=now-20_000)=jsonObject("_id" to "tt123","name" to "Cloud movie","type" to "movie",
        "removed" to false,"temp" to false,"_mtime" to Instant.ofEpochMilli(modified).toString(),"serverExtra" to "keep",
        "state" to jsonObject("video_id" to "tt123","timeOffset" to 40_000,"duration" to 60_000,
            "lastWatched" to Instant.ofEpochMilli(modified).toString(),"timesWatched" to 0,"flaggedWatched" to 0,"unknownState" to "keep"))

    @Test fun linkingExchangesTheTransferTokenAndDoesNotUploadUnrelatedExistingLocalData()=runBlocking {
        history.value=listOf(movie())
        service.beginLink();assertEquals("device-code",service.state.value.linkCode)
        service.pollLink()
        assertTrue(service.state.value.connected)
        assertEquals("own-token",store.value.text("authKey"))
        assertFalse(store.value.toString().contains("transfer-token"))
        assertTrue(uploaded.isEmpty())
        val requests=(0 until server.requestCount).map { server.takeRequest() }
        val exchange=requests.single { it.path=="/api/loginWithToken" }
        val body=JsonParser.parseString(exchange.body.readUtf8()).asJsonObject
        assertEquals("LoginWithToken",body.text("type"));assertEquals("transfer-token",body.text("token"))
    }
    @Test fun firstSyncKeepsNewerLocalProgressAndUploadsIt()=runBlocking {
        history.value=listOf(movie());cloud.add(cloudMovie())
        service.beginLink();service.pollLink()
        assertEquals(15_000L,history.value.single().resumePositionMs)
        val change=uploaded.single()
        assertEquals(15_000L,change.getAsJsonObject("state").number("timeOffset"))
        assertFalse(change.flag("removed"))
        assertEquals("keep",change.text("serverExtra"))
        assertTrue(addonFlow.value.single().catalogSettings[stremioLibraryKey(StremioMediaType.MOVIE,"tt123")]!!)
    }
    @Test fun anUnrelatedCloudChangeKeepsTheProgressWatchedLaterOnThisDevice()=runBlocking {
        history.value=listOf(movie());cloud.add(cloudMovie())
        session()
        assertTrue(service.sync())
        // The same older progress, with another name.
        cloud.set(0,cloudMovie().apply { addProperty("name","Renamed") })
        assertTrue(service.sync())
        assertEquals(15_000L,history.value.single().resumePositionMs)
    }
    @Test fun firstSyncDoesNotLetAnOlderRemovedCloudItemDropLocalProgressOrSave()=runBlocking {
        val key=stremioLibraryKey(StremioMediaType.MOVIE,"tt123")
        addonFlow.value=listOf(addon.copy(catalogSettings=mapOf(key to true)))
        history.value=listOf(movie())
        cloud.add(cloudMovie().apply { addProperty("removed",true);addProperty("_mtime",Instant.ofEpochMilli(now+5_000).toString()) })
        session()
        assertTrue(service.sync())
        assertEquals(15_000L,history.value.single().resumePositionMs)
        assertTrue(addonFlow.value.single().catalogSettings[key]!!)
        assertFalse(uploaded.single().flag("removed"))
    }
    @Test fun firstSyncImportsNewerCloudProgressButKeepsTheLocalSave()=runBlocking {
        val key=stremioLibraryKey(StremioMediaType.MOVIE,"tt123")
        addonFlow.value=listOf(addon.copy(catalogSettings=mapOf(key to true)))
        history.value=listOf(movie().copy(lastWatchedAt=now-50_000))
        cloud.add(cloudMovie().apply { addProperty("removed",true) })
        session()
        assertTrue(service.sync())
        assertEquals(40_000L,history.value.single().resumePositionMs)
        assertTrue(addonFlow.value.single().catalogSettings[key]!!)
        assertFalse(uploaded.single().flag("removed"))
        assertEquals(40_000L,uploaded.single().getAsJsonObject("state").number("timeOffset"))
    }
    @Test fun firstSyncKeepsLocalProgressWhenTheCloudTimeCannotBeRead()=runBlocking {
        history.value=listOf(movie().copy(lastWatchedAt=now-50_000))
        cloud.add(cloudMovie().apply { getAsJsonObject("state").addProperty("lastWatched","yesterday") })
        session()
        assertTrue(service.sync())
        assertEquals(15_000L,history.value.single().resumePositionMs)
    }
    @Test fun cloudLibraryAndProgressImportWithCanonicalIdentity()=runBlocking {
        session();cloud.add(cloudMovie())
        assertTrue(service.sync())
        assertEquals(40_000L,history.value.single().resumePositionMs)
        assertEquals("stremio:global:movie:tt123",history.value.single().contentKey)
        assertTrue(addonFlow.value.single().catalogSettings[stremioLibraryKey(StremioMediaType.MOVIE,"tt123")]!!)
        assertTrue(uploaded.isEmpty())
    }
    @Test fun unavailableAccountAddonDoesNotBlockOtherLibraryProgress()=runBlocking {
        session();cloud.add(cloudMovie())
        collection.add(jsonObject("transportName" to "http","transportUrl" to "https://unavailable.test/manifest.json"))
        whenever(addons.installAddonIfNew(any())).thenReturn(Result.error("Unavailable"))
        assertTrue(service.sync())
        assertEquals(40_000L,history.value.single().resumePositionMs)
        assertNull(service.state.value.error)
        assertEquals(listOf("unavailable.test"),service.state.value.failedAddons)
        assertEquals(now,store.value.number("lastSyncAt"))
    }
    @Test fun loopbackAccountAddonIsSkippedWithoutAWarning()=runBlocking<Unit> {
        session();collection.add(cloudAddon("http://127.0.0.1:11470/local-addon/manifest.json"))
        assertTrue(service.sync())
        verify(addons,never()).installAddonIfNew(any())
        assertTrue(service.state.value.failedAddons.isEmpty())
        assertEquals(now,store.value.number("lastSyncAt"))
    }
    @Test fun itemsWaitingForAFailedAddonDoNotFailTheSync()=runBlocking<Unit> {
        session();collection.add(cloudAddon(other).apply { add("manifest",jsonObject("name" to "Other add-on")) })
        whenever(addons.installAddonIfNew(any())).thenReturn(Result.error("down"))
        addonFlow.value=emptyList()
        cloud.add(cloudMovie())
        assertTrue(service.sync())
        assertEquals(listOf("Other add-on"),service.state.value.failedAddons)
        assertTrue(store.value.getAsJsonObject("importing").has("tt123"))
    }
    @Test fun seriesBitmapImportPreservesOtherEpisodeResumeAndDismissal()=runBlocking {
        val first="tt123:1:1";val second="tt123:1:2"
        val metadata=StremioMetaDetail("tt123",StremioMediaType.SERIES,"Series",videos=listOf(
            StremioVideo(first,season=1,episode=1),StremioVideo(second,season=1,episode=2)))
        whenever(addons.resolveMeta(any(),any(),any())).thenReturn(StremioMetaResolution(
            StremioAttributedResource(StremioAddonSource(1,"Fixture","fixture",addon.installFingerprint()),metadata)))
        val previous=StremioPlaybackHistory(stremioPlaybackContentKey("series",first,"tt123",addon.installFingerprint())!!,
            "series",first,"tt123","Series",resumePositionMs=12_000,totalDurationMs=60_000,lastWatchedAt=now-50_000,
            catalogOriginKey=addon.installFingerprint(),dismissedAtMs=now-20_000)
        history.value=listOf(previous)
        session();cloud.add(jsonObject("_id" to "tt123","type" to "series","name" to "Series","_mtime" to Instant.ofEpochMilli(now+1).toString(),
            "state" to jsonObject("video_id" to second,"timeOffset" to 30_000,"duration" to 60_000,
                "lastWatched" to Instant.ofEpochMilli(now).toString(),"watched" to StremioWatchedField.encode(listOf(first,second),emptySet()))))
        assertTrue(service.sync())
        assertEquals(12_000L,history.value.single { it.exactVideoId==first }.resumePositionMs)
        assertEquals(previous.dismissedAtMs,history.value.single { it.exactVideoId==first }.dismissedAtMs)
        assertEquals(30_000L,history.value.single { it.exactVideoId==second }.resumePositionMs)
    }
    private val episodeIds=listOf("tt123:1:1","tt123:1:2","tt123:1:3","tt123:1:4","tt123:1:5")
    private fun stubSeries()=runBlocking<Unit> {
        val metadata=StremioMetaDetail("tt123",StremioMediaType.SERIES,"Series",
            videos=episodeIds.mapIndexed { index,id -> StremioVideo(id,season=1,episode=index+1) })
        whenever(addons.resolveMeta(any(),any(),any())).thenReturn(StremioMetaResolution(
            StremioAttributedResource(StremioAddonSource(1,"Fixture","fixture",addon.installFingerprint()),metadata)))
    }
    private fun episode(id:String,watched:Boolean,at:Long)=StremioPlaybackHistory(
        stremioPlaybackContentKey("series",id,"tt123",addon.installFingerprint())!!,"series",id,"tt123","Series",
        totalDurationMs=60_000,watched=watched,lastWatchedAt=at,catalogOriginKey=addon.installFingerprint())
    private fun cloudSeries(current:String,at:Long,vararg watched:String)=jsonObject("_id" to "tt123","type" to "series","name" to "Series",
        "removed" to false,"temp" to false,"_mtime" to Instant.ofEpochMilli(at).toString(),
        "state" to jsonObject("video_id" to current,"timeOffset" to 0,"duration" to 60_000,"flaggedWatched" to 1,
            "lastWatched" to Instant.ofEpochMilli(at).toString(),"watched" to StremioWatchedField.encode(episodeIds,watched.toSet())))
    private fun assertBothEpisodesWatched() {
        for (id in listOf(episodeIds[0],episodeIds[4])) {
            assertTrue(history.value.single { it.exactVideoId==id }.watched)
        }
        val field=uploaded.single().getAsJsonObject("state").text("watched")
        assertEquals(setOf(episodeIds[0],episodeIds[4]),StremioWatchedField.decode(field,episodeIds))
    }
    @Test fun firstSyncKeepsEpisodesWatchedHereWhenTheCloudShowIsNewer()=runBlocking {
        stubSeries()
        history.value=listOf(episode(episodeIds[4],true,now-50_000))
        cloud.add(cloudSeries(episodeIds[0],now,episodeIds[0]))
        session()
        assertTrue(service.sync())
        assertBothEpisodesWatched()
    }
    @Test fun firstSyncKeepsEpisodesWatchedInTheCloudWhenThisDeviceIsNewer()=runBlocking {
        stubSeries()
        history.value=listOf(episode(episodeIds[4],true,now),episode(episodeIds[0],false,now-90_000))
        cloud.add(cloudSeries(episodeIds[0],now-50_000,episodeIds[0]))
        session()
        assertTrue(service.sync())
        assertBothEpisodesWatched()
    }
    /** Synced once, then cleared the way "clear watch history" does it. */
    private suspend fun syncThenClear(at:Long) {
        session();assertTrue(service.sync());assertFalse(history.value.isEmpty())
        uploaded.clear();history.value=emptyList();clearedAt=at
    }
    @Test fun clearedHistoryStaysGoneAndTheAccountKeepsItsOwn()=runBlocking {
        cloud.add(cloudMovie(now-9_000))
        syncThenClear(now-5_000)
        assertTrue(service.sync())
        assertTrue(uploaded.isEmpty())
        // Something else about the title changes in the account.
        cloud.set(0,cloudMovie(now-9_000).apply { addProperty("name","Renamed");addProperty("_mtime",Instant.ofEpochMilli(now).toString()) })
        assertTrue(service.sync())
        assertTrue(history.value.isEmpty())
        assertTrue(uploaded.isEmpty())
        assertTrue(addonFlow.value.single().catalogSettings[stremioLibraryKey(StremioMediaType.MOVIE,"tt123")]!!)
    }
    @Test fun whatIsWatchedElsewhereAfterTheClearIsImported()=runBlocking {
        cloud.add(cloudMovie(now-9_000))
        syncThenClear(now-5_000)
        cloud.set(0,cloudMovie(now-1_000))
        assertTrue(service.sync())
        assertEquals(40_000L,history.value.single().resumePositionMs)
    }
    @Test fun aNewEpisodeAfterTheClearDoesNotBringTheOldOnesBack()=runBlocking {
        stubSeries()
        cloud.add(cloudSeries(episodeIds[1],now-9_000,episodeIds[0],episodeIds[1]))
        syncThenClear(now-5_000)
        cloud.set(0,cloudSeries(episodeIds[2],now-1_000,episodeIds[0],episodeIds[1],episodeIds[2]))
        assertTrue(service.sync())
        assertEquals(listOf(episodeIds[2]),history.value.filter { it.watched }.map { it.exactVideoId })
        assertEquals(listOf(episodeIds[2]),history.value.filter { it.lastWatchedAt>0 }.map { it.exactVideoId })
    }
    @Test fun watchingAgainAfterTheClearKeepsTheEpisodesTheAccountKnows()=runBlocking {
        stubSeries()
        cloud.add(cloudSeries(episodeIds[1],now-9_000,episodeIds[0],episodeIds[1]))
        syncThenClear(now-5_000)
        history.value=listOf(episode(episodeIds[2],true,now))
        assertTrue(service.sync())
        val field=uploaded.single().getAsJsonObject("state").text("watched")
        assertEquals(episodeIds.take(3).toSet(),StremioWatchedField.decode(field,episodeIds))
        assertEquals(listOf(episodeIds[2]),history.value.map { it.exactVideoId })
    }
    @Test fun removingATitleAfterTheClearStillReachesTheAccount()=runBlocking {
        cloud.add(cloudMovie(now-9_000))
        syncThenClear(now-5_000)
        addonFlow.value=listOf(addon.copy(catalogSettings=addonFlow.value.single().catalogSettings+
            (stremioLibraryKey(StremioMediaType.MOVIE,"tt123") to false)))
        assertTrue(service.sync())
        assertTrue(uploaded.single().flag("removed"))
    }
    @Test fun anAccountLinkedAfterTheClearComesInFull()=runBlocking {
        clearedAt=now-15_000
        session();cloud.add(cloudMovie(now-20_000))
        assertTrue(service.sync())
        assertEquals(40_000L,history.value.single().resumePositionMs)
    }
    @Test fun cloudTitlesFollowAnAddonToItsNewAddress()=runBlocking<Unit> {
        session();cloud.add(cloudMovie())
        assertTrue(service.sync())
        assertEquals(addon.installFingerprint(),store.value.getAsJsonObject("origins").text("tt123"))
        val moved=addon.copy(installUrl="https://moved.test/manifest.json",catalogSettings=addonFlow.value.single().catalogSettings)
        addonFlow.value=listOf(moved)
        assertTrue(service.sync())
        assertEquals(moved.installFingerprint(),store.value.getAsJsonObject("origins").text("tt123"))
    }
    @Test fun ambiguousCustomCloudIdsNeverChooseAnArbitraryProvider()=runBlocking {
        addonFlow.value=listOf(addon,addon.copy(id=2,installUrl="https://other.test/manifest.json"))
        session();cloud.add(jsonObject("_id" to "custom:1","type" to "movie","name" to "Custom",
            "state" to jsonObject("video_id" to "custom:1","timeOffset" to 12_000)))
        assertFalse(service.sync())
        assertTrue(history.value.isEmpty())
        assertTrue(addonFlow.value.all { it.catalogSettings.isEmpty() })
    }
    @Test fun aTitleNoAddonCanOpenStaysPendingWithoutFailingTheSync()=runBlocking<Unit> {
        addonFlow.value=emptyList()
        session();cloud.add(cloudMovie())
        assertTrue(service.sync())
        assertNull(service.state.value.error)
        assertEquals(now,store.value.number("lastSyncAt"))
        assertTrue(store.value.getAsJsonObject("importing").has("tt123"))
    }
    @Test fun partialImportRetriesOnlyUnfinishedItemsAndDoesNotRecordSuccess()=runBlocking {
        session()
        cloud.add(cloudMovie())
        cloud.add(jsonObject("_id" to "custom:1","type" to "movie","name" to "Custom"))
        val second=addon.copy(id=2,installUrl="https://other.test/manifest.json")
        addonFlow.value=listOf(addon,second)
        assertFalse(service.sync())
        assertEquals(0L,store.value.number("lastSyncAt"))
        assertTrue(store.value.getAsJsonObject("importing").has("custom:1"))
        assertFalse(store.value.getAsJsonObject("importing").has("tt123"))
        addonFlow.value=addonFlow.value.filter { it.id==addon.id }
        assertTrue(service.sync())
        assertFalse(store.value.getAsJsonObject("importing").has("custom:1"))
        assertEquals(now,store.value.number("lastSyncAt"))
        assertTrue(uploaded.isEmpty())
    }
    @Test fun largeImportRebuildsLocalSnapshotPerBatch()=runBlocking {
        session()
        repeat(110) { i -> cloud.add(jsonObject("_id" to "tt${i+1}","type" to "movie","name" to "Movie")) }
        assertTrue(service.sync())
        verify(histories, atMost(5)).observeHistory()
        assertEquals(110,history.value.size)
    }
    @Test fun libraryOverFiveThousandItemsStillSyncs()=runBlocking {
        session()
        repeat(5_200) { i -> cloud.add(jsonObject("_id" to "tt${i+1}","type" to "movie","name" to "Movie")) }
        assertTrue(service.sync())
        assertNull(service.state.value.error)
        assertEquals(5_200,history.value.size)
        assertEquals(now,store.value.number("lastSyncAt"))
    }
    @Test fun pollLinkReportsFailureSoTheCallerCanBackOff()=runBlocking {
        service.beginLink()
        readFailure=true
        assertFalse(service.pollLink())
        assertEquals(StremioAccountError.SIGN_IN,service.state.value.error)
        readFailure=false
        assertTrue(service.pollLink())
        assertTrue(service.state.value.connected)
    }
    @Test fun localProgressUploadPreservesUnknownCloudFields()=runBlocking {
        val remote=cloudMovie();cloud.add(remote)
        session(jsonObject("tt123" to "older"),jsonObject("tt123" to remote))
        history.value=listOf(movie())
        assertTrue(service.sync())
        val change=uploaded.single()
        assertEquals("keep",change.text("serverExtra"))
        assertEquals("keep",change.getAsJsonObject("state").text("unknownState"))
        assertEquals(15_000L,change.getAsJsonObject("state").number("timeOffset"))
    }
    @Test fun newerCloudEditWinsWithoutUploadingStaleProgress()=runBlocking {
        session(jsonObject("tt123" to "older"));history.value=listOf(movie())
        cloud.add(cloudMovie(now+5_000))
        assertTrue(service.sync());assertTrue(uploaded.isEmpty())
        assertEquals(40_000L,history.value.single().resumePositionMs)
    }
    @Test fun dismissalClearsCloudContinueWatchingWithoutDeletingLocalResume()=runBlocking {
        session(jsonObject("tt123" to "older"));history.value=listOf(movie().copy(dismissedAtMs=now))
        assertTrue(service.sync())
        assertEquals(0L,uploaded.single().getAsJsonObject("state").number("timeOffset"))
        assertEquals(15_000L,history.value.single().resumePositionMs)
    }
    @Test fun failedUploadsRemainDirtyForRetry()=runBlocking {
        session(jsonObject("tt123" to "older"));history.value=listOf(movie());uploadFailure=true
        assertFalse(service.sync());assertEquals("older",store.value.getAsJsonObject("baseline").text("tt123"))
        uploadFailure=false;assertTrue(service.sync())
        assertNotEquals("older",store.value.getAsJsonObject("baseline").text("tt123"))
        assertEquals(2,uploaded.size)
    }
    @Test fun privateModeDoesNotContactTheAccountApi()=runBlocking {
        session();privateMode=true
        assertTrue(service.sync());assertEquals(0,server.requestCount)
        assertEquals(StremioAccountError.INCOGNITO,service.state.value.error)
    }
    @Test fun disconnectRetainsLocalDataAndDropsTheOldAccountLedger()=runBlocking {
        session(jsonObject("tt123" to "old-account"));history.value=listOf(movie())
        service.load();service.disconnect()
        assertFalse(service.state.value.connected);assertEquals(1,history.value.size);assertEquals(0,store.value.size())
        accountId="account-two";service.beginLink();service.pollLink();assertTrue(uploaded.isEmpty())
        assertEquals("account-two",store.value.text("userId"))
    }

    private fun cloudAddon(url:String)=jsonObject("transportName" to "http","transportUrl" to url)
    private fun stubInstall()=runBlocking<Unit> {
        whenever(addons.installAddonIfNew(any())).thenAnswer { call ->
            val url=call.getArgument<String>(0)
            val installed=StremioAddon(addonFlow.value.size+10L,url,"installed","Installed","1")
            addonFlow.value=addonFlow.value+installed;Result.success(installed)
        }
    }
    private fun addonSession(cloudUrls:List<String>,local:List<String>,removed:List<String> = emptyList()) {
        session()
        fun arr(v:List<String>)=JsonArray().apply { v.forEach { add(it) } }
        store.value.add("addonCloud",arr(cloudUrls));store.value.add("addonLocal",arr(local));store.value.add("addonRemoved",arr(removed))
    }
    private val other="https://other.test/manifest.json"

    @Test fun removedAddonIsNotReinstalledByTheNextSync()=runBlocking<Unit> {
        stubInstall()
        addonSession(listOf(addon.installUrl),listOf(addon.installUrl))
        collection.add(cloudAddon(addon.installUrl))
        addonFlow.value=emptyList() // user removed it locally
        assertTrue(service.sync())
        verify(addons,never()).installAddonIfNew(any())
        assertTrue(addonFlow.value.isEmpty())
        assertEquals(listOf(addon.installUrl),store.value.getAsJsonArray("addonRemoved").map { it.asString })
        assertTrue(service.sync())
        verify(addons,never()).installAddonIfNew(any())
    }
    @Test fun addonNewInTheCloudIsInstalledButRemovedOneIsNot()=runBlocking<Unit> {
        stubInstall()
        addonSession(listOf(addon.installUrl),listOf(addon.installUrl))
        collection.add(cloudAddon(addon.installUrl));collection.add(cloudAddon(other))
        addonFlow.value=emptyList()
        assertTrue(service.sync())
        verify(addons).installAddonIfNew(other);verify(addons,never()).installAddonIfNew(addon.installUrl)
        assertEquals(listOf(other),addonFlow.value.map { it.installUrl })
    }
    @Test fun manualReinstallClearsTheTombstoneAndKeepsLocalOrder()=runBlocking<Unit> {
        stubInstall()
        addonSession(listOf(addon.installUrl,other),listOf(addon.installUrl,other),listOf(addon.installUrl))
        collection.add(cloudAddon(addon.installUrl));collection.add(cloudAddon(other))
        val first=addon.copy(id=1,sortOrder=1);val second=addon.copy(id=2,installUrl=other,sortOrder=0)
        addonFlow.value=listOf(second,first) // user reordered and reinstalled the removed add-on
        assertTrue(service.sync())
        assertEquals(listOf(second,first),addonFlow.value)
        assertTrue(store.value.getAsJsonArray("addonRemoved").size()==0)
        verify(addons,never()).installAddonIfNew(any())
    }
    @Test fun firstSyncAfterConnectInstallsEveryCloudAddonAndReconnectStartsFresh()=runBlocking<Unit> {
        stubInstall();session()
        collection.add(cloudAddon(other))
        assertTrue(service.sync())
        verify(addons).installAddonIfNew(other)
        service.disconnect()
        assertEquals(0,store.value.size())
        addonFlow.value=emptyList()
        accountId="account-two";service.beginLink();service.pollLink()
        assertTrue(service.sync())
        verify(addons,times(2)).installAddonIfNew(other) // new account ledger: no baseline, so cloud add-ons install again
    }
    @Test fun syncNeverUsesTheReplacingInstall()=runBlocking<Unit> {
        stubInstall();session()
        collection.add(cloudAddon(other))
        assertTrue(service.sync())
        verify(addons).installAddonIfNew(other);verify(addons,never()).installAddon(any())
    }
    @Test fun failedAddonInstallStaysOutOfTheBaselineSoItRetries()=runBlocking<Unit> {
        session();collection.add(cloudAddon(other))
        whenever(addons.installAddonIfNew(any())).thenReturn(Result.error("down"))
        assertTrue(service.sync())
        assertEquals(0,store.value.getAsJsonArray("addonCloud").size())
        assertTrue(service.sync())
        verify(addons,times(2)).installAddonIfNew(other)
    }
    @Test fun disconnectDuringSyncKeepsTheAutoSyncObserverRunningForTheNextAccount()=runBlocking<Unit> {
        session();collection.add(cloudAddon(other))
        val entered=CompletableDeferred<Unit>()
        whenever(addons.installAddonIfNew(any())).doSuspendableAnswer { entered.complete(Unit);awaitCancellation() }
        service.start()
        withTimeout(10_000) { entered.await() }
        service.disconnect()
        assertFalse(service.state.value.connected)
        collection=JsonArray()
        accountId="account-two";service.beginLink();service.pollLink()
        assertTrue(service.state.value.connected);assertTrue(uploaded.isEmpty())
        history.value=listOf(movie()) // local change after the new baseline: only the observer can upload it
        withTimeout(20_000) { while(uploaded.isEmpty()) delay(100) }
        assertEquals("tt123",uploaded.single().text("_id"))
    }
}
