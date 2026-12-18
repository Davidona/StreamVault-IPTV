package com.streamvault.feature.provider.singlestream

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.PastedStreamLink
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamDrm
import com.streamvault.domain.repository.ManagedPlaylistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ManagedPlaylistEditorError { LAST_ENTRY, DUPLICATE, INVALID, NOT_FOUND, FAILED }

/** The stream being added (index null) or edited in the stream dialog. */
data class ManagedPlaylistEntryDraft(
    val index: Int?,
    val name: String = "",
    val url: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val headerFields: HeaderFields = HeaderFields(),
    val drmScheme: DrmScheme? = null,
    val drmLicense: String = "",
    val showAdvanced: Boolean = false,
    val urlInvalid: Boolean = false,
    val headerInvalid: Boolean = false,
    val otherHeadersInvalid: Boolean = false,
    val drmInvalid: Boolean = false
)

data class ManagedPlaylistEditorUiState(
    val providerId: Long = 0L,
    val loading: Boolean = true,
    val playlistName: String = "",
    val nameDraft: String = "",
    val entries: List<ManagedPlaylistEntry> = emptyList(),
    val busy: Boolean = false,
    val error: ManagedPlaylistEditorError? = null,
    val draft: ManagedPlaylistEntryDraft? = null,
    val confirmingDelete: Boolean = false,
    val deleted: Boolean = false
) {
    val canRename: Boolean get() = nameDraft.trim().isNotEmpty() && nameDraft.trim() != playlistName && !busy
}

