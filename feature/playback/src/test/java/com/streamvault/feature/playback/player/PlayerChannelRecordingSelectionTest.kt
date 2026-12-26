package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStatus
import org.junit.Test

class PlayerChannelRecordingSelectionTest {

    @Test
    fun `the running recording wins over a later scheduled run listed first`() {
        // The list comes newest start first, so the next run of a series is ahead of the running one.
        val items = listOf(
            item("next", startMs = 90_000L, status = RecordingStatus.SCHEDULED),
            item("running", startMs = 10_000L, status = RecordingStatus.RECORDING)
        )

        assertThat(selectChannelRecording(items, providerId = 1L, channelId = 2L)?.id).isEqualTo("running")
    }

    @Test
    fun `without a running recording the earliest scheduled one is picked`() {
        val items = listOf(
            item("later", startMs = 90_000L, status = RecordingStatus.SCHEDULED),
            item("sooner", startMs = 50_000L, status = RecordingStatus.SCHEDULED),
            item("done", startMs = 10_000L, status = RecordingStatus.COMPLETED)
        )

        assertThat(selectChannelRecording(items, providerId = 1L, channelId = 2L)?.id).isEqualTo("sooner")
    }

    @Test
    fun `recordings of other channels and providers are ignored`() {
        val items = listOf(
            item("other channel", channelId = 3L, status = RecordingStatus.RECORDING),
            item("other provider", providerId = 9L, status = RecordingStatus.RECORDING)
        )

        assertThat(selectChannelRecording(items, providerId = 1L, channelId = 2L)).isNull()
    }

    private fun item(
        id: String,
        providerId: Long = 1L,
        channelId: Long = 2L,
        startMs: Long = 10_000L,
        status: RecordingStatus
    ) = RecordingItem(
        id = id,
        providerId = providerId,
        channelId = channelId,
        channelName = "News",
        streamUrl = "http://example.test/live",
        scheduledStartMs = startMs,
        scheduledEndMs = startMs + 1_000L,
        status = status
    )
}
