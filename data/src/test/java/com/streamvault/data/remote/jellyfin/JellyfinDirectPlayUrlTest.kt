package com.streamvault.data.remote.jellyfin

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class JellyfinDirectPlayUrlTest {

    @Test
    fun `stream url gains static and media source id`() {
        val url = toJellyfinDirectPlayUrl("https://media.test/Videos/abc123/stream")

        assertThat(url).isEqualTo("https://media.test/Videos/abc123/stream?static=true&MediaSourceId=abc123")
    }

    @Test
    fun `already direct play url is unchanged`() {
        val direct = "https://media.test/Videos/abc123/stream?static=true&MediaSourceId=abc123"

        assertThat(toJellyfinDirectPlayUrl(direct)).isEqualTo(direct)
    }

    @Test
    fun `server path prefix is preserved`() {
        val url = toJellyfinDirectPlayUrl("https://media.test/jellyfin/Videos/abc123/stream")

        assertThat(url).isEqualTo("https://media.test/jellyfin/Videos/abc123/stream?static=true&MediaSourceId=abc123")
    }

    @Test
    fun `non stream url is returned untouched`() {
        assertThat(toJellyfinDirectPlayUrl("https://media.test/Items/abc123/Images/Primary"))
            .isEqualTo("https://media.test/Items/abc123/Images/Primary")
        assertThat(toJellyfinDirectPlayUrl("not a url")).isEqualTo("not a url")
    }
}
