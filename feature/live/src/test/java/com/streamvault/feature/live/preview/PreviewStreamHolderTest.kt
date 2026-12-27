package com.streamvault.feature.live.preview

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import org.junit.Test

class PreviewStreamHolderTest {

    private val stopped = mutableListOf<String>()
    private val holder = PreviewStreamHolder { stopped += it.url.substringAfterLast('/') }

    @Test
    fun `moving on stops the previous stream and the ones that came too late`() {
        holder.accept(stream("a"))
        holder.discard(stream("b"))
        assertThat(stopped).isEmpty()

        holder.accept(stream("c"))
        assertThat(stopped).containsExactly("a", "b")

        holder.release()
        assertThat(stopped).containsExactly("a", "b", "c")
    }

    @Test
    fun `a stream at the same address or handed to the player is left running`() {
        holder.accept(stream("a"))
        holder.accept(stream("a"))
        holder.handOff()
        holder.release()

        assertThat(stopped).isEmpty()
    }

    private fun stream(name: String) = StreamInfo(url = "http://127.0.0.1:4000/$name")
}
