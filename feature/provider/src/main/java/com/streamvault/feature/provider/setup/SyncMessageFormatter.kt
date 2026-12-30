package com.streamvault.feature.provider.setup

import android.content.Context
import com.streamvault.domain.sync.SyncMessage
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.provider.R
import java.text.NumberFormat

/**
 * Maps the typed sync progress lines the setup flow receives from the sync pipeline to localized text.
 * Text without a known code (old text, warnings) falls back to its English diagnostic form.
 */
internal object SyncMessageFormatter {
    fun format(context: Context, raw: String): String {
        val message = SyncMessages.decode(raw) ?: return raw
        val res = progressRes(message.code) ?: return message.english
        val args = message.args.mapIndexed { index, value -> localizeArg(context, message, index, value) }
        return context.getString(res, *args.toTypedArray())
    }

    private fun localizeArg(context: Context, message: SyncMessage, index: Int, value: String): String {
        if (message.code == SyncMessageCode.PROGRESS_LOADING_LIVE_TV_COUNT) {
            return value.toLongOrNull()?.let(NumberFormat.getIntegerInstance()::format) ?: value
        }
        val sectionArg = when (message.code) {
            SyncMessageCode.PROGRESS_LOADING_CATEGORIES,
            SyncMessageCode.PROGRESS_DOWNLOADING_SECTION,
            SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY,
            SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT,
            SyncMessageCode.PROGRESS_RETRYING_SECTION,
            SyncMessageCode.PROGRESS_RESUMING_INDEX,
            SyncMessageCode.PROGRESS_QUEUEING_INDEX,
            SyncMessageCode.PROGRESS_PREPARING_SECTION,
            SyncMessageCode.PROGRESS_INDEXING_SECTION,
            SyncMessageCode.PROGRESS_INDEXING_CATEGORY -> index == 0
            else -> false
        }
        if (!sectionArg) return value
        return when (value) {
            SyncMessages.SECTION_LIVE -> context.getString(R.string.setup_sync_section_live)
            SyncMessages.SECTION_MOVIES -> context.getString(R.string.setup_sync_section_movies)
            SyncMessages.SECTION_SERIES -> context.getString(R.string.setup_sync_section_series)
            SyncMessages.SECTION_EPG -> context.getString(R.string.setup_sync_section_epg)
            else -> value
        }
    }

    private fun progressRes(code: SyncMessageCode): Int? = when (code) {
        SyncMessageCode.PROGRESS_STARTING -> R.string.setup_sync_starting
        SyncMessageCode.PROGRESS_CONNECTING_SERVER -> R.string.setup_sync_connecting_server
        SyncMessageCode.PROGRESS_CONNECTING_PORTAL -> R.string.setup_sync_connecting_portal
        SyncMessageCode.PROGRESS_LOADING_CATEGORIES -> R.string.setup_sync_loading_categories
        SyncMessageCode.PROGRESS_DOWNLOADING_SECTION -> R.string.setup_sync_downloading_section
        SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY -> R.string.setup_sync_downloading_by_category
        SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT -> R.string.setup_sync_downloading_by_category_count
        SyncMessageCode.PROGRESS_RETRYING_SECTION -> R.string.setup_sync_retrying_section
        SyncMessageCode.PROGRESS_RETRYING_FAILED_CATEGORIES -> R.string.setup_sync_retrying_failed_categories
        SyncMessageCode.PROGRESS_JELLYFIN_LOADING_MOVIES -> R.string.setup_sync_jellyfin_loading_movies
        SyncMessageCode.PROGRESS_JELLYFIN_LOADING_SERIES -> R.string.setup_sync_jellyfin_loading_series
        SyncMessageCode.PROGRESS_JELLYFIN_IMPORTING -> R.string.setup_sync_jellyfin_importing
        SyncMessageCode.PROGRESS_JELLYFIN_RETRY_MOVIES -> R.string.setup_sync_jellyfin_retry_movies
        SyncMessageCode.PROGRESS_JELLYFIN_RETRY_SERIES -> R.string.setup_sync_jellyfin_retry_series
        SyncMessageCode.PROGRESS_DOWNLOADING_PLAYLIST -> R.string.setup_sync_downloading_playlist
        SyncMessageCode.PROGRESS_PARSING_PLAYLIST -> R.string.setup_sync_parsing_playlist
        SyncMessageCode.PROGRESS_IMPORTED_ENTRIES -> R.string.setup_sync_imported_entries
        SyncMessageCode.PROGRESS_DOWNLOADING_EPG -> R.string.setup_sync_downloading_epg
        SyncMessageCode.PROGRESS_DOWNLOADING_PORTAL_EPG -> R.string.setup_sync_downloading_portal_epg
        SyncMessageCode.PROGRESS_GUIDE_DISABLED -> R.string.setup_sync_guide_disabled
        SyncMessageCode.PROGRESS_RESOLVING_PROVIDER_EPG_MAPPINGS -> R.string.setup_sync_resolving_provider_epg_mappings
        SyncMessageCode.PROGRESS_RESOLVING_EPG_MAPPINGS -> R.string.setup_sync_resolving_epg_mappings
        SyncMessageCode.PROGRESS_REFRESHING_EXTERNAL_EPG -> R.string.setup_sync_refreshing_external_epg
        SyncMessageCode.PROGRESS_RESUMING_INDEX -> R.string.setup_sync_resuming_index
        SyncMessageCode.PROGRESS_QUEUEING_INDEX -> R.string.setup_sync_queueing_index
        SyncMessageCode.PROGRESS_PREPARING_SECTION -> R.string.setup_sync_preparing_section
        SyncMessageCode.PROGRESS_LOADING_LIVE_CHANNELS -> R.string.setup_sync_loading_live_channels
        SyncMessageCode.PROGRESS_LOADING_LIVE_CHANNELS_COUNT -> R.string.setup_sync_loading_live_channels_count
        SyncMessageCode.PROGRESS_BULK_LIVE_SLOW -> R.string.setup_sync_bulk_live_slow
        SyncMessageCode.PROGRESS_RESTORING_BACKUP -> R.string.setup_sync_restoring_backup
        SyncMessageCode.PROGRESS_MARKING_INDEX_STALE -> R.string.setup_sync_marking_index_stale
        SyncMessageCode.PROGRESS_PREPARING_LIVE_INDEX -> R.string.setup_sync_preparing_live_index
        SyncMessageCode.PROGRESS_PREPARING_INDEX_REBUILD -> R.string.setup_sync_preparing_index_rebuild
        SyncMessageCode.PROGRESS_LOADING_CATEGORY -> R.string.setup_sync_loading_category
        SyncMessageCode.PROGRESS_INDEXING_SECTION -> R.string.setup_sync_indexing_section
        SyncMessageCode.PROGRESS_INDEXING_CATEGORY -> R.string.setup_sync_indexing_section_category
        SyncMessageCode.PROGRESS_LOADING_LIVE_TV -> R.string.setup_sync_loading_live_tv
        SyncMessageCode.PROGRESS_LOADING_LIVE_TV_COUNT -> R.string.setup_sync_loading_live_tv_count
        SyncMessageCode.PROGRESS_SAVING_LIVE_TV -> R.string.setup_sync_saving_live_tv
        SyncMessageCode.PROGRESS_LIVE_TV_READY -> R.string.setup_sync_live_tv_ready
        else -> null
    }
}
