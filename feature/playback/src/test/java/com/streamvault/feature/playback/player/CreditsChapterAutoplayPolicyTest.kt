package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.player.PlayerChapter
import org.junit.Test

class CreditsChapterAutoplayPolicyTest {

    private val chapters = listOf(
        PlayerChapter(index = 1, title = "Story", startTimeMs = 0L, endTimeMs = 100_000L),
        PlayerChapter(index = 2, title = "End Credits", startTimeMs = 100_000L, endTimeMs = null)
    )

    @Test
    fun `finds credits chapter only while position is inside its range`() {
        assertThat(findCreditsChapter(chapters, positionMs = 100_000L)?.index).isEqualTo(2)
        assertThat(findCreditsChapter(chapters, positionMs = 99_999L)).isNull()
    }

    @Test
    fun `recognizes credit title variants without matching unrelated titles`() {
        assertThat(isCreditsChapterTitle("Closing-Credits")).isTrue()
        assertThat(isCreditsChapterTitle("Post credits scene")).isFalse()
        assertThat(isCreditsChapterTitle("Credit sequence")).isTrue()
        assertThat(isCreditsChapterTitle("Finale")).isFalse()
    }

    @Test
    fun `starts credits autoplay only once for an enabled series with a next episode`() {
        val creditsChapter = chapters.last()

        assertThat(
            shouldStartCreditsAutoPlay(
                currentChapter = creditsChapter,
                lastTriggeredChapterStartMs = null,
                hasNextEpisode = true,
                autoPlayEnabled = true,
                contentType = ContentType.SERIES_EPISODE
            )
        ).isTrue()
        assertThat(
            shouldStartCreditsAutoPlay(
                currentChapter = creditsChapter,
                lastTriggeredChapterStartMs = creditsChapter.startTimeMs,
                hasNextEpisode = true,
                autoPlayEnabled = true,
                contentType = ContentType.SERIES_EPISODE
            )
        ).isFalse()
        assertThat(
            shouldStartCreditsAutoPlay(
                currentChapter = creditsChapter,
                lastTriggeredChapterStartMs = null,
                hasNextEpisode = false,
                autoPlayEnabled = true,
                contentType = ContentType.SERIES_EPISODE
            )
        ).isFalse()
        assertThat(
            shouldStartCreditsAutoPlay(
                currentChapter = creditsChapter,
                lastTriggeredChapterStartMs = null,
                hasNextEpisode = true,
                autoPlayEnabled = true,
                contentType = ContentType.MOVIE
            )
        ).isFalse()
    }

    @Test
    fun `classifies skippable chapter names using streaming segment conventions`() {
        assertThat(skippableChapterType("Intro")).isEqualTo(SkippableChapterType.INTRO)
        assertThat(skippableChapterType("Opening Credits")).isEqualTo(SkippableChapterType.OPENING)
        assertThat(skippableChapterType("Previously On")).isEqualTo(SkippableChapterType.RECAP)
        assertThat(skippableChapterType("Outro")).isEqualTo(SkippableChapterType.OUTRO)
        assertThat(isCreditsChapterTitle("Opening Credits")).isFalse()
        assertThat(isCreditsChapterTitle("Post Credits Scene")).isFalse()
        assertThat(skippableChapterType("Story")).isNull()
    }

    @Test
    fun `finds a skip action only while a named chapter has a valid end`() {
        val action = findSkippableChapterAction(
            chapters = listOf(
                PlayerChapter(index = 1, title = "Intro", startTimeMs = 0L, endTimeMs = 90_000L),
                PlayerChapter(index = 2, title = "Story", startTimeMs = 90_000L, endTimeMs = null)
            ),
            positionMs = 45_000L
        )

        assertThat(action?.type).isEqualTo(SkippableChapterType.INTRO)
        assertThat(action?.targetPositionMs).isEqualTo(90_000L)
        assertThat(
            findSkippableChapterAction(
                chapters = listOf(
                    PlayerChapter(index = 1, title = "Intro", startTimeMs = 0L, endTimeMs = 90_000L)
                ),
                positionMs = 90_000L
            )
        ).isNull()
        assertThat(
            findSkippableChapterAction(
                chapters = listOf(
                    PlayerChapter(index = 1, title = "Intro", startTimeMs = 0L, endTimeMs = null)
                ),
                positionMs = 45_000L
            )
        ).isNull()
    }

    @Test
    fun `allows skip chapters only for playable vod content`() {
        assertThat(ContentType.VOD.isSkippableChapterContent()).isTrue()
        assertThat(ContentType.MOVIE.isSkippableChapterContent()).isTrue()
        assertThat(ContentType.SERIES_EPISODE.isSkippableChapterContent()).isTrue()
        assertThat(ContentType.LIVE.isSkippableChapterContent()).isFalse()
    }

