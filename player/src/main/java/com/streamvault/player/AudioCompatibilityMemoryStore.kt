package com.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class LearnedAudioCompatibility(
    val mediaId: String,
    val streamType: String,
    val audioMimeTypes: List<String>,
    val decision: String,
    val detail: String?,
    val updatedAtMs: Long
)

@Singleton
class AudioCompatibilityMemoryStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun lookup(mediaId: String, streamType: String): LearnedAudioCompatibility? {
        val encoded = preferences.getString(key(mediaId, streamType), null) ?: return null
        val parts = encoded.split(FIELD_SEPARATOR)
        if (parts.size < 5 || parts[0] != FORMAT_VERSION) {
            preferences.edit().remove(key(mediaId, streamType)).apply()
            return null
        }
        return LearnedAudioCompatibility(
            mediaId = mediaId,
            streamType = streamType,
            audioMimeTypes = parts[2]
                .split(LIST_SEPARATOR)
                .map(String::trim)
                .filter(String::isNotEmpty),
            decision = parts[3],
            detail = parts[4].takeIf(String::isNotBlank),
            updatedAtMs = parts[1].toLongOrNull() ?: 0L
        )
    }

    fun rememberSoftwareAudioFallback(
        mediaId: String,
        streamType: String,
        audioMimeTypes: List<String>,
        detail: String?
    ) {
        val normalizedMimeTypes = audioMimeTypes
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
        val now = System.currentTimeMillis()
        preferences.edit()
            .putString(
                key(mediaId, streamType),
                listOf(
                    FORMAT_VERSION,
                    now.toString(),
                    normalizedMimeTypes.joinToString(LIST_SEPARATOR.toString()),
                    DECISION_SOFTWARE_FFMPEG,
                    detail.orEmpty().replace(FIELD_SEPARATOR.toString(), " ")
                ).joinToString(FIELD_SEPARATOR.toString())
            )
            .apply()
        trimToBound()
    }

    /** Formats the user asked the app to decode itself on this device. */
    fun appDecodedFormats(): Set<AppDecodedAudioFormat> {
        val names = preferences.getStringSet(APP_DECODED_FORMATS_KEY, null) ?: return emptySet()
        return AppDecodedAudioFormat.entries.filterTo(mutableSetOf()) { it.name in names }
    }

    fun setAppDecodedFormat(format: AppDecodedAudioFormat, enabled: Boolean) {
        val formats = if (enabled) appDecodedFormats() + format else appDecodedFormats() - format
        preferences.edit { putStringSet(APP_DECODED_FORMATS_KEY, formats.mapTo(mutableSetOf()) { it.name }) }
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun key(mediaId: String, streamType: String): String {
        return "${Build.FINGERPRINT}|${Build.MODEL}|$streamType|$mediaId"
    }

    private fun trimToBound() {
        // The user's own choice is not a learned entry: it is neither counted nor evicted.
        val learned = preferences.all - APP_DECODED_FORMATS_KEY
        val excess = learned.size - MAX_ENTRIES
        if (excess <= 0) return
        val oldestKeys = learned.entries
            .sortedBy { (_, value) ->
                (value as? String)?.split(FIELD_SEPARATOR)?.getOrNull(1)?.toLongOrNull() ?: Long.MIN_VALUE
            }
            .take(excess)
            .map(Map.Entry<String, *>::key)
        preferences.edit().also { editor -> oldestKeys.forEach(editor::remove) }.apply()
    }

    internal fun sizeForTests(): Int = preferences.all.size

    companion object {
        private const val PREFS_NAME = "audio_compatibility_memory"
        // Without the build fingerprint: a system update must not forget the choice.
        private const val APP_DECODED_FORMATS_KEY = "app_decoded_formats"
        private const val FORMAT_VERSION = "v2"
        private const val MAX_ENTRIES = 512
        private const val FIELD_SEPARATOR = '|'
        private const val LIST_SEPARATOR = ','
        const val DECISION_SOFTWARE_FFMPEG = "software-ffmpeg"
    }
}
