package com.streamvault.player

import com.streamvault.domain.model.PlayerSurfaceMode

private const val UNKNOWN_DECODER_NAME = "Unknown"

internal fun shouldFallbackTextureViewWithoutFirstFrame(
    renderSurfaceType: PlayerRenderSurfaceType,
    sessionSurfaceModeOverride: PlayerSurfaceMode?,
    fallbackAttempted: Boolean,
    hasStreamInfo: Boolean,
    hasRenderedFirstVideoFrame: Boolean,
    isCurrentStreamLive: Boolean,
    playbackState: PlaybackState,
    elapsedSincePrepareMs: Long,
    startupTimeoutMs: Long,
    bufferedDurationMs: Long,
    bufferedStartupThresholdMs: Long,
    selectedVideoDecoderName: String
): Boolean {
    if (renderSurfaceType != PlayerRenderSurfaceType.TEXTURE_VIEW) return false
    if (sessionSurfaceModeOverride == PlayerSurfaceMode.SURFACE_VIEW) return false
    if (fallbackAttempted) return false
    if (!hasStreamInfo) return false
    if (hasRenderedFirstVideoFrame) return false
    if (!isCurrentStreamLive) return false
    if (playbackState != PlaybackState.READY && playbackState != PlaybackState.BUFFERING) return false
    if (elapsedSincePrepareMs < startupTimeoutMs) return false
    if (playbackState == PlaybackState.BUFFERING && bufferedDurationMs < bufferedStartupThresholdMs) {
        return false
    }
    if (selectedVideoDecoderName == UNKNOWN_DECODER_NAME && playbackState != PlaybackState.READY) return false
    return true
}

/**
 * Surface mode before the AUTO heuristic. An explicit [PlayerSurfaceMode.TEXTURE_VIEW] is the user's
 * choice and the compatibility history never overrides it silently (GH-22); only AUTO may be moved off
 * a TextureView that the history marks as known bad. A session fallback after a real failure in this
 * session and a platform-forced SurfaceView still win.
 */
internal fun resolveRequestedSurfaceMode(
    requested: PlayerSurfaceMode,
    sessionSurfaceModeOverride: PlayerSurfaceMode?,
    knownBadSurfaceTypes: Set<String>,
    forceSurfaceView: Boolean,
    autoPrefersTextureView: Boolean
): PlayerSurfaceMode = when {
    forceSurfaceView -> PlayerSurfaceMode.SURFACE_VIEW
    sessionSurfaceModeOverride != null -> sessionSurfaceModeOverride
    requested == PlayerSurfaceMode.AUTO &&
        autoPrefersTextureView &&
        knownBadSurfaceTypes.contains(PlayerRenderSurfaceType.TEXTURE_VIEW.name) -> PlayerSurfaceMode.SURFACE_VIEW
    else -> requested
}
