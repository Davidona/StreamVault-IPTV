package com.streamvault.domain.util

import com.streamvault.domain.model.LiveChannelVariantAttributes
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ChannelClassification(
    val logicalGroupId: String,
    val canonicalName: String,
    val attributes: LiveChannelVariantAttributes
)

object ChannelNormalizer {
    private val bracketRegex = Regex("""\[(.*?)]|\((.*?)\)|\|(.*?)\|""")
    private val leadingRegionRegex: Regex by lazy(LazyThreadSafetyMode.PUBLICATION) {
        // Only known country/language codes count as a prefix; otherwise "CBS - News" and
        // "NBC - News" would both collapse to "news".
        val codes = (
            Locale.getISOCountries().toList() + Locale.getISOLanguages().filter { it.length == 2 } + extraRegionPrefixCodes
            ).map { it.lowercase(Locale.ROOT) }.filter { it.length in 2..3 }.distinct()
        Regex("""^\s*(${codes.joinToString("|") { Regex.escape(it) }})\s*[:\-]\s*""", RegexOption.IGNORE_CASE)
    }
    private val extraRegionPrefixCodes = listOf(
        "uk", "usa", "gbr", "can", "aus", "fra", "deu", "ger", "ita", "esp", "spa", "prt", "por", "bra", "mex", "tur",
        "ara", "eng", "fre", "rus", "ind", "pak", "nld", "bel", "swe", "nor", "dnk", "fin", "pol", "gre", "grc",
        "alb", "srb", "hrv", "bih", "mkd", "bgr", "rou", "hun", "cze", "svk", "ukr", "isr", "sau", "are", "egy",
        "mar", "dza", "tun", "irn", "afg", "qat", "kwt", "lby", "jor", "lbn", "irq", "syr", "chn", "jpn", "kor"
    )
    private val separatorRegex = Regex("""[\s_\-./]+""")
    private val frameRateRegex = Regex("""(?<!\d)(24|25|30|50|60)\s*fps(?!\d)""", RegexOption.IGNORE_CASE)
    // Heights written with a "p" suffix ("720p", "1080 p").
    private val heightRegex = Regex("""(?<!\d)(4320|2160|1440|1080|720|576|540|480|360|240)\s?p(?![a-z])""", RegexOption.IGNORE_CASE)
    // Bare heights are only treated as resolutions when unambiguous; "TV 360" or "Channel 480" keep their number.
    private val bareHeightRegex = Regex("""(?<!\d)(4320|2160|1440|1080|720|576)(?!\d)""")
    // Stream URLs commonly carry bare heights in path segments (".../1080/..."), so stay lenient there.
    private val urlHeightRegex = Regex("""(?<!\d)(4320|2160|1440|1080|720|576|540|480|360|240)\s*p?(?!\d)""", RegexOption.IGNORE_CASE)
    private val plusRegex = Regex("""\+""")
    private val colonOrPipeRegex = Regex("""[:|]""")
    private val dvRegex = Regex("""(?<![a-z0-9])dv(?![a-z0-9])""")

