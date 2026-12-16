package com.streamvault.feature.provider.singlestream

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamLinkKind
import com.streamvault.domain.phone.PhoneAddKind
import com.streamvault.domain.phone.PhoneAddSession
import com.streamvault.domain.repository.ManagedPlaylistRepository
import com.streamvault.domain.repository.SingleStreamHistoryRepository
import com.streamvault.domain.repository.StreamLinkProbe
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which page of the Single stream dialog is showing. */
enum class SingleStreamStep {
    /** URL, recent links, optional headers; Play / Add to playlist / Cancel. */
    INPUT,

    /** The link looks like an IPTV provider's channel list: add it as a provider, or save it as one stream. */
    LOOKS_LIKE_PROVIDER,

    /** Pick an existing hand-made playlist or "New playlist". */
    CHOOSE_PLAYLIST,

    /** Name the stream (and the playlist, when it is new), then Save. */
    NAME
}

enum class SingleStreamInputError { INVALID_URL, INVALID_HEADER }

enum class SingleStreamSaveError { NAME_REQUIRED, DUPLICATE, FAILED }

/** The "send from phone" QR panel on the INPUT page. */
enum class SingleStreamPhoneStatus { OFF, STARTING, READY, RECEIVED, EXPIRED, ERROR }

data class SingleStreamUiState(
    val step: SingleStreamStep = SingleStreamStep.INPUT,
    val url: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val showAdvanced: Boolean = false,
    val inputError: SingleStreamInputError? = null,
    val recent: List<ManagedPlaylistEntry> = emptyList(),
    val playlists: List<ManagedPlaylist> = emptyList(),
    /** Target playlist for the NAME step; null means a new playlist. */
    val targetPlaylistId: Long? = null,
    val newPlaylistName: String = "",
    val streamName: String = "",
    val saving: Boolean = false,
    /** A one-off look at the link (is it a provider's channel list?) is running after "Add to playlist". */
    val checking: Boolean = false,
    val saveError: SingleStreamSaveError? = null,
    /** Opened from the player to save the stream being watched: there is no INPUT step to go back to. */
    val addOnly: Boolean = false,
    val phoneStatus: SingleStreamPhoneStatus = SingleStreamPhoneStatus.OFF,
    /**
     * Counts the times a whole link was filled in for the user (on open, from Recent or from the
     * phone), so the dialog moves focus to Play then, and not while the user types.
     */
    val urlFilledCount: Int = 0,
    /** Address the QR code encodes while [phoneStatus] is READY. */
    val phoneUrl: String? = null
) {
    val canSubmitUrl: Boolean get() = url.isNotBlank()
    val isNewPlaylist: Boolean get() = targetPlaylistId == null
}

/** One-shot results the host acts on. */
sealed interface SingleStreamEvent {
    data class Play(val request: PlayerNavigationRequest) : SingleStreamEvent
    data class Saved(val playlistName: String) : SingleStreamEvent
}

