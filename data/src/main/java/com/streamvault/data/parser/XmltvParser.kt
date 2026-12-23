package com.streamvault.data.parser

import com.streamvault.domain.model.Program
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.io.PushbackInputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import java.util.zip.GZIPInputStream
import org.tukaani.xz.XZInputStream

/**
 * Channel metadata parsed from an XMLTV `<channel>` element.
 */
data class XmltvChannel(
    val id: String,
    /** Best name for matching: the first non-numeric `<display-name>`, else the first non-blank one. */
    val displayName: String,
    val iconUrl: String? = null,
    /** Every distinct non-blank `<display-name>` (bounded), in document order. */
    val displayNames: List<String> = emptyList()
) {
    companion object {
        const val MAX_DISPLAY_NAMES = 8

        /** Picks the name best suited to name matching: channel numbers like "101" match nothing. */
        fun chooseDisplayName(names: List<String>): String? =
            names.firstOrNull { name -> name.any { !it.isDigit() && !it.isWhitespace() } }
                ?: names.firstOrNull()
    }
}

data class XmltvProgramme(
    val channelId: String,
    val title: String,
    val subtitle: String? = null,
    val description: String = "",
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val lang: String = "",
    val rating: String? = null,
    val imageUrl: String? = null,
    val category: String? = null,
    val genre: String? = null,
    val episodeInfo: String? = null
)

/**
 * XMLTV EPG parser using XmlPullParser for memory-efficient streaming parsing.
 * Handles large EPG files (100MB+) without loading into memory.
 *
 * Supports:
 * - Standard XMLTV format
 * - Multiple date formats
 * - Timezone offsets
 * - Missing/malformed data (graceful skip)
 */
private val XMLTV_TIMEZONE_ALIASES = mapOf("Europe/Kyiv" to "Europe/Kiev", "Europe/Kiev" to "Europe/Kyiv")

/**
 * Resolves a timezone id for offset-less XMLTV timestamps, or null when unknown. Older device
 * tzdata lacks renamed zones (Europe/Kyiv) and newer data may lack the old spelling.
 */
internal fun lookupXmltvZone(id: String): ZoneId? {
    for (candidate in listOfNotNull(id, XMLTV_TIMEZONE_ALIASES[id])) {
        try {
            return ZoneId.of(candidate)
        } catch (_: Exception) {
            // try next candidate
        }
    }
    return null
}

/**
 * Outcome of a streaming XMLTV parse that returned without throwing.
 *
 * [rootClosed] is true only when the root `</tv>` end tag was read. The relaxed pull parser can
 * report END_DOCUMENT on a stream cut mid-file, so callers that delete data missing from the
 * feed must treat `rootClosed == false` as a partial import.
 */
data class XmltvParseResult(val rootClosed: Boolean)

/**
 * Remembers the last bytes read so the parser can tell a real `</tv>` from one the relaxed
 * pull parser synthesizes when the stream ends early (KXml closes open elements at EOF).
 * `</tv>` is ASCII in every ASCII-compatible encoding; a UTF-16 feed is conservatively
 * reported as not closed, which only disables deleting channels missing from the feed.
 */
private class TailTrackingInputStream(delegate: InputStream) : java.io.FilterInputStream(delegate) {
    private val tail = ByteArray(TAIL_BYTES)
    private var size = 0

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) record(byteArrayOf(value.toByte()), 0, 1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, length)
        if (count > 0) record(buffer, offset, count)
        return count
    }

    private fun record(buffer: ByteArray, offset: Int, count: Int) {
        if (count >= TAIL_BYTES) {
            System.arraycopy(buffer, offset + count - TAIL_BYTES, tail, 0, TAIL_BYTES)
            size = TAIL_BYTES
        } else {
            val keep = minOf(size, TAIL_BYTES - count)
            System.arraycopy(tail, size - keep, tail, 0, keep)
            System.arraycopy(buffer, offset, tail, keep, count)
            size = keep + count
        }
    }

    fun endsWithRootClose(): Boolean =
        ROOT_CLOSE.containsMatchIn(String(tail, 0, size, Charsets.ISO_8859_1))

    private companion object {
        const val TAIL_BYTES = 64
        val ROOT_CLOSE = Regex("""</tv\s*>\s*$""")
    }
}

