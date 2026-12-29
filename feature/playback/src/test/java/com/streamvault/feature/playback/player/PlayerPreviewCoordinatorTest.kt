package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ExternalPlaybackMode
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.preview.LivePreviewHandoffManager
import com.streamvault.feature.playback.preview.PreviewHandoffSource
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerPreviewCoordinatorTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var handoffManager: LivePreviewHandoffManager
    private lateinit var engineCoordinator: PlayerEngineCoordinator
    private lateinit var preparationCoordinator: PlayerPreparationCoordinator
    private lateinit var preferencesCoordinator: PlayerPreferencesCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        handoffManager = LivePreviewHandoffManager()
        engineCoordinator = PlayerEngineCoordinator(mock())
        preparationCoordinator = mock()
        preferencesCoordinator = mock()
        whenever(preferencesCoordinator.playerMediaSessionEnabled).thenReturn(flowOf(true))
        whenever(preferencesCoordinator.playerExternalPlaybackMode)
            .thenReturn(flowOf(ExternalPlaybackMode.INTERNAL_PLAYER))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a preview stream that is not adopted is still released by the player`() = runTest(testDispatcher) {
        whenever(preferencesCoordinator.playerExternalPlaybackMode)
            .thenReturn(flowOf(ExternalPlaybackMode.EXTERNAL_PLAYER))
        val channel = Channel(id = 7L, name = "News", providerId = 3L)

        val adopted = adopt(coordinator(), channel, PreviewHandoffSource.HOME)

        assertThat(adopted).isFalse()
        verify(preparationCoordinator).adoptStream(
            StreamInfo(url = "https://example.com/live.m3u8", title = "News")
        )
    }

    private fun coordinator(): PlayerPreviewCoordinator = PlayerPreviewCoordinator(
        handoffManager = handoffManager,
        engineCoordinator = engineCoordinator,
        preparationCoordinator = preparationCoordinator,
        preferencesCoordinator = preferencesCoordinator
    )

    private suspend fun adopt(
        coordinator: PlayerPreviewCoordinator,
        channel: Channel,
        source: PreviewHandoffSource,
        previewEngine: PlayerEngine = mock()
    ): Boolean {
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8", title = channel.name)
        handoffManager.registerPreviewSession(
            channel = channel,
            streamInfo = streamInfo,
            engine = previewEngine,
            source = source
        )
        handoffManager.beginFullscreenHandoff(channel.id, previewEngine)
        return coordinator.tryAdoptFullscreenHandoff(
            channelId = channel.id,
            providerId = channel.providerId,
            contentType = ContentType.LIVE,
            audioVideoOffsetMs = 0,
            isCurrent = { true },
            onAdopted = {},
            onStarted = {}
        )
    }

    @Test
    fun `adopting a guide preview records guide as the reverse handoff source`() = runTest(testDispatcher) {
        val coordinator = coordinator()
        val channel = channel(id = 10L, providerId = 3L)

        assertThat(adopt(coordinator, channel, PreviewHandoffSource.GUIDE)).isTrue()
        assertThat(coordinator.consumeAdoptedHandoffSource()).isEqualTo(PreviewHandoffSource.GUIDE)
        assertThat(coordinator.consumeAdoptedHandoffSource()).isNull()
    }

    @Test
    fun `adopting a preview keeps the quality limits it already has`() = runTest(testDispatcher) {
        val engine = mock<PlayerEngine>()
        val coordinator = coordinator()
        val channel = channel(id = 16L, providerId = 3L)

        assertThat(adopt(coordinator, channel, PreviewHandoffSource.HOME, engine)).isTrue()

        verify(preparationCoordinator).applyPlaybackPreferences(
            engine = engine,
            contentType = ContentType.LIVE,
            audioVideoOffsetMs = 0,
            keepScopedQualityLimits = true
        )
        verify(engine, org.mockito.kotlin.never())
            .setScopedPlaybackQualityPreferences(
                org.mockito.kotlin.anyOrNull(),
                org.mockito.kotlin.anyOrNull(),
                org.mockito.kotlin.anyOrNull()
            )
    }

    @Test
    fun `adopting a home preview records home as the reverse handoff source`() = runTest(testDispatcher) {
        val coordinator = coordinator()
        val channel = channel(id = 11L, providerId = 3L)

        assertThat(adopt(coordinator, channel, PreviewHandoffSource.HOME)).isTrue()
        assertThat(coordinator.consumeAdoptedHandoffSource()).isEqualTo(PreviewHandoffSource.HOME)
    }

    @Test
    fun `preparing without a preview handoff records no reverse handoff source`() = runTest(testDispatcher) {
        val coordinator = coordinator()

        val adopted = coordinator.tryAdoptFullscreenHandoff(
            channelId = 12L,
            providerId = 3L,
            contentType = ContentType.LIVE,
            audioVideoOffsetMs = 0,
            isCurrent = { true },
            onAdopted = {},
            onStarted = {}
        )

        assertThat(adopted).isFalse()
        assertThat(coordinator.consumeAdoptedHandoffSource()).isNull()
    }

    @Test
    fun `clearing the handoff forgets the recorded reverse source`() = runTest(testDispatcher) {
        val coordinator = coordinator()
        val channel = channel(id = 13L, providerId = 3L)

        assertThat(adopt(coordinator, channel, PreviewHandoffSource.HOME)).isTrue()

        coordinator.clear(engineCoordinator.currentEngine)

        assertThat(coordinator.consumeAdoptedHandoffSource()).isNull()
    }

    @Test
    fun `discarding a pending fullscreen handoff releases the preview engine`() = runTest(testDispatcher) {
        val coordinator = coordinator()
        val previewEngine = mock<PlayerEngine>()
        val channel = channel(id = 14L, providerId = 3L)
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8", title = channel.name)

        handoffManager.registerPreviewSession(channel, streamInfo, previewEngine)
        handoffManager.beginFullscreenHandoff(channel.id, previewEngine)

        coordinator.discardPendingFullscreenHandoff(engineCoordinator.mainEngine)

        verify(previewEngine).release()
    }

    @Test
    fun `cancellation while reading preferences is rethrown and never switches engines`() = runTest(testDispatcher) {
        whenever(preferencesCoordinator.playerMediaSessionEnabled)
            .thenReturn(kotlinx.coroutines.flow.flow { throw kotlinx.coroutines.CancellationException("cancelled") })
        val coordinator = coordinator()

        val result = runCatching { adopt(coordinator, channel(id = 15L, providerId = 3L), PreviewHandoffSource.GUIDE) }

        assertThat(result.exceptionOrNull()).isInstanceOf(kotlinx.coroutines.CancellationException::class.java)
        assertThat(engineCoordinator.currentEngine).isSameInstanceAs(engineCoordinator.mainEngine)
        assertThat(coordinator.consumeAdoptedHandoffSource()).isNull()
    }

    @Test
    fun `preference failure returns false without switching engines`() = runTest(testDispatcher) {
        whenever(preferencesCoordinator.playerMediaSessionEnabled)
            .thenReturn(kotlinx.coroutines.flow.flow { throw IllegalStateException("boom") })
        val coordinator = coordinator()

        val adopted = adopt(coordinator, channel(id = 16L, providerId = 3L), PreviewHandoffSource.GUIDE)

        assertThat(adopted).isFalse()
        assertThat(engineCoordinator.currentEngine).isSameInstanceAs(engineCoordinator.mainEngine)
    }

    @Test
    fun `external player modes release the preview instead of adopting it`() = runTest(testDispatcher) {
        listOf(ExternalPlaybackMode.EXTERNAL_PLAYER, ExternalPlaybackMode.ASK_EVERY_TIME).forEach { mode ->
            whenever(preferencesCoordinator.playerExternalPlaybackMode).thenReturn(flowOf(mode))
            val previewEngine = mock<PlayerEngine>()
            val coordinator = coordinator()

            val adopted = adopt(coordinator, channel(id = 17L, providerId = 3L), PreviewHandoffSource.HOME, previewEngine)

            assertThat(adopted).isFalse()
            verify(previewEngine).release()
            assertThat(engineCoordinator.currentEngine).isSameInstanceAs(engineCoordinator.mainEngine)
            assertThat(coordinator.consumeAdoptedHandoffSource()).isNull()
        }
    }

    private fun channel(id: Long, providerId: Long): Channel = Channel(
        id = id,
        name = "Preview $id",
        streamUrl = "stream://$id",
        categoryId = 1L,
        providerId = providerId
    )
}
