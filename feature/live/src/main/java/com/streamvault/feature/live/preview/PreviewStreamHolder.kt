package com.streamvault.feature.live.preview

import com.streamvault.domain.model.StreamInfo

/**
 * The prepared stream behind a live preview, so that a plugin session ends when the preview moves
 * on. A stream is only stopped once it is known that the current one has a different address.
 */
internal class PreviewStreamHolder(private val stop: (StreamInfo) -> Unit) {
    private var current: StreamInfo? = null
    /** Prepared too late to be shown. */
    private val unused = mutableListOf<StreamInfo>()

    /** [stream] is what the preview plays now. */
    fun accept(stream: StreamInfo) {
        val previous = listOfNotNull(current) + unused
        current = stream
        unused.clear()
        previous.filter { it.url != stream.url }.distinctBy { it.url }.forEach(stop)
    }

    /** [stream] was prepared for a preview that was left before it was ready. */
    fun discard(stream: StreamInfo) {
        unused += stream
    }

    /** The fullscreen player takes the current stream over and stops it itself. */
    fun handOff() {
        current = null
    }

    /** The preview ended. */
    fun release() {
        val all = listOfNotNull(current) + unused
        current = null
        unused.clear()
        all.distinctBy { it.url }.forEach(stop)
    }
}
