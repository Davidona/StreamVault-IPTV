package com.streamvault.testing

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/**
 * Leaves touch mode before each test. A TV image starts outside it, a phone or plain Android image starts in it, and
 * there buttons and cards refuse focus, so every remote-focus test fails for no fault of the app. Test runner listener
 * of the modules that compile this folder into their device tests.
 */
class RemoteModeListener : RunListener() {
    override fun testStarted(description: Description) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }
}
