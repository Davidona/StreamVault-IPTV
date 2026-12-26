package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CountPluralStringsTest {

    private fun channels(count: Int): String = RuntimeEnvironment.getApplication().resources
        .getQuantityString(com.streamvault.feature.catalog.R.plurals.dashboard_channels_format, count, count)

    @Test
    fun `english has a singular`() {
        assertThat(channels(1)).isEqualTo("1 channel")
        assertThat(channels(2)).isEqualTo("2 channels")
    }

    @Test
    @Config(qualifiers = "ru")
    fun `russian follows the last digit`() {
        assertThat(channels(1)).isEqualTo("1 канал")
        assertThat(channels(2)).isEqualTo("2 канала")
        assertThat(channels(5)).isEqualTo("5 каналов")
        assertThat(channels(21)).isEqualTo("21 канал")
    }
}
