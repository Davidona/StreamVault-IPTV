package com.streamvault.core.ui.platform

import android.content.ActivityNotFoundException
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilePickerLaunchTest {
    @Test
    fun `a device without a picker reports it instead of crashing`() {
        var missing = 0

        openPickerOrElse({ throw ActivityNotFoundException("no picker") }) { missing++ }
        openPickerOrElse({ }) { missing++ }

        assertThat(missing).isEqualTo(1)
    }
}
