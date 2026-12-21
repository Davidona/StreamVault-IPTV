package com.streamvault.domain.phone

import com.streamvault.domain.model.ManagedPlaylistEntry
import kotlinx.coroutines.flow.StateFlow

/** STREAM sends one stream link (with optional name and headers) to the TV's Single stream dialog. */
enum class PhoneAddKind { STREMIO, EPG, STREAM }

data class PhoneAddState(
    val kind: PhoneAddKind? = null,
    val url: String? = null,
    val busy: Boolean = false,
    val completed: Boolean = false,
    val error: Boolean = false,
    /** The stream a phone sent, set with [completed] for a [PhoneAddKind.STREAM] session. Nothing is saved yet. */
    val stream: ManagedPlaylistEntry? = null,
)

interface PhoneAddSession {
    val state: StateFlow<PhoneAddState>
    suspend fun start(kind: PhoneAddKind)
    fun stop(kind: PhoneAddKind)
}
