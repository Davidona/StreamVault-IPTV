package com.streamvault.feature.settings.parental

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.model.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class ParentalControlGroupViewModelTest {

    private val categoryRepository: CategoryRepository = mock()
    private val preferencesRepository: SettingsPreferences = mock()
    private val parentalControlManager = com.streamvault.domain.manager.ParentalControlManager(
        object : com.streamvault.domain.manager.ParentalControlSessionStore {
            private var state = com.streamvault.domain.manager.ParentalControlSessionState()
            override fun readSessionState() = state
            override fun writeSessionState(state: com.streamvault.domain.manager.ParentalControlSessionState) { this.state = state }
        }
    )

    // ViewModel coroutines can resume after a test body returns, so Main stays a test dispatcher
    // for the whole test lifecycle rather than being reset inside the test.
    @Before
    fun setUpMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun adultCategoryRemainsProtectedWhenProtectionIsToggled() = runTest {
        val adult = Category(
            id = 9L,
            name = "Adult",
            type = ContentType.VOD,
            isAdult = true,
            isUserProtected = true
        )
        whenever(categoryRepository.getCategories(7L)).thenReturn(flowOf(listOf(adult)))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.LIVE))
            .thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.MOVIE))
            .thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.SERIES))
            .thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.VOD))
            .thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.hasParentalPin).thenReturn(flowOf(true))

        val viewModel = ParentalControlGroupViewModel(
            appContext = com.streamvault.feature.settings.presentation.fakeSettingsContext(),
            categoryRepository = categoryRepository,
            preferencesRepository = preferencesRepository,
            parentalControlManager = parentalControlManager,
            savedStateHandle = SavedStateHandle(mapOf("providerId" to 7L))
        )

        val initial = viewModel.uiState.first { !it.isLoading }
        viewModel.toggleCategoryProtection(adult)
        val afterToggle = viewModel.uiState.first { !it.isLoading }

        assertThat(initial.categories.single().isProtected).isTrue()
        assertThat(afterToggle.categories.single().isProtected).isTrue()
        assertThat(afterToggle.hasPendingProtectionChanges).isFalse()
    }

    @Test
    fun partialSaveFailureKeepsOnlyUnsavedProtectionChanges() = runTest {
        run {
            val saved = Category(id = 1L, name = "News", type = ContentType.LIVE)
            val failing = Category(id = 2L, name = "Sports", type = ContentType.LIVE)
            whenever(categoryRepository.getCategories(7L)).thenReturn(flowOf(listOf(saved, failing)))
            ContentType.entries.forEach { type ->
                whenever(preferencesRepository.getHiddenCategoryIds(7L, type)).thenReturn(flowOf(emptySet()))
            }
            whenever(preferencesRepository.hasParentalPin).thenReturn(flowOf(true))
            whenever(categoryRepository.setCategoryProtection(7L, 1L, ContentType.LIVE, true))
                .thenReturn(Result.success(Unit))
            whenever(categoryRepository.setCategoryProtection(7L, 2L, ContentType.LIVE, true))
                .thenReturn(Result.error("boom"))

            val viewModel = ParentalControlGroupViewModel(
                appContext = com.streamvault.feature.settings.presentation.fakeSettingsContext(),
                categoryRepository = categoryRepository,
                preferencesRepository = preferencesRepository,
            parentalControlManager = parentalControlManager,
                savedStateHandle = SavedStateHandle(mapOf("providerId" to 7L))
            )
            val collector = backgroundScope.launch { viewModel.uiState.collect { } }
            viewModel.uiState.first { !it.isLoading && it.categories.size == 2 }
            viewModel.toggleCategoryProtection(saved)
            viewModel.toggleCategoryProtection(failing)
            assertThat(viewModel.uiState.value.pendingProtectionChangeCount).isEqualTo(2)

            viewModel.saveProtectionChanges()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.pendingProtectionChangeCount).isEqualTo(1)
            collector.cancel()
        }
    }
    private suspend fun unsavedChangesViewModel(saveResult: Result<Unit> = Result.success(Unit)): Pair<ParentalControlGroupViewModel, Category> {
        val news = Category(id = 1L, name = "News", type = ContentType.LIVE)
        whenever(categoryRepository.getCategories(7L)).thenReturn(flowOf(listOf(news)))
        ContentType.entries.forEach { type ->
            whenever(preferencesRepository.getHiddenCategoryIds(7L, type)).thenReturn(flowOf(emptySet()))
        }
        whenever(preferencesRepository.hasParentalPin).thenReturn(flowOf(true))
        whenever(categoryRepository.setCategoryProtection(7L, 1L, ContentType.LIVE, true)).thenReturn(saveResult)
        val viewModel = ParentalControlGroupViewModel(
            appContext = com.streamvault.feature.settings.presentation.fakeSettingsContext(),
            categoryRepository = categoryRepository,
            preferencesRepository = preferencesRepository,
            parentalControlManager = parentalControlManager,
            savedStateHandle = SavedStateHandle(mapOf("providerId" to 7L))
        )
        return viewModel to news
    }

    @Test
    fun backWithoutPendingChangesLeavesWithoutPrompt() = runTest {
        val (viewModel, _) = unsavedChangesViewModel()
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }

        viewModel.requestExit()

        assertThat(viewModel.showUnsavedChangesPrompt.value).isFalse()
        assertThat(viewModel.exitRequested.value).isTrue()
        collector.cancel()
    }

    @Test
    fun backWithPendingChangesShowsPromptAndKeepEditingStays() = runTest {
        val (viewModel, news) = unsavedChangesViewModel()
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        viewModel.toggleCategoryProtection(news)

        viewModel.requestExit()
        assertThat(viewModel.showUnsavedChangesPrompt.value).isTrue()
        assertThat(viewModel.exitRequested.value).isFalse()

        viewModel.keepEditing()
        assertThat(viewModel.showUnsavedChangesPrompt.value).isFalse()
        assertThat(viewModel.exitRequested.value).isFalse()
        assertThat(viewModel.uiState.value.pendingProtectionChangeCount).isEqualTo(1)
        collector.cancel()
    }

    @Test
    fun discardFromPromptDropsChangesAndLeaves() = runTest {
        val (viewModel, news) = unsavedChangesViewModel()
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        viewModel.toggleCategoryProtection(news)
        viewModel.requestExit()

        viewModel.discardChangesAndExit()

        assertThat(viewModel.showUnsavedChangesPrompt.value).isFalse()
        assertThat(viewModel.exitRequested.value).isTrue()
        assertThat(viewModel.uiState.value.hasPendingProtectionChanges).isFalse()
        org.mockito.kotlin.verify(categoryRepository, org.mockito.kotlin.never())
            .setCategoryProtection(7L, 1L, ContentType.LIVE, true)
        collector.cancel()
    }

    @Test
    fun saveFromPromptLeavesOnlyAfterSuccessfulSave() = runTest {
        val (viewModel, news) = unsavedChangesViewModel()
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        viewModel.toggleCategoryProtection(news)
        viewModel.requestExit()

        viewModel.saveAndExitRequested()
        assertThat(viewModel.showUnsavedChangesPrompt.value).isFalse()
        assertThat(viewModel.exitRequested.value).isFalse()

        viewModel.saveProtectionChanges()
        advanceUntilIdle()

        assertThat(viewModel.exitRequested.value).isTrue()
        assertThat(viewModel.uiState.value.hasPendingProtectionChanges).isFalse()
        collector.cancel()
    }

    @Test
    fun cancelledPinOrFailedSaveFromPromptStaysOnScreen() = runTest {
        val (viewModel, news) = unsavedChangesViewModel(saveResult = Result.error("boom"))
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        viewModel.toggleCategoryProtection(news)

        // PIN dialog dismissed after choosing Save: a later ordinary save must not leave.
        viewModel.requestExit()
        viewModel.saveAndExitRequested()
        viewModel.cancelSaveAndExit()
        viewModel.saveProtectionChanges()
        advanceUntilIdle()
        assertThat(viewModel.exitRequested.value).isFalse()

        // Save chosen and PIN accepted, but the save fails: stay with the change pending.
        viewModel.requestExit()
        viewModel.saveAndExitRequested()
        viewModel.saveProtectionChanges()
        advanceUntilIdle()
        assertThat(viewModel.exitRequested.value).isFalse()
        assertThat(viewModel.uiState.value.pendingProtectionChangeCount).isEqualTo(1)
        collector.cancel()
    }

    @Test
    fun savingProtectionChangesClearsUnlockedCategoriesForProvider() = runTest {
        val (viewModel, news) = unsavedChangesViewModel()
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        parentalControlManager.unlockCategory(7L, 99L)
        parentalControlManager.unlockCategory(8L, 5L)
        viewModel.toggleCategoryProtection(news)

        viewModel.saveProtectionChanges()
        advanceUntilIdle()

        assertThat(parentalControlManager.isCategoryUnlocked(7L, 99L)).isFalse()
        assertThat(parentalControlManager.isCategoryUnlocked(8L, 5L)).isTrue()
        collector.cancel()
    }

    @Test
    fun failedProtectionSaveKeepsUnlockedCategories() = runTest {
        val (viewModel, news) = unsavedChangesViewModel(saveResult = Result.error("boom"))
        val collector = backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.uiState.first { !it.isLoading && it.categories.isNotEmpty() }
        parentalControlManager.unlockCategory(7L, 99L)
        viewModel.toggleCategoryProtection(news)

        viewModel.saveProtectionChanges()
        advanceUntilIdle()

        assertThat(parentalControlManager.isCategoryUnlocked(7L, 99L)).isTrue()
        collector.cancel()
    }
}
