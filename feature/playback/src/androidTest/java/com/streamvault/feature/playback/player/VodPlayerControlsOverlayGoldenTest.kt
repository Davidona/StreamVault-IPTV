package com.streamvault.feature.playback.player

import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.player.PlayerChapter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VodPlayerControlsOverlayGoldenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chapterAwareOverlay_exposesVideoFirstActions() {
        composeRule.setContent {
            StreamVaultTheme {
                val focusRequester = remember { FocusRequester() }
                VodPlayerControlsOverlay(
                    visible = true,
                    title = "The Long Night",
                    overlayState = buildVodOverlayState(
                        contentType = "MOVIE",
                        isCatchUpPlayback = false,
                        chapters = listOf(
                            PlayerChapter(1, "Opening", 0L, 60_000L),
                            PlayerChapter(2, "The flooded station", 60_000L, null)
                        ),
                        currentPositionMs = 72_000L,
                        showEpisodesAction = false,
                        subtitleTrackCount = 1,
                        audioTrackCount = 1,
                        videoQualityCount = 1,
                        showExternalPlayerAction = false,
                        isCastConnected = false
                    ),
                    episodeHeader = null,
                    badges = emptyList(),
                    isPlaying = true,
                    currentPositionMs = 72_000L,
                    durationMs = 150_000L,
                    playbackSpeed = 1f,
                    seekPreview = SeekPreviewState(),
                    playButtonFocusRequester = focusRequester,
                    onTogglePlayPause = {},
                    onSeekBackward = {},
                    onSeekForward = {},
                    onPreviousChapter = {},
                    onNextChapter = {},
                    onOpenChapters = {},
                    onOpenEpisodes = {},
                    onOpenSubtitleTracks = {},
                    onOpenAudioTracks = {},
                    onOpenSettings = {},
                    onSeekToPosition = {},
                    onSetScrubbingMode = {},
                    onSeekPreviewPositionChanged = {},
                    onUserInteraction = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("VOD playback controls").assertExists()
        composeRule.onNodeWithContentDescription("Back to menu").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Chapters").assertExists()
        composeRule.onNodeWithContentDescription("Previous chapter").assertExists()
        composeRule.onNodeWithContentDescription("Next chapter").assertExists()
    }

    @Test
    fun narrowOverlay_canScrollToSettingsWithAllActionsPresent() {
        composeRule.setContent {
            StreamVaultTheme {
                val focusRequester = remember { FocusRequester() }
                VodPlayerControlsOverlay(
                    visible = true,
                    modifier = Modifier.width(360.dp),
                    title = "A movie",
                    overlayState = buildVodOverlayState(
                        contentType = "SERIES_EPISODE",
                        isCatchUpPlayback = false,
                        chapters = listOf(
                            PlayerChapter(1, "Opening", 0L, 60_000L),
                            PlayerChapter(2, "Finale", 60_000L, null)
                        ),
                        currentPositionMs = 0L,
                        showEpisodesAction = true,
                        hasPreviousEpisode = true,
                        hasNextEpisode = true,
                        subtitleTrackCount = 1,
                        audioTrackCount = 1,
                        videoQualityCount = 0,
                        showExternalPlayerAction = false,
                        isCastConnected = false
                    ),
                    episodeHeader = null,
                    badges = emptyList(),
                    isPlaying = false,
                    currentPositionMs = 0L,
                    durationMs = 150_000L,
                    playbackSpeed = 1f,
                    seekPreview = SeekPreviewState(),
                    playButtonFocusRequester = focusRequester,
                    onTogglePlayPause = {},
                    onSeekBackward = {},
                    onSeekForward = {},
                    onPreviousChapter = {},
                    onNextChapter = {},
                    onOpenChapters = {},
                    onOpenEpisodes = {},
                    onOpenSubtitleTracks = {},
                    onOpenAudioTracks = {},
                    onOpenSettings = {},
                    onSeekToPosition = {},
                    onSetScrubbingMode = {},
                    onSeekPreviewPositionChanged = {},
                    onUserInteraction = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("VOD playback controls").assertExists()
        composeRule.onNodeWithContentDescription("Playback settings").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close controls").assertDoesNotExist()
    }
}
