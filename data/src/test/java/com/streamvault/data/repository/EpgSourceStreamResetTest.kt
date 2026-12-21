package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.junit.Test

class EpgSourceStreamResetTest {
    @Test
    fun isStreamReset_detectsDirectAndWrappedResets() {
        val reset = StreamResetException(ErrorCode.CANCEL)

        assertThat(EpgSourceRepositoryImpl.isStreamReset(reset)).isTrue()
        assertThat(EpgSourceRepositoryImpl.isStreamReset(IllegalStateException("wrapped", reset))).isTrue()
        assertThat(EpgSourceRepositoryImpl.isStreamReset(java.io.IOException("other"))).isFalse()
        assertThat(EpgSourceRepositoryImpl.isStreamReset(null)).isFalse()
    }
}
