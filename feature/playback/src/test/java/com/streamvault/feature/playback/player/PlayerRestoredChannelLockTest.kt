package com.streamvault.feature.playback.player

import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlayerRestoredChannelLockTest {

    private val locked = Channel(id = 7L, name = "Locked", providerId = 2L, isUserProtected = true)
    private val manager: ParentalControlManager = mock {
        on { unlockedCategoriesByProvider } doReturn MutableStateFlow(emptyMap())
    }
    private val prompt = MutableStateFlow<PlayerParentalPinPrompt?>(null)
    private val exitEvent = MutableStateFlow(0)
    private var pendingGate: RestoredChannelGate? = null
    private var opened = 0

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(channel: Channel = locked, level: Int = 1): PlayerViewModel {
        val preferences: PlayerPreferencesCoordinator = mock {
            on { parentalControlLevel } doReturn flowOf(level)
        }
        val channels: PlayerChannelCoordinator = mock {
            onBlocking { getChannel(channel.id) } doReturn channel
            on { getCategories(channel.providerId) } doReturn flowOf(emptyList())
        }
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.playerPreferencesCoordinator).thenReturn(preferences)
        whenever(viewModel.playerChannelCoordinator).thenReturn(channels)
        whenever(viewModel.parentalControlManager).thenReturn(manager)
        whenever(viewModel.parentalSessionUnlockedCategoryIds).thenReturn(mutableSetOf())
        whenever(viewModel.parentalPinPromptFlow).thenReturn(prompt)
        whenever(viewModel._sleepTimerExitEvent).thenReturn(exitEvent)
        whenever(viewModel.restoredChannelGate).thenAnswer { pendingGate }
        doAnswer { pendingGate = it.getArgument(0) }.whenever(viewModel).restoredChannelGate = any()
        return viewModel
    }

    private fun gate(channel: Channel = locked) =
        RestoredChannelGate(RestoredChannel(channel.id, channel.providerId, -1L), snapshot = null) { opened++ }

    @Test
    fun `a restored locked channel waits for the PIN`() {
        viewModel().openRestoredChannel(gate())

        assertThat(opened).isEqualTo(0)
        assertThat(prompt.value?.target).isEqualTo(PlayerParentalUnlockTarget.RestoredChannel)
    }

    @Test
    fun `the accepted PIN opens the channel and remembers the unlock`() {
        val viewModel = viewModel()
        viewModel.openRestoredChannel(gate())

        viewModel.openUnlockedRestoredChannel()

        assertThat(opened).isEqualTo(1)
        verify(manager).unlockChannel(2L, 7L)
    }

    @Test
    fun `cancelling the PIN leaves the player without opening the channel`() {
        val viewModel = viewModel()
        viewModel.openRestoredChannel(gate())

        viewModel.dismissParentalPinPrompt()

        assertThat(opened).isEqualTo(0)
        assertThat(exitEvent.value).isEqualTo(1)
    }

    @Test
    fun `a channel unlocked in this process opens without asking`() {
        whenever(manager.isChannelUnlocked(2L, 7L)).thenReturn(true)

        viewModel().openRestoredChannel(gate())

        assertThat(opened).isEqualTo(1)
        assertThat(prompt.value).isNull()
    }

    @Test
    fun `an open channel is restored without asking`() {
        val open = locked.copy(isUserProtected = false)

        viewModel(open).openRestoredChannel(gate(open))

        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `only a state saved by an earlier process counts as restored`() {
        assertThat(isSavedByEarlierProcess(null)).isFalse()
        assertThat(isSavedByEarlierProcess(processRestoreState(null, unlockPending = false))).isFalse()
        assertThat(isSavedByEarlierProcess(Bundle())).isTrue()
        // Saved while the PIN was still being asked for.
        assertThat(isSavedByEarlierProcess(processRestoreState(null, unlockPending = true))).isTrue()
    }

    @Test
    fun `only live channels are checked`() {
        assertThat(restoredChannel(ContentType.LIVE.name, 7L, 2L, -1L)).isNotNull()
        assertThat(restoredChannel(ContentType.MOVIE.name, 7L, 2L, -1L)).isNull()
        assertThat(restoredChannel(ContentType.LIVE.name, -1L, 2L, -1L)).isNull()
    }
}
