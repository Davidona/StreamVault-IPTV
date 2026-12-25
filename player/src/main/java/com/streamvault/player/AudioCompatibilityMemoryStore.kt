package com.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.media3.common.util.UnstableApi
import com.streamvault.player.playback.SelectivePassthroughAudioOutputProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    private val lock = Any()
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _blockedPassthroughMimeTypes = MutableStateFlow(blockedPassthroughMimeTypes())
    val blockedPassthroughMimeTypesFlow: StateFlow<Set<String>> = _blockedPassthroughMimeTypes.asStateFlow()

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
        synchronized(lock) {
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
    }

    fun clear() {
        synchronized(lock) {
            preferences.edit().clear().apply()
            _blockedPassthroughMimeTypes.value = emptySet()
        }
    }

    fun blockedPassthroughMimeTypes(): Set<String> = synchronized(lock) {
        val encoded = preferences.getString(passthroughBlocklistKey(), null) ?: return@synchronized emptySet()
        encoded
            .split(LIST_SEPARATOR)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter(String::isNotEmpty)
            .toSet()
    }

    fun blockPassthroughMimeType(mimeType: String) {
        val normalized = mimeType.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return
        synchronized(lock) {
            val updated = blockedPassthroughMimeTypes() + normalized
            preferences.edit()
                .putString(passthroughBlocklistKey(), updated.sorted().joinToString(LIST_SEPARATOR.toString()))
                .apply()
            _blockedPassthroughMimeTypes.value = updated
        }
    }

    @OptIn(UnstableApi::class)
    fun unblockPassthroughMimeType(mimeType: String) {
        val toRemove = SelectivePassthroughAudioOutputProvider.unblockRelatedMimeTypes(mimeType)
        if (toRemove.isEmpty()) return
        synchronized(lock) {
            val updated = blockedPassthroughMimeTypes() - toRemove
            val editor = preferences.edit()
            if (updated.isEmpty()) {
                editor.remove(passthroughBlocklistKey())
            } else {
                editor.putString(passthroughBlocklistKey(), updated.sorted().joinToString(LIST_SEPARATOR.toString()))
            }
            editor.apply()
            _blockedPassthroughMimeTypes.value = updated
        }
    }

    fun clearBlockedPassthroughMimeTypes() {
        synchronized(lock) {
            preferences.edit().remove(passthroughBlocklistKey()).apply()
            _blockedPassthroughMimeTypes.value = emptySet()
        }
    }

    private fun key(mediaId: String, streamType: String): String {
        return "${Build.FINGERPRINT}|${Build.MODEL}|$streamType|$mediaId"
    }

    private fun passthroughBlocklistKey(): String {
        return "${Build.FINGERPRINT}|${Build.MODEL}|$PASSTHROUGH_BLOCKLIST_KEY"
    }

    private fun trimToBound() = synchronized(lock) {
        val blocklistKey = passthroughBlocklistKey()
        val mediaEntries = preferences.all.entries.filter { it.key != blocklistKey }
        val excess = mediaEntries.size - MAX_ENTRIES
        if (excess <= 0) return@synchronized
        val oldestKeys = mediaEntries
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
        private const val FORMAT_VERSION = "v2"
        private const val MAX_ENTRIES = 512
        private const val FIELD_SEPARATOR = '|'
        private const val LIST_SEPARATOR = ','
        private const val PASSTHROUGH_BLOCKLIST_KEY = "blocked_passthrough_mimes"
        const val DECISION_SOFTWARE_FFMPEG = "software-ffmpeg"
    }
}
