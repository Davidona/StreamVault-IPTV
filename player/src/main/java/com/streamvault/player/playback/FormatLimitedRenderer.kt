package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities

/** [renderer], offered to track selection for [mimeTypes] only. */
@UnstableApi
internal class FormatLimitedRenderer(renderer: Renderer, mimeTypes: Set<String>) : ForwardingRenderer(renderer) {
    private val limitedCapabilities = LimitedCapabilities(renderer.capabilities, mimeTypes)

    override fun getCapabilities(): RendererCapabilities = limitedCapabilities

    // Every method is written out: Kotlin's `by` would not forward the listener's Java default methods.
    private class LimitedCapabilities(
        private val delegate: RendererCapabilities,
        private val mimeTypes: Set<String>
    ) : RendererCapabilities {
        override fun getName(): String = delegate.name

        override fun getTrackType(): Int = delegate.trackType

        // UNSUPPORTED_TYPE ranks below any other answer, so other formats go to the renderers built for them.
        override fun supportsFormat(format: Format): Int =
            if (format.sampleMimeType in mimeTypes) {
                delegate.supportsFormat(format)
            } else {
                RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
            }

        override fun supportsMixedMimeTypeAdaptation(): Int = delegate.supportsMixedMimeTypeAdaptation()

        override fun setListener(listener: RendererCapabilities.Listener) = delegate.setListener(listener)

        override fun clearListener() = delegate.clearListener()
    }
}
