package com.streamvault.domain.trakt

import com.streamvault.domain.model.PlaybackHistory

/** Told after titles were marked by hand. Returns at once: what follows must never hold up or fail the mark. */
fun interface HandMarkListener {
    fun onMarked(titles: List<PlaybackHistory>, watched: Boolean)

    companion object {
        val None = HandMarkListener { _, _ -> }
    }
}
