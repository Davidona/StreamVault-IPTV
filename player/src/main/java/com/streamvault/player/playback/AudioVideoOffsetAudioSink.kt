package com.streamvault.player.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

/** Media3's forwarding class, not Kotlin's `by`: that skips Java default methods, `configure` among them. */
@UnstableApi
internal class AudioVideoOffsetAudioSink(
    private val delegate: AudioSink,
    private val offsetUsProvider: () -> Long
) : ForwardingAudioSink(delegate) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val positionUs = delegate.getCurrentPositionUs(sourceEnded)
        return if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) {
            positionUs
        } else {
            positionUs + offsetUsProvider()
        }
    }
}


/** True when the player was built with a different A/V offset sink setting than currently requested. */
internal fun audioVideoSyncSinkNeedsRebuild(builtWithSink: Boolean?, syncEnabled: Boolean): Boolean =
    builtWithSink != null && builtWithSink != syncEnabled
