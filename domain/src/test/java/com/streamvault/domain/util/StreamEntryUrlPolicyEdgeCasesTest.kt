package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamEntryUrlPolicyEdgeCasesTest {

    @Test
    fun `value without a scheme is only trimmed`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("  just some text  ")).isEqualTo("just some text")
    }

    @Test
    fun `surrounding whitespace is trimmed before encoding`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("  http://host/a b  "))
            .isEqualTo("http://host/a%20b")
    }

    @Test
    fun `authority only url is returned unchanged`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host")).isEqualTo("http://host")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host:8080")).isEqualTo("http://host:8080")
    }

    @Test
    fun `userinfo and port in the authority are never touched`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://user:pw@host:8080/a b"))
            .isEqualTo("http://user:pw@host:8080/a%20b")
    }

    @Test
    fun `scheme case is preserved`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("HTTP://host/a b")).isEqualTo("HTTP://host/a%20b")
    }

    @Test
    fun `existing percent escapes are preserved in both cases`() {
        val url = "http://host/a%20b%2fc%2Fd?x=%7e"
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters(url)).isEqualTo(url)
    }

    @Test
    fun `stray percent signs are escaped including at the very end`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/50%")).isEqualTo("http://host/50%25")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a%2")).isEqualTo("http://host/a%252")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a%zz")).isEqualTo("http://host/a%25zz")
    }

    @Test
    fun `a valid percent escape at the very end is kept`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a%20")).isEqualTo("http://host/a%20")
    }

    @Test
    fun `every uri-illegal ascii character is escaped`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a\"b<c>d"))
            .isEqualTo("http://host/a%22b%3Cc%3Ed")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a^b`c\\d"))
            .isEqualTo("http://host/a%5Eb%60c%5Cd")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/{a}|b"))
            .isEqualTo("http://host/%7Ba%7D%7Cb")
    }

    @Test
    fun `control characters inside the path are escaped`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a\u0001b\u007Fc"))
            .isEqualTo("http://host/a%01b%7Fc")
    }

    @Test
    fun `non breaking space is escaped as utf8 bytes`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a b"))
            .isEqualTo("http://host/a%C2%A0b")
    }

    @Test
    fun `ordinary non ascii letters and emoji are kept`() {
        val url = "http://host/été/日本語/😀.mkv"
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters(url)).isEqualTo(url)
    }

    @Test
    fun `lone surrogate does not survive encoding`() {
        val encoded = StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a\uD800b")
        assertThat(encoded.any { Character.isSurrogate(it) }).isFalse()
        assertThat(encoded).startsWith("http://host/a%")
    }

    @Test
    fun `spaces in query and fragment are escaped`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/p?q=a b&r=c d#frag ment"))
            .isEqualTo("http://host/p?q=a%20b&r=c%20d#frag%20ment")
    }

    @Test
    fun `empty authority file url keeps its triple slash`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("file:///storage/My Movie.mkv"))
            .isEqualTo("file:///storage/My%20Movie.mkv")
    }

    @Test
    fun `scheme without authority encodes the remainder`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("content:/media/a b")).isEqualTo("content:/media/a%20b")
    }

    @Test
    fun `encoding is idempotent`() {
        listOf(
            "http://host/The Matrix (1999) [1080p].mkv?x={a}|b#f g",
            "http://host/100%.ts",
            "http://host/a#b#c",
            "http://[::1]:80/a [b].ts",
            "http://host/a b"
        ).forEach { url ->
            val once = StreamEntryUrlPolicy.encodeIllegalCharacters(url)
            assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters(once)).isEqualTo(once)
        }
    }

    @Test
    fun `encoded output of messy urls is accepted by the policy`() {
        listOf(
            "http://host/The Matrix (1999) [1080p].mkv",
            "https://host/a|b?c=d e",
            "rtsp://host/cam 1"
        ).forEach { url ->
            assertThat(StreamEntryUrlPolicy.isAllowed(StreamEntryUrlPolicy.encodeIllegalCharacters(url))).isTrue()
        }
    }

    @Test
    fun `all documented schemes are allowed regardless of case`() {
        listOf("http", "https", "rtsp", "rtsps", "rtmp", "udp", "rtp", "file", "content").forEach { scheme ->
            assertThat(StreamEntryUrlPolicy.isAllowedScheme(scheme)).isTrue()
            assertThat(StreamEntryUrlPolicy.isAllowedScheme(scheme.uppercase())).isTrue()
        }
    }

    @Test
    fun `dangerous or unknown schemes are not allowed`() {
        listOf("javascript", "data", "ftp", "acestream", "intent", "").forEach { scheme ->
            assertThat(StreamEntryUrlPolicy.isAllowedScheme(scheme)).isFalse()
        }
        assertThat(StreamEntryUrlPolicy.isAllowed("javascript:alert(1)")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowed("data:text/plain,hello")).isFalse()
    }

    @Test
    fun `multicast udp and rtp stream links are allowed`() {
        assertThat(StreamEntryUrlPolicy.isAllowed("udp://@239.0.0.1:1234")).isTrue()
        assertThat(StreamEntryUrlPolicy.isAllowed("udp://239.0.0.1:1234")).isTrue()
        assertThat(StreamEntryUrlPolicy.isAllowed("rtp://@232.1.1.1:5000")).isTrue()
    }

    @Test
    fun `raw url with an unescaped space is rejected until it is encoded`() {
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a b")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a%20b")).isTrue()
    }

    @Test
    fun `percent encoded line breaks and tabs are rejected in any case`() {
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a%0Ab")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a%0ab")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a%0Db")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowed("http://host/a%09b")).isFalse()
    }

    @Test
    fun `scheme extraction trims and ignores what follows`() {
        assertThat(StreamEntryUrlPolicy.schemeOf("  RTMP://host/live  ")).isEqualTo("rtmp")
        assertThat(StreamEntryUrlPolicy.schemeOf("svn+ssh://host/x")).isEqualTo("svn+ssh")
        assertThat(StreamEntryUrlPolicy.schemeOf("://host")).isNull()
        assertThat(StreamEntryUrlPolicy.schemeOf("1http://host")).isNull()
        assertThat(StreamEntryUrlPolicy.schemeOf("")).isNull()
    }
}
