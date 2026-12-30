package com.streamvault.core.ui.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import com.streamvault.core.ui.R

/**
 * Opens a system file or folder picker. Some TV boxes have none and `launch` throws; the viewer then
 * gets a message instead of a crash.
 */
fun <I> ActivityResultLauncher<I>.launchPicker(context: Context, input: I) {
    openPickerOrElse({ launch(input) }) {
        Toast.makeText(context, R.string.file_picker_unavailable, Toast.LENGTH_LONG).show()
    }
}

internal inline fun openPickerOrElse(open: () -> Unit, onMissing: () -> Unit) {
    try {
        open()
    } catch (_: ActivityNotFoundException) {
        onMissing()
    }
}