@HiltViewModel
class ManagedPlaylistEditorViewModel @Inject constructor(
    private val repository: ManagedPlaylistRepository
) : ViewModel() {

    private val _state = MutableStateFlow(ManagedPlaylistEditorUiState())
    val state: StateFlow<ManagedPlaylistEditorUiState> = _state.asStateFlow()

    fun load(providerId: Long) {
        if (_state.value.providerId == providerId && !_state.value.loading) return
        _state.update { it.copy(providerId = providerId, loading = true) }
        viewModelScope.launch {
            val name = repository.observePlaylists().first().firstOrNull { it.providerId == providerId }?.name
            when (val entries = repository.getEntries(providerId)) {
                is Result.Success -> _state.update {
                    it.copy(
                        loading = false,
                        playlistName = name.orEmpty(),
                        nameDraft = name.orEmpty(),
                        entries = entries.data
                    )
                }
                else -> _state.update { it.copy(loading = false, error = ManagedPlaylistEditorError.NOT_FOUND) }
            }
        }
    }

    fun onNameDraftChange(value: String) = _state.update { it.copy(nameDraft = value, error = null) }

    fun onRename() {
        val state = _state.value
        if (!state.canRename) return
        run(refreshEntries = false, call = { repository.renamePlaylist(state.providerId, state.nameDraft) }) {
            _state.update { it.copy(playlistName = it.nameDraft.trim(), nameDraft = it.nameDraft.trim()) }
        }
    }

    fun onMove(index: Int, offset: Int) {
        val state = _state.value
        val target = index + offset
        if (target !in state.entries.indices) return
        run(call = { repository.moveEntry(state.providerId, index, target) })
    }

    fun onRemove(index: Int) {
        val state = _state.value
        run(call = { repository.removeEntry(state.providerId, index) })
    }

    fun onAddStream() = _state.update { it.copy(draft = ManagedPlaylistEntryDraft(index = null), error = null) }

    fun onEditStream(index: Int) = _state.update { state ->
        val entry = state.entries.getOrNull(index) ?: return@update state
        state.copy(
            draft = ManagedPlaylistEntryDraft(
                index = index,
                name = entry.name,
                url = entry.url,
                userAgent = entry.userAgent,
                referer = entry.referer,
                headerFields = HeaderFields.of(entry.headers),
                drmScheme = entry.drmScheme,
                drmLicense = entry.drmLicense,
                showAdvanced = entry.userAgent.isNotBlank() || entry.referer.isNotBlank() ||
                    entry.headers.isNotEmpty() || entry.drmScheme != null
            ),
            error = null
        )
    }

    fun onDraftChange(transform: (ManagedPlaylistEntryDraft) -> ManagedPlaylistEntryDraft) = _state.update { state ->
        val before = state.draft
        val changed = before?.let(transform)?.let { draft ->
            // A link pasted as `URL|User-Agent=...&drmScheme=...` is split into its fields.
            val pasted = PastedStreamLink.parse(draft.url)
                ?.takeIf { draft.url.length - before.url.length > 1 }
            if (pasted == null) draft else draft.withPasted(pasted)
        }
        state.copy(
            draft = changed?.copy(urlInvalid = false, headerInvalid = false, otherHeadersInvalid = false, drmInvalid = false),
            error = null
        )
    }

    fun onDraftDismiss() = _state.update { it.copy(draft = null, error = null) }

    fun onDraftSave() {
        val state = _state.value
        val draft = state.draft?.let { draft ->
            PastedStreamLink.parse(draft.url)?.let(draft::withPasted) ?: draft
        } ?: return
        val urlInvalid = !ManagedPlaylists.isSupportedStreamUrl(draft.url)
        val headerInvalid = !ManagedPlaylists.isValidHeaderValue(draft.userAgent) ||
            !ManagedPlaylists.isValidHeaderValue(draft.referer) ||
            !draft.headerFields.cookieValid || !draft.headerFields.originValid
        val headers = draft.headerFields.toHeaders()
        val otherHeadersInvalid = !headerInvalid && headers == null
        val drmInvalid = draft.drmScheme != null && !StreamDrm.isValidLicense(draft.drmScheme, draft.drmLicense)
        if (urlInvalid || headerInvalid || otherHeadersInvalid || drmInvalid) {
            _state.update {
                it.copy(
                    draft = draft.copy(
                        urlInvalid = urlInvalid,
                        headerInvalid = headerInvalid,
                        otherHeadersInvalid = otherHeadersInvalid,
                        drmInvalid = drmInvalid,
                        showAdvanced = draft.showAdvanced || headerInvalid || otherHeadersInvalid || drmInvalid
                    )
                )
            }
            return
        }
        val entry = ManagedPlaylistEntry(
            name = draft.name.trim(),
            url = draft.url.trim(),
            userAgent = draft.userAgent.trim(),
            referer = draft.referer.trim(),
            headers = headers.orEmpty(),
            drmScheme = draft.drmScheme,
            drmLicense = if (draft.drmScheme == null) "" else draft.drmLicense.trim()
        )
        run(call = {
            if (draft.index == null) repository.addEntry(state.providerId, entry)
            else repository.updateEntry(state.providerId, draft.index, entry)
        }) {
            _state.update { it.copy(draft = null) }
        }
    }

    fun onRequestDelete() = _state.update { it.copy(confirmingDelete = true, error = null) }
    fun onCancelDelete() = _state.update { it.copy(confirmingDelete = false) }

    fun onConfirmDelete() {
        val state = _state.value
        _state.update { it.copy(confirmingDelete = false) }
        run(refreshEntries = false, call = { repository.deletePlaylist(state.providerId) }) {
            _state.update { it.copy(deleted = true) }
        }
    }

    /** Runs a repository change with a busy flag, maps its error, and reloads the entries on success. */
    private fun run(
        refreshEntries: Boolean = true,
        call: suspend () -> Result<*>,
        onSuccess: () -> Unit = {}
    ) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = call()) {
                is Result.Success -> {
                    if (refreshEntries) {
                        repository.getEntries(_state.value.providerId).getOrNull()?.let { entries ->
                            _state.update { it.copy(entries = entries) }
                        }
                    }
                    onSuccess()
                    _state.update { it.copy(busy = false) }
                }
                is Result.Error -> _state.update {
                    it.copy(busy = false, error = errorFor((result.exception as? ManagedPlaylistException)?.issue))
                }
                Result.Loading -> _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun errorFor(issue: ManagedPlaylistIssue?): ManagedPlaylistEditorError = when (issue) {
        ManagedPlaylistIssue.LAST_ENTRY -> ManagedPlaylistEditorError.LAST_ENTRY
        ManagedPlaylistIssue.DUPLICATE_URL -> ManagedPlaylistEditorError.DUPLICATE
        ManagedPlaylistIssue.INVALID_INPUT, ManagedPlaylistIssue.INVALID_ENTRY -> ManagedPlaylistEditorError.INVALID
        ManagedPlaylistIssue.NOT_FOUND -> ManagedPlaylistEditorError.NOT_FOUND
        ManagedPlaylistIssue.STORAGE_FAILED, null -> ManagedPlaylistEditorError.FAILED
    }
}

/** Fills the fields a pasted link names; fields it does not name keep what the user typed. */
private fun ManagedPlaylistEntryDraft.withPasted(pasted: PastedStreamLink): ManagedPlaylistEntryDraft = copy(
    url = pasted.url,
    userAgent = pasted.userAgent ?: userAgent,
    referer = pasted.referer ?: referer,
    headerFields = if (pasted.headers.isEmpty()) headerFields else HeaderFields.of(pasted.headers),
    drmScheme = pasted.drmScheme ?: drmScheme,
    drmLicense = pasted.drmLicense ?: drmLicense,
    showAdvanced = showAdvanced || pasted.hasOptions
)
