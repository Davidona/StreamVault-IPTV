package com.streamvault.app.tvinput

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import kotlinx.coroutines.runBlocking
import org.junit.Test

class TvPreparedStreamTest {

    private val stopped = mutableListOf<String>()
    private val preparedStream = TvPreparedStream(
        resolve = { Result.success(it.copy(url = it.url.replace("plugin://", "http://local/"))) },
        stop = { stopped += it.url }
    )

    @Test
    fun `plays the prepared stream and stops it on release`(): Unit = runBlocking {
        val first = preparedStream.prepare(StreamInfo(url = "plugin://one")) { true }
        preparedStream.prepare(StreamInfo(url = "plugin://one")) { true }

        assertThat(first?.url).isEqualTo("http://local/one")
        assertThat(stopped).isEmpty()

        preparedStream.release()

        assertThat(stopped).containsExactly("http://local/one", "http://local/one")
    }

    @Test
    fun `stops a replaced stream and one that arrives too late`(): Unit = runBlocking {
        preparedStream.prepare(StreamInfo(url = "plugin://one")) { true }
        preparedStream.prepare(StreamInfo(url = "plugin://two")) { true }

        assertThat(preparedStream.prepare(StreamInfo(url = "plugin://late")) { false }).isNull()
        assertThat(stopped).containsExactly("http://local/one", "http://local/late").inOrder()
    }

    @Test
    fun `a late preparation of the playing address is released with it`(): Unit = runBlocking {
        preparedStream.prepare(StreamInfo(url = "plugin://one")) { true }
        preparedStream.prepare(StreamInfo(url = "plugin://one")) { false }

        preparedStream.release()

        assertThat(stopped).containsExactly("http://local/one", "http://local/one")
    }
}
