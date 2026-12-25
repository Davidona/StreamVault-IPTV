package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlayerChapter
import org.junit.Test

class VodOverlayStateTest {

    private val chapter = PlayerChapter(
        index = 1,
        title = "Opening",
        startTimeMs = 0L,
        endTimeMs = 60_000L
    )

    @Test
    fun `movie exposes chapter and track actions`() {
        val state = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = false,
            chapters = listOf(chapter),
            currentPositionMs = 30_000L,
            showEpisodesAction = false,
            subtitleTrackCount = 2,
            audioTrackCount = 1,
            videoQualityCount = 3,
            showExternalPlayerAction = true,
            isCastConnected = false
        )

        assertThat(state.isVod).isTrue()
        assertThat(state.currentChapter).isEqualTo(chapter)
        assertThat(state.showChapterAction).isTrue()
        assertThat(state.showEpisodesAction).isFalse()
        assertThat(state.showSubtitleAction).isTrue()
        assertThat(state.showAudioAction).isTrue()
        assertThat(state.showVideoQualityAction).isTrue()
        assertThat(state.showExternalPlayerAction).isTrue()
    }

    @Test
    fun `series episode exposes episode action only when host says it is available`() {
        val state = buildVodOverlayState(
            contentType = "SERIES_EPISODE",
            isCatchUpPlayback = false,
            chapters = emptyList(),
            currentPositionMs = 0L,
            showEpisodesAction = true,
            subtitleTrackCount = 0,
            audioTrackCount = 0,
            videoQualityCount = 0,
            showExternalPlayerAction = false,
            isCastConnected = false
        )

        assertThat(state.isVod).isTrue()
        assertThat(state.showEpisodesAction).isTrue()
        assertThat(state.showChapterAction).isFalse()
    }

    @Test
    fun `stremio subtitle source exposes picker without built in text tracks`() {
        val state = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = false,
            chapters = emptyList(),
            currentPositionMs = 0L,
            showEpisodesAction = false,
            subtitleTrackCount = 0,
            showStremioSubtitleAction = true,
            audioTrackCount = 0,
            videoQualityCount = 0,
            showExternalPlayerAction = false,
            isCastConnected = false
        )

        assertThat(state.showSubtitleAction).isTrue()
    }

    @Test
    fun `movie exposes subtitle action for online search without embedded tracks`() {
        val state = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = false,
            chapters = emptyList(),
            currentPositionMs = 0L,
            showEpisodesAction = false,
            subtitleTrackCount = 0,
            audioTrackCount = 0,
            videoQualityCount = 0,
            onlineSubtitleSearchAvailable = true,
            showExternalPlayerAction = false,
            isCastConnected = false
        )

        assertThat(state.showSubtitleAction).isTrue()
    }

    @Test
    fun `cast hides chapter action while preserving navigation state`() {
        val state = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = false,
            chapters = listOf(chapter),
            currentPositionMs = 30_000L,
            showEpisodesAction = false,
            subtitleTrackCount = 0,
            audioTrackCount = 0,
            videoQualityCount = 0,
            showExternalPlayerAction = false,
            isCastConnected = true
        )

        assertThat(state.chapters).containsExactly(chapter)
        assertThat(state.currentChapter).isEqualTo(chapter)
        assertThat(state.showChapterAction).isFalse()
    }

    @Test
    fun `catch up playback gets no chapter or episode actions and none at all on a phone`() {
        fun state(phoneLayout: Boolean) = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = true,
            chapters = listOf(chapter),
            currentPositionMs = 30_000L,
            showEpisodesAction = true,
            subtitleTrackCount = 1,
            audioTrackCount = 1,
            videoQualityCount = 1,
            onlineSubtitleSearchAvailable = true,
            showExternalPlayerAction = true,
            isCastConnected = false,
            phoneLayout = phoneLayout
        )

        listOf(false, true).forEach { phoneLayout ->
            assertThat(state(phoneLayout).isVod).isFalse()
            assertThat(state(phoneLayout).showChapterAction).isFalse()
            assertThat(state(phoneLayout).showEpisodesAction).isFalse()
        }
        val phone = state(phoneLayout = true)
        assertThat(phone.showSubtitleAction).isFalse()
        assertThat(phone.showAudioAction).isFalse()
        assertThat(phone.showVideoQualityAction).isFalse()
        assertThat(phone.showExternalPlayerAction).isFalse()
    }

    @Test
    fun `live content does not expose vod actions`() {
        val state = buildVodOverlayState(
            contentType = "LIVE",
            isCatchUpPlayback = false,
            chapters = listOf(chapter),
            currentPositionMs = 30_000L,
            showEpisodesAction = true,
            subtitleTrackCount = 1,
            audioTrackCount = 1,
            videoQualityCount = 1,
            showExternalPlayerAction = true,
            isCastConnected = false
        )

        assertThat(state.isVod).isFalse()
        assertThat(state.showChapterAction).isFalse()
        assertThat(state.showEpisodesAction).isFalse()
    }

    @Test
    fun `vod subtitle action remains available for local subtitle loading`() {
        val state = buildVodOverlayState(
            contentType = "MOVIE",
            isCatchUpPlayback = false,
            chapters = emptyList(),
            currentPositionMs = 0L,
            showEpisodesAction = false,
            subtitleTrackCount = -1,
            audioTrackCount = -1,
            videoQualityCount = -1,
            showExternalPlayerAction = true,
            isCastConnected = false
        )

        assertThat(state.showSubtitleAction).isTrue()
        assertThat(state.showAudioAction).isFalse()
        assertThat(state.showVideoQualityAction).isFalse()
        assertThat(state.showExternalPlayerAction).isTrue()
    }

    private fun seriesState(
        chapters: List<PlayerChapter> = emptyList(),
        hasPreviousEpisode: Boolean = false,
        hasNextEpisode: Boolean = false,
        contentType: String = "SERIES_EPISODE",
        isCastConnected: Boolean = false
    ) = buildVodOverlayState(
        contentType = contentType,
        isCatchUpPlayback = false,
        chapters = chapters,
        currentPositionMs = 0L,
        showEpisodesAction = true,
        hasPreviousEpisode = hasPreviousEpisode,
        hasNextEpisode = hasNextEpisode,
        subtitleTrackCount = 0,
        audioTrackCount = 0,
        videoQualityCount = 0,
        showExternalPlayerAction = false,
        isCastConnected = isCastConnected
    )

    @Test
    fun `episode skip buttons show only for the neighbors that exist`() {
        val first = seriesState(hasNextEpisode = true)
        assertThat(first.showPreviousEpisodeAction).isFalse()
        assertThat(first.showNextEpisodeAction).isTrue()

        val last = seriesState(hasPreviousEpisode = true)
        assertThat(last.showPreviousEpisodeAction).isTrue()
        assertThat(last.showNextEpisodeAction).isFalse()
    }

    @Test
    fun `movie never shows episode skip buttons`() {
        val state = seriesState(hasPreviousEpisode = true, hasNextEpisode = true, contentType = "MOVIE")
        assertThat(state.showPreviousEpisodeAction).isFalse()
        assertThat(state.showNextEpisodeAction).isFalse()
    }

    @Test
    fun `chapter skip buttons need more than one chapter and no cast`() {
        val second = chapter.copy(index = 2, title = "Second", startTimeMs = 60_000L, endTimeMs = null)
        assertThat(seriesState(chapters = emptyList()).showChapterSkipActions).isFalse()
        assertThat(seriesState(chapters = listOf(chapter)).showChapterSkipActions).isFalse()
        assertThat(seriesState(chapters = listOf(chapter, second)).showChapterSkipActions).isTrue()
        assertThat(seriesState(chapters = listOf(chapter, second), isCastConnected = true).showChapterSkipActions).isFalse()
    }

    @Test
    fun `vod playback is movies and episodes but not live or catch-up`() {
        assertThat(isVodPlayback("MOVIE", false)).isTrue()
        assertThat(isVodPlayback("series_episode", false)).isTrue()
        assertThat(isVodPlayback("LIVE", false)).isFalse()
        assertThat(isVodPlayback("MOVIE", true)).isFalse()
    }

    @Test
    fun `a replay shares the video overlay everywhere but on a phone`() {
        assertThat(usesVodOverlay("LIVE", isCatchUpPlayback = true, phoneLayout = false)).isTrue()
        assertThat(usesVodOverlay("LIVE", isCatchUpPlayback = true, phoneLayout = true)).isFalse()
        assertThat(usesVodOverlay("LIVE", isCatchUpPlayback = false, phoneLayout = false)).isFalse()
        assertThat(usesVodOverlay("MOVIE", isCatchUpPlayback = false, phoneLayout = true)).isTrue()
    }

    @Test
    fun `a replay offers its tracks, settings and channel actions`() {
        val state = replayState()

        assertThat(state.isVod).isFalse()
        assertThat(state.isCatchUp).isTrue()
        assertThat(state.showAudioAction).isTrue()
        assertThat(state.showSubtitleAction).isTrue()
        assertThat(state.showVideoQualityAction).isTrue()
        assertThat(state.showSettingsAction).isTrue()
        assertThat(state.showRestartAction).isTrue()
        assertThat(state.showArchiveAction).isTrue()
        assertThat(state.showRecordingActions).isTrue()
        assertThat(state.showEpisodesAction).isFalse()
        assertThat(state.showChapterAction).isFalse()
    }

    @Test
    fun `a replay on a phone keeps the phone controls`() {
        val state = replayState(phoneLayout = true)

        assertThat(state.isCatchUp).isFalse()
        assertThat(state.showSettingsAction).isFalse()
        assertThat(state.showRestartAction).isFalse()
    }

    @Test
    fun `movies and live TV get no replay actions`() {
        listOf("MOVIE", "LIVE").forEach { type ->
            val state = replayState(contentType = type, isCatchUpPlayback = false)
            assertThat(state.showRestartAction).isFalse()
            assertThat(state.showArchiveAction).isFalse()
            assertThat(state.showRecordingActions).isFalse()
            assertThat(state.isRecording).isFalse()
        }
    }

    @Test
    fun `a replay without a known length has no seek bar`() {
        assertThat(replayState().showsTimeline(durationMs = 0L)).isFalse()
        assertThat(replayState().showsTimeline(durationMs = 60_000L)).isTrue()
        // A movie's length is known a moment later, so its bar stays in place.
        assertThat(replayState("MOVIE", isCatchUpPlayback = false).showsTimeline(durationMs = 0L)).isTrue()
    }

    @Test
    fun `the channel line of a replay leaves out what is missing`() {
        assertThat(replayChannelLine(12, "Zulu News")).isEqualTo("12 · Zulu News")
        assertThat(replayChannelLine(0, "Zulu News")).isEqualTo("Zulu News")
        assertThat(replayChannelLine(0, null)).isEmpty()
    }

    private fun replayState(
        contentType: String = "LIVE",
        isCatchUpPlayback: Boolean = true,
        phoneLayout: Boolean = false
    ) = buildVodOverlayState(
        contentType = contentType,
        isCatchUpPlayback = isCatchUpPlayback,
        chapters = emptyList(),
        currentPositionMs = 0L,
        showEpisodesAction = false,
        subtitleTrackCount = 1,
        audioTrackCount = 2,
        videoQualityCount = 2,
        showExternalPlayerAction = false,
        isCastConnected = false,
        phoneLayout = phoneLayout,
        canRestartReplay = true,
        canBrowseArchive = true,
        isRecording = true
    )
}
