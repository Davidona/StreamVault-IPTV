package com.streamvault.feature.playback.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerPreferredVariantTest {

    private var awaiting: VariantAwaitingPlayback? = VariantAwaitingPlayback(3L, 2L, "news", 41L)
    private val preferences: PlayerPreferencesCoordinator = mock()
    private val viewModel: PlayerViewModel = mock<PlayerViewModel>().also { viewModel ->
        whenever(viewModel.playerPreferencesCoordinator).thenReturn(preferences)
        whenever(viewModel.variantAwaitingPlayback).thenAnswer { awaiting }
        doAnswer { awaiting = it.getArgument(0) }.whenever(viewModel).variantAwaitingPlayback = any()
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the version that plays is remembered once`() {
        whenever(viewModel.prepareRequestVersion).thenReturn(3L)

        viewModel.saveVariantThatPlayed()
        viewModel.saveVariantThatPlayed()

        verifyBlocking(preferences, times(1)) { setPreferredLiveVariant(2L, "news", 41L) }
    }

    @Test
    fun `a version that never played is not remembered when something else does`() {
        whenever(viewModel.prepareRequestVersion).thenReturn(4L)

        viewModel.saveVariantThatPlayed()

        verifyNoInteractions(preferences)
    }
}
