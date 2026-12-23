package com.streamvault.app.tvinput

import com.streamvault.domain.util.runSuspendCatching
import android.content.ComponentName
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.os.SystemClock
import android.provider.BaseColumns
import android.util.Log
import androidx.core.content.edit
import com.streamvault.app.MainActivity
import com.streamvault.app.device.isTelevisionDevice
import com.streamvault.app.navigation.ExternalItemLinkCodec
import com.streamvault.app.tv.TvSurfaceParentalGate
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemLink
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.ProviderRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

@Singleton
class TvInputChannelSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val providerRepository: ProviderRepository,
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val parentalGate: TvSurfaceParentalGate,
    okHttpClient: OkHttpClient
) {
    private val logoPublisher = TvInputLogoPublisher(context, okHttpClient)

    // Logos run outside syncMutex and outside the caller's coroutine: a dead logo host must neither
    // keep the TV input setup on "Scanning" nor block the next refresh, and a cancelled refresh
    // (WorkManager REPLACE) must not throw away logos that were already downloaded.
    private val logoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var logoJob: Job? = null

    @Synchronized
    private fun launchLogoPublish(run: TvLogoRun, rowIdsByKey: Map<String, Long>) {
        // A run still in flight already covers these logos; the next sync picks up the rest.
        if (logoJob?.isActive == true) return
        logoJob = logoScope.launch { run.publish(rowIdsByKey) }
    }

    /**
     * Background refresh used by app startup, provider sync and settings. It does nothing until
     * the user has set StreamVault up as a TV input, so ordinary launches never load the whole
     * catalogue and guide just to publish to TvProvider.
     */
    suspend fun refreshTvInputCatalog() {
        refreshTvInputCatalogResult(onlyIfSetUp = true).onFailure { throwable ->
            Log.w(TAG, "TV input catalog sync failed", throwable)
        }
    }

    /**
     * Publishes the TV input provider's channels and guide to TvProvider.
     *
     * @param onlyIfSetUp when true, skip entirely unless the TV input setup has completed once
     * or channels of this input are already published. The setup activity passes false.
     */
    suspend fun refreshTvInputCatalogResult(onlyIfSetUp: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        var logoRun: TvLogoRun? = null
        var logoRowIds: Map<String, Long> = emptyMap()
        val result = syncMutex.withLock {
            runSuspendCatching {
                if (!context.isTelevisionDevice()) {
                    return@runSuspendCatching
                }
                if (onlyIfSetUp && !isTvInputSetUp()) {
                    return@runSuspendCatching
                }
                val provider = resolveTvInputProvider(
                    activeProvider = providerRepository.getActiveProvider().first(),
                    pickedProviderId = tvInputProviderId(),
                    providers = { providerRepository.getProviders().first() }
                )
                if (provider == null) {
                    deleteManagedChannels()
                    markTvInputSetUp(onlyIfSetUp)
                    return@runSuspendCatching
                }

                // Channels are streamed page by page (never the whole catalogue at once) and
                // diffed against TvProvider, so only changed rows are written.
                val run = publishChannels(provider)
                val publishedChannelIds = loadExistingChannels()

                publishPrograms(provider, publishedChannelIds)
                markTvInputSetUp(onlyIfSetUp)
                logoRun = run
                logoRowIds = publishedChannelIds
            }
        }
        // Logos last and best effort, after the lock is released: a slow or dead logo host never
        // delays or fails the guide or the setup.
        if (result.isSuccess) logoRun?.let { launchLogoPublish(it, logoRowIds) }
        result
    }

    private val visibilityObserverStarted = AtomicBoolean(false)

    /**
     * Republishes the catalog whenever the hidden or locked sets (hidden channels and categories,
     * parental-locked categories, protection level) change, so hiding or locking something in
     * the app also removes it from Live Channels. Call once after the startup publish: the
     * initial state is skipped and later changes are debounced.
     */
    fun startObservingVisibilityChanges(
        scope: CoroutineScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
                Log.w(TAG, "TV input visibility observer stopped", throwable)
            }
        )
    ) {
        if (!visibilityObserverStarted.compareAndSet(false, true)) return
        val changes = tvInputTargetProviderIds(
            active = providerRepository.getActiveProvider().map { it?.id },
            picked = tvInputProviderIdFlow(),
            existing = providerRepository.getProviders().map { providers -> providers.map { it.id } }
        ).flatMapLatest { providerId ->
            if (providerId == null) emptyFlow() else parentalGate.channelVisibility(providerId)
        }
        scope.launch {
            republishOnVisibilityChange(changes, VISIBILITY_REPUBLISH_DEBOUNCE_MS) {
                refreshTvInputCatalog()
            }
        }
    }

    /**
     * Stores the provider the user explicitly picked for the TV input. While one is picked and
     * still exists, the sync publishes it instead of the active provider. Storing it never
     * changes the app's active provider.
     */
    fun setTvInputProvider(providerId: Long) {
        setupPreferences().edit { putLong(KEY_TV_INPUT_PROVIDER_ID, providerId) }
    }

    fun tvInputProviderId(): Long? =
        setupPreferences().getLong(KEY_TV_INPUT_PROVIDER_ID, NO_PROVIDER_ID).takeIf { it != NO_PROVIDER_ID }

    /** The picked provider id, re-emitted whenever [setTvInputProvider] changes it. */
    private fun tvInputProviderIdFlow(): Flow<Long?> = callbackFlow {
        val preferences = setupPreferences()
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == KEY_TV_INPUT_PROVIDER_ID) trySend(tvInputProviderId())
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(tvInputProviderId())
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Visits the provider's publishable channels one page at a time. Locked or hidden channels
     * are never published, even if an in-app unlock session currently exposes them. Rows without
     * a portable stream identity cannot get a stable TIF key, so they are skipped.
     */
    private suspend fun forEachPublishableChannelPage(
        provider: Provider,
        onPage: suspend (List<Channel>) -> Unit
    ) {
        forEachTvChannelPage(
            pageSize = CHANNEL_PAGE_SIZE,
            loadPage = { limit, offset -> channelRepository.getChannelsPageSnapshot(provider.id, limit, offset) }
        ) { page ->
            val publishable = parentalGate.filterChannels(provider.id, page).filter { it.streamId != 0L }
            if (publishable.isNotEmpty()) onPage(publishable)
        }
    }

    private fun markTvInputSetUp(onlyIfSetUp: Boolean) {
        if (onlyIfSetUp) return
        setupPreferences().edit { putBoolean(KEY_SETUP_COMPLETED, true) }
    }

    private fun isTvInputSetUp(): Boolean =
        setupPreferences().getBoolean(KEY_SETUP_COMPLETED, false) || hasPublishedChannels()

    private fun setupPreferences() =
        context.getSharedPreferences(SETUP_PREFERENCES_NAME, Context.MODE_PRIVATE)

    /** Stops at the first row of this input instead of materialising the channel table. */
    private fun hasPublishedChannels(): Boolean {
        val targetInputId = inputId()
        return context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(CHANNEL_COLUMN_INPUT_ID),
            null,
            null,
            null
        )?.use { cursor ->
            val inputIdIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INPUT_ID)
            var found = false
            while (!found && cursor.moveToNext()) {
                found = cursor.getString(inputIdIndex) == targetInputId
            }
            found
        } ?: false
    }

    /**
     * Incremental channel publish: each catalogue page is diffed against the rows already in
     * TvProvider and only inserts and changed rows are written. Rows whose channel is gone are
     * deleted after the last page, so a failed page never deletes channels.
     */
    private suspend fun publishChannels(provider: Provider): TvLogoRun {
        val diff = TvChannelDiff(loadExistingChannelRows())
        val operations = OperationBatcher("channels")
        val logoRun = logoPublisher.newRun()
        var unchanged = 0
        forEachPublishableChannelPage(provider) { channels ->
            channels.forEach { channel ->
                val key = stableTvChannelKey(provider, channel)
                val action = diff.classify(key, encodeChannelData(provider.id, channel))
                when (action) {
                    TvChannelSyncAction.Insert ->
                        operations += ContentProviderOperation.newInsert(TvContract.Channels.CONTENT_URI)
                            .withValues(buildChannelValues(provider, channel))
                            .build()
                    is TvChannelSyncAction.Update ->
                        operations += ContentProviderOperation.newUpdate(
                            ContentUris.withAppendedId(TvContract.Channels.CONTENT_URI, action.rowId)
                        ).withValues(buildChannelValues(provider, channel)).build()
                    TvChannelSyncAction.Unchanged -> unchanged++
                    TvChannelSyncAction.Duplicate -> Unit
                }
                if (action != TvChannelSyncAction.Duplicate) {
                    logoRun.consider(key, channel.logoUrl, rowInserted = action == TvChannelSyncAction.Insert)
                }
            }
        }
        diff.staleRowIds().forEach { rowId ->
            operations += ContentProviderOperation.newDelete(
                ContentUris.withAppendedId(TvContract.Channels.CONTENT_URI, rowId)
            ).build()
        }
        operations.finish()
        Log.i(TAG, "TV input channels unchanged=$unchanged")
        return logoRun
    }

    /**
     * Loads the guide one channel chunk at a time and applies inserts as they are produced, so
     * only one chunk's programmes are held in memory. Existing rows are read once (one cursor,
     * fingerprint hashes only) and stale rows of replaced channels are deleted at the end.
     */
    private suspend fun publishPrograms(
        provider: Provider,
        channelIds: Map<String, Long>
    ) {
        val existing = loadExistingPrograms(channelIds.values.toSet())
        val kept = HashSet<Long>()
        val replaceableChannelIds = HashSet<Long>()
        val operations = OperationBatcher("programs")
        // Second paged walk of the catalogue: programmes need the TvProvider row ids that the
        // channel pass just created.
        forEachPublishableChannelPage(provider) { channels ->
            channels.chunked(EPG_QUERY_CHUNK_SIZE).forEach { chunk ->
                // A failed guide lookup must not look like "no programmes": skip the chunk so its
                // channels keep what is already published instead of being wiped.
                val programsByChannelId = runSuspendCatching { loadPrograms(provider.id, chunk) }
                    .getOrElse { error ->
                        Log.w(TAG, "TV input guide lookup failed; keeping existing programmes for ${chunk.size} channels", error)
                        return@forEach
                    }
                chunk.forEach { channel ->
                    val programs = programsByChannelId[channel.id].orEmpty()
                    if (!shouldReplaceTvPrograms(channel, programs)) return@forEach
                    val channelKey = stableTvChannelKey(provider, channel)
                    val tvChannelId = channelIds[channelKey] ?: return@forEach
                    replaceableChannelIds += tvChannelId
                    selectTvPrograms(programs, System.currentTimeMillis(), MAX_PROGRAMS_PER_CHANNEL).forEach { program ->
                        val fingerprint = stableTvProgramKey(provider, channel, program)
                        val hash = tvProgramKeyHash(fingerprint)
                        if (!kept.add(hash) || hash in existing) return@forEach
                        val values = buildProgramValues(tvChannelId, provider.id, channel, program)
                        values.put(PROGRAM_COLUMN_INTERNAL_PROVIDER_DATA, fingerprint)
                        operations += ContentProviderOperation.newInsert(TvContract.Programs.CONTENT_URI)
                            .withValues(values)
                            .build()
                    }
                }
            }
        }
        existing.forEach { (hash, row) ->
            if (hash in kept || row.channelRowId !in replaceableChannelIds) return@forEach
            operations += ContentProviderOperation.newDelete(
                ContentUris.withAppendedId(TvContract.Programs.CONTENT_URI, row.id)
            ).build()
        }
        operations.finish()
    }

    /** Applies operations in [CONTENT_PROVIDER_BATCH_SIZE] chunks as they are added. */
    private inner class OperationBatcher(private val stage: String) {
        private val pending = ArrayList<ContentProviderOperation>(CONTENT_PROVIDER_BATCH_SIZE)
        private val startedAt = SystemClock.elapsedRealtime()
        private var total = 0

        operator fun plusAssign(operation: ContentProviderOperation) {
            pending += operation
            total++
            if (pending.size >= CONTENT_PROVIDER_BATCH_SIZE) flush()
        }

        fun finish() {
            flush()
            Log.i(TAG, "TV input $stage operations=$total took=${SystemClock.elapsedRealtime() - startedAt}ms")
        }

        private fun flush() {
            if (pending.isEmpty()) return
            context.contentResolver.applyBatch(TvContract.AUTHORITY, ArrayList(pending))
            pending.clear()
        }
    }

    private fun loadExistingChannelRows(): Map<String, ExistingTvChannel> {
        val targetInputId = inputId()
        return context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(
                BaseColumns._ID,
                CHANNEL_COLUMN_INPUT_ID,
                CHANNEL_COLUMN_INTERNAL_PROVIDER_ID,
                CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA
            ),
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val inputIdIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INPUT_ID)
            val keyIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INTERNAL_PROVIDER_ID)
            val dataIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA)
            buildMap {
                while (cursor.moveToNext()) {
                    if (cursor.getString(inputIdIndex) == targetInputId) {
                        put(
                            cursor.getString(keyIndex),
                            ExistingTvChannel(cursor.getLong(idIndex), cursor.getString(dataIndex).orEmpty())
                        )
                    }
                }
            }
        }.orEmpty()
    }

    private fun loadExistingPrograms(channelIds: Set<Long>): Map<Long, ExistingTvProgram> {
        if (channelIds.isEmpty()) return emptyMap()
        // Keyed by hash: a large guide has hundreds of thousands of rows.
        val result = HashMap<Long, ExistingTvProgram>()
        // TvProvider rejects SQL selection for ordinary TV inputs. It already scopes
        // this query to our package; filter the replaceable channels in one cursor
        // instead of sending an unsupported IN clause (or one Binder call/channel).
        context.contentResolver.query(
            TvContract.Programs.CONTENT_URI,
            arrayOf(BaseColumns._ID, PROGRAM_COLUMN_CHANNEL_ID, PROGRAM_COLUMN_INTERNAL_PROVIDER_DATA),
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val channelIdIndex = cursor.getColumnIndexOrThrow(PROGRAM_COLUMN_CHANNEL_ID)
            val dataIndex = cursor.getColumnIndexOrThrow(PROGRAM_COLUMN_INTERNAL_PROVIDER_DATA)
            while (cursor.moveToNext()) {
                val channelRowId = cursor.getLong(channelIdIndex)
                if (channelRowId !in channelIds) continue
                cursor.getString(dataIndex)?.let {
                    result[tvProgramKeyHash(it)] = ExistingTvProgram(cursor.getLong(idIndex), channelRowId)
                }
            }
        }
        return result
    }

    private fun applyBatches(operations: List<ContentProviderOperation>, stage: String) {
        val startedAt = System.currentTimeMillis()
        operations.chunked(CONTENT_PROVIDER_BATCH_SIZE).forEach { chunk ->
            context.contentResolver.applyBatch(TvContract.AUTHORITY, ArrayList(chunk))
        }
        Log.i(TAG, "TV input $stage operations=${operations.size} took=${System.currentTimeMillis() - startedAt}ms")
    }

    /**
     * Programmes per internal channel id, resolved exactly like the in-app guide (external EPG
     * sources and mappings first, provider guide as fallback) for the export window.
     */
    private suspend fun loadPrograms(providerId: Long, channels: List<Channel>): Map<Long, List<Program>> {
        val now = System.currentTimeMillis()
        val start = now - PROGRAM_LOOKBACK_MS
        val end = now + PROGRAM_LOOKAHEAD_MS
        return resolveTvChannelPrograms(
            channels = channels,
            windowStart = start,
            windowEnd = end,
            loadResolved = { ids -> epgRepository.getResolvedProgramsForChannels(providerId, ids, start, end) },
            loadProviderNative = { keys, fetchStart, fetchEnd ->
                buildMap {
                    keys.chunked(EPG_QUERY_CHUNK_SIZE).forEach { chunk ->
                        putAll(epgRepository.getProgramsForChannelsSnapshot(providerId, chunk, fetchStart, fetchEnd))
                    }
                }
            }
        )
    }

    private fun loadExistingChannels(): Map<String, Long> {
        val targetInputId = inputId()
        return context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(BaseColumns._ID, CHANNEL_COLUMN_INPUT_ID, CHANNEL_COLUMN_INTERNAL_PROVIDER_ID),
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val inputIdIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INPUT_ID)
            val keyIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INTERNAL_PROVIDER_ID)
            buildMap {
                while (cursor.moveToNext()) {
                    if (cursor.getString(inputIdIndex) == targetInputId) {
                        put(cursor.getString(keyIndex), cursor.getLong(idIndex))
                    }
                }
            }
        }.orEmpty()
    }

    private fun buildChannelValues(provider: Provider, channel: Channel): ContentValues = ContentValues().apply {
        put(CHANNEL_COLUMN_INPUT_ID, inputId())
        put(CHANNEL_COLUMN_TYPE, TvContract.Channels.TYPE_OTHER)
        put(CHANNEL_COLUMN_SERVICE_TYPE, TvContract.Channels.SERVICE_TYPE_AUDIO_VIDEO)
        put(CHANNEL_COLUMN_DISPLAY_NUMBER, channel.number.toString())
        put(CHANNEL_COLUMN_DISPLAY_NAME, channel.name)
        put(CHANNEL_COLUMN_DESCRIPTION, channel.categoryName ?: "IPTV")
        put(CHANNEL_COLUMN_INTERNAL_PROVIDER_ID, stableTvChannelKey(provider, channel))
        put(CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA, encodeChannelData(provider.id, channel))
        put(CHANNEL_COLUMN_APP_LINK_INTENT_URI, buildChannelAppLinkUri(context, channel))
    }

    private fun buildProgramValues(channelId: Long, providerId: Long, channel: Channel, program: Program): ContentValues = ContentValues().apply {
        put(PROGRAM_COLUMN_CHANNEL_ID, channelId)
        put(PROGRAM_COLUMN_TITLE, program.title)
        put(PROGRAM_COLUMN_DESCRIPTION, program.description)
        put(PROGRAM_COLUMN_START_TIME_UTC_MILLIS, program.startTime)
        put(PROGRAM_COLUMN_END_TIME_UTC_MILLIS, program.endTime)
        put(PROGRAM_COLUMN_INTERNAL_PROVIDER_DATA, "${providerId}:${channel.id}:${program.startTime}")
    }

    private fun deleteManagedChannels() {
        val operations = loadExistingChannels().values.map { channelId ->
            ContentProviderOperation.newDelete(
                ContentUris.withAppendedId(TvContract.Channels.CONTENT_URI, channelId)
            ).build()
        }
        applyBatches(operations, "channel deletions")
    }

    private fun inputId(): String = ComponentName(context, StreamVaultTvInputService::class.java).flattenToShortString()

    private fun encodeChannelData(providerId: Long, channel: Channel): String =
        listOf(
            providerId,
            channel.id,
            channel.epgChannelId.orEmpty(),
            sha256Prefix(
                listOf(
                    channel.streamId,
                    channel.number,
                    channel.name,
                    channel.categoryName.orEmpty(),
                    channel.streamUrl
                ).joinToString("|")
            )
        ).joinToString(ENTRY_SEPARATOR)

    private companion object {
        const val TAG = "TvInputChannelSync"
        const val CHANNEL_COLUMN_INPUT_ID = "input_id"
        const val CHANNEL_COLUMN_TYPE = "type"
        const val CHANNEL_COLUMN_SERVICE_TYPE = "service_type"
        const val CHANNEL_COLUMN_DISPLAY_NUMBER = "display_number"
        const val CHANNEL_COLUMN_DISPLAY_NAME = "display_name"
        const val CHANNEL_COLUMN_DESCRIPTION = "description"
        const val CHANNEL_COLUMN_BROWSABLE = "browsable"
        const val CHANNEL_COLUMN_INTERNAL_PROVIDER_ID = "internal_provider_id"
        const val CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA = "internal_provider_data"
        const val CHANNEL_COLUMN_APP_LINK_INTENT_URI = "app_link_intent_uri"
        const val PROGRAM_COLUMN_CHANNEL_ID = "channel_id"
        const val PROGRAM_COLUMN_TITLE = "title"
        const val PROGRAM_COLUMN_DESCRIPTION = "description"
        const val PROGRAM_COLUMN_START_TIME_UTC_MILLIS = "start_time_utc_millis"
        const val PROGRAM_COLUMN_END_TIME_UTC_MILLIS = "end_time_utc_millis"
        const val PROGRAM_COLUMN_INTERNAL_PROVIDER_DATA = "internal_provider_data"
        const val EPG_QUERY_CHUNK_SIZE = 200
        const val CHANNEL_PAGE_SIZE = 500
        const val CONTENT_PROVIDER_BATCH_SIZE = 200
        const val MAX_PROGRAMS_PER_CHANNEL = 24
        const val PROGRAM_LOOKBACK_MS = 3 * 60 * 60 * 1000L
        const val PROGRAM_LOOKAHEAD_MS = 18 * 60 * 60 * 1000L
        const val ENTRY_SEPARATOR = ":"
        const val SETUP_PREFERENCES_NAME = "tv_input_sync"
        const val KEY_SETUP_COMPLETED = "setup_completed"
        const val KEY_TV_INPUT_PROVIDER_ID = "tv_input_provider_id"
        const val NO_PROVIDER_ID = -1L
        val syncMutex = Mutex()
    }
}

