package com.streamvault.app.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class NavControllerNavigatorTest {
    @Test
    fun backKeepsTheOnlyScreen() {
        val navController = mock<NavHostController> {
            on { previousBackStackEntry } doReturn null
        }

        assertThat(NavControllerNavigator(navController).back()).isFalse()
        verify(navController, never()).popBackStack()
    }

    @Test
    fun backPopsWhenAScreenIsBelow() {
        val previous = mock<NavBackStackEntry>()
        val navController = mock<NavHostController> {
            on { previousBackStackEntry } doReturn previous
            on { popBackStack() } doReturn true
        }

        assertThat(NavControllerNavigator(navController).back()).isTrue()
        verify(navController).popBackStack()
    }
}
