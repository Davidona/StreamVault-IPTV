package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlayerSurfaceMode
import org.junit.Test

class TextureViewFallbackPolicyTest {

    @Test
    fun `ready texture view without first frame still falls back after timeout`() {
        val shouldFallback = shouldFallbackTextureViewWithoutFirstFrame(
            renderSurfaceType = PlayerRenderSurfaceType.TEXTURE_VIEW,
            sessionSurfaceModeOverride = null,
            fallbackAttempted = false,
            hasStreamInfo = true,
            hasRenderedFirstVideoFrame = false,
            isCurrentStreamLive = true,
            playbackState = PlaybackState.READY,
            elapsedSincePrepareMs = 9_500L,
            startupTimeoutMs = 9_000L,
            bufferedDurationMs = 0L,
            bufferedStartupThresholdMs = 4_000L,
            selectedVideoDecoderName = "OMX.amlogic.mpeg2.decoder"
        )

        assertThat(shouldFallback).isTrue()
    }

    @Test
    fun `texture view does not fall back after first frame renders`() {
        val shouldFallback = shouldFallbackTextureViewWithoutFirstFrame(
            renderSurfaceType = PlayerRenderSurfaceType.TEXTURE_VIEW,
            sessionSurfaceModeOverride = null,
            fallbackAttempted = false,
            hasStreamInfo = true,
            hasRenderedFirstVideoFrame = true,
            isCurrentStreamLive = true,
            playbackState = PlaybackState.READY,
            elapsedSincePrepareMs = 9_500L,
            startupTimeoutMs = 9_000L,
            bufferedDurationMs = 0L,
            bufferedStartupThresholdMs = 4_000L,
            selectedVideoDecoderName = "OMX.amlogic.mpeg2.decoder"
        )

        assertThat(shouldFallback).isFalse()
    }

    @Test
    fun `texture view buffering waits for enough buffered data`() {
        val shouldFallback = shouldFallbackTextureViewWithoutFirstFrame(
            renderSurfaceType = PlayerRenderSurfaceType.TEXTURE_VIEW,
            sessionSurfaceModeOverride = null,
            fallbackAttempted = false,
            hasStreamInfo = true,
            hasRenderedFirstVideoFrame = false,
            isCurrentStreamLive = true,
            playbackState = PlaybackState.BUFFERING,
            elapsedSincePrepareMs = 9_500L,
            startupTimeoutMs = 9_000L,
            bufferedDurationMs = 1_500L,
            bufferedStartupThresholdMs = 4_000L,
            selectedVideoDecoderName = "OMX.amlogic.mpeg2.decoder"
        )

        assertThat(shouldFallback).isFalse()
    }

    @Test
    fun `surface view override suppresses texture view fallback`() {
        val shouldFallback = shouldFallbackTextureViewWithoutFirstFrame(
            renderSurfaceType = PlayerRenderSurfaceType.TEXTURE_VIEW,
            sessionSurfaceModeOverride = PlayerSurfaceMode.SURFACE_VIEW,
            fallbackAttempted = false,
            hasStreamInfo = true,
            hasRenderedFirstVideoFrame = false,
            isCurrentStreamLive = true,
            playbackState = PlaybackState.READY,
            elapsedSincePrepareMs = 9_500L,
            startupTimeoutMs = 9_000L,
            bufferedDurationMs = 0L,
            bufferedStartupThresholdMs = 4_000L,
            selectedVideoDecoderName = "OMX.amlogic.mpeg2.decoder"
        )

        assertThat(shouldFallback).isFalse()
    }

    private fun resolve(
        requested: PlayerSurfaceMode,
        knownBad: Set<String> = emptySet(),
        sessionOverride: PlayerSurfaceMode? = null,
        forceSurfaceView: Boolean = false,
        autoPrefersTexture: Boolean = true
    ) = resolveRequestedSurfaceMode(requested, sessionOverride, knownBad, forceSurfaceView, autoPrefersTexture)

    @Test
    fun `compatibility history never overrides an explicit texture view choice`() {
        val knownBad = setOf(PlayerRenderSurfaceType.TEXTURE_VIEW.name)
        assertThat(resolve(PlayerSurfaceMode.TEXTURE_VIEW, knownBad)).isEqualTo(PlayerSurfaceMode.TEXTURE_VIEW)
    }

    @Test
    fun `compatibility history moves auto off a known bad texture view only`() {
        val knownBad = setOf(PlayerRenderSurfaceType.TEXTURE_VIEW.name)
        assertThat(resolve(PlayerSurfaceMode.AUTO, knownBad)).isEqualTo(PlayerSurfaceMode.SURFACE_VIEW)
        assertThat(resolve(PlayerSurfaceMode.AUTO, knownBad, autoPrefersTexture = false)).isEqualTo(PlayerSurfaceMode.AUTO)
        assertThat(resolve(PlayerSurfaceMode.AUTO)).isEqualTo(PlayerSurfaceMode.AUTO)
    }

    @Test
    fun `session fallback and platform force still win over the request`() {
        assertThat(resolve(PlayerSurfaceMode.TEXTURE_VIEW, sessionOverride = PlayerSurfaceMode.SURFACE_VIEW))
            .isEqualTo(PlayerSurfaceMode.SURFACE_VIEW)
        assertThat(resolve(PlayerSurfaceMode.TEXTURE_VIEW, forceSurfaceView = true))
            .isEqualTo(PlayerSurfaceMode.SURFACE_VIEW)
    }
}
