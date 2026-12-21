package com.streamvault.domain.util

// Tags must stand alone (not inside a longer word or number), so "Wednesday" is not SD and
// "Flight 7500" is not 720p. Resolution numbers may carry a trailing p/i ("1080p").
private fun tagRegex(vararg alternatives: String) =
    Regex("""(?<![a-z0-9])(?:${alternatives.joinToString("|")})(?![a-z0-9])""")

private val quality4kRegex = tagRegex("4k", "uhd", "2160[pi]?")
private val quality1080Regex = tagRegex("1080[pi]?", "fhd")
private val quality720Regex = tagRegex("720[pi]?", "hd")
private val quality480Regex = tagRegex("480[pi]?", "sd")

fun movieVariantQualityScore(name: String): Int {
    val lower = name.lowercase()
    return when {
        quality4kRegex.containsMatchIn(lower) -> 4
        quality1080Regex.containsMatchIn(lower) -> 3
        quality720Regex.containsMatchIn(lower) -> 2
        quality480Regex.containsMatchIn(lower) -> 1
        else -> 0
    }
}
