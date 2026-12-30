package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.domain.model.Result
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.settings.SettingsSyncSection
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.settings.R

enum class SettingsSyncWarningKind {
    INCOMPLETE,
    FAILED,

    /** Informational note from a refresh that finished in full. Never offers a retry. */
    NOTICE,
}

/**
 * A provider sync warning shown in Settings. It carries the section and the kind, so the UI decides
 * which retry actions to offer from the typed section instead of matching localized text.
 */
data class SettingsSyncWarning(
    val section: SettingsSyncSection,
    val kind: SettingsSyncWarningKind,
    /** Encoded sync message for a [SettingsSyncWarningKind.NOTICE]; null for other kinds. */
    val notice: String? = null,
) {
    val isNotice: Boolean get() = kind == SettingsSyncWarningKind.NOTICE

    fun format(context: Context): String {
        if (kind == SettingsSyncWarningKind.NOTICE) {
            SettingsSyncNotices.format(context, notice)?.let { return it }
        }
        val label = context.getString(
            when (section) {
                SettingsSyncSection.LIVE -> R.string.settings_sync_option_tv
                SettingsSyncSection.MOVIES -> R.string.settings_sync_option_movies
                SettingsSyncSection.SERIES -> R.string.settings_sync_option_series
                SettingsSyncSection.EPG -> R.string.settings_sync_option_epg
            }
        )
        val message = context.getString(
            when (kind) {
                SettingsSyncWarningKind.INCOMPLETE,
                SettingsSyncWarningKind.NOTICE -> R.string.settings_sync_incomplete
                SettingsSyncWarningKind.FAILED -> R.string.settings_auto_sync_status_failed
            }
        )
        return context.getString(R.string.settings_sync_index_progress, label, message)
    }
}

/**
 * Renders the informational M3U sync notices from their typed code. Only the codes listed in
 * [formats] are notices; any other warning keeps the generic "refresh is incomplete" treatment.
 */
internal object SettingsSyncNotices {
    private val formats: Map<SyncMessageCode, Int> = mapOf(
        SyncMessageCode.WARN_M3U_INSECURE_STREAMS to R.plurals.settings_sync_notice_m3u_insecure_streams,
        SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES to R.plurals.settings_sync_notice_m3u_skipped_series_episodes,
    )

    val noticeCodes: Set<SyncMessageCode> get() = formats.keys

    fun isNotice(raw: String): Boolean = SyncMessages.isNotice(raw) && SyncMessages.decode(raw)?.code in formats

    /** True when the saved password can no longer be opened, so every section fails the same way. */
    fun needsCredentials(error: Result.Error): Boolean =
        (error.exception as? ProviderSetupFailure)?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE

    /**
     * Text for a failed refresh: an unreadable password and a server-requested pause are named,
     * anything else is "incomplete".
     */
    fun failureText(context: Context, error: Result.Error): String {
        if (needsCredentials(error)) return context.getString(R.string.settings_sync_credentials_unreadable)
        val message = SyncMessages.decode(error.message)
        val minutes = message?.args?.getOrNull(0)
        return if (message?.code == SyncMessageCode.WARN_SERVER_RETRY_LATER && minutes != null) {
            context.getString(R.string.settings_sync_server_retry_later, minutes)
        } else {
            context.getString(R.string.settings_sync_incomplete)
        }
    }

    /** Localized notice text, or null when [raw] is not a recognised notice. */
    fun format(context: Context, raw: String?): String? {
        val message = SyncMessages.decode(raw) ?: return null
        val plural = formats[message.code] ?: return null
        val count = message.args.getOrNull(0)?.toIntOrNull() ?: return null
        return context.resources.getQuantityString(plural, count, count)
    }

    /**
     * Warnings for one section receipt. A partial receipt is always [SettingsSyncWarningKind.INCOMPLETE].
     * A complete receipt yields one NOTICE per recognised notice and a single INCOMPLETE for anything
     * that is not a notice. A notice without a text here is not shown.
     */
    fun warningsFor(section: SettingsSyncSection, partial: Boolean, receiptWarnings: List<String>): List<SettingsSyncWarning> {
        if (partial) return listOf(SettingsSyncWarning(section, SettingsSyncWarningKind.INCOMPLETE))
        if (receiptWarnings.isEmpty()) return emptyList()
        val notices = receiptWarnings.filter(::isNotice)
            .map { SettingsSyncWarning(section, SettingsSyncWarningKind.NOTICE, it) }
        val hasOther = receiptWarnings.any { !SyncMessages.isNotice(it) }
        return (if (hasOther) listOf(SettingsSyncWarning(section, SettingsSyncWarningKind.INCOMPLETE)) else emptyList()) + notices
    }
}
