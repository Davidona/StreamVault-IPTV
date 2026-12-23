package com.streamvault.feature.catalog.presentation.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DetailTrailerTest {

    @Test
    fun `a bare id becomes a youtube watch link`() {
        assertThat(resolveTrailerUrl(" dQw4w9WgXcQ ")).isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
    }

    @Test
    fun `other youtube hosts get https`() {
        assertThat(resolveTrailerUrl("m.youtube.com/watch?v=abc")).isEqualTo("https://m.youtube.com/watch?v=abc")
        assertThat(resolveTrailerUrl("www.youtube-nocookie.com/embed/abc"))
            .isEqualTo("https://www.youtube-nocookie.com/embed/abc")
    }

    @Test
    fun `values that cannot be an id give no link`() {
        assertThat(resolveTrailerUrl("0")).isNull()
        assertThat(resolveTrailerUrl("not available")).isNull()
        assertThat(resolveTrailerUrl("example.com/trailer")).isNull()
    }

    @Test
    fun `links without a scheme get https`() {
        assertThat(resolveTrailerUrl("youtu.be/abc")).isEqualTo("https://youtu.be/abc")
        assertThat(resolveTrailerUrl("www.youtube.com/watch?v=abc")).isEqualTo("https://www.youtube.com/watch?v=abc")
        assertThat(resolveTrailerUrl("youtube.com/watch?v=abc")).isEqualTo("https://youtube.com/watch?v=abc")
    }

    @Test
    fun `full links are kept`() {
        assertThat(resolveTrailerUrl("http://example.com/t.mp4")).isEqualTo("http://example.com/t.mp4")
        assertThat(resolveTrailerUrl("HTTPS://youtu.be/abc")).isEqualTo("HTTPS://youtu.be/abc")
    }

    @Test
    fun `blank or missing values give no link`() {
        assertThat(resolveTrailerUrl(null)).isNull()
        assertThat(resolveTrailerUrl("   ")).isNull()
    }
}
