package com.streamvault.domain.manager

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackupSectionsTest {
    @Test
    fun `failure round trips with count reason and keeps English text`() {
        val raw = BackupSections.failure(BackupSection.SPLIT_SCREEN_PRESETS, BackupFailureReason.UNRESOLVED, 3)

        val decoded = BackupSections.decodeFailure(raw)!!
        assertThat(decoded.section).isEqualTo(BackupSection.SPLIT_SCREEN_PRESETS)
        assertThat(decoded.reason).isEqualTo(BackupFailureReason.UNRESOLVED)
        assertThat(decoded.count).isEqualTo(3)
        assertThat(BackupSections.english(raw)).isEqualTo("Split Screen Presets: 3 unresolved")
    }

    @Test
    fun `restore failure keeps detail for diagnostics only`() {
        val raw = BackupSections.failure(BackupSection.PREFERENCES, BackupFailureReason.RESTORE_FAILED, "DataStore unavailable")

        assertThat(BackupSections.decodeFailure(raw)!!.detail).isEqualTo("DataStore unavailable")
        assertThat(BackupSections.english(raw)).isEqualTo("Preferences: DataStore unavailable")
    }

    @Test
    fun `bare section names decode and every section name is unique`() {
        assertThat(BackupSections.decodeFailure("Providers")!!.section).isEqualTo(BackupSection.PROVIDERS)
        assertThat(BackupSections.decodeFailure("something else")).isNull()
        assertThat(BackupSection.entries.map { it.english }.toSet()).hasSize(BackupSection.entries.size)
        assertThat(BackupSections.sectionOf(BACKUP_SECTION_STREMIO_ADDONS)).isEqualTo(BackupSection.STREMIO_ADDONS)
    }

    @Test
    fun `backup import issues are found through exception causes`() {
        val error = RuntimeException("wrap", BackupImportException(BackupImportIssue.CHECKSUM_MISMATCH))

        assertThat(error.findBackupImportIssue()).isEqualTo(BackupImportIssue.CHECKSUM_MISMATCH)
        assertThat(RuntimeException("x").findBackupImportIssue()).isNull()
    }
}