@HiltViewModel
class SingleStreamViewModel @Inject constructor(
    private val playlists: ManagedPlaylistRepository,
    private val history: SingleStreamHistoryRepository,
    private val phoneAdd: PhoneAddSession,
    private val linkProbe: StreamLinkProbe
) : ViewModel() {

    private val _state = MutableStateFlow(SingleStreamUiState())
    val state: StateFlow<SingleStreamUiState> = _state.asStateFlow()

    private val _events = MutableStateFlow<SingleStreamEvent?>(null)
    val events: StateFlow<SingleStreamEvent?> = _events.asStateFlow()

    private var started = false
    private var probeJob: Job? = null
    private val probeResults = mutableMapOf<ProbeKey, StreamLinkKind>()

    /** What a probe result belongs to: the same link with the same headers. */
    private data class ProbeKey(val url: String, val userAgent: String, val referer: String)

    init {
        viewModelScope.launch { phoneAdd.state.collect(::onPhoneState) }
        viewModelScope.launch { history.observeRecent().collect { list -> _state.update { it.copy(recent = list) } } }
        viewModelScope.launch {
            playlists.observePlaylists().collect { list -> _state.update { it.copy(playlists = list) } }
        }
    }

    /**
     * Applies the dialog's starting values once per view model: a prefilled URL (from "open with"
     * or QR), or a stream to save straight from the player ([addOnly]).
     */
    private var defaultPlaylistName = ""

    fun start(initial: ManagedPlaylistEntry?, addOnly: Boolean, defaultPlaylistName: String) {
        if (started) return
        started = true
        this.defaultPlaylistName = defaultPlaylistName.trim()
        _state.update {
            it.copy(
                url = initial?.url.orEmpty(),
                userAgent = initial?.userAgent.orEmpty(),
                referer = initial?.referer.orEmpty(),
                showAdvanced = initial != null && (initial.userAgent.isNotBlank() || initial.referer.isNotBlank()),
                streamName = initial?.name.orEmpty(),
                newPlaylistName = defaultPlaylistName,
                addOnly = addOnly,
                urlFilledCount = if (initial?.url.isNullOrBlank()) 0 else 1
            )
        }
        if (addOnly) onAddToPlaylist()
    }

    fun onUrlChange(value: String) {
        cancelProbe()
        _state.update { it.copy(url = value, inputError = null) }
    }

    fun onUserAgentChange(value: String) {
        cancelProbe()
        _state.update { it.copy(userAgent = value, inputError = null) }
    }

    fun onRefererChange(value: String) {
        cancelProbe()
        _state.update { it.copy(referer = value, inputError = null) }
    }

    fun onToggleAdvanced() = _state.update { it.copy(showAdvanced = !it.showAdvanced) }
    fun onStreamNameChange(value: String) = _state.update { it.copy(streamName = value, saveError = null) }
    fun onNewPlaylistNameChange(value: String) = _state.update { it.copy(newPlaylistName = value, saveError = null) }

    fun onRecentSelected(entry: ManagedPlaylistEntry) {
        cancelProbe()
        _state.update {
            it.copy(
                url = entry.url,
                userAgent = entry.userAgent,
                referer = entry.referer,
                showAdvanced = it.showAdvanced || entry.userAgent.isNotBlank() || entry.referer.isNotBlank(),
                streamName = entry.name,
                inputError = null,
                urlFilledCount = it.urlFilledCount + 1
            )
        }
    }

    fun onRemoveRecent(entry: ManagedPlaylistEntry) {
        viewModelScope.launch { history.remove(entry.url) }
    }

    fun onPlay() {
        val entry = validatedEntry() ?: return
        viewModelScope.launch { history.record(entry) }
        _events.value = SingleStreamEvent.Play(entry.toPlayerRequest())
    }

    fun onAddToPlaylist() {
        val entry = validatedEntry() ?: return
        val state = _state.value
        if (state.checking) return
        // From the player the stream already played, so there is nothing to check.
        if (state.addOnly) {
            showPlaylistPicker(entry)
            return
        }
        val key = ProbeKey(entry.url, entry.userAgent, entry.referer)
        val known = probeResults[key]
        if (known != null) {
            continueAfterProbe(entry, known)
            return
        }
        _state.update { it.copy(checking = true) }
        probeJob = viewModelScope.launch {
            val kind = try {
                linkProbe.probe(entry.url, entry.userAgent, entry.referer)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                StreamLinkKind.UNKNOWN
            }
            val current = _state.value
            // The link or its headers were edited while the check ran: this answer is for an old link.
            if (ProbeKey(current.url.trim(), current.userAgent.trim(), current.referer.trim()) != key) return@launch
            probeResults[key] = kind
            _state.update { it.copy(checking = false) }
            continueAfterProbe(entry, kind)
        }
    }

    /** "Save as one stream" on the provider question: carry on to the playlist picker as usual. */
    fun onSaveAsOneStream() {
        val entry = validatedEntry() ?: return
        showPlaylistPicker(entry)
    }

    private fun cancelProbe() {
        probeJob?.cancel()
        probeJob = null
        if (_state.value.checking) _state.update { it.copy(checking = false) }
    }

    private fun continueAfterProbe(entry: ManagedPlaylistEntry, kind: StreamLinkKind) {
        if (kind == StreamLinkKind.PROVIDER_PLAYLIST) {
            _state.update { it.copy(step = SingleStreamStep.LOOKS_LIKE_PROVIDER, saveError = null) }
        } else {
            showPlaylistPicker(entry)
        }
    }

    private fun showPlaylistPicker(entry: ManagedPlaylistEntry) {
        _state.update { state ->
            val streamName = state.streamName.ifBlank { ManagedPlaylists.hostOf(entry.url) }
            // From the player the playlist list may still be loading, so always show the picker
            // there ("New playlist" is always in it).
            if (state.playlists.isEmpty() && !state.addOnly) {
                state.copy(step = SingleStreamStep.NAME, targetPlaylistId = null, streamName = streamName, saveError = null)
            } else {
                state.copy(step = SingleStreamStep.CHOOSE_PLAYLIST, streamName = streamName, saveError = null)
            }
        }
    }

    fun onPlaylistChosen(providerId: Long?) = _state.update {
        // A new playlist starts with the default name only while no playlist has it yet, so the
        // picker never offers two playlists with the same name.
        val name = if (providerId == null && it.newPlaylistName.trim() == defaultPlaylistName &&
            it.playlists.any { playlist -> playlist.name.trim().equals(defaultPlaylistName, ignoreCase = true) }
        ) "" else it.newPlaylistName
        it.copy(step = SingleStreamStep.NAME, targetPlaylistId = providerId, newPlaylistName = name, saveError = null)
    }

    /** Back inside the dialog. Returns false when the host should close the dialog instead. */
    fun onBack(): Boolean {
        val state = _state.value
        if (state.saving) return true
        if (state.checking) {
            cancelProbe()
            return true
        }
        val previous = when (state.step) {
            SingleStreamStep.INPUT -> null
            SingleStreamStep.LOOKS_LIKE_PROVIDER -> SingleStreamStep.INPUT
            SingleStreamStep.CHOOSE_PLAYLIST -> if (state.addOnly) null else SingleStreamStep.INPUT
            SingleStreamStep.NAME -> when {
                state.playlists.isNotEmpty() || state.addOnly -> SingleStreamStep.CHOOSE_PLAYLIST
                state.addOnly -> null
                else -> SingleStreamStep.INPUT
            }
        } ?: return false
        _state.update { it.copy(step = previous, saveError = null) }
        return true
    }

    fun onSave() {
        val state = _state.value
        if (state.saving) return
        val entry = validatedEntry()?.copy(name = state.streamName.trim()) ?: return
        val playlistName = state.newPlaylistName.trim()
        if (state.isNewPlaylist && playlistName.isEmpty()) {
            _state.update { it.copy(saveError = SingleStreamSaveError.NAME_REQUIRED) }
            return
        }
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val targetId = state.targetPlaylistId
            val result: Result<*> = if (targetId == null) {
                playlists.createPlaylist(playlistName, entry)
            } else {
                playlists.addEntry(targetId, entry)
            }
            when (result) {
                is Result.Success -> {
                    history.record(entry)
                    val name = if (targetId == null) playlistName
                    else state.playlists.firstOrNull { it.providerId == targetId }?.name.orEmpty()
                    _state.update { it.copy(saving = false) }
                    _events.value = SingleStreamEvent.Saved(name)
                }
                is Result.Error -> {
                    val issue = (result.exception as? ManagedPlaylistException)?.issue
                    _state.update {
                        it.copy(
                            saving = false,
                            saveError = when (issue) {
                                ManagedPlaylistIssue.DUPLICATE_URL -> SingleStreamSaveError.DUPLICATE
                                ManagedPlaylistIssue.INVALID_INPUT -> SingleStreamSaveError.FAILED
                                else -> SingleStreamSaveError.FAILED
                            }
                        )
                    }
                }
                Result.Loading -> _state.update { it.copy(saving = false) }
            }
        }
    }

    fun onEventHandled() {
        _events.value = null
    }

    private fun validatedEntry(): ManagedPlaylistEntry? {
        val state = _state.value
        val url = state.url.trim()
        val error = when {
            !ManagedPlaylists.isSupportedStreamUrl(url) -> SingleStreamInputError.INVALID_URL
            !ManagedPlaylists.isValidHeaderValue(state.userAgent) ||
                !ManagedPlaylists.isValidHeaderValue(state.referer) -> SingleStreamInputError.INVALID_HEADER
            else -> null
        }
        if (error != null) {
            _state.update { it.copy(inputError = error, step = SingleStreamStep.INPUT) }
            return null
        }
        return ManagedPlaylistEntry(
            name = state.streamName.trim(),
            url = url,
            userAgent = state.userAgent.trim(),
            referer = state.referer.trim()
        )
    }

    fun onTogglePhone() {
        if (_state.value.phoneStatus in setOf(SingleStreamPhoneStatus.STARTING, SingleStreamPhoneStatus.READY)) {
            phoneAdd.stop(PhoneAddKind.STREAM)
            _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.OFF, phoneUrl = null) }
        } else {
            _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.STARTING, phoneUrl = null) }
            viewModelScope.launch { phoneAdd.start(PhoneAddKind.STREAM) }
        }
    }

    private fun onPhoneState(phone: com.streamvault.domain.phone.PhoneAddState) {
        val current = _state.value.phoneStatus
        // Only a session this dialog started counts; another screen's QR (or a stale result) is ignored.
        if (current == SingleStreamPhoneStatus.OFF || phone.kind != PhoneAddKind.STREAM) {
            if (current == SingleStreamPhoneStatus.READY && phone.kind == null) {
                _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.OFF, phoneUrl = null) }
            }
            return
        }
        val stream = phone.stream
        when {
            phone.completed && stream != null -> {
                onRecentSelected(stream)
                _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.RECEIVED, phoneUrl = null) }
            }
            phone.error -> _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.ERROR, phoneUrl = null) }
            phone.url != null -> _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.READY, phoneUrl = phone.url) }
            current == SingleStreamPhoneStatus.READY ->
                _state.update { it.copy(phoneStatus = SingleStreamPhoneStatus.EXPIRED, phoneUrl = null) }
        }
    }

    override fun onCleared() {
        if (_state.value.phoneStatus == SingleStreamPhoneStatus.READY ||
            _state.value.phoneStatus == SingleStreamPhoneStatus.STARTING
        ) {
            phoneAdd.stop(PhoneAddKind.STREAM)
        }
    }
}

/** Player request for a play-only single stream session. */
internal fun ManagedPlaylistEntry.toPlayerRequest(): PlayerNavigationRequest = PlayerNavigationRequest(
    streamUrl = url,
    title = name.ifBlank { ManagedPlaylists.hostOf(url) },
    contentType = "LIVE",
    isSingleStream = true,
    requestHeaders = buildMap {
        if (userAgent.isNotBlank()) put("User-Agent", userAgent)
        if (referer.isNotBlank()) put("Referer", referer)
    }
)
