package com.streamvault.app

import androidx.lifecycle.LifecycleOwner
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import org.junit.Test
import org.mockito.kotlin.mock

class ParentalRelockObserverTest {
    private val manager = ParentalControlManager(object : ParentalControlSessionStore {
        private var state = ParentalControlSessionState()
        override fun readSessionState() = state
        override fun writeSessionState(state: ParentalControlSessionState) { this.state = state }
    })

    @Test
    fun managerIsNotResolvedUntilProcessStop() {
        var resolved = 0
        val observer = ParentalRelockObserver { resolved++; manager }
        assertThat(resolved).isEqualTo(0)

        observer.onStop(mock<LifecycleOwner>())

        assertThat(resolved).isEqualTo(1)
    }

    @Test
    fun processStopClearsAllUnlockedCategories() {
        manager.unlockCategory(1L, 10L)
        manager.unlockCategory(2L, 20L)
        val before = manager.clearGeneration.value

        ParentalRelockObserver { manager }.onStop(mock<LifecycleOwner>())

        assertThat(manager.unlockedCategoriesByProvider.value).isEmpty()
        assertThat(manager.clearGeneration.value).isEqualTo(before + 1)
    }
}
