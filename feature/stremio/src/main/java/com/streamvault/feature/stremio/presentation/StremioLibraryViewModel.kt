package com.streamvault.feature.stremio.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.stremio.*
import com.streamvault.domain.repository.StremioAddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class StremioLibraryRow(val addonId: Long, val preview: StremioMetaPreview, val lastWatchedAt: Long = 0, val watched: Boolean = false, val notifications: Boolean = true)
@HiltViewModel
class StremioLibraryViewModel internal constructor(
    private val repository: StremioAddonRepository,
    historyRepository: com.streamvault.domain.repository.StremioPlaybackHistoryRepository,
    contentAccess: StremioContentAccess,
    parental: StremioCatalogParentalAccess,
    private val cache: StremioLibraryMetaCache,
    private val buildDispatcher: CoroutineDispatcher
) : ViewModel() {
    @Inject constructor(
        repository: StremioAddonRepository,
        historyRepository: com.streamvault.domain.repository.StremioPlaybackHistoryRepository,
        contentAccess: StremioContentAccess,
        parental: StremioCatalogParentalAccess,
        cache: StremioLibraryMetaCache
    ) : this(repository, historyRepository, contentAccess, parental, cache, Dispatchers.Default)

    private val rows = MutableStateFlow<List<StremioLibraryRow>>(emptyList())
    val state = rows.asStateFlow()
    val loading = MutableStateFlow(false)

    /** Answers from the meta add-ons while this screen lives; a null value is a failed request. */
    private val details = MutableStateFlow<Map<String, StremioMetaDetail?>>(emptyMap())
    private val requests = mutableMapOf<String, Job>()
    private val semaphore = Semaphore(4)
    private var installs = emptyList<Pair<Long, String>>()

    /** What the rows are built from. A StateFlow, so answers that arrive together cost one pass. */
    private val latest = MutableStateFlow<LibraryInput?>(null)
    private var rules: StremioCatalogParentalState? = null
    private var epoch = 0

    init {
        viewModelScope.launch {
            combine(repository.observeAddons(), historyRepository.observeHistory(), contentAccess.state, parental.state,
                details) { addons, history, visibility, parent, known ->
                LibraryInput(addons, history, visibility.canAccessContent && parent.isReady, parent, known)
            }.collect { accept(it) }
        }
        viewModelScope.launch {
            latest.filterNotNull().collect { input ->
                if (!input.allowed) return@collect
                val built = withContext(buildDispatcher) { buildRows(input) }
                val now = latest.value ?: return@collect
                // Outdated: access, parental rules or the saved items changed meanwhile.
                if (now.epoch != input.epoch || now.addons != input.addons) return@collect
                rows.value = built
                loading.value = savedItems(input.addons).any { it.key !in input.details }
            }
        }
    }

    /** Main thread: what must happen at once, and the requests. The rows are built elsewhere. */
    private fun accept(input: LibraryInput) {
        // Nothing built under other rules may stay on screen, not even until the next pass is ready.
        if (!input.allowed || input.parental != rules) {
            rules = input.parental
            epoch++
            rows.value = emptyList()
        }
        if (!input.allowed) {
            requests.values.toList().forEach { it.cancel() }
            requests.clear()
            latest.value = input.copy(epoch = epoch)
            loading.value = false
            return
        }
        // Failed requests are tried again when an add-on is added, removed or re-pointed.
        val current = input.addons.filter { it.enabled }.map { it.id to it.installUrl }
        if (current != installs) {
            installs = current
            if (input.details.containsValue(null)) {
                details.update { known -> known.filterValues { it != null } }
                return
            }
        }
        val saved = savedItems(input.addons)
        val waiting = saved.filter { it.key !in details.value }
        val next = input.copy(epoch = epoch)
        if (waiting.isNotEmpty() || (next != latest.value && rows.value.isEmpty() && saved.isNotEmpty())) {
            loading.value = true
        }
        latest.value = next
        waiting.forEach(::request)
    }

    private fun savedItems(addons: List<StremioAddon>): List<SavedItem> = addons.filter { it.enabled }.flatMap { addon ->
        addon.catalogSettings.filterValues { it }.keys.mapNotNull { key ->
            decodeStremioLibraryKey(key)?.let { (type, id) -> SavedItem(addon, type, id) }
        }
    }

    private fun buildRows(input: LibraryInput): List<StremioLibraryRow> {
        val saved = savedItems(input.addons)
        val byItem = HashMap<String, MutableList<StremioPlaybackHistory>>()
        input.history.forEach { record ->
            byItem.getOrPut(record.exactVideoId) { mutableListOf() } += record
            record.parentSeriesId?.takeIf { it != record.exactVideoId }?.let { parent ->
                byItem.getOrPut(parent) { mutableListOf() } += record
            }
        }
        val index = HistoryIndex(input.history.associateBy { it.contentKey }, byItem)
        val fingerprints = saved.map { it.addon }.distinctBy { it.id }.associate { it.id to it.installFingerprint() }
        val parent = input.parental
        return saved.mapNotNull { row(it, input, index, fingerprints.getValue(it.addon.id)) }.filter { row ->
            val ref = StremioCatalogRef(row.preview.type, row.preview.id, row.preview.name)
            val gate = parent.accessFor(ref)
            !gate.hidden && !gate.locked && row.preview.genres.none { genre ->
                parent.accessForGenre(ref,genre).let { it.hidden || it.locked }
            }
        }
    }

    private fun request(item: SavedItem) {
        if (item.key in requests) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val metadata = semaphore.withPermit {
                try {
                    repository.resolveMeta(item.addon.id, item.type, item.id).result?.resource
                } catch (cancel: CancellationException) { throw cancel
                } catch (_: Exception) { null }
            }
            metadata?.let { cache.put(item.addon.id, it.toPreview().copy(id = item.id, type = item.type)) }
            requests.remove(item.key)
            details.update { it + (item.key to metadata) }
        }
        requests[item.key] = job
        job.start()
    }

    private fun row(item: SavedItem, input: LibraryInput, history: HistoryIndex, fingerprint: String): StremioLibraryRow? {
        val (addon, type, id) = item
        val answered = item.key in input.details
        val metadata = input.details[item.key]
        val stored = cache.get(addon.id, type, id)
        val gated = input.parental.parentalControlLevel > 0
        // Under parental control an item is only listed early when its genres are known.
        if (gated && !answered && stored == null) return null
        val records = history.byItem[id].orEmpty().filter {
            stremioPlaybackContentKey(type.typeName, it.exactVideoId, id, fingerprint) == it.contentKey
        }
        val played = records.maxByOrNull { it.lastWatchedAt }?.takeUnless { gated }
        val fromHistory = played?.let {
            StremioMetaPreview(id, type,
                if (type == StremioMediaType.SERIES) it.title.substringBefore(" · ") else it.title,
                poster = it.posterUrl)
        }
        val released = metadata?.videos.orEmpty().filter { it.releaseInstant()?.isAfter(java.time.Instant.now()) != true }
        val watched = if (type == StremioMediaType.SERIES && released.isNotEmpty()) released.all { video ->
            val key = stremioPlaybackContentKey(type.typeName,video.id,id,fingerprint)
            history.byKey[key]?.watched
                ?: (addon.catalogSettings[stremioWatchedKey(type,video.id)] == true)
        } else (type != StremioMediaType.SERIES || answered) && records.any { it.watched }
        return StremioLibraryRow(addon.id,
            metadata?.toPreview() ?: stored ?: fromHistory ?: StremioMetaPreview(id, type, id),
            records.maxOfOrNull { it.lastWatchedAt } ?: 0L,
            watched,
            addon.catalogSettings[stremioNotificationsKey(type,id)] != false)
    }

    private data class SavedItem(val addon: StremioAddon, val type: StremioMediaType, val id: String) {
        val key get() = "${addon.id}:${type.typeName}:$id"
    }

    private class HistoryIndex(
        val byKey: Map<String, StremioPlaybackHistory>,
        val byItem: Map<String, List<StremioPlaybackHistory>>
    )

    private data class LibraryInput(
        val addons: List<StremioAddon>,
        val history: List<StremioPlaybackHistory>,
        val allowed: Boolean,
        val parental: StremioCatalogParentalState,
        val details: Map<String, StremioMetaDetail?>,
        /** Grows whenever the rows were cleared, so older passes are dropped. */
        val epoch: Int = 0
    )

    fun toggleNotifications(row: StremioLibraryRow) {
        viewModelScope.launch { repository.setCatalogEnabled(row.addonId,
            stremioNotificationsKey(row.preview.type,row.preview.id), !row.notifications) }
    }
}