class XmltvParser {

    private companion object {
        // Sentinels returned by parseCompactXmltvDate; real epoch values never reach them.
        const val COMPACT_NOT_MATCHED = Long.MIN_VALUE
        /** Duration given to a stop-less programme that has no following programme on its channel. */
        const val MAX_INFERRED_DURATION_MS = 60L * 60L * 1000L
        const val COMPACT_MISSING_OFFSET = Long.MIN_VALUE + 1
        const val COMPACT_INVALID = Long.MIN_VALUE + 2
        const val MAX_LOGGED_DATE_CHARS = 64
        private const val XZ_MEMORY_LIMIT_KIB = 128 * 1024
        private val XZ_MAGIC = byteArrayOf(
            0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00
        )
    }

    private val logger = Logger.getLogger(XmltvParser::class.java.name)

    private val offsetDateFormats = listOf(
        // Space-separated numeric offset: "20250101120000 +0300"
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyyMMddHHmmss xx")
            .toFormatter(Locale.US),
        // No-space numeric offset: "20250101120000+0300"
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyyMMddHHmmssxx")
            .toFormatter(Locale.US),
        // No-space colon offset: "20250101120000+03:00"
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyyMMddHHmmssXXX")
            .toFormatter(Locale.US),
        // No-space short/Z offset: "20250101120000Z" or "20250101120000+03"
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyyMMddHHmmssX")
            .toFormatter(Locale.US),
        // ISO-8601 with colon offset
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
            .toFormatter(Locale.US)
    )

