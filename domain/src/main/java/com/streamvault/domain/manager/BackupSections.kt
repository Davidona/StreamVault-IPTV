package com.streamvault.domain.manager

/**
 * Section names reported in [BackupImportResult]. [english] is the diagnostic text the backup manager has
 * always emitted; the UI maps [BackupSection] to a localized name with [BackupSections.sectionOf].
 */
enum class BackupSection(val english: String) {
    PROVIDERS("Providers"),
    COMBINED_M3U_PROFILES("Combined M3U Profiles"),
    EPG_SOURCES("EPG Sources"),
    SAVED_LIBRARY("Saved Library"),
    PLAYBACK_HISTORY("Playback History"),
    STREMIO_ADDONS(BACKUP_SECTION_STREMIO_ADDONS),
    PROVIDER_EPG_ASSIGNMENTS("Provider EPG Assignments"),
    MANUAL_EPG_MAPPINGS("Manual EPG Mappings"),
    M3U_CLASSIFICATION("M3U Classification"),
    PROGRAM_REMINDERS("Program Reminders"),
    PREFERENCES("Preferences"),
    SPLIT_SCREEN_PRESETS("Split Screen Presets"),
    RECORDING_SCHEDULES("Recording Schedules"),
    RECORDING_STORAGE_SETTINGS("Recording Storage Settings"),
    SAVED_LIBRARY_HISTORY("Saved library/history"),
    PROVIDER_SCOPED_PREFERENCES("Provider-scoped preferences"),
    DATABASE("Room"),
}

/** Why a section failed to restore. */
enum class BackupFailureReason { UNRESOLVED, FAILED_COUNT, RESTORE_FAILED, NOT_COMPLETED }

/** A decoded failed-section entry. [count] applies to UNRESOLVED and FAILED_COUNT; [detail] is English diagnostics. */
data class BackupFailure(
    val section: BackupSection,
    val reason: BackupFailureReason?,
    val count: Int = 0,
    val detail: String? = null,
)

object BackupSections {
    private val TOKEN = Regex("^\\[bk:([A-Z0-9_]+)\\|([A-Z_]*)\\|([^\\]]*)]\\s?(.*)$", RegexOption.DOT_MATCHES_ALL)

    /** The section whose English name is exactly [name], or null for foreign text. */
    fun sectionOf(name: String): BackupSection? = BackupSection.entries.firstOrNull { it.english == name }

    /**
     * Encodes a failed section as `[bk:SECTION|REASON|arg] English`. For UNRESOLVED and FAILED_COUNT [arg]
     * is the count; for RESTORE_FAILED it is the English detail (never shown in the UI).
     */
    fun failure(section: BackupSection, reason: BackupFailureReason, arg: Any? = null): String {
        val clean = arg?.toString().orEmpty().replace(']', ')').replace('\n', ' ').replace('\r', ' ')
        val english = when (reason) {
            BackupFailureReason.UNRESOLVED -> "${section.english}: $clean unresolved"
            BackupFailureReason.FAILED_COUNT -> "${section.english}: $clean failed"
            BackupFailureReason.RESTORE_FAILED -> "${section.english}: ${clean.ifBlank { "restore failed" }}"
            BackupFailureReason.NOT_COMPLETED -> "${section.english}: update did not complete"
        }
        return "[bk:${section.name}|${reason.name}|$clean] $english"
    }

    /** Decodes a failed-section entry: a typed token, or a bare section name (no reason). Null for anything else. */
    fun decodeFailure(raw: String): BackupFailure? {
        val match = TOKEN.matchEntire(raw)
        if (match != null) {
            val section = BackupSection.entries.firstOrNull { it.name == match.groupValues[1] } ?: return null
            val reason = BackupFailureReason.entries.firstOrNull { it.name == match.groupValues[2] }
            val arg = match.groupValues[3]
            return BackupFailure(
                section = section,
                reason = reason,
                count = if (reason == BackupFailureReason.UNRESOLVED || reason == BackupFailureReason.FAILED_COUNT) {
                    arg.toIntOrNull() ?: 0
                } else 0,
                detail = arg.takeIf { reason == BackupFailureReason.RESTORE_FAILED && it.isNotBlank() },
            )
        }
        return sectionOf(raw)?.let { BackupFailure(it, null) }
    }

    /** English diagnostic text of a failed-section entry. */
    fun english(raw: String): String = TOKEN.matchEntire(raw)?.groupValues?.get(4) ?: raw
}
