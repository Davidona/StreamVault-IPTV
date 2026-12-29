package com.streamvault.feature.settings.parental

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class ParentalPinRecoveryViewModelTest {
    private val preferences: SettingsPreferences = mock {
        on { hasParentalRecoveryCode } doReturn flowOf(true)
    }
    private val parentalControlManager = ParentalControlManager(
        object : ParentalControlSessionStore {
            private var state = ParentalControlSessionState()
            override fun readSessionState() = state
            override fun writeSessionState(state: ParentalControlSessionState) { this.state = state }
        }
    )

    @Before
    fun setUpMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = ParentalPinRecoveryViewModel(preferences, parentalControlManager)

    @Test
    fun `a right code leads to the new PIN and then shows the next code`() = runTest {
        whenever(preferences.verifyParentalRecoveryCode("111122223333")).thenReturn(true)
        whenever(preferences.resetParentalPin("111122223333", "5678")).thenReturn("444455556666")
        val viewModel = viewModel()

        viewModel.forgotPin()
        assertThat(viewModel.step.value).isInstanceOf(ParentalPinRecoveryStep.EnterCode::class.java)
        viewModel.submitCode("111122223333")
        viewModel.submitNewPin("5678")
        viewModel.submitNewPin("5678")

        assertThat((viewModel.step.value as ParentalPinRecoveryStep.ShowCode).code).isEqualTo("444455556666")
        viewModel.close()
        assertThat(viewModel.step.value).isEqualTo(ParentalPinRecoveryStep.Hidden)
    }

    @Test
    fun `without a stored code only the explanation is offered`() = runTest {
        whenever(preferences.hasParentalRecoveryCode).thenReturn(flowOf(false))
        val viewModel = viewModel()

        viewModel.forgotPin()

        assertThat(viewModel.step.value).isEqualTo(ParentalPinRecoveryStep.NoCode)
    }

    @Test
    fun `a wrong code stays on the entry with the lockout time`() = runTest {
        whenever(preferences.parentalPinLockoutRemainingMs()).thenReturn(60_000L)
        whenever(preferences.verifyParentalRecoveryCode("000000000000")).thenReturn(false)
        val viewModel = viewModel()

        viewModel.forgotPin()
        viewModel.submitCode("000000000000")

        val step = viewModel.step.value as ParentalPinRecoveryStep.EnterCode
        assertThat(step.refused).isTrue()
        assertThat(step.lockoutRemainingMs).isEqualTo(60_000L)
    }

    @Test
    fun `an accepted code is dropped when the flow closes`() = runTest {
        whenever(preferences.verifyParentalRecoveryCode("111122223333")).thenReturn(true)
        val viewModel = viewModel()
        viewModel.forgotPin()
        viewModel.submitCode("111122223333")

        viewModel.close()
        viewModel.submitNewPin("5678")
        viewModel.submitNewPin("5678")

        assertThat(viewModel.step.value).isEqualTo(ParentalPinRecoveryStep.Hidden)
        verify(preferences, never()).resetParentalPin(any(), any())
    }

    @Test
    fun `saving a chosen PIN shows its recovery code`() = runTest {
        whenever(preferences.createParentalRecoveryCode()).thenReturn("123412341234")
        val viewModel = viewModel()
        var saved = false

        viewModel.savePinAndShowCode { saved = true }

        assertThat(saved).isTrue()
        assertThat((viewModel.step.value as ParentalPinRecoveryStep.ShowCode).code).isEqualTo("123412341234")
    }
}
