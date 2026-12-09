package com.streamvault.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/** Engine entry points that external media controllers must go through. */
internal interface EngineTransportControls {
    fun play()
    fun pause()
    fun stop()

    /** Session prepare before play: the engine's play() owns restart and deferred retry. */
    fun prepare()

    /** Session restart of an ended item. */
    fun seekToDefaultPosition()
    fun seekTo(positionMs: Long)
    fun seekForward()
    fun seekBack()
}

/**
 * Player handed to the MediaSession. Media buttons, Assistant, HDMI-CEC and Bluetooth drive the
 * session's player, so transport commands are routed to the engine (quality gate, audio focus,
 * timeshift and error recovery) instead of the raw ExoPlayer. Everything else is forwarded.
 *
 * The engine itself always talks to the raw ExoPlayer, never to this wrapper, so the routed
 * calls cannot recurse.
 */
internal class EngineForwardingPlayer(
    player: Player,
    private val controls: EngineTransportControls
) : ForwardingPlayer(player) {

    override fun play() = controls.play()

    override fun pause() = controls.pause()

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) controls.play() else controls.pause()
    }

    override fun stop() = controls.stop()

    override fun prepare() = controls.prepare()

    override fun seekToDefaultPosition() = controls.seekToDefaultPosition()

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (mediaItemIndex == currentMediaItemIndex) {
            controls.seekToDefaultPosition()
        } else {
            super.seekToDefaultPosition(mediaItemIndex)
        }
    }

    override fun seekTo(positionMs: Long) = controls.seekTo(positionMs)

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (mediaItemIndex == currentMediaItemIndex) {
            controls.seekTo(positionMs)
        } else {
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    override fun seekForward() = controls.seekForward()

    override fun seekBack() = controls.seekBack()
}
