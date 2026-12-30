package com.streamvault.feature.playback.player.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.player.PlayerError
import com.streamvault.player.TrackType
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerOverlayGoldenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun channelInfoOverlay_placesBackButtonInSafeArea() {
        var backButtonClicks = 0
        composeRule.setContent {
            StreamVaultTheme {
                ChannelInfoOverlay(
                    currentChannel = Channel(id = 4L, name = "Nickelodeon", number = 4),
                    displayChannelNumber = 4,
                    currentProgram = null,
                    nextProgram = null,
                    focusRequester = remember { FocusRequester() },
                    lastVisitedCategoryName = null,
                    onDismiss = {},
                    onOverlayInteracted = {},
                    onOpenFullEpg = {},
                    onOpenLastGroup = {},
                    currentRecordingStatus = null,
                    onStartRecording = {},
                    onStopRecording = {},
                    onScheduleRecording = {},
                    onScheduleDailyRecording = {},
                    onScheduleWeeklyRecording = {},
                    onRestartProgram = {},
                    onOpenArchive = {},
                    onToggleAspectRatio = {},
                    onToggleDiagnostics = {},
                    onTogglePlayPause = {},
                    onSeekBackward = {},
                    onSeekForward = {},
                    onSeekToLiveEdge = {},
                    isPlaying = true,
                    currentAspectRatio = "Original",
                    isDiagnosticsEnabled = false,
                    showBackButton = true,
                    onBackToMenu = { backButtonClicks++ }
                )
            }
        }

        composeRule.onNodeWithContentDescription("Back to menu")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertTopPositionInRootIsEqualTo(27.dp)
            .assertLeftPositionInRootIsEqualTo(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        assertThat(backButtonClicks).isEqualTo(1)
    }

    @Test
    fun tvChannelInfoOverlay_showsTheWholeRemainingTimeNearTheEnd() {
        val minute = 60_000L
        val now = System.currentTimeMillis()
        composeRule.setContent {
            StreamVaultTheme {
                ChannelInfoOverlay(
                    currentChannel = Channel(id = 4L, name = "News", number = 4),
                    displayChannelNumber = 4,
                    currentProgram = program(now - 58 * minute, now + 2 * minute + 30_000L, "Evening show"),
                    nextProgram = program(now + 2 * minute + 30_000L, now + 60 * minute, "A programme with quite a long title"),
                    focusRequester = remember { FocusRequester() },
                    lastVisitedCategoryName = null,
                    onDismiss = {},
                    onOverlayInteracted = {},
                    onOpenFullEpg = {},
                    onOpenLastGroup = {},
                    currentRecordingStatus = null,
                    onStartRecording = {},
                    onStopRecording = {},
                    onScheduleRecording = {},
                    onScheduleDailyRecording = {},
                    onScheduleWeeklyRecording = {},
                    onRestartProgram = {},
                    onOpenArchive = {},
                    onToggleAspectRatio = {},
                    onToggleDiagnostics = {},
                    onTogglePlayPause = {},
                    onSeekBackward = {},
                    onSeekForward = {},
                    onSeekToLiveEdge = {},
                    isPlaying = true,
                    currentAspectRatio = "Original",
                    isDiagnosticsEnabled = false
                )
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("2 min remaining")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertThat(layouts.single().isLineEllipsized(0)).isFalse()
    }

    private fun program(start: Long, end: Long, title: String) =
        Program(channelId = "4", title = title, startTime = start, endTime = end)

    @Test
    fun tvChannelInfoOverlay_moreSheetKeepsNumberAndNameAsSeparateNodes() {
        val channelName = "News"
        composeRule.setContent {
            StreamVaultTheme {
                ChannelInfoOverlay(
                    currentChannel = Channel(id = 4L, name = channelName, number = 4),
                    displayChannelNumber = 4,
                    currentProgram = null,
                    nextProgram = null,
                    focusRequester = remember { FocusRequester() },
                    lastVisitedCategoryName = null,
                    onDismiss = {},
                    onOverlayInteracted = {},
                    onOpenFullEpg = {},
                    onOpenLastGroup = {},
                    currentRecordingStatus = null,
                    onStartRecording = {},
                    onStopRecording = {},
                    onScheduleRecording = {},
                    onScheduleDailyRecording = {},
                    onScheduleWeeklyRecording = {},
                    onRestartProgram = {},
                    onOpenArchive = {},
                    onToggleAspectRatio = {},
                    onToggleDiagnostics = {},
                    onTogglePlayPause = {},
                    onSeekBackward = {},
                    onSeekForward = {},
                    onSeekToLiveEdge = {},
                    isPlaying = true,
                    currentAspectRatio = "Original",
                    isDiagnosticsEnabled = false
                )
            }
        }

        composeRule.onNodeWithContentDescription("More").performClick()

        // The panel behind the open sheet drops out of semantics, so only the sheet header is left: one node per
        // part. A joined "4 News" string would match neither exact lookup.
        composeRule.onAllNodesWithText(channelName).assertCountEquals(1)
        composeRule.onAllNodesWithText("4").assertCountEquals(1)
    }

    @Test
    fun playerNoticeBanner_matchesGolden() {
        composeRule.setContent {
            StreamVaultTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("golden")
                ) {
                    PlayerNoticeBanner(
                        notice = PlayerOverlayGoldenFixtures.notice,
                        onDismiss = {},
                        onAction = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("golden").assertPlayerOverlayGolden("player_notice_banner")
    }

    @Test
    fun playerErrorOverlay_matchesGolden() {
        composeRule.setContent {
            StreamVaultTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("golden")
                ) {
                    PlayerErrorOverlay(
                        playerError = PlayerError.NetworkError("Timeout"),
                        contentType = "LIVE",
                        hasAlternateStream = true,
                        hasLastChannel = true,
                        onAction = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("golden").assertPlayerOverlayGolden("player_error_overlay")
    }

    @Test
    fun playerTrackSelectionDialog_matchesGolden() {
        composeRule.setContent {
            StreamVaultTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("golden")
                ) {
                    PlayerTrackSelectionDialog(
                        trackType = TrackType.AUDIO,
                        audioTracks = PlayerOverlayGoldenFixtures.audioTracks,
                        subtitleTracks = PlayerOverlayGoldenFixtures.subtitleTracks,
                        videoTracks = emptyList(),
                        onDismiss = {},
                        onSelectAudio = {},
                        onSelectVideo = {},
                        onSelectSubtitle = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("golden").assertPlayerOverlayGolden("player_track_selection_dialog")
    }

    @Test
    fun playerResumePrompt_matchesGolden() {
        composeRule.setContent {
            StreamVaultTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("golden")
                ) {
                    PlayerResumePrompt(
                        title = PlayerOverlayGoldenFixtures.vodTitle,
                        onStartOver = {},
                        onResume = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("golden").assertPlayerOverlayGolden("player_resume_prompt")
    }

    @Test
    fun playerNumericInputOverlay_matchesGolden() {
        composeRule.setContent {
            StreamVaultTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("golden")
                ) {
                    PlayerNumericInputOverlay(
                        state = PlayerOverlayGoldenFixtures.invalidNumericInputState,
                        visible = true
                    )
                }
            }
        }

        composeRule.onNodeWithTag("golden").assertPlayerOverlayGolden("player_numeric_input_overlay")
    }
}
