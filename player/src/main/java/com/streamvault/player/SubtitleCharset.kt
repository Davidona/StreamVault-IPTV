package com.streamvault.player

import java.nio.charset.Charset
import java.util.Locale

/**
 * Media3's subtitle parsers read a file without a byte order mark as UTF-8, so older SRT/ASS files
 * in a regional code page show as replacement symbols. Returns [data] as UTF-8: unchanged when it
 * already is (or has a BOM, or is XML that declares its own encoding), otherwise decoded with the
 * code page of [subtitleLanguage], or of [appLanguage] when the subtitle's language is unknown.
 */
fun subtitleBytesAsUtf8(
    data: ByteArray,
    subtitleLanguage: String?,
    appLanguage: String = Locale.getDefault().toLanguageTag()
): ByteArray {
    if (hasByteOrderMark(data) || isXml(data) || looksLikeUtf8(data)) return data
    val charsetName = legacyCharsetName(subtitleLanguage, data)
        ?: legacyCharsetName(appLanguage, data)
        ?: WESTERN
    val charset = runCatching { Charset.forName(charsetName) }.getOrElse { Charset.forName(WESTERN) }
    return String(data, charset).toByteArray(Charsets.UTF_8)
}

private fun hasByteOrderMark(data: ByteArray): Boolean {
    fun startsWith(vararg mark: Int) =
        data.size >= mark.size && mark.indices.all { data[it] == mark[it].toByte() }
    return startsWith(0xEF, 0xBB, 0xBF) || startsWith(0xFE, 0xFF) || startsWith(0xFF, 0xFE)
}

private fun isXml(data: ByteArray): Boolean =
    data.firstOrNull { it.toInt().toChar() !in " \t\r\n" } == '<'.code.toByte()

/** A UTF-8 file with a few damaged bytes stays UTF-8; code page text decodes to mostly errors. */
private fun looksLikeUtf8(data: ByteArray): Boolean {
    var decoded = 0
    var broken = 0
    for (char in String(data, Charsets.UTF_8)) {
        when {
            char == '\uFFFD' -> broken++
            char.code > 0x7F -> decoded++
        }
    }
    return broken == 0 || decoded > broken * 9
}

private fun legacyCharsetName(languageTag: String?, data: ByteArray): String? {
    val parts = languageTag?.trim()?.lowercase(Locale.ROOT)?.split('-', '_') ?: return null
    return when (parts.first()) {
        "ar", "ara", "fa", "fas", "per", "ur", "urd" -> "windows-1256"
        "he", "iw", "heb", "yi", "yid" -> "windows-1255"
        "ru", "rus", "uk", "ukr", "bg", "bul", "mk", "mkd", "mac", "be", "bel" -> "windows-1251"
        // Serbian is written in both scripts; in Cyrillic nearly every letter is a high byte.
        "sr", "srp", "scc" -> if (isMostlyHighBytes(data)) "windows-1251" else "windows-1250"
        "pl", "pol", "cs", "ces", "cze", "sk", "slk", "slo", "hu", "hun", "hr", "hrv", "scr",
        "bs", "bos", "ro", "ron", "rum", "sl", "slv", "sq", "sqi", "alb" -> "windows-1250"
        "el", "ell", "gre" -> "windows-1253"
        "tr", "tur" -> "windows-1254"
        "et", "est", "lv", "lav", "lt", "lit" -> "windows-1257"
        "vi", "vie" -> "windows-1258"
        "th", "tha" -> "windows-874"
        "ja", "jpn" -> "Shift_JIS"
        "ko", "kor" -> "EUC-KR"
        "zh", "zho", "chi" -> if (parts.drop(1).any { it in TRADITIONAL_CHINESE }) "Big5" else "GB18030"
        "zht" -> "Big5"
        "en", "eng", "fr", "fra", "fre", "de", "deu", "ger", "es", "spa", "it", "ita", "pt", "por", "pob",
        "nl", "nld", "dut", "da", "dan", "sv", "swe", "nb", "nob", "no", "nor", "fi", "fin", "is", "isl",
        "ice", "ca", "cat", "id", "in", "ind", "ms", "msa", "may", "fil", "tl", "tgl" -> WESTERN
        else -> null
    }
}

private fun isMostlyHighBytes(data: ByteArray): Boolean {
    var high = 0
    var latin = 0
    for (byte in data) {
        val value = byte.toInt() and 0xFF
        when {
            value >= 0xC0 -> high++
            value in 'a'.code..'z'.code || value in 'A'.code..'Z'.code -> latin++
        }
    }
    return high > latin
}

private const val WESTERN = "windows-1252"
private val TRADITIONAL_CHINESE = setOf("tw", "hk", "mo", "hant")
