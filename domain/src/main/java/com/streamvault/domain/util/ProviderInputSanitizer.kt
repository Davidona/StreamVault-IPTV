package com.streamvault.domain.util

import com.streamvault.domain.provider.ProviderInputIssue

object ProviderInputSanitizer {
    const val MAX_PROVIDER_NAME_LENGTH = 80
    const val MAX_URL_LENGTH = 2048
    const val MAX_USERNAME_LENGTH = 128
    const val MAX_PASSWORD_LENGTH = 256
    const val MAX_HTTP_USER_AGENT_LENGTH = 256
    const val MAX_HTTP_HEADERS_LENGTH = 1024
    const val MAX_MAC_ADDRESS_LENGTH = 17
    const val MAX_DEVICE_PROFILE_LENGTH = 32
    const val MAX_TIMEZONE_LENGTH = 64
    const val MAX_LOCALE_LENGTH = 16
    const val MAX_STALKER_SERIAL_LENGTH = 64
    const val MAX_STALKER_DEVICE_ID_LENGTH = 128
    const val MAX_STALKER_SIGNATURE_LENGTH = 128

    fun sanitizeProviderNameForEditing(input: String): String = sanitizeSingleLine(input, MAX_PROVIDER_NAME_LENGTH)

    fun sanitizeUrlForEditing(input: String): String = sanitizeRaw(input, MAX_URL_LENGTH)

    fun sanitizeUsernameForEditing(input: String): String = sanitizeSingleLine(input, MAX_USERNAME_LENGTH)

    fun sanitizePasswordForEditing(input: String): String = sanitizeRaw(input, MAX_PASSWORD_LENGTH)

    fun sanitizeHttpUserAgentForEditing(input: String): String = sanitizeSingleLine(input, MAX_HTTP_USER_AGENT_LENGTH)

    fun sanitizeHttpHeadersForEditing(input: String): String = sanitizeSingleLine(input, MAX_HTTP_HEADERS_LENGTH)

    fun sanitizeMacAddressForEditing(input: String): String = sanitizeSingleLine(input.uppercase(), MAX_MAC_ADDRESS_LENGTH)

    fun sanitizeDeviceProfileForEditing(input: String): String = sanitizeSingleLine(input, MAX_DEVICE_PROFILE_LENGTH)

    fun sanitizeTimezoneForEditing(input: String): String = sanitizeSingleLine(input, MAX_TIMEZONE_LENGTH)

    fun sanitizeLocaleForEditing(input: String): String = sanitizeSingleLine(input, MAX_LOCALE_LENGTH)

    fun sanitizeStalkerSerialForEditing(input: String): String = sanitizeSingleLine(input.uppercase(), MAX_STALKER_SERIAL_LENGTH)

    fun sanitizeStalkerDeviceIdForEditing(input: String): String = sanitizeSingleLine(input.uppercase(), MAX_STALKER_DEVICE_ID_LENGTH)

    fun sanitizeStalkerSignatureForEditing(input: String): String = sanitizeSingleLine(input.uppercase(), MAX_STALKER_SIGNATURE_LENGTH)

    fun normalizeProviderName(input: String): String =
        sanitizeSingleLine(input, MAX_PROVIDER_NAME_LENGTH)
            .trim()
            .replace(WHITESPACE_REGEX, " ")

    fun normalizeUrl(input: String): String {
        val raw = sanitizeRaw(input, MAX_URL_LENGTH).trim()
        val encoded = encodeWhitespaceAfterAuthority(raw)
        val protocolMatch = URL_PROTOCOL_REGEX.find(encoded)
        if (protocolMatch != null) {
            val prefix = protocolMatch.value.lowercase()
            return prefix + encoded.substring(protocolMatch.value.length)
        }
        return encoded
    }

    fun normalizeUsername(input: String): String = sanitizeSingleLine(input, MAX_USERNAME_LENGTH).trim()

    fun normalizePassword(input: String): String = sanitizeRaw(input, MAX_PASSWORD_LENGTH)

    fun normalizeHttpUserAgent(input: String): String =
        sanitizeSingleLine(input, MAX_HTTP_USER_AGENT_LENGTH).trim()

