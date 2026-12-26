package com.streamvault.app.playback

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContracts
import com.streamvault.app.player.external.parseExternalPlayerResult
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.api.ExternalPlaybackReport
import com.streamvault.feature.playback.api.ExternalPlaybackReturn
import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import com.streamvault.feature.playback.api.externalReturnPosition
import java.util.UUID

/**
 * Starts an external player for a result and remembers, across activity and process recreation, what
 * it was given. Only one hand-off is pending. Each gets its own registry key, so a late answer to an
 * earlier one is never read as being about the current title.
 */
internal class ExternalPlaybackTracker(
    private val registry: ActivityResultRegistry,
    private val onReport: (ExternalPlaybackSubject, ExternalPlaybackReport) -> Unit
) {
    private var pendingKey: String? = null
    private var pendingSubject: ExternalPlaybackSubject? = null
    private var launcher: ActivityResultLauncher<Intent>? = null
    private var returned: ExternalPlaybackReturn? = null

    /** A result that is already waiting is delivered before this returns. */
    fun restore(state: Bundle?) {
        val saved = state?.getBundle(STATE_KEY) ?: return
        val key = saved.getString(KEY_REGISTRY) ?: return
        val subject = subjectFrom(saved) ?: return
        pendingKey = key
        pendingSubject = subject
        registerFor(key)
    }

    fun save(state: Bundle) {
        val key = pendingKey ?: return
        val subject = pendingSubject ?: return
        state.putBundle(STATE_KEY, subject.toBundle().apply { putString(KEY_REGISTRY, key) })
    }

    fun launch(intent: Intent, subject: ExternalPlaybackSubject) {
        forget()
        val key = "external_playback_${UUID.randomUUID()}"
        pendingKey = key
        pendingSubject = subject
        try {
            registerFor(key).launch(intent)
        } catch (e: RuntimeException) {
            forget()
            throw e
        }
    }

    /** Drops the pending hand-off: something else was opened, or its answer has arrived. */
    fun forget() {
        launcher?.unregister()
        launcher = null
        pendingKey = null
        pendingSubject = null
        returned = null
    }

    fun takeReturn(): ExternalPlaybackReturn? = returned.also { returned = null }

    private fun registerFor(key: String): ActivityResultLauncher<Intent> {
        val registered = registry.register(key, ActivityResultContracts.StartActivityForResult()) { result ->
            if (key != pendingKey) return@register
            val subject = pendingSubject ?: return@register
            val report = parseExternalPlayerResult(result.resultCode, result.data)
            forget()
            if (report == null) return@register
            returned = externalReturnPosition(report)?.let { ExternalPlaybackReturn(subject, it) }
            onReport(subject, report)
        }
        // A waiting result is handled inside register(), which already ended this hand-off.
        if (key == pendingKey) launcher = registered else registered.unregister()
        return registered
    }

    private fun ExternalPlaybackSubject.toBundle() = Bundle().apply {
        putLong("contentId", contentId)
        putString("contentType", contentType.name)
        putLong("providerId", providerId)
        seriesId?.let { putLong("seriesId", it) }
        seasonNumber?.let { putInt("season", it) }
        episodeNumber?.let { putInt("episode", it) }
        putString("stremioKey", stremioContentKey)
    }

    private fun subjectFrom(bundle: Bundle): ExternalPlaybackSubject? {
        val type = ContentType.entries.firstOrNull { it.name == bundle.getString("contentType") } ?: return null
        return ExternalPlaybackSubject(
            contentId = bundle.getLong("contentId"),
            contentType = type,
            providerId = bundle.getLong("providerId"),
            seriesId = if (bundle.containsKey("seriesId")) bundle.getLong("seriesId") else null,
            seasonNumber = if (bundle.containsKey("season")) bundle.getInt("season") else null,
            episodeNumber = if (bundle.containsKey("episode")) bundle.getInt("episode") else null,
            stremioContentKey = bundle.getString("stremioKey")
        )
    }

    private companion object {
        const val STATE_KEY = "external_playback"
        const val KEY_REGISTRY = "registryKey"
    }
}
