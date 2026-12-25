package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import java.io.FileNotFoundException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.fail
import org.junit.Test

class RecordingSmbPlaybackProviderTest {

    @Test
    fun `lookupRecordingWithTimeout returns value before deadline`() = runTest {
        val value = lookupRecordingWithTimeout(timeoutMs = 3_000L) { "run-1" }
        assertThat(value).isEqualTo("run-1")
    }

    @Test
    fun `lookupRecordingWithTimeout throws not found when lookup returns null`() = runTest {
        try {
            lookupRecordingWithTimeout<String>(timeoutMs = 3_000L) { null }
            fail("Expected FileNotFoundException")
        } catch (error: FileNotFoundException) {
            assertThat(error.message).isEqualTo("Recording not found.")
        }
    }

    @Test
    fun `lookupRecordingWithTimeout throws timeout exception when lookup stalls`() = runTest {
        try {
            lookupRecordingWithTimeout<String>(timeoutMs = 50L) {
                delay(5_000L)
                "late"
            }
            fail("Expected FileNotFoundException")
        } catch (error: FileNotFoundException) {
            assertThat(error.message).isEqualTo("Recording lookup timed out.")
        }
    }
}