/**
 * App-link stored in TvProvider. Intent.toUri keeps only primitive extras, so the channel is
 * carried by the public streamvault://live link (resolved against the catalogue, with hidden
 * and parental rules) instead of a Serializable player request.
 */
internal fun buildChannelAppLinkUri(context: Context, channel: Channel): String {
    val link = runCatching {
        ExternalItemLink(ExternalItemType.LIVE, channel.id, channel.providerId, ExternalItemAction.PLAY)
    }.getOrNull()
    val intent = if (link != null) {
        ExternalItemLinkCodec.intent(context, link)
    } else {
        Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    return intent.toUri(Intent.URI_INTENT_SCHEME)
}

internal fun stableTvChannelKey(provider: Provider, channel: Channel): String {
    val normalizedUrl = runCatching {
        val uri = URI(provider.serverUrl.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val port = when {
            uri.port < 0 -> ""
            scheme == "http" && uri.port == 80 -> ""
            scheme == "https" && uri.port == 443 -> ""
            else -> ":${uri.port}"
        }
        "$scheme://$host$port${uri.rawPath.orEmpty().trimEnd('/')}"
    }.getOrElse { provider.serverUrl.trim().trimEnd('/').lowercase(Locale.ROOT) }
    val providerIdentity = listOf(
        normalizedUrl,
        provider.username.trim(),
        provider.type.name,
        provider.stalkerMacAddress.trim().uppercase(Locale.ROOT)
    ).joinToString("|")
    val providerHash = sha256Prefix(providerIdentity)
    val remoteStreamId = channel.streamId.takeIf { it != 0L }
        ?: error("TV input channel '${channel.name}' has no portable stream identity")
    return "$providerHash:$remoteStreamId"
}

/** A program fingerprint in 8 bytes. */
internal fun tvProgramKeyHash(fingerprint: String): Long =
    java.nio.ByteBuffer.wrap(
        MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray(Charsets.UTF_8))
    ).long

private fun stableTvProgramKey(provider: Provider, channel: Channel, program: Program): String {
    val channelKey = stableTvChannelKey(provider, channel)
    val contentHash = sha256Prefix(
        listOf(program.title, program.description.orEmpty()).joinToString("|"),
        byteCount = 6
    )
    return "$channelKey:${program.startTime}:${program.endTime}:$contentHash"
}

private fun sha256Prefix(value: String, byteCount: Int = 12): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .take(byteCount)
        .joinToString("") { byte -> "%02x".format(byte) }

internal fun shouldReplaceTvPrograms(channel: Channel, programs: List<Program>): Boolean {
    if (programs.isNotEmpty()) return true
    return channel.epgChannelId.isNullOrBlank()
}

private const val VISIBILITY_REPUBLISH_DEBOUNCE_MS = 1_500L

/** The provider whose channels are published: the one picked for the TV input, else the active one. */
internal fun tvInputTargetProviderIds(
    active: Flow<Long?>,
    picked: Flow<Long?>,
    existing: Flow<List<Long>>
): Flow<Long?> =
    // The same order as selectTvInputProvider, so the watched provider is the published one.
    combine(active, picked, existing) { activeId, pickedId, ids ->
        pickedId?.takeIf { it in ids } ?: activeId ?: ids.firstOrNull()
    }.distinctUntilChanged()

private const val VISIBILITY_OBSERVER_MAX_RESTARTS = 5
private const val VISIBILITY_OBSERVER_RESTART_DELAY_MS = 5_000L

/**
 * Skips the initial state (startup already publishes) and debounces bursts of edits. A failing
 * upstream flow (for example a Room error during a restore) is reported and resubscribed a few
 * times with a growing delay instead of crashing the process; the resubscribed initial state
 * republishes, so a change missed during the outage is not lost.
 */
@OptIn(FlowPreview::class)
internal suspend fun republishOnVisibilityChange(
    changes: Flow<Any?>,
    debounceMs: Long,
    onFailure: (Exception) -> Unit = {
        Log.w("TvInputChannelSync", "Visibility-triggered TV input republish failed", it)
    },
    restartDelayMs: Long = VISIBILITY_OBSERVER_RESTART_DELAY_MS,
    republish: suspend () -> Unit
) {
    var restarts = 0
    while (true) {
        try {
            val source = if (restarts == 0) changes.drop(1) else changes
            source.debounce(debounceMs).collect {
                try {
                    republish()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    onFailure(failure)
                }
            }
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onFailure(failure)
            if (++restarts > VISIBILITY_OBSERVER_MAX_RESTARTS) return
            delay(restartDelayMs * restarts)
        }
    }
}
