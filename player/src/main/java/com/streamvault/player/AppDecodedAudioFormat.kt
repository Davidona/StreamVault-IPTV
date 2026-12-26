package com.streamvault.player

/**
 * Surround and broadcast formats that some TVs accept and then play silently. The user can have the app
 * decode one itself, in stereo. Variants of a format belong to it, so undoing the choice undoes all of it.
 */
enum class AppDecodedAudioFormat(val displayName: String, val mimeTypes: Set<String>) {
    DOLBY_DIGITAL("Dolby Digital", setOf("audio/ac3")),
    DOLBY_DIGITAL_PLUS("Dolby Digital Plus", setOf("audio/eac3", "audio/eac3-joc")),
    DTS("DTS", setOf("audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr")),
    DOLBY_TRUEHD("Dolby TrueHD", setOf("audio/true-hd")),
    MP2("MP2", setOf("audio/mpeg-L2"));

    companion object {
        fun forMimeType(mimeType: String?): AppDecodedAudioFormat? = entries.firstOrNull { mimeType in it.mimeTypes }
    }
}

/** What the audio menu offers for the playing track: to have [format] decoded by the app, or to undo that. */
data class SoundFallback(val format: AppDecodedAudioFormat, val isSaved: Boolean)
