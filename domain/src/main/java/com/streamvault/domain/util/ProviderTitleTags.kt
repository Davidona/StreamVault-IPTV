package com.streamvault.domain.util

import java.util.Locale

/** Tags providers put in front of a title, besides language codes. */
val vodProviderTagNames: Set<String> = setOf(
    "4K", "8K", "UHD", "FHD", "HD", "SD", "NF", "AMZN", "APTV", "DSNP", "HBO",
    "MAX", "TOP", "DO", "SUB", "SUBS", "DUB", "DUBBED", "MULTI", "CAM", "TS", "SCR"
)
val vodLanguageCodes: Set<String> = Locale.getISOLanguages().mapTo(mutableSetOf()) { it.uppercase(Locale.ROOT) }
val vodCountryCodes: Set<String> = Locale.getISOCountries().toSet() + "UK"

private val providerPrefix = Regex("""^([A-Z0-9+-]{1,18})(?:\s+-\s+|\s*[|:]\s*)""")
private val enclosedTag = Regex("""^(?:\|\s*([A-Z0-9+-]{1,18})\s*\||\[\s*([A-Z0-9+-]{1,18})\s*])\s*""")
private val countryPrefix = Regex("""^(?:\|\s*([A-Z]{2})\s*\||\[\s*([A-Z]{2})\s*]|([A-Z]{2})(?:\s+-\s+|\s*\|))\s*""")

/** The leading tags of [name], or none when any part of its prefix is not a known tag. */
fun vodProviderTags(name: String): List<String> {
    val prefix = providerPrefix.find(name.trimStart()) ?: return emptyList()
    val tags = prefix.groupValues[1].split('-', '+')
    return tags.takeIf { it.all { tag -> tag in vodProviderTagNames || tag in vodLanguageCodes } }.orEmpty()
}

/** [name] without its first leading tag, such as "EN - ". */
fun withoutFirstProviderPrefix(name: String): String =
    if (vodProviderTags(name).isEmpty()) name else providerPrefix.replaceFirst(name, "")

/** [name] without the provider's leading tags, such as "EN - " or "|FR| ". */
fun withoutProviderPrefix(name: String): String {
    var rest = name.trim()
    while (true) {
        val enclosed = enclosedTag.find(rest)
        rest = when {
            enclosed != null &&
                vodProviderTags("${enclosed.groupValues[1]}${enclosed.groupValues[2]}: ").isNotEmpty() ->
                rest.substring(enclosed.range.last + 1)
            vodProviderTags(rest).isNotEmpty() -> withoutFirstProviderPrefix(rest)
            else -> return rest
        }
    }
}

private const val TRAILING_TAG =
    """(?:4k|8k|uhd|fhd|qhd|hd|sd|hq|4320p|2160p|1440p|1080[pi]|720p|576p|540p|480p|ultra\s*hd|full\s*hd|""" +
        """hdr10\+?|hdr|dolby\s*vision|hevc|[hx]\.?26[45]|av1|remux|blu-?\s?ray|web-?\s?dl|web-?rip|""" +
        """multi(?:[\s-]*(?:subs?|audio))?)"""
private const val ENCLOSED_ONLY_TAG = """(?:dual\s*audio|vostfr|vost|vf|subs?|subbed|dub|dubbed)"""
private val trailingBareTag = Regex("""(?:\s+-)?\s+$TRAILING_TAG\s*$""", RegexOption.IGNORE_CASE)
private val trailingEnclosedTag = Regex(
    """\s*[\[(|]\s*(?:$TRAILING_TAG|$ENCLOSED_ONLY_TAG)(?:[\s,/+&-]+(?:$TRAILING_TAG|$ENCLOSED_ONLY_TAG))*\s*[\])|]\s*$""",
    RegexOption.IGNORE_CASE
)
private val trailingCode = Regex("""\s*(?:\[\s*([A-Z]{2})\s*]|\|\s*([A-Z]{2})\s*\|)\s*$""")
private val trailingCountry = Regex("""\s*\(([A-Z]{2})\)\s*$""")

/**
 * [name] without the language and quality tags a provider put before or after it, for a lookup by
 * title. A few real titles look tagged ("IT: Welcome to Derry"), so try the name as it is first.
 *
 * "(US)" also tells apart shows of the same name; it goes only with [dropCountry], when something
 * else such as the year still does that.
 */
fun withoutProviderTags(name: String, dropCountry: Boolean): String {
    var rest = name.trim()
    while (true) {
        val before = rest
        rest = withoutProviderPrefix(rest)
        countryPrefix.find(rest)?.takeIf { it.code() in vodCountryCodes }
            ?.let { rest = rest.substring(it.range.last + 1) }
        rest = withoutTrailingProviderTags(rest, dropCountry)
        // A name made of tags only is a title after all.
        if (rest.none(Char::isLetterOrDigit)) return before
        if (rest == before) return rest
    }
}

/** As [withoutProviderTags], for the tags after the title only. */
fun withoutTrailingProviderTags(name: String, dropCountry: Boolean): String {
    var rest = name.trim()
    while (true) {
        val before = rest
        rest = rest.replace(trailingEnclosedTag, "").replace(trailingBareTag, "")
        trailingCode.find(rest)?.takeIf { it.code() in vodLanguageCodes || it.code() in vodCountryCodes }
            ?.let { rest = rest.substring(0, it.range.first) }
        if (dropCountry) trailingCountry.find(rest)
            ?.takeIf { it.code() in vodCountryCodes || it.code() in vodLanguageCodes }
            ?.let { rest = rest.substring(0, it.range.first) }
        rest = rest.trim()
        if (rest.none(Char::isLetterOrDigit)) return before
        if (rest == before) return rest
    }
}

private fun MatchResult.code(): String = groupValues.drop(1).first { it.isNotEmpty() }
