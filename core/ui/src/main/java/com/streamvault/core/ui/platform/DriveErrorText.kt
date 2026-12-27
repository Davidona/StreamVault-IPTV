package com.streamvault.core.ui.platform

import android.content.Context
import androidx.annotation.StringRes
import com.streamvault.core.ui.R

// The codes are DriveSyncError in the domain module, which this module cannot see.
@StringRes
fun driveErrorTextRes(code: String): Int? = when (code) {
    "drive_play_services_unavailable" -> R.string.drive_error_play_services
    "drive_not_signed_in" -> R.string.drive_error_not_signed_in
    "drive_no_remote_backup" -> R.string.drive_error_no_backup
    "drive_network" -> R.string.drive_error_network
    "drive_auth_failed" -> R.string.drive_error_auth
    "drive_export_failed" -> R.string.drive_error_export
    "drive_import_failed" -> R.string.drive_error_import
    "drive_payload_too_large" -> R.string.drive_error_too_large
    "drive_storage_full" -> R.string.drive_error_storage_full
    else -> null
}

/** Text for a Drive error; anything that is not a known code is returned unchanged. */
fun Context.driveErrorText(code: String): String = driveErrorTextRes(code)?.let(::getString) ?: code
