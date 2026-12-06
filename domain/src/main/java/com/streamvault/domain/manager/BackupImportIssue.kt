package com.streamvault.domain.manager

/**
 * Typed reasons a backup could not be inspected or imported. [englishMessage] is diagnostic text only;
 * the UI maps the issue to a localized string.
 */
enum class BackupImportIssue(val englishMessage: String) {
    SOURCE_UNAVAILABLE("Backup source is unavailable."),
    CANNOT_OPEN("Failed to open input stream"),
    UNSUPPORTED_VERSION("Unsupported backup version"),
    NO_IMPORTABLE_DATA("Backup file does not contain any importable data"),
    CHECKSUM_MISMATCH("Backup file is corrupted (checksum mismatch)"),
    FAILED("Failed to read backup"),
}

/** Carries a [BackupImportIssue] through `Result.Error.exception`. */
class BackupImportException(
    val issue: BackupImportIssue,
    message: String = issue.englishMessage,
    cause: Throwable? = null,
) : Exception(message, cause)

fun Throwable?.findBackupImportIssue(): BackupImportIssue? =
    generateSequence(this) { it.cause }.filterIsInstance<BackupImportException>().firstOrNull()?.issue
