package com.streamvault.feature.stremio.presentation

import com.streamvault.domain.model.stremio.StremioStream

internal data class StremioStreamText(val title: String, val details: String?)

/** Current add-ons send `name` (source and quality) and `description` (file, size, seeders); `title` is the old field. */
internal fun stremioStreamText(stream: StremioStream, fallbackTitle: String): StremioStreamText {
    val name = stream.name?.takeIf(String::isNotBlank)
    val details = stream.description?.takeIf(String::isNotBlank) ?: stream.title?.takeIf(String::isNotBlank)
    return if (name != null) StremioStreamText(name, details.takeIf { it != name })
    else StremioStreamText(details ?: fallbackTitle, null)
}
