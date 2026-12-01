package com.streamvault.feature.playback.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.domain.manager.ActiveRecordingConnection
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.ScheduledRecordingConflict
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ProviderConnectionInUseException
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.usecase.ScheduleRecording
import com.streamvault.domain.usecase.ScheduleRecordingWindow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerConnectionPromptControllerTest {

    private val provider = 7L
    private val news = Channel(id = 1L, name = "News", streamUrl = "https://e.test/1.ts", providerId = provider)
    private val sports = Channel(id = 2L, name = "Sports", streamUrl = "https://e.test/2.ts", providerId = provider)

    // ---- zap check decision ----

    @Test
    fun `zap with no running recording is allowed`() = runTest {
        val controller = controller(FakeRecordingManager(limit = 1))

        assertThat(controller.evaluateZap(provider, news.id, news.name, sports, provider)).isNull()
    }

    @Test
    fun `zap away from a recorded channel on a one connection account asks first`() = runTest {
        val manager = FakeRecordingManager(limit = 1, active = listOf(recording("r1", news)))

        val prompt = controller(manager).evaluateZap(provider, news.id, news.name, sports, provider)

        assertThat(prompt).isEqualTo(
            PlayerConnectionPrompt.ZapBlockedByRecording(
                playingChannelName = "News",
                targetChannelName = "Sports",
                limit = 1,
                recordingChannelNames = listOf("News"),
                recordingIds = listOf("r1")
            )
        )
    }

    @Test
    fun `zap to the channel that is being recorded shares the connection and never asks`() = runTest {
        val manager = FakeRecordingManager(limit = 1, active = listOf(recording("r1", sports)))

        assertThat(controller(manager).evaluateZap(provider, news.id, news.name, sports, provider)).isNull()
    }

    @Test
    fun `unknown provider limit never prompts`() = runTest {
        val manager = FakeRecordingManager(limit = null, active = listOf(recording("r1", news)))

        assertThat(controller(manager).evaluateZap(provider, news.id, news.name, sports, provider)).isNull()
    }

    @Test
    fun `zap fitting a larger limit is allowed`() = runTest {
        val manager = FakeRecordingManager(limit = 2, active = listOf(recording("r1", news)))

        assertThat(controller(manager).evaluateZap(provider, news.id, news.name, sports, provider)).isNull()
    }

    @Test
    fun `zap to another provider is not blocked by recordings of the first`() = runTest {
        val manager = FakeRecordingManager(limit = 1, active = listOf(recording("r1", news)))
        val otherProviderChannel = sports.copy(providerId = 9L)

        assertThat(controller(manager).evaluateZap(provider, news.id, news.name, otherProviderChannel, 9L)).isNull()
    }

    // ---- zap dialog actions ----

    @Test
    fun `stay cancels the zap and stops nothing`() = runTest {
        val manager = FakeRecordingManager(limit = 1, active = listOf(recording("r1", news)))
        val controller = controller(manager)
        var zapped = false
        controller.showZapConflict(zapPrompt(), onStopFailed = {}) { zapped = true }

        controller.confirmPrimary()
        advanceUntilIdle()

        assertThat(controller.prompt.value).isNull()
        assertThat(zapped).isFalse()
        assertThat(manager.stopped).isEmpty()
    }

    @Test
    fun `Back on the zap prompt means stay`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)
        var zapped = false
        controller.showZapConflict(zapPrompt(), onStopFailed = {}) { zapped = true }

        controller.onBack()
        advanceUntilIdle()

        assertThat(controller.prompt.value).isNull()
        assertThat(zapped).isFalse()
        assertThat(manager.stopped).isEmpty()
    }

    @Test
    fun `switch and stop recording stops the recordings then completes the zap`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)
        var zapped = false
        controller.showZapConflict(zapPrompt(), onStopFailed = {}) { zapped = true }

        controller.confirmSecondary()
        advanceUntilIdle()

        assertThat(manager.stopped).containsExactly("r1")
        assertThat(zapped).isTrue()
        assertThat(controller.prompt.value).isNull()
    }

    @Test
    fun `a recording that cannot be stopped keeps the player where it is`() = runTest {
        val manager = FakeRecordingManager(limit = 1, stopSucceeds = false)
        val controller = controller(manager)
        var zapped = false
        var failed = false
        controller.showZapConflict(zapPrompt(), onStopFailed = { failed = true }) { zapped = true }

        controller.confirmSecondary()
        advanceUntilIdle()

        assertThat(zapped).isFalse()
        assertThat(failed).isTrue()
    }

    // ---- ProviderConnectionInUseException -> dialog state ----

    @Test
    fun `connection in use failure maps to the switch and record prompt`() {
        val result = Result.error(
            "limit",
            ProviderConnectionInUseException(providerId = provider, playingChannelId = 1L, limit = 1, message = "limit")
        )

        val prompt = connectionInUsePromptFor(result, targetChannelName = "Sports", playingChannelName = "News")

        assertThat(prompt).isEqualTo(
            PlayerConnectionPrompt.RecordNeedsSwitch(
                playingChannelName = "News",
                targetChannelName = "Sports",
                limit = 1
            )
        )
    }

    @Test
    fun `other recording failures and successes do not open the prompt`() {
        assertThat(connectionInUsePromptFor(Result.error("disk full"), "Sports", "News")).isNull()
        assertThat(connectionInUsePromptFor(Result.error("x", IllegalStateException("x")), "Sports", "News")).isNull()
        assertThat(connectionInUsePromptFor(Result.success(recordingItem("r2", sports)), "Sports", "News")).isNull()
    }

    @Test
    fun `switch and record runs the switch only when confirmed`() = runTest {
        val controller = controller(FakeRecordingManager(limit = 1))
        var switched = 0
        val prompt = PlayerConnectionPrompt.RecordNeedsSwitch("News", "Sports", 1)

        controller.showRecordNeedsSwitch(prompt) { switched++ }
        controller.confirmSecondary()
        assertThat(switched).isEqualTo(0)
        assertThat(controller.prompt.value).isNull()

        controller.showRecordNeedsSwitch(prompt) { switched++ }
        controller.confirmPrimary()
        assertThat(switched).isEqualTo(1)
        assertThat(controller.prompt.value).isNull()
    }

    // ---- scheduled recording conflict ----

    @Test
    fun `scheduled conflict switch tunes to the recording channel and answers the manager`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)
        val switched = mutableListOf<Long>()

        controller.showScheduledConflict(conflict(), playingChannelName = "News") { switched += it }
        assertThat(controller.prompt.value).isInstanceOf(PlayerConnectionPrompt.ScheduledRecordingStarting::class.java)
        advanceTimeBy(3_500)
        assertThat((controller.prompt.value as PlayerConnectionPrompt.ScheduledRecordingStarting).secondsRemaining)
            .isEqualTo(17)

        controller.confirmPrimary()
        advanceUntilIdle()

        assertThat(switched).containsExactly(2L)
        assertThat(manager.resolved).containsExactly("sched-1" to true)
        assertThat(controller.prompt.value).isNull()
    }

    @Test
    fun `scheduled conflict keep watching skips the recording and does not switch`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)
        val switched = mutableListOf<Long>()

        controller.showScheduledConflict(conflict(), playingChannelName = "News") { switched += it }
        controller.confirmSecondary()
        advanceUntilIdle()

        assertThat(switched).isEmpty()
        assertThat(manager.resolved).containsExactly("sched-1" to false)
        assertThat(controller.prompt.value).isNull()
    }

    @Test
    fun `Back on the scheduled prompt keeps watching`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)

        controller.showScheduledConflict(conflict(), playingChannelName = "News") { }
        controller.onBack()
        advanceUntilIdle()

        assertThat(manager.resolved).containsExactly("sched-1" to false)
    }

    @Test
    fun `scheduled conflict without an answer defaults to the recording after 20 seconds`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)
        val switched = mutableListOf<Long>()

        controller.showScheduledConflict(conflict(), playingChannelName = "News") { switched += it }
        advanceTimeBy(19_500)
        assertThat(manager.resolved).isEmpty()
        assertThat((controller.prompt.value as PlayerConnectionPrompt.ScheduledRecordingStarting).secondsRemaining)
            .isEqualTo(1)

        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertThat(switched).containsExactly(2L)
        assertThat(manager.resolved).containsExactly("sched-1" to true)
        assertThat(controller.prompt.value).isNull()
    }

    @Test
    fun `an answered scheduled prompt is not answered again by the countdown`() = runTest {
        val manager = FakeRecordingManager(limit = 1)
        val controller = controller(manager)

        controller.showScheduledConflict(conflict(), playingChannelName = "News") { }
        controller.confirmSecondary()
        advanceTimeBy(30_000)
        advanceUntilIdle()

        assertThat(manager.resolved).containsExactly("sched-1" to false)
    }

    // ---- contrast of the dialog's colour pairs in every theme (AGENTS.md rules 7, 8, 11) ----

    @Test
    fun `dialog colours meet contrast thresholds in all nine themes`() {
        val ids = listOf(
            AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
            AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
            AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID
        )
        val original = AppColors.current
        try {
        ids.forEach { id ->
            AppColors.current = AppPalette.forTheme(id)
            // The dialog draws with the contrast-adjusted browse palette resolved from the active theme.
            val p = BrowseColors.current
            val text = mapOf(
                "onPrimary/brand" to contrast(p.onPrimary, p.brand),
                "textPrimary/surface" to contrast(p.textPrimary, p.surface),
                "textSecondary/surface" to contrast(p.textSecondary, p.surface),
                "textPrimary/surfaceElevated" to contrast(p.textPrimary, p.surfaceElevated)
            )
            text.forEach { (name, r) ->
                println("CONTRAST $id $name=$r")
                assertThat(r).isAtLeast(4.5f)
            }
            val nonText = mapOf(
                "focus/surface" to contrast(p.focus, p.surface),
                "focus/surfaceElevated" to contrast(p.focus, p.surfaceElevated)
            )
            nonText.forEach { (name, r) ->
                println("CONTRAST $id $name=$r")
                assertThat(r).isAtLeast(3f)
            }
            println("CONTRAST $id focus/brand=${contrast(p.focus, p.brand)} (ring inner edge, informational)")
        }
        } finally {
            AppColors.current = original
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    // ---- fixtures ----

    private fun TestScope.controller(manager: FakeRecordingManager) = PlayerConnectionPromptController(
        scope = this,
        recordings = PlayerRecordingCoordinator(
            recordingManager = manager,
            scheduleRecording = ScheduleRecording(manager),
            scheduleRecordingWindow = ScheduleRecordingWindow(manager)
        ),
        countdownSeconds = 20,
        tick = { delay(1_000L) }
    )

    private fun zapPrompt() = PlayerConnectionPrompt.ZapBlockedByRecording(
        playingChannelName = "News",
        targetChannelName = "Sports",
        limit = 1,
        recordingChannelNames = listOf("News"),
        recordingIds = listOf("r1")
    )

    private fun conflict() = ScheduledRecordingConflict(
        recordingId = "sched-1",
        providerId = provider,
        recordingChannelId = 2L,
        recordingChannelName = "Sports",
        playingChannelId = 1L,
        limit = 1
    )

    private fun recording(id: String, channel: Channel) =
        ActiveRecordingConnection(id, channel.providerId, channel.id, channel.name)

    private fun recordingItem(id: String, channel: Channel) = RecordingItem(
        id = id,
        providerId = channel.providerId,
        channelId = channel.id,
        channelName = channel.name,
        streamUrl = channel.streamUrl,
        scheduledStartMs = 1_000L,
        scheduledEndMs = 2_000L
    )

    private class FakeRecordingManager(
        private val limit: Int?,
        private val active: List<ActiveRecordingConnection> = emptyList(),
        private val stopSucceeds: Boolean = true
    ) : RecordingManager {
        val stopped = mutableListOf<String>()
        val resolved = mutableListOf<Pair<String, Boolean>>()

        override fun observeRecordingItems(): Flow<List<RecordingItem>> = flowOf(emptyList())
        override fun observeStorageState(): Flow<RecordingStorageState> = flowOf(RecordingStorageState())
        override suspend fun startManualRecording(request: RecordingRequest): Result<RecordingItem> =
            error("Not used in test")

        override suspend fun scheduleRecording(request: RecordingRequest): Result<RecordingItem> =
            error("Not used in test")

        override suspend fun stopRecording(recordingId: String): Result<Unit> {
            stopped += recordingId
            return if (stopSucceeds) Result.success(Unit) else Result.error("cannot stop")
        }

        override suspend fun cancelRecording(recordingId: String): Result<Unit> = error("Not used in test")
        override suspend fun deleteRecording(recordingId: String): Result<Unit> = error("Not used in test")
        override suspend fun getActiveRecordingConnections(providerId: Long) = active.filter { it.providerId == providerId }
        override suspend fun getProviderConnectionLimit(providerId: Long): Int? = limit
        override fun resolveScheduledConflict(recordingId: String, switchToRecording: Boolean): Boolean {
            resolved += recordingId to switchToRecording
            return true
        }
    }
}
