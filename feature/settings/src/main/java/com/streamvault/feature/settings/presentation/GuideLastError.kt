package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.domain.settings.SettingsXtreamIndexJob
import com.streamvault.domain.sync.SyncMessage
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.settings.R

private val GUIDE_PROBLEM_STATES = setOf("FAILED", "FAILED_RETRYABLE", "FAILED_PERMANENT", "PARTIAL", "TRUNCATED")
internal const val MAX_GUIDE_LAST_ERROR_CHARS = 400

// A job stores several warnings joined by "; ".
private val WARNING_SEPARATOR = Regex("; (?=\\[sm:)")

/**
 * Last guide failure reason per provider, taken from the EPG job. A running or successful job
 * hides it, because the data layer clears or replaces the reason when a new attempt starts.
 */
internal fun guideLastErrorsByProvider(
    jobs: List<SettingsXtreamIndexJob>,
    providerIds: Set<Long>
): Map<Long, String> = jobs
    .asSequence()
    .filter { it.providerId in providerIds && it.section.equals("EPG", ignoreCase = true) }
    .filter { it.state.uppercase() in GUIDE_PROBLEM_STATES }
    .mapNotNull { job ->
        val reason = job.lastError?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        job.providerId to reason
    }
    .toMap()

/** The stored reason in the app's language; text without a known code becomes a general message. */
internal fun formatGuideLastError(context: Context, raw: String): String = raw
    .split(WARNING_SEPARATOR)
    .map { part ->
        SyncMessages.decode(part)?.let { formatGuideWarning(context, it) }
            ?: context.getString(R.string.settings_guide_error_epg_sync_failed)
    }
    .distinct()
    .joinToString(" ")
    .take(MAX_GUIDE_LAST_ERROR_CHARS)

private fun formatGuideWarning(context: Context, message: SyncMessage): String? {
    val args = message.args
    if (message.code == SyncMessageCode.WARN_STALKER_GUIDE_WINDOWED) {
        val count = args.firstOrNull()?.toIntOrNull() ?: return null
        return context.resources.getQuantityString(R.plurals.settings_guide_error_stalker_guide_windowed, count, count)
    }
    val res = when (message.code) {
        SyncMessageCode.WARN_SERVER_RETRY_LATER -> R.string.settings_sync_server_retry_later
        SyncMessageCode.WARN_EPG_URL_INVALID -> R.string.settings_guide_error_epg_url_invalid
        SyncMessageCode.WARN_EPG_ZERO_PROGRAMS -> R.string.settings_guide_error_epg_zero_programs
        SyncMessageCode.WARN_EPG_XMLTV_FAILED -> R.string.settings_guide_error_epg_xmltv_failed
        SyncMessageCode.WARN_EPG_NO_MATCHING_IDS -> R.string.settings_guide_error_epg_no_matching_ids
        SyncMessageCode.WARN_PORTAL_XMLTV_INVALID -> R.string.settings_guide_error_portal_xmltv_invalid
        SyncMessageCode.WARN_PORTAL_XMLTV_ZERO -> R.string.settings_guide_error_portal_xmltv_zero
        SyncMessageCode.WARN_PORTAL_XMLTV_FAILED -> R.string.settings_guide_error_portal_xmltv_failed
        SyncMessageCode.WARN_STALKER_GUIDE_NO_CHANNEL_IDS -> R.string.settings_guide_error_stalker_guide_no_channel_ids
        SyncMessageCode.WARN_STALKER_GUIDE_RATE_LIMITED -> R.string.settings_guide_error_stalker_guide_rate_limited
        SyncMessageCode.WARN_STALKER_GUIDE_ZERO -> R.string.settings_guide_error_stalker_guide_zero
        SyncMessageCode.WARN_STALKER_GUIDE_PARTIAL -> R.string.settings_guide_error_stalker_guide_partial
        SyncMessageCode.WARN_STALKER_GUIDE_INCOMPLETE -> R.string.settings_guide_error_stalker_guide_incomplete
        SyncMessageCode.WARN_EXTERNAL_EPG_REFRESH_FAILED -> R.string.settings_guide_error_external_epg_refresh_failed
        SyncMessageCode.WARN_EXTERNAL_EPG_RESOLUTION_FAILED -> R.string.settings_guide_error_external_epg_resolution_failed
        else -> return null
    }
    return if (args.isEmpty()) context.getString(res) else context.getString(res, *args.toTypedArray())
}
