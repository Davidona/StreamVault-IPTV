package com.streamvault.data.parser

import com.streamvault.domain.provider.ProviderSetupDetail
import com.streamvault.domain.provider.ProviderSetupDetailCarrier
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.util.ChannelNormalizer
import com.streamvault.domain.util.StreamEntryUrlPolicy
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Robust M3U parser that handles real-world malformed playlists.
 * Parses line-by-line in a streaming fashion to handle large files.
 *
 * Supports:
 * - #EXTM3U header
 * - #EXTINF tags with attributes
 * - Group-title for categories
 * - TVG attributes (tvg-id, tvg-name, tvg-logo, tvg-chno)
 * - Tokenized / expiring URLs
 * - Broken / malformed entries (skipped gracefully)
 */
class M3uParser {

    data class M3uHeader(
        val tvgUrls: List<String> = emptyList(),
        val userAgent: String? = null,
        val catchUpCorrectionSeconds: Int = 0,
        /** Default `tvg-shift` (minutes) for channels that do not carry their own. */
        val epgShiftMinutes: Int = 0,
        /** Catch-up defaults (`catchup`, `catchup-days`, `catchup-source`) for channels without their own. */
        val catchUpType: String? = null,
        val catchUpDays: Int? = null,
        val catchUpSource: String? = null
    ) {
        val tvgUrl: String? get() = tvgUrls.firstOrNull()
    }

    data class M3uEntry(
        val name: String,
        val groupTitle: String,
        val tvgId: String?,
        val tvgName: String?,
        val tvgLogo: String?,
        val tvgChno: Int?,
        val tvgLanguage: String?,
        val tvgCountry: String?,
        val catchUp: String?,
        val catchUpDays: Int?,
        val catchUpSource: String?,
        val timeshift: String?,
        val url: String,
        val userAgent: String? = null,
        val rating: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val durationSeconds: Int? = null,
        val playbackMetadata: M3uPlaybackMetadata? = null,
        val catchUpType: String? = catchUp,
        val catchUpCorrectionSeconds: Int = 0,
        /** Per-channel EPG offset in minutes from `tvg-shift` (hours in the playlist). */
        val epgShiftMinutes: Int = 0,
        /**
         * Raw `tvg-id ?: tvg-name` exactly as the pre-normalization parser produced it: a blank
         * `tvg-id=""` stays "" (so it does NOT fall through to tvg-name). Persisted M3U identities
         * (source keys / stream ids) are derived from this value, so it must not change when
         * [tvgId] / [tvgName] are normalized for EPG mapping. Never use it for EPG lookups.
         */
        val identityExternalId: String? = tvgId ?: tvgName,
        /**
         * The link the persisted identity is derived from. It differs from [url] only for a
         * relative link in a redirected playlist: [url] follows the redirect, this one stays with
         * the typed address, so the ids do not change when the redirect target does.
         */
        val identityUrl: String = url
    )

    data class ParseResult(
        val header: M3uHeader,
        val entries: List<M3uEntry>
    )

    fun parse(
        inputStream: InputStream,
        declaredCharset: Charset? = null,
        baseUrl: String? = null
    ): ParseResult {
        val source = playlistLines(inputStream, declaredCharset)
        val resolver = RelativeUrlResolver.create(baseUrl)
        val entries = mutableListOf<M3uEntry>()
        var header = M3uHeader()
        var pendingExtinf: ParsedExtinf? = null
        var pendingPlaybackMetadata: M3uPlaybackMetadataBuilder? = null
        val preDirectives = PreExtinfDirectives()

        // lineSequence() streams the InputStream one line at a time — only a single
        // String is allocated per iteration; prior lines are immediately eligible for GC.
        // This keeps memory flat regardless of playlist size (e.g. 500 MB feeds).
        source.use {
            source.lines
                .map { sanitizeLine(it) }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    when {
                        line == OVERLONG_LINE_MARKER -> {
                            pendingExtinf = null
                            pendingPlaybackMetadata = null
                            preDirectives.clear()
                        }
                        line.startsWith("#EXTM3U", ignoreCase = true) -> {
                            header = parseHeader(line).keepingGuideUrls(header)
                            preDirectives.clear()
                        }
                        line.startsWith("#EXTINF", ignoreCase = true) -> {
                            pendingExtinf = parseExtinf(line)?.let(preDirectives::applyGroupTo)
                            pendingPlaybackMetadata = pendingExtinf?.let { extinf ->
                                newMetadataBuilder(extinf, header, preDirectives)
                            }
                            preDirectives.clear()
                        }
                        line.startsWith("#") -> {
                            if (pendingExtinf == null) {
                                preDirectives.add(line)
                            } else {
                                pendingPlaybackMetadata?.applyDirective(line)
                                pendingExtinf = pendingExtinf?.let { applyPendingDirective(it, line) }
                            }
                        }
                        pendingExtinf != null -> {
                            val (streamUrl, suffixHeaders) = splitStreamUrl(line)
                            suffixHeaders.forEach { (name, value) ->
                                pendingPlaybackMetadata?.applyLinkOption(name, value)
                            }
                            parseEntry(
                                pendingExtinf!!,
                                resolver.resolve(streamUrl),
                                header,
                                pendingPlaybackMetadata?.build()
                            )?.let(entries::add)
                            pendingExtinf = null
                            pendingPlaybackMetadata = null
                            preDirectives.clear()
                        }
                        else -> {
                            // Non-comment, non-URL line with no pending EXTINF — skip
                            preDirectives.clear()
                        }
                    }
                }
        }

