package com.streamvault.app.tv

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TvSurfaceRefreshObserverTest {

    @Test
    fun `progress saves stay quiet while removals, locks and provider switches refresh`() = runTest {
        val providers = MutableStateFlow(setOf(1L))
        val shelf = MutableStateFlow(listOf(history(position = 1_000L)))
        val rules = MutableStateFlow("open")
        var changes = 0
        val job = launch {
            tvSurfaceChanges(providers, { shelf }, { rules }).collect { changes++ }
        }
        fun settle() {
            advanceTimeBy(3_000)
            runCurrent()
        }
        settle()

        repeat(5) { shelf.value = listOf(history(position = 2_000L + it)) }
        settle()
        assertThat(changes).isEqualTo(0)

        shelf.value = emptyList()
        settle()
        assertThat(changes).isEqualTo(1)

        rules.value = "locked"
        settle()
        assertThat(changes).isEqualTo(2)

        providers.value = setOf(2L)
        settle()
        assertThat(changes).isEqualTo(3)
        job.cancel()
    }

    private fun history(position: Long) = PlaybackHistory(
        contentId = 10L, contentType = ContentType.MOVIE, providerId = 1L, title = "Movie", streamUrl = "",
        resumePositionMs = position, totalDurationMs = 100_000L, lastWatchedAt = position
    )
}
