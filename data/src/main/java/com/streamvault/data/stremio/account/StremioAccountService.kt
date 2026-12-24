package com.streamvault.data.stremio.account

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.domain.model.stremio.*
import com.streamvault.domain.repository.StremioAddonRepository
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]")
private class StremioSyncPrivacyException : Exception()
private class MissingMetadataAddonException(val noAddonCanOpen: Boolean) : Exception()
private class StremioSyncTimeoutException : Exception()
/** One account session; cloud metadata remains intact when a client does not understand a field. */
class StremioAccountService(
    private val api: StremioAccountApi,
    private val store: StremioAccountStore,
    private val addons: StremioAddonRepository,
    private val histories: StremioPlaybackHistoryRepository,
    private val now: () -> Long = System::currentTimeMillis,
    private val allowed: suspend () -> Boolean = { true },
    private val historyClearedAt: suspend () -> Long = { 0L }
) : StremioAccount {
    private val logger = Logger.getLogger(StremioAccountService::class.java.name)
    private val mutableState = MutableStateFlow(StremioAccountState())
    override val state = mutableState.asStateFlow()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean()
    private var syncJob: Job? = null
    private var session = JsonObject()
    private var loaded = false

    override fun start() {
        if (!started.compareAndSet(false,true)) return
        scope.launch {
            load()
            sync()
            combine(addons.observeAddons(), histories.observeHistory()) { _, _ -> Unit }
                .debounce(5_000).catch { mutableState.update { it.copy(error=StremioAccountError.STORAGE) } }.collect {
                    try {
                        val dirty=mutex.withLock { state.value.connected && localItems().mapValues { it.value.signature() } != baseline() }
                        if (dirty) sync()
                    } catch (cancel: CancellationException) { throw cancel
                    } catch (_: Exception) { mutableState.update { it.copy(error=StremioAccountError.SYNC) } }
                }
        }
    }

    override suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (loaded) return@withLock
            try { session=store.read(); loaded=true; publish()
            } catch (_: Exception) { mutableState.value=StremioAccountState(ready=true,error=StremioAccountError.STORAGE) }
        }
    }

    override suspend fun beginLink() = withContext(Dispatchers.IO) {
        load()
        mutex.withLock {
            if (!loaded) return@withLock
            if (session.text("authKey") != null) return@withLock
            mutableState.update { it.copy(busy=true,error=null) }
            try {
                val result=api.createLink()
                val link=result.text("link") ?: error("Missing link")
                val uri=URI(link)
                require(uri.scheme=="https" && uri.userInfo==null && uri.host in setOf("link.stremio.com","stremio.com","web.stremio.com"))
                val code=result.text("code")?.takeIf { it.isNotBlank() && it.length<=128 } ?: error("Missing code")
                session=jsonObject("code" to code,"link" to link,"linkCreatedAt" to now())
                store.write(session); publish()
            } catch (cancel: CancellationException) { mutableState.update { it.copy(busy=false) }; throw cancel
            } catch (_: Exception) { mutableState.update { it.copy(busy=false,error=StremioAccountError.NETWORK) } }
        }
    }

    override suspend fun pollLink(): Boolean = withContext(Dispatchers.IO) {
        load()
        var connected=false
        var failed=false
        mutex.withLock {
            val code=session.text("code") ?: return@withLock
            if (now()-session.number("linkCreatedAt")>10*60_000L) {
                session=JsonObject(); store.clear(); publish(StremioAccountError.EXPIRED); return@withLock
            }
            try {
                val result=api.readLink(code) ?: return@withLock
                val transfer=result.text("authKey") ?: return@withLock
                // Exchange the transfer token for this client's own session before storing it.
                val auth=api.call("loginWithToken",jsonObject("type" to "LoginWithToken","token" to transfer)).asJsonObject
                val token=auth.text("authKey")?.takeIf { it.isNotBlank() } ?: error("Missing credential")
                val user=auth.getAsJsonObject("user") ?: error("Missing user")
                val id=user.text("_id") ?: error("Missing account")
                val initial=localItems().mapValues { it.value.signature() }
                session=jsonObject("authKey" to token,"userId" to id,"displayName" to (user.text("fullname") ?: user.text("email") ?: id),
                    "connectedAt" to now(),"baseline" to signatures(initial),"remote" to JsonObject(),"origins" to JsonObject())
                store.write(session); publish(); connected=true
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { failed=true; mutableState.update { it.copy(error=StremioAccountError.SIGN_IN) } }
        }
        if (connected) sync()
        !failed
    }

    override suspend fun cancelLink() = withContext(Dispatchers.IO) {
        mutex.withLock { if (session.text("authKey")==null) { session=JsonObject(); store.clear(); loaded=true; publish() } }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        syncJob?.cancelAndJoin()
        mutex.withLock {
            // Local downloads/history remain available; no old baseline is reused by a new account.
            val token=session.text("authKey")
            store.clear(); session=JsonObject(); publish()
            if (token!=null) runSuspendCatching { api.call("logout",jsonObject("type" to "Logout","authKey" to token)) }
        }
    }

    override suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        load()
        mutex.withLock {
            if (!loaded) return@withLock false
            val token=session.text("authKey") ?: return@withLock true
            if (!allowed()) { publish(StremioAccountError.INCOGNITO); return@withLock true }
            mutableState.update { it.copy(busy=true,error=null) }
            try {
                // Run in a dedicated child job so disconnect() cancels only this attempt, never the
                // caller (for example the long-lived auto-sync observer started by start()).
                supervisorScope {
                    val work=async { withTimeoutOrNull(4*60_000L) { synchronize(token); true } }
                    syncJob=work
                    work.await() ?: throw StremioSyncTimeoutException()
                }
                publish(); true
            } catch (timeout: StremioSyncTimeoutException) {
                logger.warning("Stremio sync timed out")
                mutableState.update { it.copy(busy=false,error=StremioAccountError.SYNC) }
                false
            } catch (cancel: CancellationException) {
                mutableState.update { it.copy(busy=false) }
                // Only this attempt was cancelled (disconnect); the caller stays alive and keeps observing.
                if (!currentCoroutineContext().isActive) throw cancel
                false
            } catch (error: Exception) {
                logger.warning("Stremio sync failed: ${error.javaClass.simpleName}")
                val invalid=(error as? StremioAccountApiException)?.authentication==true
                val privacy=error is StremioSyncPrivacyException
                mutableState.update { it.copy(busy=false,error=when { privacy -> StremioAccountError.INCOGNITO; invalid -> StremioAccountError.SIGN_IN; else -> StremioAccountError.SYNC }) }
                privacy
            } finally { syncJob=null }
        }
    }

    private suspend fun synchronize(token: String) {
        logger.info("Stremio sync: fetching add-on collection")
        val collection=api.call("addonCollectionGet",jsonObject("type" to "AddonCollectionGet","authKey" to token,"update" to false)).asJsonObject
        val installed=addons.observeAddons().first().map { normalizeAddonUrl(it.installUrl) }.toSet()
        var importFailed=false
        val failedNames=linkedSetOf<String>()
        // Removal tombstones and the last-seen cloud set keep an add-on the user removed here from
        // coming back on the next sync. Only add-ons that are new in the cloud are auto-installed;
        // the first sync after connecting (no baseline yet) installs everything. Installed add-ons
        // are never touched, also not by another URL of the same add-on, so their local
        // configuration and order are preserved.
        val hadAddonBaseline=session.has("addonCloud")
        val knownCloud=session.urlSet("addonCloud")
        val knownLocal=session.urlSet("addonLocal")
        val removed=session.urlSet("addonRemoved").toMutableSet()
        removed += knownLocal - installed
        removed -= installed
        val cloudUrls=linkedSetOf<String>()
        val failedUrls=mutableSetOf<String>()
        collection.getAsJsonArray("addons")?.take(200)?.forEach { descriptor ->
            val item=descriptor.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val url=item.text("transportUrl")?.let { com.streamvault.data.remote.stremio.StremioAddonUrl.parse(it)?.manifestUrl } ?: return@forEach
            if (item.text("transportName") !in setOf(null,"http","ipfs","ipns")) return@forEach
            cloudUrls += url
            if (url in installed || url in removed || (hadAddonBaseline && url in knownCloud)) return@forEach
            // Stremio's own local add-on is in default accounts and only runs next to their app.
            val host=runCatching { URI(url).host }.getOrNull().orEmpty()
            if (host in LOOPBACK_HOSTS) return@forEach
            if (addons.installAddonIfNew(url).isError) {
                failedUrls += url
                failedNames += (item.get("manifest") as? JsonObject)?.text("name")?.takeIf { it.isNotBlank() } ?: host
            }
        }
        // A tombstone only matters while the cloud still lists the add-on; a later cloud re-add installs again.
        removed.retainAll(cloudUrls)
        session.add("addonCloud",urlArray(cloudUrls - failedUrls))
        session.add("addonLocal",urlArray(addons.observeAddons().first().map { normalizeAddonUrl(it.installUrl) }))
        session.add("addonRemoved",urlArray(removed))
        session.add("addonFailed",JsonArray().apply { failedNames.forEach { add(it) } })
        store.write(session)
        followChangedAddonAddresses()
        logger.info("Stremio sync: fetching library")
        val remoteArray=api.call("datastoreGet",jsonObject("type" to "DatastoreGet","authKey" to token,"collection" to "libraryItem","ids" to JsonArray(),"all" to true)).asJsonArray
        // No item cap: the response body is already bounded (8 MiB in StremioAccountApi), uploads and
        // imports are processed in batches of 100 with checkpoints, so large libraries just take longer.
        val remote=remoteArray.mapNotNull { it.takeIf { it.isJsonObject }?.asJsonObject }
            .filter { !it.text("_id").isNullOrBlank() }.associateBy { it.text("_id")!! }.toMutableMap()
        val local=localItems()
        val oldBaseline=baseline()
        val knownRemote=session.getAsJsonObject("remote") ?: JsonObject()
        val outgoing=mutableListOf<JsonObject>()
        val localWins=mutableSetOf<String>()
        val importing=session.getAsJsonObject("importing") ?: JsonObject().also { session.add("importing",it) }
        // Shows seen on both sides for the first time: an episode watched on either side stays watched.
        val merging=session.getAsJsonObject("merging") ?: JsonObject().also { session.add("merging",it) }
        for ((id,item) in local) {
            if (importing.has(id)) continue
            val cloud=remote[id]
            // Both sides already have it but were never reconciled (first sync after linking):
            // the newer progress wins, and the item stays saved if either side saved it.
            if (cloud!=null && !knownRemote.has(id)) {
                val origins=session.getAsJsonObject("origins") ?: JsonObject().also { session.add("origins",it) }
                origins.addProperty(id,item.addon.installFingerprint())
                val series=item.type==StremioMediaType.SERIES
                if (cloudIsNewer(item,cloud)) {
                    val merged=cloud.deepCopy()
                    val marked=series && addLocalWatchedMarks(item,merged)
                    val keepSave=item.saved && !cloud.inLibrary()
                    if (keepSave) {
                        merged.addProperty("removed",false)
                        merged.addProperty("temp",false)
                    }
                    if (keepSave || marked) {
                        merged.addProperty("_mtime",Instant.ofEpochMilli(now()).toString())
                        outgoing+=merged
                        remote[id]=merged
                    }
                    if (series) merging.addProperty(id,true)
                } else {
                    // Episodes only the cloud knows are still brought in.
                    runSuspendCatching { import(cloud,keepLocal=true,mergeWatched=series) }.onFailure {
                        logger.warning("Stremio library merge failed: ${it.javaClass.simpleName}")
                    }
                    outgoing+=export(item.copy(saved=item.saved || cloud.inLibrary()),cloud,mergeWatched=series)
                    localWins+=id
                }
                continue
            }
            if (oldBaseline[id]==item.signature()) continue
            // Only the history was cleared here. The account keeps its own record of the title.
            if (cloud!=null && item.records.isEmpty() && clearedAt()>0 && cloud.inLibrary()==item.saved &&
                (cloud.getAsJsonObject("state")?.flag("noNotif")==true)==!item.notifications) continue
            val oldMtime=knownRemote.getAsJsonObject(id)?.text("_mtime")
            val cloudChanged=cloud!=null && cloud.text("_mtime")!=oldMtime
            val localAt=item.changedAt.coerceAtLeast(session.number("connectedAt"))
            if (cloudChanged && (cloud?.text("_mtime").instantMs() ?: 0)>localAt) continue
            outgoing+=export(item,cloud)
            localWins+=id
        }
        // Keep unknown fields, watched bits and tombstones in the remote shadow, not an abbreviated DTO.
        logger.info("Stremio sync: uploading local changes")
        for (batch in outgoing.chunked(100)) {
            if (!allowed()) throw StremioSyncPrivacyException()
            val result=api.call("datastorePut",jsonObject("authKey" to token,"collection" to "libraryItem",
                "changes" to JsonArray().apply { batch.forEach(::add) })).asJsonObject
            check(result.flag("success"))
        }
        val incoming=remote.filter { (id,item) -> id !in localWins && (importing.has(id) || knownRemote.getAsJsonObject(id)!=item) }.entries.toList()
        incoming.forEach { importing.addProperty(it.key,true) }
        if(incoming.isNotEmpty()) store.write(session)
        // Keep pending IDs marked until their imported signatures have been checkpointed.
        // Rebuilding the complete local map per item makes a first sync quadratic.
        logger.info("Stremio sync: importing library")
        for (batch in incoming.chunked(100)) {
            val completed=mutableListOf<Map.Entry<String, JsonObject>>()
            for (entry in batch) {
                try {
                    import(entry.value,mergeWatched=merging.has(entry.key))
                    completed += entry
                } catch(cancel:CancellationException) { throw cancel
                } catch(error:Exception) {
                    logger.warning("Stremio library import failed: ${error.javaClass.simpleName}")
                    // A title no add-on here can open stays pending until one can, which is not a failed sync.
                    // So does one that waits for an add-on we could not add; the warning covers it.
                    if (!(error is MissingMetadataAddonException && (error.noAddonCanOpen || failedNames.isNotEmpty()))) importFailed=true
                }
            }
            val imported=localItems()
            val base=session.getAsJsonObject("baseline") ?: JsonObject().also { session.add("baseline",it) }
            for ((id,item) in completed) {
                imported[id]?.let { base.addProperty(id,it.signature()) }
                knownRemote.add(id,item.deepCopy())
                importing.remove(id)
                merging.remove(id)
            }
            session.add("remote",knownRemote)
            store.write(session)
        }
        val shadow=JsonObject().apply {
            remote.forEach { (id,item) -> add(id,item.deepCopy()) }
            outgoing.forEach { add(it.text("_id"),it.deepCopy()) }
        }
        session.add("remote",shadow)
        session.add("baseline",signatures(localItems().mapValues { it.value.signature() }))
        if(importFailed) {
            store.write(session)
            error("Account library import failed")
        }
        session.addProperty("lastSyncAt",now())
        store.write(session)
    }

    private data class LocalItem(val addon: StremioAddon,val type: StremioMediaType,val id: String,
        val saved: Boolean,val notifications: Boolean,val records: List<StremioPlaybackHistory>) {
        val changedAt: Long get()=maxOf(addon.updatedAt,records.maxOfOrNull { maxOf(it.lastWatchedAt,it.dismissedAtMs) } ?: 0)
        fun signature(): String {
            val value=listOf(saved,notifications,records.sortedBy { it.contentKey }.map {
                listOf(it.contentKey,it.resumePositionMs,it.totalDurationMs,it.watched,it.lastWatchedAt,it.dismissedAtMs)
            }).toString()
            return MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private suspend fun localItems(): Map<String,LocalItem> {
        val installed=addons.observeAddons().first().filter { it.enabled }
        val history=histories.observeHistory().first()
        val candidates=installed.flatMap { addon ->
            val origin=addon.installFingerprint()
            val owned=history.filter { it.catalogOriginKey==origin }
            val items=addon.catalogSettings.keys.mapNotNull(::decodeStremioLibraryKey)+owned.map {
                StremioMediaType.fromTypeName(it.mediaType) to (it.parentSeriesId ?: it.exactVideoId)
            }
            items.distinct().filter { it.first!=StremioMediaType.TV && it.first!=StremioMediaType.UNKNOWN }.map { (type,id) ->
                LocalItem(addon,type,id,addon.catalogSettings[stremioLibraryKey(type,id)]==true,
                    addon.catalogSettings[stremioNotificationsKey(type,id)]!=false,
                    owned.filter { it.parentSeriesId==id || it.exactVideoId==id })
            }
        }
        return candidates.groupBy { it.id }.mapNotNull { (id,items) ->
            // The cloud format has no addon-origin namespace: never merge ambiguous custom IDs.
            if (items.map { it.type }.distinct().size>1 ||
                (items.size>1 && !id.matches(Regex("tt[0-9]+")))) return@mapNotNull null
            val latest=items.maxByOrNull { it.records.maxOfOrNull { h -> h.lastWatchedAt } ?: 0L }!!
            id to latest.copy(saved=items.any { it.saved },records=items.flatMap { it.records }.distinctBy { it.contentKey })
        }.toMap()
    }

    private suspend fun metadata(addon: StremioAddon,type: StremioMediaType,id: String): StremioMetaDetail? =
        withTimeoutOrNull(6_000) { addons.resolveMeta(addon.id,type,id).result?.resource }

    private suspend fun export(item: LocalItem,cloud: JsonObject?,mergeWatched: Boolean=false): JsonObject {
        val record=item.records.filter { it.lastWatchedAt>0 }.maxByOrNull { it.lastWatchedAt }
        val meta=if(item.type==StremioMediaType.SERIES) metadata(item.addon,item.type,item.id) else null
        val output=cloud?.deepCopy() ?: jsonObject("_id" to item.id,"name" to (meta?.name ?: record?.title ?: item.id),
            "type" to item.type.typeName,"poster" to record?.posterUrl,"posterShape" to "poster","_ctime" to Instant.ofEpochMilli(now()).toString())
        output.addProperty("removed",!item.saved)
        output.addProperty("temp",!item.saved && record!=null)
        output.addProperty("_mtime",Instant.ofEpochMilli(now()).toString())
        val progress=output.getAsJsonObject("state")?.deepCopy() ?: jsonObject(
            "timeWatched" to 0,"overallTimeWatched" to 0,"timesWatched" to 0,"flaggedWatched" to 0,"duration" to 0,"timeOffset" to 0)
        progress.addProperty("noNotif",!item.notifications)
        if(record!=null) {
            progress.addProperty("video_id",record.exactVideoId)
            progress.addProperty("lastWatched",Instant.ofEpochMilli(record.lastWatchedAt).toString())
            progress.addProperty("timeOffset",if(record.watched || record.dismissedAtMs>0) 0 else record.resumePositionMs)
            progress.addProperty("duration",record.totalDurationMs)
            progress.addProperty("flaggedWatched",if(record.watched) 1 else 0)
            if(item.type==StremioMediaType.MOVIE) progress.addProperty("timesWatched",if(record.watched) maxOf(1,progress.number("timesWatched")) else 0)
        }
        if(meta!=null && meta.videos.isNotEmpty()) {
            val videos=StremioWatchedField.orderedVideos(meta.videos).map { it.id }
            val old=StremioWatchedField.decode(progress.text("watched"),videos).orEmpty()
            val watched=videos.filter { id ->
                val here=item.records.firstOrNull { it.exactVideoId==id }?.watched
                val marked=item.addon.catalogSettings[stremioWatchedKey(item.type,id)]
                if(mergeWatched) here==true || marked==true || id in old else here ?: marked ?: (id in old)
            }.toSet()
            progress.addProperty("watched",StremioWatchedField.encode(videos,watched))
            progress.addProperty("timesWatched",watched.size)
        }
        output.add("state",progress)
        return output
    }

    /** Adds the episodes watched on this device to the cloud item's marks; true when it added any. */
    private suspend fun addLocalWatchedMarks(item: LocalItem,cloud: JsonObject): Boolean {
        val rows=item.records.filter { it.watched }.map { it.exactVideoId }.toSet()
        if (rows.isEmpty() && item.addon.catalogSettings.none { it.value && it.key.startsWith("__watched:") }) return false
        val videos=metadata(item.addon,item.type,item.id)?.let { meta -> StremioWatchedField.orderedVideos(meta.videos).map { it.id } }
        if (videos.isNullOrEmpty()) return false
        val state=cloud.getAsJsonObject("state") ?: JsonObject().also { cloud.add("state",it) }
        val old=StremioWatchedField.decode(state.text("watched"),videos).orEmpty()
        val added=videos.filter { it !in old &&
            (it in rows || item.addon.catalogSettings[stremioWatchedKey(item.type,it)]==true) }
        if (added.isEmpty()) return false
        val watched=videos.filter { it in old || it in added }.toSet()
        state.addProperty("watched",StremioWatchedField.encode(videos,watched))
        state.addProperty("timesWatched",watched.size)
        if (state.text("video_id") in added) state.addProperty("flaggedWatched",1)
        return true
    }

    private fun cloudIsNewer(item: LocalItem,cloud: JsonObject): Boolean {
        val localAt=item.records.maxOfOrNull { maxOf(it.lastWatchedAt,it.dismissedAtMs) } ?: return true
        val progress=cloud.getAsJsonObject("state") ?: return false
        val lastWatched=progress.text("lastWatched")
        val cloudAt=when {
            !lastWatched.isNullOrBlank() -> lastWatched.instantMs()
            // _mtime also moves on removal or a library add, so it only dates real progress.
            !cloud.flag("removed") && (progress.number("timeOffset")>0 || progress.number("timesWatched")>0 ||
                progress.number("flaggedWatched")>0) -> cloud.text("_mtime").instantMs()
            else -> null
        } ?: return false
        return cloudAt>=localAt
    }

    /** When the history was cleared while this account was linked, or 0. An account linked later comes in full. */
    private suspend fun clearedAt(): Long = historyClearedAt().takeIf { it>session.number("connectedAt") } ?: 0L

    private fun JsonObject.inLibrary(): Boolean = !flag("removed") && !flag("temp")

    /**
     * With [keepLocal], only adds what this device does not have yet and never removes a save.
     * With [mergeWatched], nothing watched here becomes unwatched.
     */
    private suspend fun import(item: JsonObject,keepLocal: Boolean=false,mergeWatched: Boolean=false) {
        val id=item.text("_id") ?: return
        val type=StremioMediaType.fromTypeName(item.text("type"))
        if(type==StremioMediaType.TV || type==StremioMediaType.UNKNOWN) return
        val installed=addons.observeAddons().first().filter { it.enabled }
        val origins=session.getAsJsonObject("origins") ?: JsonObject().also { session.add("origins",it) }
        var addon=installed.firstOrNull { it.installFingerprint()==origins.text(id) }
        if(addon==null) {
            val candidates=installed.filter { candidate ->
                addons.getManifest(candidate.id)?.supportsResource(StremioResourceKind.META,type,id)==true
            }
            // Cloud library IDs have no provider namespace. Only IMDb IDs can safely
            // select among multiple metadata providers without an established origin.
            addon=if(id.matches(Regex("tt[0-9]+"))) candidates.firstOrNull() else candidates.singleOrNull()
            if(addon==null) throw MissingMetadataAddonException(noAddonCanOpen=candidates.isEmpty())
        }
        origins.addProperty(id,addon.installFingerprint())
        val progress=item.getAsJsonObject("state") ?: JsonObject()
        val saved=item.inLibrary()
        if(saved || !keepLocal) check(!addons.setCatalogEnabled(addon.id,stremioLibraryKey(type,id),saved).isError)
        if(!keepLocal) check(!addons.setCatalogEnabled(addon.id,stremioNotificationsKey(type,id),!progress.flag("noNotif")).isError)
        val video=progress.text("video_id") ?: id.takeIf { type==StremioMediaType.MOVIE }
        val last=progress.text("lastWatched").instantMs()
        val clearedAt=clearedAt()
        // Nothing was watched since the history was cleared here, so none of it comes back.
        if(clearedAt>0 && (last ?: 0)<=clearedAt) return
        val meta=if(type==StremioMediaType.SERIES && !progress.text("watched").isNullOrBlank()) metadata(addon,type,id) else null
        val videos=meta?.let { StremioWatchedField.orderedVideos(it.videos).map { v -> v.id } }.orEmpty()
        val watched=StremioWatchedField.decode(progress.text("watched"),videos)
        // A series has one date for all its episodes. Those the account already had as watched are the old ones.
        val watchedBefore=if(clearedAt>0) StremioWatchedField.decode(session.getAsJsonObject("remote")?.getAsJsonObject(id)
            ?.getAsJsonObject("state")?.text("watched"),videos).orEmpty() else emptySet()
        val ids=(videos+listOfNotNull(video)).distinct()
        val records=ids.mapNotNull { exact ->
            val key=stremioPlaybackContentKey(type.typeName,exact,if(type==StremioMediaType.SERIES) id else null,addon.installFingerprint()) ?: return@mapNotNull null
            val previous=histories.get(key)
            if(keepLocal && previous!=null && !mergeWatched) return@mapNotNull null
            val current=exact==video
            if(previous==null && !current && exact in watchedBefore) return@mapNotNull null
            // Any change to the cloud item brings it here, also one that did not move the playback
            // position, so a position watched later on this device stays.
            val localIsNewer=current && previous!=null && last!=null && previous.lastWatchedAt>last
            val cloudSeen=when {
                type==StremioMediaType.MOVIE -> progress.number("timesWatched")>0 || progress.number("flaggedWatched")>0
                watched!=null && exact in videos -> exact in watched
                current -> progress.number("flaggedWatched")>0
                else -> previous?.watched ?: false
            } || (mergeWatched &&
                (previous?.watched==true || addon.catalogSettings[stremioWatchedKey(type,exact)]==true))
            val seen=cloudSeen || localIsNewer && previous?.watched==true
            if(keepLocal && previous!=null) {
                return@mapNotNull if(seen && !previous.watched) previous.copy(watched=true) else null
            }
            val takeCloud=current && !localIsNewer
            StremioPlaybackHistory(key,type.typeName,exact,if(type==StremioMediaType.SERIES) id else null,
                item.text("name") ?: id,item.text("poster"),
                resumePositionMs=if(takeCloud) progress.number("timeOffset").coerceAtLeast(0) else previous?.resumePositionMs ?: 0,
                totalDurationMs=if(takeCloud) progress.number("duration").coerceAtLeast(0) else previous?.totalDurationMs ?: 0,
                watched=seen,lastWatchedAt=(if(takeCloud) last else null) ?: previous?.lastWatchedAt ?: 0,
                catalogOriginKey=addon.installFingerprint(),dismissedAtMs=if(takeCloud) 0 else previous?.dismissedAtMs ?: 0)
        }
        if(records.isNotEmpty()) check(!histories.saveAll(records).isError)
    }

    /**
     * Cloud titles remember their add-on by a fingerprint of its address. When an installed add-on
     * gets a new address, they move to the new fingerprint.
     */
    private suspend fun followChangedAddonAddresses() {
        val current=addons.observeAddons().first().associate { it.id.toString() to it.installFingerprint() }
        val previous=session.getAsJsonObject("addonOrigins") ?: JsonObject()
        val moved=current.mapNotNull { (id,fingerprint) ->
            previous.text(id)?.takeIf { it!=fingerprint }?.let { it to fingerprint }
        }.toMap()
        session.getAsJsonObject("origins")?.let { origins ->
            origins.entrySet().map { it.key to it.value.asString }.forEach { (title,fingerprint) ->
                moved[fingerprint]?.let { origins.addProperty(title,it) }
            }
        }
        session.add("addonOrigins",JsonObject().apply { current.forEach { (id,fingerprint) -> addProperty(id,fingerprint) } })
    }

    private fun baseline(): Map<String,String> = session.getAsJsonObject("baseline")?.entrySet()
        ?.associate { it.key to it.value.asString }.orEmpty()
    private fun normalizeAddonUrl(url: String): String =
        com.streamvault.data.remote.stremio.StremioAddonUrl.parse(url)?.manifestUrl ?: url
    private fun JsonObject.urlSet(name: String): Set<String> =
        getAsJsonArray(name)?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }?.toSet() ?: emptySet()
    private fun urlArray(values: Collection<String>)=JsonArray().apply { values.toSortedSet().forEach { add(it) } }
    private fun signatures(values: Map<String,String>)=JsonObject().apply { values.toSortedMap().forEach { (k,v) -> addProperty(k,v) } }
    private fun publish(error: StremioAccountError?=null) {
        mutableState.value=StremioAccountState(ready=true,connected=session.text("authKey")!=null,
            displayName=session.text("displayName"),linkUrl=session.text("link"),linkCode=session.text("code"),lastSyncAt=session.number("lastSyncAt"),error=error,
            failedAddons=session.getAsJsonArray("addonFailed")?.map { it.asString }.orEmpty())
    }
    private fun String?.instantMs(): Long? = this?.let { value -> runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull() }
}
