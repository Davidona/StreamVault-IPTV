package com.streamvault.core.ui.localization

import android.os.Build
import android.content.res.Configuration
import java.util.Locale

private val supportedLanguageTags = listOf(
    "en",
    "ar",
    "bg",
    "cs",
    "da",
    "de",
    "el",
    "es",
    "fa",
    "fi",
    "fil",
    "fr",
    "he",
    "hi",
    "hr",
    "hu",
    "id",
    "it",
    "ja",
    "ko",
    "mk",
    "ms",
    "nb",
    "nl",
    "pl",
    "pt",
    "ro",
    "ru",
    "sk",
    "sq",
    "sr",
    "sv",
    "th",
    "tr",
    "uk",
    "vi",
    "zh",
    "zh-TW"
)

fun supportedAppLanguageTags(): List<String> = supportedLanguageTags

/** The shipped language that serves [languageTag], spelled as in [supportedAppLanguageTags]. */
fun supportedAppLanguageTag(languageTag: String): String? {
    if (languageTag.isBlank()) return null
    val matched = matchSupportedLocale(Locale.forLanguageTag(canonicalLanguageTag(languageTag))) ?: return null
    val canonical = canonicalLanguageTag(matched.toLanguageTag())
    return supportedLanguageTags.firstOrNull { canonicalLanguageTag(it) == canonical }
}

fun localeForLanguageTag(languageTag: String): Locale = Locale.forLanguageTag(canonicalLanguageTag(languageTag))

fun resolveAppLocale(preferredLanguageTag: String, baseConfiguration: Configuration): Locale {
    val systemLocales = systemLocaleCandidates(baseConfiguration)
    val requestedLocales = if (preferredLanguageTag == "system") {
        systemLocales
    } else {
        listOf(localeForLanguageTag(preferredLanguageTag))
    }

    return resolveSupportedLocale(requestedLocales, systemLocales)
}

/**
 * The first supported language of [requested], with the region and regional preferences the device
 * uses for that language, so that dates and numbers follow the user's country.
 */
internal fun resolveSupportedLocale(requested: List<Locale>, system: List<Locale>): Locale {
    val matched = requested.firstNotNullOfOrNull(::matchSupportedLocale) ?: return Locale.ENGLISH
    val regional = system.firstOrNull { it.country.isNotEmpty() && matchSupportedLocale(it) == matched }
        ?: return matched
    return Locale.Builder()
        .setLocale(matched)
        .setRegion(regional.country)
        .apply {
            // Only Chinese: for other languages a foreign script would select no resources at all.
            if (matched.language == "zh") setScript(regional.script)
            regional.extensionKeys.forEach { setExtension(it, regional.getExtension(it)) }
        }
        .build()
}

private fun systemLocaleCandidates(configuration: Configuration): List<Locale> {
    val locales = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        buildList {
            for (index in 0 until configuration.locales.size()) {
                add(configuration.locales[index])
            }
        }
    } else {
        @Suppress("DEPRECATION")
        listOf(configuration.locale)
    }
    return if (locales.isNotEmpty()) locales else listOf(Locale.getDefault())
}

/** Serbian is shipped in Cyrillic only; Croatian is the closest translation in Latin script. */
fun isSerbianLatin(locale: Locale): Boolean = locale.language == "sr" && locale.script == "Latn"

internal fun matchSupportedLocale(locale: Locale): Locale? {
    if (isSerbianLatin(locale)) return Locale.forLanguageTag("hr")
    val candidates = buildList {
        locale.toLanguageTag().takeIf { it.isNotBlank() }?.let(::add)
        locale.language.takeIf { it.isNotBlank() }?.let(::add)
        when (locale.language.lowercase(Locale.ROOT)) {
            "iw" -> add("he")
            "he" -> add("iw")
            "in" -> add("id")
            "id" -> add("in")
        }
    }.map(::canonicalLanguageTag)

    val matchedTag = candidates.firstOrNull { candidate ->
        supportedLanguageTags.any { canonicalLanguageTag(it) == candidate }
    } ?: return null

    return Locale.forLanguageTag(matchedTag)
}

internal fun canonicalLanguageTag(languageTag: String): String {
    val normalized = languageTag.trim().lowercase(Locale.ROOT)
    return when {
        normalized.startsWith("iw") || normalized.startsWith("he") -> "he"
        normalized.startsWith("in") || normalized.startsWith("id") -> "id"
        normalized == "zh-tw" ||
            normalized.startsWith("zh-hant") ||
            normalized.startsWith("zh-hk") ||
            normalized.startsWith("zh-mo") -> "zh-tw"
        // Some OEM/TV builds report Norwegian as "no" (macrolanguage) or "nn"; we ship "nb".
        normalized.substringBefore('-') in setOf("no", "nn", "nb") -> "nb"
        // Tagalog is "tl" on older Android/Java; the shipped Filipino resources are "fil".
        normalized.substringBefore('-') in setOf("tl", "fil") -> "fil"
        else -> normalized.substringBefore('-')
    }
}