    private val localDateTimeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssX"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US),
        DateTimeFormatter.ofPattern("yyyyMMddHHmm", Locale.US)
    )

    private val localDateFormats = listOf(
        DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)
    )

    private fun newPullParser(inputStream: InputStream): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newPullParser()
        runCatching {
            parser.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true)
        }.onFailure {
            logger.log(Level.FINE, "XML pull parser does not support relaxed mode", it)
        }
        // Pass the raw stream with null encoding so the parser auto-detects charset
        // from the BOM or the XML declaration (e.g. encoding="iso-8859-1").
        // Relaxed mode handles bare & characters in text content.
        parser.setInput(inputStream, null)
        return parser
    }

    @Deprecated(
        message = "Loads all programs into memory. Use parseStreaming() for large EPG files.",
        replaceWith = ReplaceWith("parseStreaming(inputStream, onProgram)")
    )
    fun parse(inputStream: InputStream, timezoneId: String? = null): List<Program> {
        val programs = mutableListOf<Program>()
        val parsingZoneId = resolveParsingZoneId(timezoneId)
        val dateIssues = DateIssueTracker()

        try {
            val parser = newPullParser(inputStream)

            var eventType = parser.eventType
            var currentChannelId: String? = null
            var currentTitle: String? = null
            var currentDescription: String? = null
            var currentStart: Long = 0
            var currentEnd: Long = 0
            var currentLang: String = ""
            var currentImageUrl: String? = null
            val currentCategories = mutableListOf<String>()
            var currentRating: String? = null
            var inRating = false
            var inProgramme = false
            var currentTag: String? = null

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "programme" -> {
                                inProgramme = true
                                currentChannelId = parser.getAttributeValue(null, "channel")?.trim()
                                currentStart = parseDate(parser.getAttributeValue(null, "start"), parsingZoneId, dateIssues)
                                currentEnd = parseDate(parser.getAttributeValue(null, "stop"), parsingZoneId, dateIssues)
                                currentTitle = null
                                currentDescription = null
                                currentLang = ""
                                currentImageUrl = null
                                currentCategories.clear()
                                currentRating = null
                                inRating = false
                            }
                            "title" -> {
                                if (inProgramme) {
                                    currentLang = parser.getAttributeValue(null, "lang") ?: ""
                                    currentTag = "title"
                                }
                            }
                            "desc" -> {
                                if (inProgramme) currentTag = "desc"
                            }
                            "icon" -> {
                                if (inProgramme) {
                                    currentImageUrl = parser.getAttributeValue(null, "src")
                                }
                            }
                            "category" -> {
                                if (inProgramme) currentTag = "category"
                            }
                            "rating" -> {
                                if (inProgramme) inRating = true
                            }
                            "value" -> {
                                if (inProgramme && inRating) currentTag = "rating"
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inProgramme) {
                            when (currentTag) {
                                "title" -> currentTitle = parser.text
                                "desc" -> currentDescription = parser.text
                                "category" -> parser.text?.trim()?.takeIf { it.isNotEmpty() }?.let(currentCategories::add)
                                "rating" -> currentRating = parser.text?.trim()?.takeIf { it.isNotEmpty() }
                            }
                            currentTag = null
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "rating") {
                            inRating = false
                        }
                        if (parser.name == "programme" && inProgramme) {
                            if (isValidProgramme(currentChannelId, currentTitle, currentStart, currentEnd)) {
                                programs.add(
                                    Program(
                                        channelId = currentChannelId!!,
                                        title = currentTitle!!,
                                        description = currentDescription ?: "",
                                        startTime = currentStart,
                                        endTime = currentEnd,
                                        lang = currentLang,
                                        rating = currentRating,
                                        imageUrl = currentImageUrl,
                                        genre = currentCategories.distinct().joinToString(" / ").takeIf { it.isNotBlank() },
                                        category = currentCategories.firstOrNull()
                                    )
                                )
                            }
                            inProgramme = false
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            logger.log(
                Level.WARNING,
                "XMLTV parse failed after ${programs.size} programme(s); returning partial results",
                e
            )
        }
        dateIssues.log(logger)

        return programs
    }

    suspend fun parseStreaming(
        inputStream: InputStream,
        timezoneId: String? = null,
        onProgram: suspend (Program) -> Unit
    ): XmltvParseResult {
        var rootClosed = false
        val trackedInput = TailTrackingInputStream(inputStream)
        val parser = newPullParser(trackedInput)
        val parsingZoneId = resolveParsingZoneId(timezoneId)
        val dateIssues = DateIssueTracker()

        var eventType = parser.eventType
        var currentChannelId: String? = null
        var currentTitle: String? = null
        var currentDescription: String? = null
        var currentStart: Long = 0
        var currentEnd: Long = 0
        var currentStopMissing = false
        var currentLang: String = ""
        // Multi-language feeds: keep the first title/description unless a later one matches the device language.
        var pendingTitleLang = ""
        var pendingDescLang = ""
        var titleLangPreferred = false
        var descLangPreferred = false
        var currentEpisodeSystem: String? = null
        var pendingEpisodeSystem: String? = null
        var currentImageUrl: String? = null
        val currentCategories = mutableListOf<String>()
        var currentRating: String? = null
        var inRating = false
        var inProgramme = false
        var programmeDepth = 0
        var currentTag: String? = null
        var parsedCount = 0
        val stopInference = StopInference<Program>(
            channelOf = { it.channelId },
            startOf = { it.startTime },
            withEnd = { program, end -> program.copy(endTime = end) },
            emit = { program ->
                onProgram(program)
                parsedCount++
            }
        )

        try {
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "programme" -> {
                                inProgramme = true
                                programmeDepth = parser.depth
                                currentChannelId = parser.getAttributeValue(null, "channel")?.trim()
                                currentStart = parseDate(parser.getAttributeValue(null, "start"), parsingZoneId, dateIssues)
                                currentEnd = parseDate(parser.getAttributeValue(null, "stop"), parsingZoneId, dateIssues)
                                // An unreadable stop is inferred like a missing one.
                                currentStopMissing = currentEnd == 0L
                                currentTitle = null
                                currentDescription = null
                                currentLang = ""
                                pendingTitleLang = ""
                                pendingDescLang = ""
                                titleLangPreferred = false
                                descLangPreferred = false
                                currentEpisodeSystem = null
                                pendingEpisodeSystem = null
                                currentImageUrl = null
                                currentCategories.clear()
                                currentRating = null
                                inRating = false
                            }
                            "title" -> {
                                if (inProgramme) {
                                    pendingTitleLang = parser.getAttributeValue(null, "lang") ?: ""
                                    currentTag = "title"
                                }
                            }
                            "desc" -> {
                                if (inProgramme) {
                                    pendingDescLang = parser.getAttributeValue(null, "lang") ?: ""
                                    currentTag = "desc"
                                }
                            }
                            "icon" -> {
                                // Icons inside <rating> or <credits> are badges, not the artwork.
                                if (inProgramme && parser.depth == programmeDepth + 1) {
                                    currentImageUrl = parser.getAttributeValue(null, "src")
                                }
                            }
                            "category" -> {
                                if (inProgramme) currentTag = "category"
                            }
                            "rating" -> {
                                if (inProgramme) inRating = true
                            }
                            "value" -> {
                                if (inProgramme && inRating) currentTag = "rating"
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inProgramme) {
                            when (currentTag) {
                                "title" -> if (currentTitle == null || (!titleLangPreferred && isPreferredLang(pendingTitleLang))) {
                                    currentTitle = parser.text
                                    currentLang = pendingTitleLang
                                    titleLangPreferred = isPreferredLang(pendingTitleLang)
                                }
                                "desc" -> if (currentDescription == null || (!descLangPreferred && isPreferredLang(pendingDescLang))) {
                                    currentDescription = parser.text
                                    descLangPreferred = isPreferredLang(pendingDescLang)
                                }
                                "category" -> parser.text?.trim()?.takeIf { it.isNotEmpty() }?.let(currentCategories::add)
                                "rating" -> currentRating = parser.text?.trim()?.takeIf { it.isNotEmpty() }
                            }
                            currentTag = null
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "rating") {
                            inRating = false
                        }
                        if (parser.name == "programme" && inProgramme) {
                            if (isValidProgramme(currentChannelId, currentTitle, currentStart, currentEnd, currentStopMissing)) {
                                stopInference.accept(
                                    Program(
                                        channelId = currentChannelId!!,
                                        title = currentTitle!!,
                                        description = currentDescription ?: "",
                                        startTime = currentStart,
                                        endTime = currentEnd,
                                        lang = currentLang,
                                        rating = currentRating,
                                        imageUrl = currentImageUrl,
                                        genre = currentCategories.distinct().joinToString(" / ").takeIf { it.isNotBlank() },
                                        category = currentCategories.firstOrNull()
                                    ),
                                    hasStop = !currentStopMissing
                                )
                            }
                            inProgramme = false
                        }
                    }
                }
                if (eventType == XmlPullParser.END_TAG && parser.depth == 1 && parser.name == "tv") rootClosed = true
                eventType = parser.next()
            }
            stopInference.flush()
        } catch (e: Exception) {
            logger.log(
                Level.WARNING,
                "XMLTV streaming parse failed after $parsedCount programme(s)",
                e
            )
            throw e
        } finally {
            dateIssues.log(logger)
        }
        return XmltvParseResult(rootClosed && trackedInput.endsWithRootClose())
    }

    /**
     * Streaming parser that yields both `<channel>` and `<programme>` elements.
     * Channels are emitted first (they appear before programmes in standard XMLTV).
     */
    suspend fun parseStreamingWithChannels(
        inputStream: InputStream,
        timezoneId: String? = null,
        onChannel: suspend (XmltvChannel) -> Unit,
        onProgramme: suspend (XmltvProgramme) -> Unit,
        limits: XmltvIngestionLimits = XmltvIngestionLimits(),
        /**
         * Optional channel filter. Programmes it rejects are skipped and do not count towards
         * [XmltvIngestionLimits.maxProgrammes] (they still count towards the raw safety bound).
         */
        keepProgramme: ((channelId: String) -> Boolean)? = null
    ): XmltvParseResult {
        var rootClosed = false
        val trackedInput = TailTrackingInputStream(inputStream)
        val parser = newPullParser(trackedInput)
        val parsingZoneId = resolveParsingZoneId(timezoneId)
        val dateIssues = DateIssueTracker()
        val reader = XmltvElementReader(
            parser = parser,
            limits = limits,
            keepProgramme = keepProgramme,
            parseDate = { value -> parseDate(value, parsingZoneId, dateIssues) }
        )
        var programmeCount = 0
        val stopInference = StopInference<XmltvProgramme>(
            channelOf = { it.channelId },
            startOf = { it.startTime },
            withEnd = { programme, end -> programme.copy(endTime = end) },
            emit = { programme ->
                if (programmeCount >= limits.maxProgrammes) {
                    throw XmltvLimitExceeded(XmltvLimitKind.PROGRAMMES, limits.maxProgrammes.toLong())
                }
                onProgramme(programme)
                programmeCount++
            }
        )

        var eventType = parser.eventType
        try {
            while (eventType != XmlPullParser.END_DOCUMENT) {
                reader.onEvent(eventType)
                reader.takeChannel()?.let { channel ->
                    onChannel(channel)
                    reader.channelCount++
                }
                reader.takeProgramme()?.let { programme ->
                    stopInference.accept(programme, hasStop = reader.completedProgrammeHasStop)
                }
                if (eventType == XmlPullParser.END_TAG && parser.depth == 1 && parser.name == "tv") rootClosed = true
                eventType = parser.next()
            }
            stopInference.flush()
        } catch (e: Exception) {
            logger.log(
                Level.WARNING,
                "XMLTV streaming parse failed after ${reader.channelCount} channel(s) and $programmeCount programme(s)",
                e
            )
            throw e
        } finally {
            dateIssues.log(logger)
        }
        return XmltvParseResult(rootClosed && trackedInput.endsWithRootClose())
    }

    /** True when an XMLTV `lang` attribute matches the device language (e.g. "fr" or "fr-CA"). */
    private fun isPreferredLang(lang: String?): Boolean {
        val value = lang?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return false
        val device = Locale.getDefault().language.lowercase(Locale.ROOT)
        if (device.isEmpty()) return false
        return value == device || value.startsWith("$device-") || value.startsWith("${device}_")
    }

    private fun requireXmltvField(value: String?, limits: XmltvIngestionLimits) {
        if (value != null && value.length > limits.maxFieldChars) {
            throw XmltvLimitExceeded(XmltvLimitKind.FIELD_LENGTH, limits.maxFieldChars.toLong())
        }
    }

    /**
     * Wraps gzip or XZ-compressed XMLTV input with its streaming decompressor.
     *
     * Detection order:
     * 1. Inspect the stream header for gzip or XZ magic bytes — this catches correctly
     *    compressed streams served from URLs without a compression suffix (e.g.
     *    `/xmltv.php`, `/epg`), which is common with misconfigured IPTV panels.
     *
     * A [PushbackInputStream] with a small buffer is used so the peeked bytes are
     * transparently restored to the stream before being passed to the parser.
     *
     * XZ decoding has a bounded 128 MiB dictionary memory limit. The caller also applies
     * the XMLTV raw-download and decompressed-size limits to this stream.
     *
     * @param url Retained for API compatibility. Content detection uses magic bytes and
     *            does not rely on the URL suffix.
     */
    @Suppress("UNUSED_PARAMETER")
    fun maybeDecompressXmltv(url: String, inputStream: InputStream): InputStream {
        val pushback = PushbackInputStream(inputStream, XZ_MAGIC.size)
        val magic = ByteArray(XZ_MAGIC.size)
        var bytesRead = 0
        while (bytesRead < magic.size) {
            val next = pushback.read()
            if (next < 0) break
            magic[bytesRead++] = next.toByte()
        }

        return when {
            bytesRead >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte() -> {
                pushback.unread(magic, 0, bytesRead)
                GZIPInputStream(pushback)
            }
            bytesRead == XZ_MAGIC.size && magic.contentEquals(XZ_MAGIC) -> {
                pushback.unread(magic)
                XZInputStream(pushback, XZ_MEMORY_LIMIT_KIB)
            }
            else -> {
                // Plain XML or a short stream: restore the bytes for the XML parser.
                if (bytesRead > 0) pushback.unread(magic, 0, bytesRead)
                pushback
            }
        }
    }

    /**
     * Collects timestamp problems for one parse run so they are logged once per import
     * instead of once per timestamp (a large offset-less feed has millions of them).
     */
    private class DateIssueTracker {
        var missingOffsetCount = 0
            private set
        var unparseableCount = 0
            private set
        private var missingOffsetSample: String? = null
        private var unparseableSample: String? = null

        fun missingOffset(value: String) {
            if (missingOffsetCount++ == 0) missingOffsetSample = value.take(MAX_LOGGED_DATE_CHARS)
        }

        fun unparseable(value: String) {
            if (unparseableCount++ == 0) unparseableSample = value.take(MAX_LOGGED_DATE_CHARS)
        }

        fun log(logger: Logger) {
            if (missingOffsetCount > 0) {
                logger.warning(
                    "Dropped $missingOffsetCount XMLTV timestamp(s) without an offset because the source " +
                        "requires explicit offsets (first: $missingOffsetSample)"
                )
            }
            if (unparseableCount > 0) {
                logger.warning("Dropped $unparseableCount unparseable XMLTV timestamp(s) (first: $unparseableSample)")
            }
        }
    }

    private fun parseDate(dateStr: String?, parsingZoneId: ZoneId?, issues: DateIssueTracker): Long {
        if (dateStr.isNullOrBlank()) return 0

        // Fast path for the XMLTV form `YYYYMMDD[hh[mm[ss]]] [offset]`, parsed without
        // exceptions. Covers "20240101120000 +0100", "20240101120000+01:00",
        // "20240101120000 +01:00", "202401011200 +0100", "20240101120000Z" and offset-less values.
        when (val compact = parseCompactXmltvDate(dateStr.trim(), parsingZoneId)) {
            COMPACT_NOT_MATCHED -> Unit
            COMPACT_MISSING_OFFSET -> {
                issues.missingOffset(dateStr)
                return 0
            }
            COMPACT_INVALID -> {
                issues.unparseable(dateStr)
                return 0
            }
            else -> return compact
        }

        offsetDateFormats.firstNotNullOfOrNull { formatter ->
            parseOffsetDateTime(dateStr, formatter)
        }?.let { return it }

        if (parsingZoneId != null) {
            localDateTimeFormats.firstNotNullOfOrNull { formatter ->
                parseLocalDateTime(dateStr, formatter, parsingZoneId)
            }?.let { return it }

            localDateFormats.firstNotNullOfOrNull { formatter ->
                parseLocalDate(dateStr, formatter, parsingZoneId)
            }?.let { return it }
        }

        // Last resort: extract the timestamp portion only if no timezone offset is detectable.
        //
        // '+'  is unambiguous — it is always a timezone sign in a date string.
        // '-'  at position > 12 is a timezone sign; at earlier positions it is a date
        //      separator (e.g. "2025-01-01").  Using lastIndexOf avoids triggering on the
        //      first '-' of an ISO date while still catching e.g. "2025-01-01 12:00:00-05:30".
        // 'Z'  is the UTC designator.
        // 'T'  is the ISO date-time separator; if present without a known offset suffix,
        //      the date is in local time and should be parsed as such.
        //
        // If a timezone marker is detected but the offset parsers above could not consume
        // the string, digit-stripping would silently discard the offset and shift the time;
        // we log and return 0 instead.
        try {
            val hasTimezoneMarker = dateStr.length > 8 &&
                (dateStr.contains('Z') || dateStr.contains('z') ||
                 dateStr.contains('+') ||
                 dateStr.lastIndexOf('-') > 12)
            if (!hasTimezoneMarker && parsingZoneId != null) {
                val cleaned = dateStr.replace("""[^\d]""".toRegex(), "")
                if (cleaned.length >= 14) {
                    return parseLocalDateTime(
                        cleaned.substring(0, 14),
                        DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US),
                        parsingZoneId
                    ) ?: 0
                }
            }
        } catch (_: Exception) {
            // Give up
        }

        if (parsingZoneId == null) {
            issues.missingOffset(dateStr)
        } else {
            issues.unparseable(dateStr)
        }
        return 0
    }

    /**
     * Parses `YYYYMMDD[hh[mm[ss]]]` optionally followed by whitespace and `Z`, `±hh`, `±hhmm`
     * or `±hh:mm`. Returns epoch milliseconds, or one of the `COMPACT_*` sentinels.
     */
    private fun parseCompactXmltvDate(value: String, parsingZoneId: ZoneId?): Long {
        var digitEnd = 0
        while (digitEnd < value.length && value[digitEnd] in '0'..'9') digitEnd++
        if (digitEnd != 8 && digitEnd != 10 && digitEnd != 12 && digitEnd != 14) return COMPACT_NOT_MATCHED

        var index = digitEnd
        while (index < value.length && value[index].isWhitespace()) index++
        val offsetSeconds: Int? = if (index == value.length) {
            null
        } else {
            parseCompactOffsetSeconds(value, index) ?: return COMPACT_NOT_MATCHED
        }

        val year = value.digitsToInt(0, 4)
        val month = value.digitsToInt(4, 6)
        val day = value.digitsToInt(6, 8)
        val hour = if (digitEnd >= 10) value.digitsToInt(8, 10) else 0
        val minute = if (digitEnd >= 12) value.digitsToInt(10, 12) else 0
        val second = if (digitEnd >= 14) value.digitsToInt(12, 14) else 0
        // "240000" is the midnight that ends the day.
        val endOfDay = hour == 24 && minute == 0 && second == 0
        if (month !in 1..12 || (hour > 23 && !endOfDay) || minute > 59 || second > 59) return COMPACT_INVALID
        if (day < 1 || day > Month.of(month).length(Year.isLeap(year.toLong()))) return COMPACT_INVALID

        val localDateTime = if (endOfDay) {
            LocalDateTime.of(year, month, day, 0, 0).plusDays(1)
        } else {
            LocalDateTime.of(year, month, day, hour, minute, second)
        }
        return when {
            offsetSeconds != null ->
                localDateTime.toEpochSecond(ZoneOffset.ofTotalSeconds(offsetSeconds)) * 1000L
            parsingZoneId != null ->
                localDateTime.atZone(parsingZoneId).toInstant().toEpochMilli()
            else -> COMPACT_MISSING_OFFSET
        }
    }

    /** Returns the offset in seconds for `Z`, `±hh`, `±hhmm` or `±hh:mm` ending the string, else null. */
    private fun parseCompactOffsetSeconds(value: String, start: Int): Int? {
        val first = value[start]
        if (first == 'Z' || first == 'z') return if (start + 1 == value.length) 0 else null
        val sign = when (first) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        var index = start + 1
        if (!value.hasDigitsAt(index, 2)) return null
        val hours = value.digitsToInt(index, index + 2)
        index += 2
        var minutes = 0
        if (index < value.length) {
            if (value[index] == ':') index++
            if (!value.hasDigitsAt(index, 2) || index + 2 != value.length) return null
            minutes = value.digitsToInt(index, index + 2)
        }
        if (hours > 18 || minutes > 59 || (hours == 18 && minutes > 0)) return null
        return sign * (hours * 3600 + minutes * 60)
    }

    private fun String.hasDigitsAt(start: Int, count: Int): Boolean {
        if (start + count > length) return false
        for (i in start until start + count) {
            if (this[i] !in '0'..'9') return false
        }
        return true
    }

    private fun String.digitsToInt(start: Int, end: Int): Int {
        var result = 0
        for (i in start until end) result = result * 10 + (this[i] - '0')
        return result
    }

    private fun isValidProgramme(
        channelId: String?,
        title: String?,
        startTime: Long,
        endTime: Long,
        stopMissing: Boolean = false
    ): Boolean {
        return !channelId.isNullOrBlank() &&
            !title.isNullOrBlank() &&
            startTime > 0L &&
            // XMLTV makes `stop` optional; a missing one is inferred later from the next programme.
            (stopMissing || endTime > startTime)
    }

    private fun parseOffsetDateTime(dateStr: String, formatter: DateTimeFormatter): Long? =
        runCatching {
            OffsetDateTime.parse(dateStr, formatter).toInstant().toEpochMilli()
        }.getOrNull()

    private fun parseLocalDateTime(dateStr: String, formatter: DateTimeFormatter, parsingZoneId: ZoneId): Long? =
        runCatching {
            LocalDateTime.parse(dateStr, formatter)
                .atZone(parsingZoneId)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()

    private fun parseLocalDate(dateStr: String, formatter: DateTimeFormatter, parsingZoneId: ZoneId): Long? =
        runCatching {
            LocalDate.parse(dateStr, formatter)
                .atStartOfDay(parsingZoneId)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()

    /**
     * Resolves the zone used for offset-less timestamps. An unknown zone id must not abort the
     * import: feeds with explicit offsets never need it, so fall back to "offsets only" (null).
     */
    private fun resolveParsingZoneId(timezoneId: String?): ZoneId? {
        val normalizedTimezoneId = timezoneId?.trim().orEmpty()
        if (normalizedTimezoneId.isBlank()) return null

        return lookupXmltvZone(normalizedTimezoneId) ?: run {
            logger.warning(
                "Ignoring unknown XMLTV timezone '${normalizedTimezoneId.take(MAX_LOGGED_DATE_CHARS)}'; " +
                    "only timestamps with explicit offsets will be parsed"
            )
            null
        }
    }

    /**
     * Gives programmes without `stop` the start of the next programme on the same channel.
     * Holds at most one pending programme per channel; whatever is still pending at end of
     * document is ended after [MAX_INFERRED_DURATION_MS].
     */
    private class StopInference<T>(
        private val channelOf: (T) -> String,
        private val startOf: (T) -> Long,
        private val withEnd: (T, Long) -> T,
        private val emit: suspend (T) -> Unit
    ) {
        private val pending = HashMap<String, T>()

        suspend fun accept(item: T, hasStop: Boolean) {
            val channel = channelOf(item)
            pending.remove(channel)?.let { previous ->
                val nextStart = startOf(item)
                if (nextStart > startOf(previous)) emit(withEnd(previous, nextStart))
            }
            if (hasStop) emit(item) else pending[channel] = item
        }

        suspend fun flush() {
            val remaining = pending.values.toList()
            pending.clear()
            remaining.forEach { emit(withEnd(it, startOf(it) + MAX_INFERRED_DURATION_MS)) }
        }
    }
}
