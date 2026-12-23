package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SyncErrorSanitizerTest {
    private val sanitizer = SyncErrorSanitizer()

    @Test
    fun playlistDownloadException_keepsSpecificStatusMessage() {
        val message = sanitizer.userMessage(
            PlaylistDownloadException(
                "Failed to download M3U playlist: access was denied by the provider (HTTP 403 Forbidden) — your subscription may have expired",
                403
            ),
            fallback = "Sync failed."
        )

        assertThat(message).contains("HTTP 403 Forbidden")
        assertThat(message).isNotEqualTo("Playlist download failed.")
    }

    @Test
    fun playlistDownloadException_keepsUrlPolicyRejection() {
        val message = sanitizer.userMessage(
            PlaylistDownloadException("Playlist sources must use HTTP, HTTPS, or point to a local file."),
            fallback = "Sync failed."
        )

        assertThat(message).isEqualTo("Playlist sources must use HTTP, HTTPS, or point to a local file.")
    }

    @Test
    fun playlistDownloadException_stillRedactsUrlsAndCredentials() {
        val message = sanitizer.userMessage(
            PlaylistDownloadException(
                "Failed to download M3U playlist: bad https://host.example/get.php?username=bob&password=secret (HTTP 404)"
            ),
            fallback = "Sync failed."
        )

        assertThat(message).doesNotContain("bob")
        assertThat(message).doesNotContain("secret")
        assertThat(message).contains("HTTP 404")
    }

    @Test
    fun emptyPlaylist_keepsItsReason() {
        val message = sanitizer.userMessage(
            IllegalStateException("Playlist is empty or contains no supported entries"),
            fallback = "Sync failed."
        )

        assertThat(message).isEqualTo("Playlist is empty or contains no supported entries.")
    }

    @Test
    fun plainIllegalStateMentioningPlaylistAndHttp_stillGeneric() {
        val message = sanitizer.userMessage(
            IllegalStateException("playlist http something odd"),
            fallback = "Sync failed."
        )

        assertThat(message).isEqualTo("Playlist download failed.")
    }
}
