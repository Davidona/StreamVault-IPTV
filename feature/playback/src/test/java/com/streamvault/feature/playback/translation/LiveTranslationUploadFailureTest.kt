package com.streamvault.feature.playback.translation

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Test

class LiveTranslationUploadFailureTest {
    @Test
    fun `failures are skipped until too many happen in a row`() = runTest {
        val budget = UploadFailureBudget()
        repeat(3) { budget.attempt { throw IOException("timeout") } }
        budget.attempt { }
        repeat(3) { budget.attempt { throw IOException("timeout") } }

        val last = runCatching { budget.attempt { throw IOException("still down") } }

        assertThat(last.exceptionOrNull()).hasMessageThat().isEqualTo("still down")
    }
}