    private val resolutionTags = linkedMapOf(
        "8k" to 4320,
        "4320p" to 4320,
        "uhd" to 2160,
        "ultra hd" to 2160,
        "ultrahd" to 2160,
        "4k" to 2160,
        "2160p" to 2160,
        "2k" to 1440,
        "qhd" to 1440,
        "1440p" to 1440,
        "full hd" to 1080,
        "fullhd" to 1080,
        "fhd" to 1080,
        "1080p" to 1080,
        "1080i" to 1080,
        "hd" to 720,
        "720p" to 720,
        "576p" to 576,
        "540p" to 540,
        "hq" to 576,
        "sd" to 576
    )
    private val codecTags = linkedMapOf(
        "dolby vision" to "Dolby Vision",
        "dv" to "Dolby Vision",
        "hdr10" to "HDR10",
        "hdr" to "HDR",
        "hevc" to "HEVC",
        "h265" to "HEVC",
        "x265" to "HEVC",
        "av1" to "AV1",
        "h264" to "H.264",
        "x264" to "H.264"
    )
    private val transportTags = linkedMapOf(
        "mpeg ts" to "MPEG-TS",
        "mpeg-ts" to "MPEG-TS",
        "ts" to "MPEG-TS",
        "hls" to "HLS",
        "m3u8" to "HLS"
    )
    private val sourceHintTags = linkedMapOf(
        "backup" to "Backup",
        "alt" to "Alternate",
        "alternate" to "Alternate",
        "raw" to "Raw",
        "lite" to "Lite",
        "mobile" to "Mobile",
        "test" to "Test",
        "low" to "Low",
        "vip" to "VIP",
        "premium" to "Premium",
        "pro" to "Pro"
    )
    private val languageTags = linkedMapOf(
        "en" to "EN",
        "eng" to "EN",
        "english" to "EN",
        "fr" to "FR",
        "fre" to "FR",
        "french" to "FR",
        "de" to "DE",
        "ger" to "DE",
        "german" to "DE",
        "it" to "IT",
        "ita" to "IT",
        "italian" to "IT",
        "es" to "ES",
        "esp" to "ES",
        "spanish" to "ES",
        "pt" to "PT",
        "por" to "PT",
        "portuguese" to "PT",
        "ar" to "AR",
        "ara" to "AR",
        "arabic" to "AR"
    )
    private val standaloneTagRegexes = (
        resolutionTags.keys + codecTags.keys + transportTags.keys + sourceHintTags.keys + languageTags.keys +
            listOf("m3u8", "hls", "ts", "mpeg ts", "mpeg-ts", "dv")
        ).distinct().associateWith { token ->
            Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""", RegexOption.IGNORE_CASE)
        }

    private val removableCanonicalPhrases = (
        resolutionTags.keys +
            codecTags.keys +
            transportTags.keys +
            sourceHintTags.keys +
            listOf("fps")
        )
        .sortedByDescending { it.length }
        .map { phrase ->
            phrase to Regex("""(?<![a-z0-9])${Regex.escape(phrase)}(?![a-z0-9])""", RegexOption.IGNORE_CASE)
        }

    fun getLogicalGroupId(channelName: String, providerId: Long): String {
        val originalName = channelName.trim().ifBlank { "Channel" }
        return buildLogicalGroupId(originalName, buildCanonicalName(originalName), providerId)
    }

    /**
     * Returns true when the channel name is wrapped in hash markers,
     * e.g. "#### GENERAL HD/4K ####". These are category-header entries
     * from some providers (like Strong8k) that are not actual playable channels.
     */
    fun isHashWrappedHeader(channelName: String): Boolean {
        val trimmed = channelName.trim()
        return trimmed.startsWith("##") && trimmed.endsWith("##")
    }

    fun classify(
        channelName: String,
        providerId: Long,
        streamUrl: String = ""
    ): ChannelClassification {
        val originalName = channelName.trim().ifBlank { "Channel" }
        val name = nameTraits(originalName)
        val lowerUrl = streamUrl.lowercase(Locale.ROOT)

        // Only the stream URL part is worked out per call; it is cheap next to the name part.
        val declaredHeight = name.declaredHeight
            ?: if (hasDigit(lowerUrl)) urlHeightRegex.find(lowerUrl)?.groupValues?.get(1)?.toIntOrNull() else null
        val codecLabel = resolveCodecLabel(name.codecRank, lowerUrl)
        val transportLabel = resolveTransportLabel(name, lowerUrl)

        return ChannelClassification(
            logicalGroupId = "${providerId}_${name.logicalKey.ifBlank { "channel$providerId" }}",
            canonicalName = name.canonicalName,
            attributes = LiveChannelVariantAttributes(
                resolutionLabel = declaredHeight?.let(::heightToResolutionLabel),
                declaredHeight = declaredHeight,
                qualityTier = declaredHeight?.let(::heightToQualityTier) ?: 0,
                codecLabel = codecLabel,
                transportLabel = transportLabel,
                frameRate = name.frameRate,
                isHdr = name.mentionsHdr || name.mentionsDolbyVision,
                sourceHint = name.sourceHint,
                regionHint = name.regionHint,
                languageHint = name.languageHint,
                rawTags = buildRawTags(name, declaredHeight, codecLabel, transportLabel)
            )
        )
    }

    /** Everything [classify] reads from the channel name alone. */
    private class NameTraits(
        val canonicalName: String,
        val logicalKey: String,
        val declaredHeight: Int?,
        val frameRate: Int?,
        val codecRank: Int,
        val namesHls: Boolean,
        val namesTs: Boolean,
        val sourceHint: String?,
        val regionHint: String?,
        val languageHint: String?,
        val mentionsHdr: Boolean,
        val mentionsDolbyVision: Boolean
    )

    // Channel lists are rebuilt often and the name regexes cost far more than a lookup. Keyed by
    // name only, so stream URLs are not retained. Sized by the heap: about 300 bytes per name.
    private val maxCachedNames = (Runtime.getRuntime().maxMemory() / 4096).coerceIn(10_000L, 100_000L).toInt()
    private val cachedNames = ConcurrentHashMap<String, NameTraits>()
    private val uncachedSinceFull = AtomicInteger()

    private fun nameTraits(originalName: String): NameTraits {
        cachedNames[originalName]?.let { return it }
        val traits = readNameTraits(originalName)
        // A full cache is kept while it still serves: a catalog larger than the cache, read from
        // start to end, would otherwise never hit. It is dropped after many misses (other provider).
        if (cachedNames.size < maxCachedNames) {
            cachedNames[originalName] = traits
        } else if (uncachedSinceFull.incrementAndGet() > maxCachedNames * 4) {
            cachedNames.clear()
            uncachedSinceFull.set(0)
        }
        return traits
    }

    // A regex search costs far more than looking for a character it needs, and a catalog has tens of
    // thousands of names that mostly lack it. So each search below runs only when it could match.
    private fun hasDigit(text: String): Boolean = text.any { it in '0'..'9' }

    private fun hasBracket(text: String): Boolean = text.any { it == '[' || it == '(' || it == '|' }

    private fun mayHaveRegionPrefix(text: String): Boolean = text.any { it == ':' || it == '-' }

    private fun mayNameHeight(lowerText: String): Boolean = 'p' in lowerText && hasDigit(lowerText)

    /** False only when [separatorRegex] would replace each match, a single space, with itself. */
    private fun hasSeparatorsToCollapse(text: String): Boolean {
        var previous = 'x'
        for (char in text) {
            when {
                char == ' ' -> if (previous == ' ') return true
                char == '_' || char == '-' || char == '.' || char == '/' || char < ' ' -> return true
                char.code > 127 && !char.isLetterOrDigit() -> return true
            }
            previous = char
        }
        return false
    }

    private fun readNameTraits(originalName: String): NameTraits {
        val lowerName = originalName.lowercase(Locale.ROOT)
        val extractedTags = if (!hasBracket(originalName)) {
            emptyList()
        } else {
            buildList {
                bracketRegex.findAll(originalName).forEach { match ->
                    match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()?.let(::add)
                }
            }
        }
        val canonicalName = buildCanonicalName(originalName)
        return NameTraits(
            // Undecorated names share one string with the cache key.
            canonicalName = if (canonicalName == originalName) originalName else canonicalName,
            logicalKey = canonicalName.toLogicalKey().ifEmpty { originalName.toLogicalKey() },
            declaredHeight = resolveNameHeight(lowerName),
            frameRate = if ("fps" in lowerName) {
                frameRateRegex.find(lowerName)?.groupValues?.get(1)?.toIntOrNull()
            } else {
                null
            },
            codecRank = codecTags.keys.indexOfFirst { containsStandalone(lowerName, it) },
            namesHls = containsStandalone(lowerName, "m3u8") || containsStandalone(lowerName, "hls"),
            namesTs = containsStandalone(lowerName, "ts") || containsStandalone(lowerName, "mpeg ts") ||
                containsStandalone(lowerName, "mpeg-ts"),
            sourceHint = resolveSourceHint(lowerName),
            regionHint = resolveRegionHint(originalName, extractedTags),
            languageHint = resolveLanguageHint(lowerName, extractedTags),
            mentionsHdr = lowerName.contains("hdr"),
            mentionsDolbyVision = lowerName.contains("dolby vision") ||
                ("dv" in lowerName && dvRegex.containsMatchIn(lowerName))
        )
    }

    private fun buildLogicalGroupId(originalName: String, canonicalName: String, providerId: Long): String {
        val logicalKey = canonicalName.toLogicalKey()
            .ifEmpty { originalName.toLogicalKey().ifBlank { "channel${providerId}" } }

        return "${providerId}_$logicalKey"
    }

    /**
     * Keeps ASCII letters/digits exactly as before for Latin text (accents folded, other
     * non-ASCII Latin letters dropped) and additionally keeps letters, digits and combining marks of
     * non-Latin scripts (Arabic, Hebrew, Cyrillic, CJK, ...) so those names stay distinct.
     */
    private fun String.toLogicalKey(): String {
        val decomposed = if (all { it.code < 128 }) this else Normalizer.normalize(this, Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        // True only when the previous base was a kept non-Latin letter/digit, the only place marks matter.
        var previousBaseKeepsMarks = false
        var index = 0
        while (index < decomposed.length) {
            val cp = decomposed.codePointAt(index)
            index += Character.charCount(cp)
            if (cp < 128) {
                previousBaseKeepsMarks = false
                val lower = Character.toLowerCase(cp)
                if ((lower in 'a'.code..'z'.code) || (lower in '0'.code..'9'.code)) out.appendCodePoint(lower)
                continue
            }
            val type = Character.getType(cp)
            val isMark = type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            if (isMark) {
                // Variation selectors and enclosing marks (keycap, circles) are decoration, never identity.
                val isDecoration = type == Character.ENCLOSING_MARK.toInt() ||
                    cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF
                if (previousBaseKeepsMarks && !isDecoration) out.appendCodePoint(cp)
                continue
            }
            val isLatin = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN
            previousBaseKeepsMarks = false
            if (!isLatin && (Character.isLetter(cp) || type == Character.DECIMAL_DIGIT_NUMBER.toInt())) {
                out.appendCodePoint(Character.toLowerCase(cp))
                previousBaseKeepsMarks = true
            }
        }
        return out.toString()
    }

    private fun buildCanonicalName(originalName: String): String {
        var cleaned = originalName
        if (hasBracket(cleaned)) cleaned = cleaned.replace(bracketRegex, " ")
        if (mayHaveRegionPrefix(cleaned)) cleaned = cleaned.replace(leadingRegionRegex, " ")

        var lower = cleaned.lowercase(Locale.ROOT)
        removableCanonicalPhrases.forEach { (phrase, regex) ->
            if (phrase in lower) {
                cleaned = cleaned.replace(regex, " ")
                lower = cleaned.lowercase(Locale.ROOT)
            }
        }
        if (hasDigit(lower)) {
            if (mayNameHeight(lower)) cleaned = heightRegex.replace(cleaned, " ")
            cleaned = bareHeightRegex.replace(cleaned, " ")
            if ("fps" in lower) cleaned = frameRateRegex.replace(cleaned, " ")
        }

        if ('+' in cleaned) cleaned = cleaned.replace(plusRegex, " + ")
        if (':' in cleaned || '|' in cleaned) cleaned = cleaned.replace(colonOrPipeRegex, " ")
        // Whitespace is a separator too, so no run of spaces is left after this.
        if (hasSeparatorsToCollapse(cleaned)) cleaned = cleaned.replace(separatorRegex, " ")
        cleaned = cleaned.trim()

        return cleaned.ifBlank { originalName.trim() }
    }

    private fun resolveNameHeight(lowerName: String): Int? {
        val directHeight = if (hasDigit(lowerName)) {
            (heightRegex.takeIf { mayNameHeight(lowerName) }?.find(lowerName) ?: bareHeightRegex.find(lowerName))
                ?.groupValues?.get(1)?.toIntOrNull()
        } else {
            null
        }
        if (directHeight != null) {
            return directHeight
        }
        resolutionTags.forEach { (tag, height) ->
            if (containsStandalone(lowerName, tag)) {
                return height
            }
        }
        return null
    }

    /** The first tag of [codecTags] wins, whether the name ([nameRank], -1 if none) or the URL has it. */
    private fun resolveCodecLabel(nameRank: Int, lowerUrl: String): String? {
        codecTags.entries.forEachIndexed { index, (token, label) ->
            if (index == nameRank || containsStandalone(lowerUrl, token)) return label
        }
        return null
    }

    private fun resolveTransportLabel(name: NameTraits, lowerUrl: String): String? = when {
        lowerUrl.endsWith(".m3u8") || name.namesHls -> "HLS"
        lowerUrl.endsWith(".ts") || name.namesTs -> "MPEG-TS"
        // The name carries no transport tag here, so only the URL can.
        else -> transportTags.entries.firstOrNull { (token, _) -> containsStandalone(lowerUrl, token) }?.value
    }

    private fun resolveSourceHint(lowerName: String): String? =
        sourceHintTags.entries.firstOrNull { (token, _) -> containsStandalone(lowerName, token) }?.value

    private fun resolveRegionHint(originalName: String, extractedTags: List<String>): String? {
        val prefixMatch = if (mayHaveRegionPrefix(originalName)) leadingRegionRegex.find(originalName) else null
        val prefixCode = prefixMatch?.groupValues?.getOrNull(1)
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it.length in 2..3 }
        if (prefixCode != null) {
            return prefixCode
        }
        return extractedTags.firstNotNullOfOrNull { tag ->
            val normalized = tag.trim().uppercase(Locale.ROOT)
            normalized.takeIf { it.length in 2..3 && it.all(Char::isLetter) }
        }
    }

    private fun resolveLanguageHint(lowerName: String, extractedTags: List<String>): String? {
        val extractedMatch = extractedTags.firstNotNullOfOrNull { tag ->
            languageTags[tag.trim().lowercase(Locale.ROOT)]
        }
        if (extractedMatch != null) {
            return extractedMatch
        }
        return languageTags.entries.firstOrNull { (token, _) -> containsStandalone(lowerName, token) }?.value
    }

    private fun buildRawTags(
        name: NameTraits,
        declaredHeight: Int?,
        codecLabel: String?,
        transportLabel: String?
    ): List<String> = buildList {
        declaredHeight?.let { add(heightToResolutionLabel(it)) }
        name.frameRate?.let { add("${it}fps") }
        codecLabel?.let { add(it) }
        transportLabel?.let { add(it) }
        name.sourceHint?.let { add(it) }
        name.regionHint?.let { add(it) }
        name.languageHint?.let { if (it != name.regionHint) add(it) }
        if (name.mentionsHdr) add("HDR")
        if (name.mentionsDolbyVision) add("Dolby Vision")
    }.distinct()

    private fun containsStandalone(lowerText: String, token: String): Boolean {
        if (token !in lowerText) return false
        return standaloneTagRegexes[token]?.containsMatchIn(lowerText)
            ?: Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""", RegexOption.IGNORE_CASE)
                .containsMatchIn(lowerText)
    }

    private fun heightToResolutionLabel(height: Int): String = when {
        height >= 4320 -> "8K"
        height >= 2160 -> "4K"
        height >= 1440 -> "1440p"
        height >= 1080 -> "1080p"
        height >= 720 -> "720p"
        height > 0 -> "${height}p"
        else -> "Unknown"
    }

    private fun heightToQualityTier(height: Int): Int = when {
        height >= 4320 -> 7
        height >= 2160 -> 6
        height >= 1440 -> 5
        height >= 1080 -> 4
        height >= 720 -> 3
        height >= 576 -> 2
        else -> 1
    }
}
