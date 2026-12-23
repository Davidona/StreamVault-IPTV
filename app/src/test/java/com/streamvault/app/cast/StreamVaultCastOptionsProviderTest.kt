package com.streamvault.app.cast

import com.google.common.truth.Truth.assertThat
import java.lang.reflect.Modifier
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class StreamVaultCastOptionsProviderTest {

    @Test
    fun `the expanded controller is an activity that can be created`() {
        val context = RuntimeEnvironment.getApplication()

        val mediaOptions = StreamVaultCastOptionsProvider().getCastOptions(context).castMediaOptions!!

        val name = mediaOptions.expandedControllerActivityClassName!!
        assertThat(Modifier.isAbstract(Class.forName(name).modifiers)).isFalse()
        assertThat(mediaOptions.notificationOptions!!.targetActivityClassName).isEqualTo(name)
    }
}
