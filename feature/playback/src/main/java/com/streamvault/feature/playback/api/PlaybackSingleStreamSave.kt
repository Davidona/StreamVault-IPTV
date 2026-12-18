package com.streamvault.feature.playback.api

import androidx.compose.runtime.Composable
import com.streamvault.domain.model.ManagedPlaylistEntry

/**
 * Supplied by the app to save the stream a play-only session is showing. The player builds the
 * [ManagedPlaylistEntry] from its current stream and calls [onDismiss] when the dialog closes
 * (saved or cancelled); the app owns the dialog UI and the persistence.
 */
typealias PlaybackSingleStreamSaveContent =
    @Composable (entry: ManagedPlaylistEntry, onDismiss: () -> Unit) -> Unit
