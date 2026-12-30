package com.streamvault.feature.stremio.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioCatalogRef
import com.streamvault.domain.model.stremio.StremioDirectoryEntry
import com.streamvault.domain.model.stremio.StremioManifest
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.repository.StremioAddonRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class StremioDirectoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private val catalog = StremioCatalogRef(type = StremioMediaType.MOVIE, id = "dir", name = "Directory")
    private val directoryManifest = StremioManifest(
        id = "dir", name = "Dir", version = "1", addonCatalogs = listOf(catalog)
    )
    private val entry = StremioDirectoryEntry(
        "https://example.test/manifest.json",
        StremioManifest(id = "a", name = "A", version = "1")
    )

    private suspend fun repository(): StremioAddonRepository {
        val repo = mock<StremioAddonRepository>()
        whenever(repo.observeAddons()).thenReturn(flowOf(emptyList()))
        whenever(repo.inspectAddon(any())).thenReturn(Result.success(directoryManifest))
        whenever(repo.fetchAddonDirectory(any(), any())).thenReturn(Result.success(listOf(entry)))
        return repo
    }

    @Test
    fun `retry asks again for the built-in add-on after it failed`() = runTest(dispatcher) {
        val repo = repository()
        whenever(repo.inspectAddon(any())).thenReturn(Result.error("down"), Result.success(directoryManifest))
        val viewModel = StremioDirectoryViewModel(repo, FakeStremioContentAccess(StremioVisibilityState(hidden = false)))
        advanceUntilIdle()
        assertThat(viewModel.state.value.failed).isTrue()

        viewModel.retry()
        advanceUntilIdle()

        assertThat(viewModel.state.value.failed).isFalse()
        assertThat(viewModel.state.value.entries).containsExactly(entry)
    }

    @Test
    fun `access unloaded at init then loaded visible populates entries`() = runTest(dispatcher) {
        val access = FakeStremioContentAccess(StremioVisibilityState(hidden = null))
        val viewModel = StremioDirectoryViewModel(repository(), access)
        advanceUntilIdle()
        assertThat(viewModel.state.value.entries).isEmpty()

        access.setState(StremioVisibilityState(hidden = false))
        advanceUntilIdle()

        assertThat(viewModel.state.value.entries).containsExactly(entry)
        assertThat(viewModel.state.value.loading).isFalse()
    }

    @Test
    fun `access unloaded at init then loaded hidden stays empty`() = runTest(dispatcher) {
        val access = FakeStremioContentAccess(StremioVisibilityState(hidden = null))
        val viewModel = StremioDirectoryViewModel(repository(), access)
        advanceUntilIdle()

        access.setState(StremioVisibilityState(hidden = true))
        advanceUntilIdle()

        assertThat(viewModel.state.value.entries).isEmpty()
        assertThat(viewModel.state.value.sources).isEmpty()
        assertThat(viewModel.state.value.loading).isFalse()
    }
}
