package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputField
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.findProviderInputError
import org.junit.Test

class ProviderInputSanitizerTest {

    @Test
    fun `normalizeProviderName trims collapses whitespace and strips controls`() {
        val value = ProviderInputSanitizer.normalizeProviderName("  My\n\tProvider\u0000   Name  ")

        assertThat(value).isEqualTo("MyProvider Name")
    }

    @Test
    fun `sanitizeUrlForEditing truncates and preserves visible characters`() {
        val longInput = "https://example.com/" + "a".repeat(ProviderInputSanitizer.MAX_URL_LENGTH + 50)

        val sanitized = ProviderInputSanitizer.sanitizeUrlForEditing(longInput)

        assertThat(sanitized.length).isEqualTo(ProviderInputSanitizer.MAX_URL_LENGTH)
        assertThat(sanitized).startsWith("https://example.com/")
    }

    @Test
    fun `normalizeUsername drops pasted newlines and trims surrounding whitespace`() {
        assertThat(ProviderInputSanitizer.normalizeUsername("  user1 \n")).isEqualTo("user1")
        assertThat(ProviderInputSanitizer.normalizeUsername("\tuser1\r\n")).isEqualTo("user1")
    }

    @Test
    fun `normalizeUrl drops pasted newlines and trims surrounding whitespace`() {
        assertThat(ProviderInputSanitizer.normalizeUrl("  HTTP://example.com/a.m3u\r\n"))
            .isEqualTo("http://example.com/a.m3u")
    }

    @Test
    fun `normalizePassword strips line breaks and tabs but preserves spaces`() {
        assertThat(ProviderInputSanitizer.normalizePassword("secret\n")).isEqualTo("secret")
        assertThat(ProviderInputSanitizer.normalizePassword("\tsecret\r\n")).isEqualTo("secret")
        assertThat(ProviderInputSanitizer.normalizePassword("pa ss ")).isEqualTo("pa ss ")
    }

    @Test
    fun `validateUrl rejects whitespace in scheme and host but allows it in the path`() {
        assertThat(ProviderInputSanitizer.validateUrl("https://exam ple.com/a.m3u"))
            .isEqualTo("URLs cannot contain spaces or line breaks.")
        assertThat(ProviderInputSanitizer.validateUrl("https://example.com/a b.m3u")).isNull()
        assertThat(ProviderInputSanitizer.validateUrl("https://example.com/a.m3u")).isNull()
    }

    @Test
    fun `normalizeUrl percent-encodes spaces in path and query but not in host`() {
        assertThat(ProviderInputSanitizer.normalizeUrl(" HTTP://example.com/my list/a b.m3u?x=1 2 "))
            .isEqualTo("http://example.com/my%20list/a%20b.m3u?x=1%202")
        assertThat(ProviderInputSanitizer.normalizeUrl("https://example.com/a%20b.m3u"))
            .isEqualTo("https://example.com/a%20b.m3u")
        assertThat(ProviderInputSanitizer.validateUrl(ProviderInputSanitizer.normalizeUrl("http://example.com/a b")))
            .isNull()
    }

    @Test
    fun `normalizeMacAddress maps Arabic-Indic and Persian digits to ASCII`() {
        assertThat(ProviderInputSanitizer.normalizeMacAddress("٠٠:١A:79:٢٣:٤٥:٦٧"))
            .isEqualTo("00:1A:79:23:45:67")
        assertThat(ProviderInputSanitizer.normalizeMacAddress("۰۰:1a:79:12:34:56"))
            .isEqualTo("00:1A:79:12:34:56")
    }

    @Test
    fun `normalizeMacAddress still yields an invalid value for non-hex letters`() {
        val normalized = ProviderInputSanitizer.normalizeMacAddress("00:1G:79:12:34:56")

        assertThat(ProviderInputSanitizer.validateMacAddress(normalized)).isNotNull()
    }

    @Test
    fun `truncation does not split a surrogate pair`() {
        val emoji = "😀"
        val input = "a".repeat(ProviderInputSanitizer.MAX_PASSWORD_LENGTH - 1) + emoji

        val result = ProviderInputSanitizer.normalizePassword(input)

        assertThat(result).isEqualTo("a".repeat(ProviderInputSanitizer.MAX_PASSWORD_LENGTH - 1))
        assertThat(result.last().isHighSurrogate()).isFalse()
    }

    @Test
    fun `typed validators return issue codes matching the english messages`() {
        assertThat(ProviderInputSanitizer.validateMacAddressIssue(""))
            .isEqualTo(ProviderInputIssue.MAC_REQUIRED)
        assertThat(ProviderInputSanitizer.validateMacAddressIssue("nope"))
            .isEqualTo(ProviderInputIssue.MAC_INVALID)
        assertThat(ProviderInputSanitizer.validateMacAddressIssue("00:1A:79:12:34:56")).isNull()
        assertThat(ProviderInputSanitizer.validatePasswordIssue("", allowBlank = false))
            .isEqualTo(ProviderInputIssue.PASSWORD_REQUIRED)
        assertThat(ProviderInputSanitizer.validatePasswordIssue("", allowBlank = true)).isNull()
        assertThat(ProviderInputSanitizer.validatePasswordIssue("p".repeat(300), allowBlank = false))
            .isEqualTo(ProviderInputIssue.PASSWORD_TOO_LONG)
        assertThat(ProviderInputSanitizer.validatePasswordIssue("a\u0001b", allowBlank = false))
            .isEqualTo(ProviderInputIssue.PASSWORD_CONTROL_CHARACTERS)
        assertThat(ProviderInputSanitizer.validateUrlIssue("https://exam ple.com"))
            .isEqualTo(ProviderInputIssue.URL_WHITESPACE)
        assertThat(ProviderInputSanitizer.validatePassword("", allowBlank = false))
            .isEqualTo(ProviderInputIssue.PASSWORD_REQUIRED.englishMessage)
    }

    @Test
    fun `input error english message splices arguments and nested errors`() {
        assertThat(ProviderInputError(ProviderInputIssue.HEADERS_DUPLICATE, listOf("X-A")).englishMessage)
            .isEqualTo("Duplicate custom header: X-A")
        assertThat(
            ProviderInputError(ProviderInputIssue.IDENTITY_UNSUPPORTED, identityField = ProviderInputField.DEVICE_ID2)
                .englishMessage
        ).isEqualTo("Device ID2 contains unsupported characters.")
        assertThat(
            ProviderInputError(
                ProviderInputIssue.PLAYER_HEADERS_PREFIX,
                nested = ProviderInputError(ProviderInputIssue.HEADERS_FORMAT)
            ).englishMessage
        ).startsWith("Player headers: Custom headers must use")
        val wrapped = RuntimeException("outer", ProviderInputError(ProviderInputIssue.MAC_INVALID).toException())
        assertThat(wrapped.findProviderInputError()?.issue).isEqualTo(ProviderInputIssue.MAC_INVALID)
    }
}