    @Test
    fun `requires generic credits to begin near the end of the media`() {
        val chapters = listOf(
            PlayerChapter(index = 1, title = "Credits", startTimeMs = 100_000L, endTimeMs = 160_000L),
            PlayerChapter(index = 2, title = "Story", startTimeMs = 160_000L, endTimeMs = null)
        )

        assertThat(
            findCreditsChapter(chapters, positionMs = 150_000L, durationMs = 300_000L)
        ).isNull()
        assertThat(
            findCreditsChapter(chapters, positionMs = 120_000L, durationMs = 160_000L)?.title
        ).isEqualTo("Credits")
        assertThat(
            findCreditsChapter(
                chapters = listOf(
                    PlayerChapter(index = 1, title = "End Credits", startTimeMs = 20_000L, endTimeMs = null)
                ),
                positionMs = 25_000L,
                durationMs = 300_000L
            )?.title
        ).isEqualTo("End Credits")
    }

    private fun tailTrigger(
        positionMs: Long,
        durationMs: Long = 600_000L,
        alreadyTriggered: Boolean = false,
        hasNextEpisode: Boolean = true,
        autoPlayEnabled: Boolean = true,
        contentType: ContentType = ContentType.SERIES_EPISODE,
        hasWatchedEnough: Boolean = true
    ) = shouldStartEndOfEpisodeAutoPlay(
        positionMs = positionMs,
        durationMs = durationMs,
        alreadyTriggered = alreadyTriggered,
        hasNextEpisode = hasNextEpisode,
        autoPlayEnabled = autoPlayEnabled,
        contentType = contentType,
        hasWatchedEnough = hasWatchedEnough
    )

    @Test
    fun `end of episode autoplay waits until the episode was actually watched`() {
        assertThat(tailTrigger(positionMs = 595_000L, hasWatchedEnough = false)).isFalse()
        assertThat(tailTrigger(positionMs = 595_000L, hasWatchedEnough = true)).isTrue()
    }

    @Test
    fun `end of episode autoplay starts inside the last ten seconds only`() {
        assertThat(tailTrigger(positionMs = 589_999L)).isFalse()
        assertThat(tailTrigger(positionMs = 590_000L)).isTrue()
        assertThat(tailTrigger(positionMs = 599_999L)).isTrue()
        assertThat(tailTrigger(positionMs = 600_000L)).isFalse()
    }

    @Test
    fun `end of episode autoplay needs a next episode, the setting, a series episode and a real duration`() {
        assertThat(tailTrigger(positionMs = 595_000L, alreadyTriggered = true)).isFalse()
        assertThat(tailTrigger(positionMs = 595_000L, hasNextEpisode = false)).isFalse()
        assertThat(tailTrigger(positionMs = 595_000L, autoPlayEnabled = false)).isFalse()
        assertThat(tailTrigger(positionMs = 595_000L, contentType = ContentType.MOVIE)).isFalse()
        assertThat(tailTrigger(positionMs = 0L, durationMs = 0L)).isFalse()
        assertThat(tailTrigger(positionMs = 15_000L, durationMs = 20_000L)).isFalse()
    }

    @Test
    fun `end of episode autoplay rearms only after a cancelled countdown is back before the trigger window`() {
        fun rearm(positionMs: Long, triggered: Boolean = true, countdownActive: Boolean = false) =
            shouldRearmEndOfEpisodeAutoPlay(positionMs, 600_000L, triggered, countdownActive)
        assertThat(rearm(positionMs = 500_000L)).isTrue()
        assertThat(rearm(positionMs = 589_999L)).isTrue()
        // Still inside the window (cancelled but not rewound): stays disarmed.
        assertThat(rearm(positionMs = 590_000L)).isFalse()
        assertThat(rearm(positionMs = 595_000L)).isFalse()
        // Countdown running, or never triggered: nothing to rearm.
        assertThat(rearm(positionMs = 500_000L, countdownActive = true)).isFalse()
        assertThat(rearm(positionMs = 500_000L, triggered = false)).isFalse()
        assertThat(shouldRearmEndOfEpisodeAutoPlay(0L, 0L, true, false)).isFalse()
    }

    @Test
    fun `end of episode countdown rounds the remaining time up and caps at ten seconds`() {
        assertThat(endOfEpisodeCountdownSeconds(positionMs = 590_000L, durationMs = 600_000L)).isEqualTo(10)
        assertThat(endOfEpisodeCountdownSeconds(positionMs = 595_500L, durationMs = 600_000L)).isEqualTo(5)
        assertThat(endOfEpisodeCountdownSeconds(positionMs = 599_999L, durationMs = 600_000L)).isEqualTo(1)
    }
}
