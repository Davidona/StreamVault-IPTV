package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.StreamInfo
import org.junit.Test

class PlayerPlaybackContextCoordinatorTest {

    @Test
    fun `resolved stream can be cleared without losing logical playback identity`() {
        val coordinator = PlayerPlaybackContextCoordinator()
        coordinator.currentContentId = 42L
        coordinator.currentContentType = ContentType.LIVE
        coordinator.currentStreamUrl = "https://example.test/logical"
        coordinator.currentResolvedPlaybackUrl = "https://example.test/resolved"
        coordinator.currentResolvedStreamInfo = StreamInfo(
            url = coordinator.currentResolvedPlaybackUrl,
            title = "Example"
        )

        coordinator.clearResolvedStream()

        assertThat(coordinator.currentContentId).isEqualTo(42L)
        assertThat(coordinator.currentContentType).isEqualTo(ContentType.LIVE)
        assertThat(coordinator.currentStreamUrl).isEqualTo("https://example.test/logical")
        assertThat(coordinator.currentResolvedPlaybackUrl).isEmpty()
        assertThat(coordinator.currentResolvedStreamInfo).isNull()
    }

    @Test
    fun `selected catch-up program can be retained independently of live guide program`() {
        val selected = Program(
            id = 7L,
            channelId = "channel-1",
            title = "Selected replay",
            startTime = 1_000L,
            endTime = 2_000L
        )
        val coordinator = PlayerPlaybackContextCoordinator()

        coordinator.storeSelectedCatchUpProgram(selected)

        assertThat(coordinator.selectedCatchUpProgram).isEqualTo(selected)

        coordinator.clearSelectedCatchUpProgram()

        assertThat(coordinator.selectedCatchUpProgram).isNull()
    }

    private fun program() = Program(
        id = 7L,
        channelId = "channel-1",
        title = "Selected replay",
        startTime = 1_000L,
        endTime = 2_000L
    )

    @Test
    fun `catch-up resume position survives until consumed once`() {
        val coordinator = PlayerPlaybackContextCoordinator()
        coordinator.storeSelectedCatchUpProgram(program())

        coordinator.rememberCatchUpResumePosition(45_000L)

        assertThat(coordinator.consumeCatchUpResumePosition()).isEqualTo(45_000L)
        assertThat(coordinator.consumeCatchUpResumePosition()).isEqualTo(0L)
    }

    @Test
    fun `stopped engine position of zero does not overwrite remembered replay position`() {
        val coordinator = PlayerPlaybackContextCoordinator()
        coordinator.storeSelectedCatchUpProgram(program())
        coordinator.rememberCatchUpResumePosition(45_000L)

        coordinator.rememberCatchUpResumePosition(0L)

        assertThat(coordinator.catchUpResumePositionMs).isEqualTo(45_000L)
    }

    @Test
    fun `resume position is ignored without a selected replay and cleared with it`() {
        val coordinator = PlayerPlaybackContextCoordinator()
        coordinator.rememberCatchUpResumePosition(10_000L)
        assertThat(coordinator.catchUpResumePositionMs).isEqualTo(0L)

        coordinator.storeSelectedCatchUpProgram(program())
        coordinator.rememberCatchUpResumePosition(10_000L)
        coordinator.clearSelectedCatchUpProgram()

        assertThat(coordinator.selectedCatchUpProgram).isNull()
        assertThat(coordinator.catchUpResumePositionMs).isEqualTo(0L)
    }
}
