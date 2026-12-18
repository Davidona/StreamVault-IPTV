package com.streamvault.feature.provider.singlestream

import com.streamvault.domain.model.ManagedPlaylists

/**
 * A stream's extra request headers as the dialogs edit them: Cookie and Origin get their own
 * fields, anything else is one "Other headers" field written as `Name=value&Name=value`.
 */
data class HeaderFields(
    val cookie: String = "",
    val origin: String = "",
    val other: String = ""
) {
    /** True when every field can be sent: Cookie and Origin values, and a well-formed Other headers list. */
    val cookieValid: Boolean get() = ManagedPlaylists.isValidHeaderValue(cookie)
    val originValid: Boolean get() = ManagedPlaylists.isValidHeaderValue(origin)
    val otherValid: Boolean get() = ManagedPlaylists.parseHeaderList(other) != null

    /** The headers to store and send, or null when a field is not valid. Cookie and Origin fields win over the same names in Other headers. */
    fun toHeaders(): Map<String, String>? {
        if (!cookieValid || !originValid) return null
        val other = ManagedPlaylists.parseHeaderList(other) ?: return null
        val result = linkedMapOf<String, String>()
        other.forEach { (name, value) ->
            if (!name.equals(COOKIE, ignoreCase = true) && !name.equals(ORIGIN, ignoreCase = true)) result[name] = value
            else if (name.equals(COOKIE, ignoreCase = true) && cookie.isBlank()) result[COOKIE] = value
            else if (name.equals(ORIGIN, ignoreCase = true) && origin.isBlank()) result[ORIGIN] = value
        }
        if (cookie.isNotBlank()) result[COOKIE] = cookie.trim()
        if (origin.isNotBlank()) result[ORIGIN] = origin.trim()
        return result.takeIf { ManagedPlaylists.isValidHeaders(it) }
    }

    val isNotEmpty: Boolean get() = cookie.isNotBlank() || origin.isNotBlank() || other.isNotBlank()

    companion object {
        const val COOKIE = "Cookie"
        const val ORIGIN = "Origin"

        fun of(headers: Map<String, String>): HeaderFields {
            fun pick(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
            val rest = headers.filterKeys { !it.equals(COOKIE, ignoreCase = true) && !it.equals(ORIGIN, ignoreCase = true) }
            return HeaderFields(cookie = pick(COOKIE), origin = pick(ORIGIN), other = ManagedPlaylists.formatHeaderList(rest))
        }
    }
}