    fun normalizeHttpHeaders(input: String): String =
        sanitizeSingleLine(input, MAX_HTTP_HEADERS_LENGTH)
            .split(HEADER_SEPARATOR_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")

    fun normalizeMacAddress(input: String): String {
        val raw = sanitizeSingleLine(input, MAX_MAC_ADDRESS_LENGTH + 5)
            .uppercase()
            .mapNotNull { char ->
                // Map any Unicode digit (Arabic-Indic, Persian, fullwidth...) to its ASCII hex digit.
                val digit = Character.digit(char, 16)
                when {
                    digit >= 0 -> Character.forDigit(digit, 16).uppercaseChar()
                    char.isLetterOrDigit() -> char
                    else -> null
                }
            }
            .joinToString("")
        if (raw.length != 12) {
            return sanitizeSingleLine(input.uppercase(), MAX_MAC_ADDRESS_LENGTH).trim()
        }
        return raw.chunked(2).joinToString(":")
    }

    fun normalizeDeviceProfile(input: String): String =
        sanitizeSingleLine(input, MAX_DEVICE_PROFILE_LENGTH).trim()

    fun normalizeTimezone(input: String): String =
        sanitizeSingleLine(input, MAX_TIMEZONE_LENGTH).trim()

    fun normalizeLocale(input: String): String =
        sanitizeSingleLine(input, MAX_LOCALE_LENGTH).trim()

    fun normalizeStalkerSerial(input: String): String =
        sanitizeSingleLine(input.uppercase(), MAX_STALKER_SERIAL_LENGTH).trim()

    fun normalizeStalkerDeviceId(input: String): String =
        sanitizeSingleLine(input.uppercase(), MAX_STALKER_DEVICE_ID_LENGTH).trim()

    fun normalizeStalkerSignature(input: String): String =
        sanitizeSingleLine(input.uppercase(), MAX_STALKER_SIGNATURE_LENGTH).trim()

    fun validateUrl(url: String): String? = validateUrlIssue(url)?.englishMessage

    fun validateUrlIssue(url: String): ProviderInputIssue? {
        // Whitespace in the path/query is percent-encoded by normalizeUrl; only the scheme and
        // host cannot be repaired.
        return if (url.substring(0, authorityEnd(url)).any(Char::isWhitespace)) {
            ProviderInputIssue.URL_WHITESPACE
        } else {
            null
        }
    }

    private fun authorityEnd(url: String): Int {
        val schemeEnd = url.indexOf("://")
        val authorityStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
        var end = authorityStart
        while (end < url.length && url[end] != '/' && url[end] != '?' && url[end] != '#') end++
        return end
    }

    /** Percent-encodes whitespace after the authority, matching `StreamEntryUrlPolicy.encodeIllegalCharacters`. */
    private fun encodeWhitespaceAfterAuthority(url: String): String {
        val start = authorityEnd(url)
        if (url.substring(start).none(Char::isWhitespace)) return url
        val builder = StringBuilder(url.length + 8)
        builder.append(url, 0, start)
        for (index in start until url.length) {
            val char = url[index]
            if (char.isWhitespace()) {
                char.toString().toByteArray(Charsets.UTF_8).forEach { byte ->
                    builder.append('%').append("%02X".format(byte.toInt() and 0xFF))
                }
            } else {
                builder.append(char)
            }
        }
        return builder.toString()
    }

    fun validateMacAddress(macAddress: String): String? = validateMacAddressIssue(macAddress)?.englishMessage

    fun validateMacAddressIssue(macAddress: String): ProviderInputIssue? {
        if (macAddress.isBlank()) {
            return ProviderInputIssue.MAC_REQUIRED
        }
        return if (MAC_ADDRESS_REGEX.matches(macAddress)) null else ProviderInputIssue.MAC_INVALID
    }

    fun validatePassword(password: String, allowBlank: Boolean): String? =
        validatePasswordIssue(password, allowBlank)?.englishMessage

    fun validatePasswordIssue(password: String, allowBlank: Boolean): ProviderInputIssue? {
        if (!allowBlank && password.isBlank()) {
            return ProviderInputIssue.PASSWORD_REQUIRED
        }
        if (password.length > MAX_PASSWORD_LENGTH) {
            return ProviderInputIssue.PASSWORD_TOO_LONG
        }
        if (password.any(Char::isISOControl)) {
            return ProviderInputIssue.PASSWORD_CONTROL_CHARACTERS
        }
        return null
    }

    private fun sanitizeSingleLine(input: String, maxLength: Int): String {
        return sanitizeRaw(input, maxLength).replace(WHITESPACE_REGEX, " ")
    }

    private fun sanitizeRaw(input: String, maxLength: Int): String {
        val sanitized = buildString(input.length.coerceAtMost(maxLength)) {
            input.forEach { char ->
                if (!char.isISOControl()) {
                    append(char)
                }
            }
        }
        val truncated = sanitized.take(maxLength)
        // Do not leave half of a surrogate pair at the cut point.
        return if (truncated.isNotEmpty() && truncated.length < sanitized.length &&
            truncated.last().isHighSurrogate()
        ) {
            truncated.dropLast(1)
        } else {
            truncated
        }
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val HEADER_SEPARATOR_REGEX = Regex("\\s*\\|\\s*")
    private val MAC_ADDRESS_REGEX = Regex("^[0-9A-F]{2}(?::[0-9A-F]{2}){5}$")
    private val URL_PROTOCOL_REGEX = Regex("^https?://", RegexOption.IGNORE_CASE)
}
