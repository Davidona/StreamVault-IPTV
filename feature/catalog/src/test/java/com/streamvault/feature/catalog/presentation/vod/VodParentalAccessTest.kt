package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class VodParentalAccessTest {

    private val preferences: PreferencesRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val parentalControlManager = ParentalControlManager(object : ParentalControlSessionStore {
        override fun readSessionState() = ParentalControlSessionState()
        override fun writeSessionState(state: ParentalControlSessionState) = Unit
    })

    private fun access(level: Int): VodParentalAccess {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(categoryRepository.getCategories(1L)).thenReturn(
            flowOf(
                listOf(
                    Category(id = 5L, name = "Open", type = ContentType.MOVIE),
                    Category(id = 6L, name = "Locked", type = ContentType.MOVIE, isUserProtected = true),
                    Category(id = 7L, name = "Grown-ups", type = ContentType.SERIES, isAdult = true)
                )
            )
        )
        return VodParentalAccess(preferences, categoryRepository, parentalControlManager)
    }

    private fun movie(categoryId: Long = 5L, isAdult: Boolean = false, isUserProtected: Boolean = false) = Movie(
        id = 10L, name = "Movie", providerId = 1L, categoryId = categoryId,
        isAdult = isAdult, isUserProtected = isUserProtected
    )

    @Test
    fun `protected titles need the pin at levels 1 and 2`() = runTest {
        listOf(1, 2).forEach { level ->
            val access = access(level)
            assertThat(access.requiresPin(movie(isAdult = true))).isTrue()
            assertThat(access.requiresPin(movie(isUserProtected = true))).isTrue()
            assertThat(access.requiresPin(movie(categoryId = 6L))).isTrue()
            assertThat(access.requiresPin(Series(id = 20L, name = "Show", providerId = 1L, categoryId = 7L))).isTrue()
            assertThat(access.requiresPin(movie())).isFalse()
        }
    }

    @Test
    fun `no pin when parental control is off`() = runTest {
        assertThat(access(0).requiresPin(movie(categoryId = 6L, isAdult = true))).isFalse()
    }

    @Test
    fun `no pin once the category has been unlocked`() = runTest {
        parentalControlManager.unlockCategory(1L, 6L)

        assertThat(access(1).requiresPin(movie(categoryId = 6L, isUserProtected = true))).isFalse()
    }
}