        return ParseResult(header, entries)
    }

    suspend fun parseStreaming(
        inputStream: InputStream,
        onHeader: suspend (M3uHeader) -> Unit = {},
        onEntry: suspend (M3uEntry) -> Unit,
        onInvalidEntry: suspend () -> Unit = {},
        declaredCharset: Charset? = null,
        // Entries with a well-formed URL whose scheme is not playable (e.g. acestream://).
        // They are reported separately so callers can warn instead of treating them as
        // malformed input. Defaults to the malformed-entry callback.
        onUnsupportedUrl: suspend () -> Unit = onInvalidEntry,
        // Playlist location used to resolve relative stream URLs (`movies/a.mkv`). Only
        // http, https and file bases can resolve; otherwise relative entries stay invalid.
        baseUrl: String? = null,
        // The typed playlist address, when a redirect led elsewhere. See [M3uEntry.identityUrl].
        identityBaseUrl: String? = baseUrl
    ) {
        val source = playlistLines(inputStream, declaredCharset)
        val resolver = RelativeUrlResolver.create(baseUrl)
        val identityResolver = RelativeUrlResolver.create(identityBaseUrl)
        var header = M3uHeader()
        var pendingExtinf: ParsedExtinf? = null
        var pendingPlaybackMetadata: M3uPlaybackMetadataBuilder? = null
        val preDirectives = PreExtinfDirectives()

        // Use a for-loop over lineSequence() rather than .forEach{} because onHeader and
        // onEntry are suspend lambdas. Sequence.forEach is not an inline function, so the
        // compiler cannot allow coroutine suspension inside it. A for-loop over the same
        // sequence is fully coroutine-compatible and preserves the one-line-at-a-time
        // memory profile.
        var sawExtinf = false
        source.use {
            for (rawLine in source.lines) {
                val line = sanitizeLine(rawLine)
                if (line.isEmpty()) continue

                when {
                    line == OVERLONG_LINE_MARKER -> {
                        // The importer's line bound replaced an over-long line with this marker.
                        // Count one invalid entry; if an #EXTINF was waiting, its URL (or the
                        // #EXTINF itself) was the dropped line, so the pair is gone either way.
                        pendingExtinf = null
                        pendingPlaybackMetadata = null
                        preDirectives.clear()
                        onInvalidEntry()
                    }
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        if (pendingExtinf != null) {
                            onInvalidEntry()
                            pendingExtinf = null
                            pendingPlaybackMetadata = null
                        }
                        preDirectives.clear()
                        header = parseHeader(line).keepingGuideUrls(header)
                        onHeader(header)
                    }
                    // HLS tags ahead of the first entry: these are segments or variants, not channels.
                    !sawExtinf && HLS_MANIFEST_TAGS.any { line.startsWith(it, ignoreCase = true) } ->
                        throw M3uLinkIsStreamException()
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        sawExtinf = true
                        if (pendingExtinf != null) {
                            onInvalidEntry()
                        }
                        pendingExtinf = parseExtinf(line)?.let(preDirectives::applyGroupTo)
                        // An unparseable #EXTINF drops the entry that follows it; count it.
                        if (pendingExtinf == null) onInvalidEntry()
                        pendingPlaybackMetadata = pendingExtinf?.let { extinf ->
                            newMetadataBuilder(extinf, header, preDirectives)
                        }
                        preDirectives.clear()
                    }
                    line.startsWith("#") -> {
                        if (pendingExtinf == null) {
                            preDirectives.add(line)
                        } else {
                            pendingPlaybackMetadata?.applyDirective(line)
                            pendingExtinf = pendingExtinf?.let { applyPendingDirective(it, line) }
                        }
                    }
                    pendingExtinf != null -> {
                        val (streamUrl, suffixHeaders) = splitStreamUrl(line)
                        suffixHeaders.forEach { (name, value) ->
                            pendingPlaybackMetadata?.applyLinkOption(name, value)
                        }
                        val resolvedUrl = resolver.resolve(streamUrl)
                        val parsedEntry = parseEntry(
                            pendingExtinf!!,
                            resolvedUrl,
                            header,
                            pendingPlaybackMetadata?.build(),
                            identityUrl = identityResolver.resolve(streamUrl)
                        )
                        when {
                            parsedEntry != null -> onEntry(parsedEntry)
                            hasUnsupportedScheme(pendingExtinf!!, resolvedUrl) -> onUnsupportedUrl()
                            else -> onInvalidEntry()
                        }
                        pendingExtinf = null
                        pendingPlaybackMetadata = null
                        preDirectives.clear()
                    }
                    else -> {
                        // Non-comment, non-URL line with no pending EXTINF — skip
                        preDirectives.clear()
                    }
                }
            }
            if (pendingExtinf != null) {
                onInvalidEntry()
                pendingPlaybackMetadata = null
            }
        }
    }

    /**
     * `#KODIPROP` / `#EXTVLCOPT` / `#EXTHTTP` / `#EXTGRP` lines that appear BEFORE their `#EXTINF` (common in
     * Kodi-style playlists). They are replayed into the entry created at the next `#EXTINF` and
     * dropped at every URL line. Precedence on conflict: header User-Agent < pre-EXTINF
     * directives < directives after `#EXTINF`; a pre-EXTINF `#EXTGRP` only fills a missing
     * `group-title`, while an `#EXTGRP` after `#EXTINF` still overrides it.
     */
    private inner class PreExtinfDirectives {
        private val lines = ArrayList<String>()
        private var groupTitle: String? = null

        fun add(line: String) {
            when {
                line.startsWith(EXT_GRP_TAG, ignoreCase = true) -> {
                    parseStandaloneGroupTitle(line)?.let { groupTitle = it }
                }
                line.startsWith("#KODIPROP:", ignoreCase = true) ||
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) ||
                    line.startsWith("#EXTHTTP:", ignoreCase = true) -> {
                    if (lines.size < MAX_PRE_DIRECTIVES) lines += line
                }
            }
        }

        fun applyTo(builder: M3uPlaybackMetadataBuilder) = lines.forEach(builder::applyDirective)

        fun applyGroupTo(extinf: ParsedExtinf): ParsedExtinf =
            if (extinf.groupTitle == null && groupTitle != null) extinf.copy(groupTitle = groupTitle) else extinf

        fun clear() {
            lines.clear()
            groupTitle = null
        }
    }

    private fun newMetadataBuilder(
        extinf: ParsedExtinf,
        header: M3uHeader,
        preDirectives: PreExtinfDirectives
    ): M3uPlaybackMetadataBuilder = M3uPlaybackMetadataBuilder().also { builder ->
        (extinf.userAgent ?: header.userAgent)?.let { builder.applyHeader("User-Agent", it) }
        preDirectives.applyTo(builder)
    }

    /** Resolves scheme-less stream URLs against the playlist location. */
    private class RelativeUrlResolver private constructor(private val base: java.net.URI?) {
        fun resolve(url: String): String {
            val base = base
            if (base == null || url.isBlank()) return url
            if (StreamEntryUrlPolicy.schemeOf(url) != null) return url
            // encodeIllegalCharacters leaves scheme-less input untouched, so borrow a scheme.
            val encoded = StreamEntryUrlPolicy.encodeIllegalCharacters("rel:$url").removePrefix("rel:")
            return runCatching { base.resolve(encoded).toString() }.getOrDefault(url)
        }

        companion object {
            fun create(baseUrl: String?): RelativeUrlResolver {
                val trimmed = baseUrl?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return RelativeUrlResolver(null)
                val scheme = StreamEntryUrlPolicy.schemeOf(trimmed)
                if (scheme != "http" && scheme != "https" && scheme != "file") return RelativeUrlResolver(null)
                val uri = runCatching { java.net.URI(StreamEntryUrlPolicy.encodeIllegalCharacters(trimmed)) }
                    .getOrNull()
                    ?.takeIf { !it.isOpaque }
                return RelativeUrlResolver(uri)
            }
        }
    }

    fun parseToChannels(inputStream: InputStream, providerId: Long): List<Channel> {
        return parse(inputStream).entries.mapIndexed { index, entry ->
            Channel(
                id = index.toLong() + 1, // Will be replaced by stableId in SyncManager
                name = entry.name,
                logoUrl = entry.tvgLogo,
                groupTitle = entry.groupTitle,
                epgChannelId = entry.tvgId ?: entry.tvgName,
                number = entry.tvgChno ?: (index + 1),
                streamUrl = entry.url,
                catchUpSupported = entry.supportsCatchUp(),
                catchUpDays = entry.catchUpDays ?: 0,
                catchUpSource = entry.catchUpSource,
                catchUpType = entry.catchUpType,
                catchUpCorrectionSeconds = entry.catchUpCorrectionSeconds,
                epgShiftMinutes = entry.epgShiftMinutes,
                providerId = providerId,
                logicalGroupId = ChannelNormalizer.getLogicalGroupId(entry.name, providerId)
            )
        }
    }

    private fun parseEntry(
        extinf: ParsedExtinf,
        url: String,
        header: M3uHeader,
        playbackMetadata: M3uPlaybackMetadata?,
        identityUrl: String = url
    ): M3uEntry? {
        if (url.isBlank()) return null
        // Real playlists contain unescaped spaces, brackets and similar characters in VOD
        // paths. Escape them instead of dropping the entry; already valid URLs are unchanged.
        val streamUrl = StreamEntryUrlPolicy.encodeIllegalCharacters(url)
        if (!isAllowedStreamUrl(streamUrl)) return null
        val name = extinf.name.ifBlank { nameFromUrl(streamUrl) }
        if (name.isBlank()) return null
        val catchUp = resolveCatchUp(extinf, header)
        return M3uEntry(
            name = name.take(500),
            groupTitle = (extinf.groupTitle ?: "Uncategorized").take(200),
            tvgId = extinf.tvgId,
            tvgName = extinf.tvgName,
            tvgLogo = extinf.tvgLogo,
            tvgChno = extinf.tvgChno?.toIntOrNull()?.takeIf { it in 1..99999 },
            tvgLanguage = extinf.tvgLanguage,
            tvgCountry = extinf.tvgCountry,
            catchUp = catchUp.name,
            catchUpDays = catchUp.days,
            catchUpSource = catchUp.source,
            timeshift = extinf.timeshift.takeUnless { catchUp.turnedOff },
            url = streamUrl,
            identityUrl = StreamEntryUrlPolicy.encodeIllegalCharacters(identityUrl),
            userAgent = extinf.userAgent ?: playbackMetadata?.userAgent ?: header.userAgent,
            rating = extinf.rating,
            year = extinf.year,
            genre = extinf.genre,
            durationSeconds = extinf.durationSeconds,
            playbackMetadata = playbackMetadata,
            catchUpType = catchUp.type,
            catchUpCorrectionSeconds = parseCatchUpCorrectionSeconds(extinf.catchUpCorrection)
                ?: header.catchUpCorrectionSeconds,
            epgShiftMinutes = parseEpgShiftMinutes(extinf.tvgShift) ?: header.epgShiftMinutes,
            identityExternalId = extinf.identityExternalId
        )
    }

    /** [name] is the mode as written, [type] the same in lower case. */
    private data class CatchUp(
        val name: String? = null,
        val type: String? = null,
        val days: Int? = null,
        val source: String? = null,
        val turnedOff: Boolean = false
    )

    /**
     * The entry's own catch-up values win over the `#EXTM3U` defaults. An entry that switches
     * catch-up off (`catchup="disabled"`, or zero days) gets neither.
     */
    private fun resolveCatchUp(extinf: ParsedExtinf, header: M3uHeader): CatchUp {
        val ownName = extinf.catchUp?.takeIf(String::isNotBlank)
            ?: extinf.catchUpType?.takeIf(String::isNotBlank)
        val ownType = ownName?.trim()?.lowercase()
        val catchUpDays = extinf.catchUpDays?.trim()?.toIntOrNull()
        val recordedDays = extinf.tvgRec?.trim()?.toIntOrNull()
        val timeshiftDays = extinf.timeshift?.trim()?.toIntOrNull()
        val ownSource = extinf.catchUpSource?.takeIf(String::isNotBlank)
        val turnedOff = ownType in CATCH_UP_OFF_VALUES ||
            catchUpDays == 0 ||
            (recordedDays == 0 && ownType == null && catchUpDays == null) ||
            (timeshiftDays == 0 && ownType == null && ownSource == null)
        if (turnedOff) return CatchUp(turnedOff = true)

        val days = catchUpDays?.takeIf { it in 1..365 }
            ?: recordedDays?.takeIf { it in 1..365 }
            ?: timeshiftDays?.takeIf { it in 1..365 }
        val shiftName = "shift".takeIf { (timeshiftDays ?: 0) > 0 }
        val headerName = header.catchUpType?.takeIf { it.lowercase() !in CATCH_UP_OFF_VALUES }
        var name = ownName ?: headerName.takeIf { shiftName == null }
        // A header source belongs to the header's mode, not to a different one the entry names.
        val headerSourceApplies = shiftName == null &&
            (ownType == null || ownType == header.catchUpType?.trim()?.lowercase())
        val source = ownSource ?: header.catchUpSource.takeIf { headerSourceApplies }
        // `tvg-rec` alone says there is an archive but not how to ask for it.
        if (name == null && shiftName == null && source == null && (recordedDays ?: 0) > 0) {
            name = "default"
        }
        val type = name?.trim()?.lowercase() ?: shiftName
        if (type == null && source == null) return CatchUp(days = days)
        return CatchUp(name = name, type = type, days = days ?: header.catchUpDays, source = source)
    }

    /** Last path segment without its extension, e.g. `.../live/BBC_One.m3u8` -> `BBC_One`. */
    private fun nameFromUrl(url: String): String {
        val path = runCatching { java.net.URI(url).path }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?')
        val segment = path.trimEnd('/').substringAfterLast('/').trim()
        val base = segment.substringBeforeLast('.', segment).trim()
        return base.ifEmpty { segment }
    }

    private fun M3uEntry.supportsCatchUp(): Boolean {
        return !catchUpType.isNullOrBlank() || !catchUpSource.isNullOrBlank() ||
            (timeshift?.toIntOrNull() ?: 0) > 0
    }

    private fun parseCatchUpCorrectionSeconds(value: String?): Int? {
        val hours = value?.trim()?.toDoubleOrNull() ?: return null
        if (!hours.isFinite()) return null
        return (hours.coerceIn(-12.0, 14.0) * 3_600.0).toInt()
    }

    /** `tvg-shift` is decimal hours ("+1", "-4.5"); returns whole minutes clamped to +-24h. */
    private fun parseEpgShiftMinutes(value: String?): Int? {
        val hours = value?.trim()?.removePrefix("+")?.toDoubleOrNull() ?: return null
        if (!hours.isFinite()) return null
        return Math.round(hours.coerceIn(-24.0, 24.0) * 60.0).toInt()
    }

    private fun applyPendingDirective(extinf: ParsedExtinf, line: String): ParsedExtinf {
        val extGrpTitle = parseStandaloneGroupTitle(line) ?: return extinf
        return extinf.copy(groupTitle = extGrpTitle)
    }

    private fun sanitizeLine(rawLine: String): String =
        rawLine.removePrefix("\uFEFF").trim()

    private data class ParsedExtinf(
        val name: String,
        val durationSeconds: Int?,
        val tvgId: String?,
        val tvgName: String?,
        val tvgLogo: String?,
        val groupTitle: String?,
        val tvgChno: String?,
        val tvgLanguage: String?,
        val tvgCountry: String?,
        val catchUp: String?,
        val catchUpType: String?,
        val catchUpDays: String?,
        val tvgRec: String?,
        val catchUpSource: String?,
        val catchUpCorrection: String?,
        val tvgShift: String?,
        val timeshift: String?,
        val userAgent: String?,
        val rating: String?,
        val year: String?,
        val genre: String?,
        /** Raw `tvg-id ?: tvg-name` before blank normalization; see [M3uEntry.identityExternalId]. */
        val identityExternalId: String?
    )

    private fun parseHeader(line: String): M3uHeader {
        val attributes = parseAttributes(line, line.indexOf(' '))
        return M3uHeader(
            tvgUrls = extractHeaderEpgUrls(attributes),
            userAgent = attributes["user-agent"],
            catchUpCorrectionSeconds = parseCatchUpCorrectionSeconds(attributes["catchup-correction"]) ?: 0,
            epgShiftMinutes = parseEpgShiftMinutes(attributes["tvg-shift"]) ?: 0,
            catchUpType = (attributes["catchup"].nullIfBlank() ?: attributes["catchup-type"].nullIfBlank()),
            catchUpDays = attributes["catchup-days"]?.trim()?.toIntOrNull()?.takeIf { it in 1..365 },
            catchUpSource = attributes["catchup-source"].nullIfBlank()
        )
    }

    /**
     * Joined playlists repeat `#EXTM3U`, often bare. Each line replaces the other defaults, but
     * the guide links of earlier lines stay.
     */
    private fun M3uHeader.keepingGuideUrls(previous: M3uHeader): M3uHeader =
        copy(tvgUrls = (previous.tvgUrls + tvgUrls).distinct().take(MAX_HEADER_EPG_URLS))

    private fun extractHeaderEpgUrls(attributes: Map<String, String>): List<String> {
        val rawValue = headerEpgAttributes
            .firstNotNullOfOrNull { key -> attributes[key]?.takeIf { it.isNotBlank() } }
            ?: return emptyList()

        return rawValue
            .split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_HEADER_EPG_URLS)
            .toList()
    }

    /**
     * Charset precedence is BOM, validated HTTP charset, then strict UTF-8 per line with a
     * Windows-1252 fallback. Windows-1252 preserves ISO-8859-1 text in the printable 0xA0-0xFF
     * range while also handling the legacy punctuation commonly found in provider playlists.
     */
    private fun playlistLines(inputStream: InputStream, declaredCharset: Charset?): PlaylistLineSource {
        val buffered = inputStream as? BufferedInputStream ?: BufferedInputStream(inputStream, 64 * 1024)
        buffered.mark(3)
        val first = buffered.read()
        val second = buffered.read()
        val third = buffered.read()
        buffered.reset()
        val (bomLength, bomCharset) = when {
            first == 0xEF && second == 0xBB && third == 0xBF -> 3 to Charsets.UTF_8
            first == 0xFF && second == 0xFE -> 2 to Charsets.UTF_16LE
            first == 0xFE && second == 0xFF -> 2 to Charsets.UTF_16BE
            else -> 0 to null
        }
        repeat(bomLength) { buffered.read() }
        val charset = bomCharset ?: validatedPlaylistCharset(declaredCharset)
        return if (charset != null) {
            val reader = BufferedReader(InputStreamReader(buffered, charset))
            PlaylistLineSource(reader, reader.lineSequence())
        } else {
            PlaylistLineSource(buffered, legacyFallbackLines(buffered))
        }
    }

    private fun validatedPlaylistCharset(charset: Charset?): Charset? {
        val normalized = charset?.name()?.uppercase() ?: return null
        return charset.takeIf {
            normalized in setOf(
                "UTF-8",
                "UTF-16LE",
                "UTF-16BE",
                "WINDOWS-1252",
                "ISO-8859-1",
                "US-ASCII"
            )
        }
    }

    private fun legacyFallbackLines(input: InputStream): Sequence<String> = sequence {
        val line = ByteArrayOutputStream(256)
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        fun decodeLine(): String {
            val bytes = line.toByteArray()
            return try {
                utf8Decoder.reset().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, WINDOWS_1252)
            }
        }

        // LF, CR and CRLF each terminate one line (same as BufferedReader.readLine on the
        // charset-declared path), so CR-only playlists split correctly and CRLF yields no
        // phantom empty line.
        val lf = 10
        val cr = 13
        var afterCr = false
        while (true) {
            val next = input.read()
            if (next == -1) {
                if (line.size() > 0) yield(decodeLine())
                break
            }
            if (next == lf && afterCr) {
                afterCr = false
                continue
            }
            afterCr = false
            if (next == lf || next == cr) {
                yield(decodeLine())
                line.reset()
                afterCr = next == cr
            } else {
                line.write(next)
            }
        }
    }

    private class PlaylistLineSource(
        private val closeable: Closeable,
        val lines: Sequence<String>
    ) : Closeable {
        override fun close() = closeable.close()
    }

    private fun parseStandaloneGroupTitle(line: String): String? {
        if (!line.startsWith(EXT_GRP_TAG, ignoreCase = true)) return null
        val suffix = line.substring(EXT_GRP_TAG.length).trimStart()
        val rawValue = when {
            suffix.startsWith(":") || suffix.startsWith("=") -> suffix.substring(1)
            else -> suffix
        }
        return rawValue.trim().trim('"').takeIf { it.isNotEmpty() }
    }

    private fun parseExtinf(line: String): ParsedExtinf? {
        val colonIndex = line.indexOf(':')
        if (colonIndex < 0 || colonIndex == line.lastIndex) return null
        val payload = line.substring(colonIndex + 1).trim()
        if (payload.isEmpty()) return null

        // A missing comma or an empty title is common with generators that only fill
        // tvg-name; keep the entry and fall back to tvg-name, then tvg-id. parseEntry falls
        // back further to the URL's last path segment.
        val commaIndex = findFirstUnquotedComma(payload)
        val metadata = if (commaIndex < 0) payload else payload.substring(0, commaIndex).trim()
        val title = if (commaIndex < 0) "" else payload.substring(commaIndex + 1).trim()

        val attributes = parseAttributes(metadata, findAttributeStart(metadata))
        val legacy = legacyIdentityExternalId(payload, line)
        val name = title
            .ifEmpty { attributes["tvg-name"]?.trim().orEmpty() }
            .ifEmpty { attributes["tvg-id"]?.trim().orEmpty() }
        return ParsedExtinf(
            name = name,
            durationSeconds = extractDuration(metadata),
            tvgId = attributes["tvg-id"].nullIfBlank(),
            tvgName = attributes["tvg-name"].nullIfBlank(),
            tvgLogo = attributes["tvg-logo"],
            groupTitle = attributes["group-title"].nullIfBlank(),
            tvgChno = attributes["tvg-chno"],
            tvgLanguage = attributes["tvg-language"],
            tvgCountry = attributes["tvg-country"],
            catchUp = attributes["catchup"],
            catchUpType = attributes["catchup-type"],
            catchUpDays = attributes["catchup-days"],
            tvgRec = attributes["tvg-rec"],
            catchUpSource = attributes["catchup-source"],
            catchUpCorrection = attributes["catchup-correction"],
            tvgShift = attributes["tvg-shift"],
            timeshift = attributes["timeshift"],
            userAgent = attributes["user-agent"],
            rating = attributes["rating"],
            year = attributes["year"],
            genre = attributes["genre"],
            identityExternalId = if (legacy != null) legacy.value else attributes["tvg-id"] ?: attributes["tvg-name"]
        )
    }

    /**
     * `tvg-id ?: tvg-name` exactly as the 1.2.8 parser produced it, or null when that parser
     * reads this line the same way as the current one (the caller then uses the current value).
     * Stored M3U identities are derived from this input, so a line whose reading changed (the
     * first token of an attribute-first `#EXTINF:tvg-id="x" ...` was dropped, a backslash
     * consumed the next character) must keep the 1.2.8 value, otherwise an upgrade re-keys it.
     */
    private fun legacyIdentityExternalId(payload: String, line: String): LegacyIdentity? {
        val firstTokenEnd = payload.indexOfFirst(0) { it.isWhitespace() }.let { if (it < 0) payload.length else it }
        val attributeFirst = !DURATION_TOKEN.matches(payload.substring(0, firstTokenEnd))
        if (!attributeFirst && line.indexOf('\\') < 0) return null
        val commaIndex = findFirstUnquotedComma(payload, legacyEscapes = true)
        val metadata = if (commaIndex < 0) payload else payload.substring(0, commaIndex).trim()
        val attributes = parseAttributes(metadata, legacyFindAttributeStart(metadata), legacyEscapes = true)
        return LegacyIdentity(attributes["tvg-id"] ?: attributes["tvg-name"])
    }

    private class LegacyIdentity(val value: String?)

    private fun String?.nullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

    private fun extractDuration(metadata: String): Int? {
        val attributeStart = findAttributeStart(metadata)
        val durationEnd = if (attributeStart >= 0) attributeStart else metadata.length
        return metadata.substring(0, durationEnd).trim().toIntOrNull()
    }

    /**
     * Index of the first attribute, or -1 when there is none. The first whitespace-delimited token
     * is the duration only when it is numeric (`-1`, `0`, `12.5`); `#EXTINF:tvg-id="x" ...,Name`
     * has no duration and its first token is already an attribute.
     */
    private fun findAttributeStart(metadata: String): Int {
        val length = metadata.length
        var index = 0
        while (index < length && !metadata[index].isWhitespace()) {
            index++
        }
        if (!DURATION_TOKEN.matches(metadata.substring(0, index))) {
            return if (length > 0) 0 else -1
        }
        while (index < length && metadata[index].isWhitespace()) {
            index++
        }
        return if (index < length) index else -1
    }

    private fun legacyFindAttributeStart(metadata: String): Int {
        val length = metadata.length
        var index = 0
        while (index < length && !metadata[index].isWhitespace()) index++
        while (index < length && metadata[index].isWhitespace()) index++
        return if (index < length) index else -1
    }

    private fun findFirstUnquotedComma(value: String, legacyEscapes: Boolean = false): Int {
        var inQuotes = false
        var i = 0
        while (i < value.length) {
            when {
                // 1.2.8 reading, identity only: a backslash inside quotes skips the next char.
                legacyEscapes && value[i] == '\\' && inQuotes && i + 1 < value.length -> i++
                // A quote preceded by a backslash is an escaped quote unless it ends the value.
                value[i] == '"' && inQuotes && i > 0 && value[i - 1] == '\\' &&
                    !backslashQuoteEndsValue(value, i) -> Unit
                value[i] == '"' -> inQuotes = !inQuotes
                value[i] == ',' && !inQuotes -> return i
            }
            i++
        }
        return -1
    }

    /**
     * M3U has no real escape convention, so backslashes are kept literally and only a backslash
     * followed by a double quote is special. Such a quote is an escaped quote, EXCEPT when it is
     * clearly the closing quote: end of line, a following comma, or whitespace followed by
     * another `key=` attribute. That keeps a value ending in a backslash (a Windows path)
     * followed by `group-title="X"` parsing as two attributes, while an inline escaped quote
     * pair followed by plain words stays inside the value.
     */
    private fun backslashQuoteEndsValue(content: String, quoteIndex: Int): Boolean {
        var i = quoteIndex + 1
        if (i >= content.length || content[i] == ',') return true
        if (!content[i].isWhitespace()) return false
        while (i < content.length && content[i].isWhitespace()) i++
        if (i >= content.length) return true
        val keyStart = i
        while (i < content.length && !content[i].isWhitespace() && content[i] != '=' && content[i] != '"') i++
        return i > keyStart && i < content.length && content[i] == '='
    }

    private fun String.indexOfFirst(startIndex: Int, predicate: (Char) -> Boolean): Int {
        for (i in startIndex until length) {
            if (predicate(this[i])) return i
        }
        return -1
    }

    private fun parseAttributes(
        content: String,
        startIndex: Int,
        legacyEscapes: Boolean = false
    ): Map<String, String> {
        val attributes = mutableMapOf<String, String>()
        if (startIndex < 0 || startIndex >= content.length) {
            return attributes
        }

        val length = content.length
        var index = startIndex
        while (index < length) {
            while (index < length && content[index].isWhitespace()) {
                index++
            }
            if (index >= length) {
                break
            }

            val keyStart = index
            while (index < length && !content[index].isWhitespace() && content[index] != '=') {
                index++
            }
            if (index <= keyStart) {
                break
            }
            val key = content.substring(keyStart, index).lowercase()

            while (index < length && content[index].isWhitespace()) {
                index++
            }
            if (index >= length || content[index] != '=') {
                while (index < length && !content[index].isWhitespace()) {
                    index++
                }
                continue
            }
            index++

            while (index < length && content[index].isWhitespace()) {
                index++
            }
            if (index >= length) {
                break
            }

            val value = if (content[index] == '"') {
                index++
                val sb = StringBuilder()
                while (index < length) {
                    val c = content[index]
                    if (legacyEscapes) {
                        // 1.2.8 reading, identity only: a backslash consumes the next character.
                        if (c == '"') break
                        if (c == '\\' && index + 1 < length) index++
                        sb.append(content[index])
                        index++
                        continue
                    }
                    if (c == '"') {
                        if (sb.isNotEmpty() && sb.last() == '\\' && !backslashQuoteEndsValue(content, index)) {
                            // Escaped quote: drop the escaping backslash, keep the quote.
                            sb.setLength(sb.length - 1)
                            sb.append('"')
                            index++
                            continue
                        }
                        break
                    }
                    // Backslashes are literal (a lone backslash before any other char stays).
                    sb.append(c)
                    index++
                }
                if (index < length && content[index] == '"') {
                    index++
                }
                sb.toString()
            } else {
                // Unquoted value — consume until the next known attribute key or end
                val valueStart = index
                var end = index
                while (end < length) {
                    if (content[end].isWhitespace()) {
                        val nextTokenStart = content.indexOfFirst(end) { !it.isWhitespace() }
                        if (nextTokenStart < 0) break
                        val eqPos = content.indexOf('=', nextTokenStart)
                        if (eqPos > nextTokenStart) {
                            val candidateKey = content.substring(nextTokenStart, eqPos).trim().lowercase()
                            if (candidateKey.isNotEmpty() && !candidateKey.any { it.isWhitespace() } && candidateKey in knownAttributes) {
                                break
                            }
                        }
                        end++
                    } else {
                        end++
                    }
                }
                index = end
                content.substring(valueStart, end).trim()
            }

            if (key.isNotBlank()) {
                attributes[key] = value
            }
        }

        return attributes
    }

    private fun splitStreamUrl(rawUrl: String): Pair<String, Map<String, String>> {
        val trimmed = rawUrl.trim()
        var searchFrom = 0
        while (true) {
            val separator = trimmed.indexOf('|', searchFrom)
            if (separator <= 0 || separator == trimmed.lastIndex) break
            val url = trimmed.substring(0, separator).trim()
            val headers = parseStreamUrlSuffixHeaders(trimmed.substring(separator + 1))
            if (url.isNotEmpty() && headers.isNotEmpty()) return url to headers
            searchFrom = separator + 1
        }
        return trimmed to emptyMap()
    }

    private fun parseStreamUrlSuffixHeaders(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        raw.split('&', '|').forEach { part ->
            if (part.isBlank()) return@forEach
            val separator = part.indexOf('=')
            if (separator <= 0) return emptyMap()
            val name = decodeSuffixComponent(part.substring(0, separator).trim())
            val value = decodeSuffixComponent(part.substring(separator + 1).trim())
            // An empty option such as `Referer=` is skipped; the others still apply.
            if (name.isEmpty() || value.isEmpty()) return@forEach
            result[name] = value
        }
        return result
    }

    private fun decodeSuffixComponent(value: String): String {
        if ('%' !in value) return value
        return runCatching {
            java.net.URLDecoder.decode(value.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }

    /**
     * Returns true if [url] is an acceptable stream entry URL.
     *
     * Delegates to the shared [StreamEntryUrlPolicy] (which detects control-separator
     * injection up to two encoding layers and enforces the allowed-scheme set) and
     * additionally rejects URLs that exceed the maximum safe length.
     */
    private fun isAllowedStreamUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.length > 8192) return false
        return StreamEntryUrlPolicy.isAllowed(trimmed)
    }

    /** True when an otherwise usable entry was rejected only because of its URL scheme. */
    private fun hasUnsupportedScheme(extinf: ParsedExtinf, url: String): Boolean {
        if (url.isBlank() || url.length > 8192) return false
        val scheme = StreamEntryUrlPolicy.schemeOf(url) ?: return false
        return !StreamEntryUrlPolicy.isAllowedScheme(scheme)
    }

    companion object {
        private val HLS_MANIFEST_TAGS = listOf("#EXT-X-TARGETDURATION", "#EXT-X-STREAM-INF")
        private const val EXT_GRP_TAG = "#EXTGRP"
        private const val MAX_PRE_DIRECTIVES = 64
        private val CATCH_UP_OFF_VALUES = setOf("none", "disabled", "off", "false", "0")
        private val DURATION_TOKEN = Regex("^-?\\d+(\\.\\d+)?$")

        /**
         * Stand-in line the importer's bounded stream emits in place of a line that exceeded the
         * line-length limit. The parser counts it as one invalid entry.
         */
        const val OVERLONG_LINE_MARKER = "#STREAMVAULT-OVERLONG-LINE"

        private val headerEpgAttributes = listOf(
            "x-tvg-url",
            "url-tvg",
            "tvg-url",
            "url-xml"
        )
        private const val MAX_HEADER_EPG_URLS = 8
        private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

        private val vodClassifier = M3uVodClassifier()

        /** Exposed for importers and tests; classification rules live in one deterministic source. */
        fun isVodEntry(entry: M3uEntry): Boolean = vodClassifier.classify(entry).isVod

        val knownAttributes = setOf(
            "tvg-id",
            "tvg-name",
            "tvg-logo",
            "group-title",
            "tvg-chno",
            "tvg-language",
            "tvg-country",
            "catchup",
            "catchup-type",
            "catchup-days",
            "catchup-source",
            "catchup-correction",
            "tvg-shift",
            "timeshift",
            "user-agent",
            "rating",
            "year",
            "genre"
        )
    }
}

/** Thrown for an HLS manifest given where a channel list is expected. */
class M3uLinkIsStreamException :
    IllegalStateException("This link is a single stream, not a playlist"),
    ProviderSetupDetailCarrier {
    override val detail: ProviderSetupDetail
        get() = ProviderSetupDetail.M3U_LINK_IS_STREAM
}
