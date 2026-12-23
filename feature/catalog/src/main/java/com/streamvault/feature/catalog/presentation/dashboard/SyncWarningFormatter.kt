package com.streamvault.feature.catalog.presentation.dashboard

import android.content.Context
import android.util.Log
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.sync.SyncMessage
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.catalog.R

/**
 * Renders sync warnings and errors for the Dashboard from their typed [SyncMessageCode], never from the
 * English diagnostic text. Unknown codes and untokenized text become a general translated message.
 */
internal object SyncWarningFormatter {

    private class Spec(
        @StringRes val string: Int? = null,
        @PluralsRes val plural: Int? = null,
        /** Argument positions that carry a section token (LIVE/MOVIES/SERIES/EPG or movie/series). */
        val sectionArgs: Set<Int> = emptySet(),
        /** Argument position that drives the plural quantity (and is passed as a number). */
        val countArg: Int? = null,
    )

    private val specs: Map<SyncMessageCode, Spec> = mapOf(
        SyncMessageCode.WARN_SERVER_RETRY_LATER to Spec(R.string.sync_msg_server_retry_later),
        SyncMessageCode.WARN_M3U_EPG_URL_TOO_LONG to Spec(R.string.sync_msg_m3u_epg_url_too_long),
        SyncMessageCode.WARN_M3U_EPG_URL_UNSUPPORTED to Spec(R.string.sync_msg_m3u_epg_url_unsupported),
        SyncMessageCode.WARN_M3U_INSECURE_STREAMS to Spec(plural = R.plurals.sync_msg_m3u_insecure_streams, countArg = 0),
        SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES to Spec(plural = R.plurals.sync_msg_m3u_skipped_series_episodes, countArg = 0),
        SyncMessageCode.WARN_M3U_CLASSIFICATION_FAILED to Spec(R.string.sync_msg_m3u_classification_failed),
        SyncMessageCode.WARN_M3U_EPG_SOURCE_REMOVE_FAILED to Spec(R.string.sync_msg_m3u_epg_source_remove_failed),
        SyncMessageCode.WARN_M3U_EPG_SOURCE_ADD_FAILED to Spec(R.string.sync_msg_m3u_epg_source_add_failed),
        SyncMessageCode.WARN_M3U_EPG_SOURCE_ASSIGN_FAILED to Spec(R.string.sync_msg_m3u_epg_source_assign_failed),
        SyncMessageCode.WARN_M3U_EPG_SOURCE_CONFIGURE_FAILED to Spec(R.string.sync_msg_m3u_epg_source_configure_failed),
        SyncMessageCode.WARN_EPG_URL_INVALID to Spec(R.string.sync_msg_epg_url_invalid),
        SyncMessageCode.WARN_EPG_ZERO_PROGRAMS to Spec(R.string.sync_msg_epg_zero_programs),
        SyncMessageCode.WARN_EPG_XMLTV_FAILED to Spec(R.string.sync_msg_epg_xmltv_failed),
        SyncMessageCode.WARN_EPG_SYNC_FAILED to Spec(R.string.sync_msg_epg_sync_failed),
        SyncMessageCode.WARN_EPG_NO_MATCHING_IDS to Spec(R.string.sync_msg_epg_no_matching_ids),
        SyncMessageCode.WARN_PORTAL_XMLTV_INVALID to Spec(R.string.sync_msg_portal_xmltv_invalid),
        SyncMessageCode.WARN_PORTAL_XMLTV_ZERO to Spec(R.string.sync_msg_portal_xmltv_zero),
        SyncMessageCode.WARN_PORTAL_XMLTV_FAILED to Spec(R.string.sync_msg_portal_xmltv_failed),
        SyncMessageCode.WARN_STALKER_GUIDE_NO_CHANNEL_IDS to Spec(R.string.sync_msg_stalker_guide_no_channel_ids),
        SyncMessageCode.WARN_STALKER_GUIDE_RATE_LIMITED to Spec(R.string.sync_msg_stalker_guide_rate_limited),
        SyncMessageCode.WARN_STALKER_GUIDE_ZERO to Spec(R.string.sync_msg_stalker_guide_zero),
        SyncMessageCode.WARN_STALKER_GUIDE_PARTIAL to Spec(R.string.sync_msg_stalker_guide_partial),
        SyncMessageCode.WARN_STALKER_GUIDE_WINDOWED to Spec(plural = R.plurals.sync_msg_stalker_guide_windowed, countArg = 0),
        SyncMessageCode.WARN_STALKER_GUIDE_INCOMPLETE to Spec(R.string.sync_msg_stalker_guide_incomplete),
        SyncMessageCode.WARN_EXTERNAL_EPG_REFRESH_FAILED to Spec(R.string.sync_msg_external_epg_refresh_failed),
        SyncMessageCode.WARN_EXTERNAL_EPG_RESOLUTION_FAILED to Spec(R.string.sync_msg_external_epg_resolution_failed),
        SyncMessageCode.WARN_INDEX_REBUILD_NOT_QUEUED to Spec(R.string.sync_msg_index_rebuild_not_queued, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_INDEXING_FAILED to Spec(R.string.sync_msg_indexing_failed, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_INDEXING_PARTIAL to Spec(R.string.sync_msg_indexing_partial, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_LIVE_CATEGORIES_RECOVERED_BULK to Spec(R.string.sync_msg_live_categories_recovered_bulk),
        SyncMessageCode.WARN_LIVE_BULK_RECOVERED_PER_CATEGORY to Spec(R.string.sync_msg_live_bulk_recovered_per_category),
        SyncMessageCode.WARN_LIVE_CATEGORY_BULK_UNAVAILABLE to Spec(R.string.sync_msg_live_category_bulk_unavailable),
        SyncMessageCode.WARN_LIVE_SEQUENTIAL_MODE to Spec(R.string.sync_msg_live_sequential_mode),
        SyncMessageCode.WARN_SECTION_RECOVERY_ABORTED to Spec(R.string.sync_msg_section_recovery_aborted, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_FULL_CATALOG_TOO_LARGE to Spec(R.string.sync_msg_full_catalog_too_large, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_FULL_CATALOG_FAILED to Spec(R.string.sync_msg_full_catalog_failed, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_CATEGORY_TOO_LARGE to Spec(R.string.sync_msg_category_too_large, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_CATEGORY_FAILED to Spec(R.string.sync_msg_category_failed, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_CATEGORY_TRUNCATED to Spec(R.string.sync_msg_category_truncated, sectionArgs = setOf(0)),
        SyncMessageCode.WARN_LIVE_NONE_VOD_ONLY to Spec(R.string.sync_msg_live_none_vod_only),
        SyncMessageCode.WARN_LIVE_EMPTY_KEEPING to Spec(R.string.sync_msg_live_empty_keeping),
        SyncMessageCode.WARN_LIVE_UNFETCHED_VOD_ONLY to Spec(R.string.sync_msg_live_unfetched_vod_only),
        SyncMessageCode.WARN_LIVE_DEGRADED_KEEPING to Spec(R.string.sync_msg_live_degraded_keeping),
        SyncMessageCode.WARN_SECTION_CATEGORIES_RETRY_LATER to Spec(
            R.string.sync_msg_section_categories_retry_later, sectionArgs = setOf(0, 1)
        ),
        SyncMessageCode.WARN_SECTION_CATEGORIES_REJECTED to Spec(R.string.sync_msg_section_categories_rejected, sectionArgs = setOf(0)),
    )

    /** Every code this formatter renders from a resource. */
    val mappedCodes: Set<SyncMessageCode> get() = specs.keys

    /** Localized text for one warning; text without a known code becomes a general message. */
    fun format(context: Context, raw: String): String =
        localized(context, raw) ?: fallback(context, raw, R.string.sync_msg_sync_warning)

    /** Text for a failed sync. */
    fun formatError(context: Context, raw: String): String =
        localized(context, raw) ?: fallback(context, raw, R.string.sync_msg_sync_failed)

    /**
     * Dashboard lines for a provider's sync state: degradations of a partial sync, the failure of an
     * errored sync, and the informational notices of a sync that completed in full.
     */
    fun formatState(context: Context, state: SyncState?): List<String> = when (state) {
        is SyncState.Partial -> state.warnings.map { format(context, it) }.distinct()
        is SyncState.Success -> state.notices.map { format(context, it) }.distinct()
        is SyncState.Error -> listOf(formatError(context, state.message))
        else -> emptyList()
    }

    private fun localized(context: Context, raw: String): String? {
        val message = SyncMessages.decode(raw) ?: return null
        val spec = specs[message.code] ?: return null
        return render(context, message, spec)
    }

    /** The English diagnostic text goes to the log only, with addresses removed. */
    private fun fallback(context: Context, raw: String, @StringRes general: Int): String {
        runCatching { Log.w("SyncWarningFormatter", "Sync message: " + raw.replace(ADDRESS, "<address>")) }
        return context.getString(general)
    }

    private fun render(context: Context, message: SyncMessage, spec: Spec): String? {
        val args = message.args.mapIndexed { index, value ->
            if (index in spec.sectionArgs) sectionLabel(context, value) else value
        }
        if (spec.plural != null) {
            val index = spec.countArg ?: return null
            val count = args.getOrNull(index)?.toIntOrNull() ?: return null
            val rest = args.toMutableList<Any>().also { it[index] = count }
            return context.resources.getQuantityString(spec.plural, count, *rest.toTypedArray())
        }
        val res = spec.string ?: return null
        return if (args.isEmpty()) context.getString(res) else context.getString(res, *args.toTypedArray())
    }

    private fun sectionLabel(context: Context, value: String): String = when (value.lowercase()) {
        "live", "live tv" -> context.getString(R.string.sync_msg_section_live)
        "movies", "movie" -> context.getString(R.string.sync_msg_section_movies)
        "series" -> context.getString(R.string.sync_msg_section_series)
        "epg" -> context.getString(R.string.sync_msg_section_epg)
        else -> value
    }

    private val ADDRESS = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S+")
}
