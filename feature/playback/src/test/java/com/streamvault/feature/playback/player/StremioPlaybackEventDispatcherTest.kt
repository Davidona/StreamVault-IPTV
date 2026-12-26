package com.streamvault.feature.playback.player

import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.domain.repository.StremioAddonRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify

class StremioPlaybackEventDispatcherTest {

    private val repository: StremioAddonRepository = mock()

    private fun StremioPlaybackEventDispatcher.play(videoId: String) = update(
        reference = StremioPlaybackReference(
            mediaType = "movie", exactVideoId = videoId, catalogOriginKey = "catalog", streamOriginKey = "stream"
        ),
        position = 1_000L, duration = 600_000L, playing = true, ready = true, ended = false, nowMs = 0L, speed = 1f
    )

    @Test
    fun `an add-on hears nothing about a title played in incognito mode`() = runBlocking<Unit> {
        // The first event is read in incognito mode, the later ones after it was turned off.
        var reads = 0
        val dispatcher = StremioPlaybackEventDispatcher(repository) { reads++ == 0 }

        dispatcher.play("tt-private")
        dispatcher.update(null, 0L, 0L, playing = false, ready = false, ended = false, nowMs = 0L, speed = 1f)
        dispatcher.play("tt-public")

        // Events are sent in order, so once the last one arrived the first was already skipped.
        verify(repository, timeout(5_000)).reportActivity(eq("player"), any(), eq("tt-public"), any())
        verify(repository, never()).reportActivity(
            any(), any(), eq("tt-private"), eq(listOf("action" to "start", "currentTime" to "1000", "duration" to "600000"))
        )
        dispatcher.close()
    }
}
