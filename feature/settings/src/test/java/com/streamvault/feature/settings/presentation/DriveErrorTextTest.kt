package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.platform.driveErrorTextRes
import com.streamvault.domain.manager.DriveSyncError
import org.junit.Test

class DriveErrorTextTest {
    @Test
    fun `every drive error code has its own text`() {
        val codes = listOf(
            DriveSyncError.PLAY_SERVICES_UNAVAILABLE, DriveSyncError.NOT_SIGNED_IN, DriveSyncError.NO_REMOTE_BACKUP,
            DriveSyncError.NETWORK, DriveSyncError.AUTH_FAILED, DriveSyncError.EXPORT_FAILED,
            DriveSyncError.IMPORT_FAILED, DriveSyncError.PAYLOAD_TOO_LARGE, DriveSyncError.STORAGE_FULL,
        )
        val texts = codes.map { driveErrorTextRes(it) }

        assertThat(texts).doesNotContain(null)
        assertThat(texts.toSet()).hasSize(codes.size)
    }
}
