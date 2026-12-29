package com.streamvault.domain.sync

/**
 * Stable codes for warnings and progress lines produced by the sync pipelines.
 *
 * The sync pipeline carries these as plain strings (callbacks, `SyncState.Partial.warnings`, persisted
 * job text), so a message is encoded as `[sm:CODE|arg|arg] English text` by [SyncMessages.encode]. The
 * bracketed token is the contract; presentation maps a decoded code to a localized string and never renders
 * [english]. The English text after the token is diagnostic only (logs, plugins) and is what [SyncMessages.english]
 * returns. Text without a token (old rows, third-party text) decodes to null and callers fall back to it.
 *
 * Arguments are substituted into [english] with `%1$s`, `%2$s`, ... Section arguments are one of
 * [SyncMessages.SECTION_LIVE], [SyncMessages.SECTION_MOVIES], [SyncMessages.SECTION_SERIES] and
 * [SyncMessages.SECTION_EPG] so UI code does not have to match English labels.
 */
enum class SyncMessageCode(val english: String) {
    // Progress lines.
    PROGRESS_STARTING("Starting..."),
    PROGRESS_CONNECTING_SERVER("Connecting to server..."),
    PROGRESS_CONNECTING_PORTAL("Connecting to portal..."),
    PROGRESS_LOADING_CATEGORIES("Loading %1\$s categories..."),
    PROGRESS_DOWNLOADING_SECTION("Downloading %1\$s..."),
    PROGRESS_DOWNLOADING_BY_CATEGORY("Downloading %1\$s by category..."),
    PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT("Downloading %1\$s by category %2\$s/%3\$s..."),
    PROGRESS_RETRYING_SECTION("Retrying %1\$s..."),
    PROGRESS_RETRYING_FAILED_CATEGORIES("Retrying failed Live TV categories %1\$s/%2\$s..."),
    PROGRESS_JELLYFIN_LOADING_MOVIES("Loading Jellyfin movies..."),
    PROGRESS_JELLYFIN_LOADING_SERIES("Loading Jellyfin series..."),
    PROGRESS_JELLYFIN_IMPORTING("Importing Jellyfin library..."),
    PROGRESS_JELLYFIN_RETRY_MOVIES("Retrying Jellyfin movies..."),
    PROGRESS_JELLYFIN_RETRY_SERIES("Retrying Jellyfin series..."),
    PROGRESS_DOWNLOADING_PLAYLIST("Downloading Playlist..."),
    PROGRESS_PARSING_PLAYLIST("Parsing Playlist..."),
    PROGRESS_IMPORTED_ENTRIES("Imported %1\$s playlist entries..."),
    PROGRESS_DOWNLOADING_EPG("Downloading EPG..."),
    PROGRESS_DOWNLOADING_PORTAL_EPG("Downloading portal EPG... %1\$s of %2\$s"),
    PROGRESS_GUIDE_DISABLED("Guide data disabled for this provider."),
    PROGRESS_RESOLVING_PROVIDER_EPG_MAPPINGS("Resolving provider EPG mappings..."),
    PROGRESS_RESOLVING_EPG_MAPPINGS("Resolving EPG mappings..."),
    PROGRESS_REFRESHING_EXTERNAL_EPG("Refreshing external EPG sources..."),
    PROGRESS_RESUMING_INDEX("Resuming %1\$s index..."),
    PROGRESS_QUEUEING_INDEX("Queueing %1\$s index..."),
    PROGRESS_PREPARING_SECTION("Preparing %1\$s..."),
    PROGRESS_LOADING_LIVE_CHANNELS("Loading live channels..."),
    PROGRESS_LOADING_LIVE_CHANNELS_COUNT("Loading live channels... %1\$s imported"),
    PROGRESS_BULK_LIVE_SLOW("Bulk live request is slow; loading categories instead..."),
    PROGRESS_RESTORING_BACKUP("Restoring backup choices..."),
    PROGRESS_MARKING_INDEX_STALE("Marking existing index rows stale..."),
    PROGRESS_PREPARING_LIVE_INDEX("Preparing Live TV index..."),
    PROGRESS_PREPARING_INDEX_REBUILD("Preparing index rebuild..."),
    PROGRESS_LOADING_CATEGORY("Loading %1\$s..."),
    PROGRESS_INDEXING_SECTION("Indexing %1\$s..."),
    PROGRESS_INDEXING_CATEGORY("Indexing %1\$s: %2\$s"),
    PROGRESS_LOADING_LIVE_TV("Loading Live TV channels..."),
    PROGRESS_LOADING_LIVE_TV_COUNT("Loading Live TV channels...\nChannels processed: %1\$s"),
    PROGRESS_SAVING_LIVE_TV("Saving Live TV channels..."),
    PROGRESS_LIVE_TV_READY("Live TV ready."),

    // Warnings.
    WARN_SERVER_RETRY_LATER("The server asked the app to wait before loading more. Minutes left: %1\$s."),
    WARN_M3U_EPG_URL_TOO_LONG("Ignored over-long EPG URL from playlist header."),
    WARN_M3U_EPG_URL_UNSUPPORTED("Ignored unsupported EPG URL from playlist header."),
    WARN_M3U_INSECURE_STREAMS("Ignored %1\$s insecure playlist stream URL(s)."),
    WARN_M3U_SKIPPED_SERIES_EPISODES("Skipped %1\$s series episodes. Add this account as Xtream Codes to see series."),
    WARN_M3U_CLASSIFICATION_FAILED("Could not classify a playlist entry: %1\$s"),
    WARN_M3U_EPG_SOURCE_REMOVE_FAILED("Could not remove outdated playlist EPG source: %1\$s"),
    WARN_M3U_EPG_SOURCE_ADD_FAILED("Could not add playlist EPG source %1\$s: %2\$s"),
    WARN_M3U_EPG_SOURCE_ASSIGN_FAILED("Could not assign playlist EPG source %1\$s: %2\$s"),
    WARN_M3U_EPG_SOURCE_CONFIGURE_FAILED("Could not configure playlist EPG source %1\$s: %2\$s"),
    WARN_EPG_URL_INVALID("%1\$s"),
    WARN_EPG_ZERO_PROGRAMS("EPG imported zero programs; live guide may require provider fallback."),
    WARN_EPG_XMLTV_FAILED("EPG XMLTV sync failed: %1\$s"),
    WARN_EPG_SYNC_FAILED("EPG sync failed"),
    WARN_EPG_NO_MATCHING_IDS("No guide channel IDs matched your channels. Programmes skipped: %1\$s"),
    WARN_PORTAL_XMLTV_INVALID("Portal XMLTV URL is invalid; using the Stalker portal guide instead."),
    WARN_PORTAL_XMLTV_ZERO("Portal XMLTV imported zero programs; using the Stalker portal guide instead."),
    WARN_PORTAL_XMLTV_FAILED("Portal XMLTV sync failed (%1\$s); using the Stalker portal guide instead."),
    WARN_STALKER_GUIDE_NO_CHANNEL_IDS("Stalker portal guide sync skipped because no valid guide channel IDs were available."),
    WARN_STALKER_GUIDE_RATE_LIMITED("Stalker portal rate limit reached; remaining guide requests were cancelled."),
    WARN_STALKER_GUIDE_ZERO("Stalker portal guide import returned zero programs."),
    WARN_STALKER_GUIDE_PARTIAL("Stalker portal guide imported %1\$s programs, but %2\$s channels failed (%3\$s)."),
    WARN_STALKER_GUIDE_WINDOWED(
        "Portal EPG fallback was limited to %1\$s channels this run; later background runs rotate through the remaining channels."
    ),
    WARN_STALKER_GUIDE_INCOMPLETE(
        "Stalker portal guide import looked incomplete (%1\$s programs across %2\$s channels); preserved untouched prior guide data for the rest."
    ),
    WARN_EXTERNAL_EPG_REFRESH_FAILED("External EPG source refresh failed."),
    WARN_EXTERNAL_EPG_RESOLUTION_FAILED("External EPG resolution failed."),
    WARN_INDEX_REBUILD_NOT_QUEUED("%1\$s index rebuild could not be queued."),
    WARN_INDEXING_FAILED("%1\$s indexing failed: %2\$s"),
    WARN_INDEXING_PARTIAL("%1\$s indexing completed partially."),
    WARN_LIVE_CATEGORIES_RECOVERED_BULK("Live categories failed; recovered using bulk live channels."),
    WARN_LIVE_BULK_RECOVERED_PER_CATEGORY("Bulk live request failed; recovered using per-category live fetches."),
    WARN_LIVE_CATEGORY_BULK_UNAVAILABLE("Live category-bulk strategy was unavailable because no categories were returned."),
    WARN_LIVE_SEQUENTIAL_MODE("Live category sync downgraded to sequential mode after provider stress signals."),
    WARN_SECTION_RECOVERY_ABORTED("%1\$s recovery stopped early after repeated provider stress signals; keeping recovered results."),
    WARN_FULL_CATALOG_TOO_LARGE("%1\$s full catalog was too large for one request, so sync continued with a safer segmented mode."),
    WARN_FULL_CATALOG_FAILED("%1\$s full catalog request failed, so sync continued with a safer fallback mode."),
    WARN_CATEGORY_TOO_LARGE("%1\$s category '%2\$s' was too large to load safely."),
    WARN_CATEGORY_FAILED("%1\$s category '%2\$s' failed: %3\$s"),
    WARN_CATEGORY_TRUNCATED("%1\$s category \"%2\$s\" has more items than can be loaded; showing the first %3\$s."),
    WARN_LIVE_NONE_VOD_ONLY("Live TV provider exposed no live channels; continuing with VOD and series only."),
    WARN_LIVE_EMPTY_KEEPING("Live TV refresh returned an empty valid catalog; keeping previous channel library."),
    WARN_LIVE_UNFETCHED_VOD_ONLY("Live TV could not be fetched; continuing with VOD and series only."),
    WARN_LIVE_DEGRADED_KEEPING("Live TV sync degraded; keeping previous channel library."),
    WARN_SECTION_CATEGORIES_RETRY_LATER("%1\$s categories could not be loaded; %2\$s indexing will retry later."),
    WARN_SECTION_CATEGORIES_REJECTED("%1\$s categories were rejected; check provider credentials before retrying."),
}

/** A decoded sync message: [code] plus its [args]. */
data class SyncMessage(val code: SyncMessageCode, val args: List<String>) {
    /** English diagnostic text. Never shown in the UI. */
    val english: String
        get() = SyncMessages.render(code, args)
}

object SyncMessages {
    const val SECTION_LIVE = "LIVE"
    const val SECTION_MOVIES = "MOVIES"
    const val SECTION_SERIES = "SERIES"
    const val SECTION_EPG = "EPG"

    private val TOKEN = Regex("^\\[sm:([A-Z0-9_]+)((?:\\|[^|\\]]*)*)]\\s?(.*)$", RegexOption.DOT_MATCHES_ALL)

    /** Encodes [code] with [args] as `[sm:CODE|arg...] English`. */
    fun encode(code: SyncMessageCode, vararg args: Any?): String {
        val clean = args.map { clean(it?.toString().orEmpty()) }
        val token = buildString {
            append("[sm:").append(code.name)
            clean.forEach { append('|').append(it) }
            append(']')
        }
        return token + " " + render(code, clean)
    }

    /** The structured message in [raw], or null for untokenized text (old rows, foreign text). */
    fun decode(raw: String?): SyncMessage? {
        val match = TOKEN.matchEntire(raw ?: return null) ?: return null
        val code = SyncMessageCode.entries.firstOrNull { it.name == match.groupValues[1] } ?: return null
        val args = match.groupValues[2].split('|').drop(1)
        return SyncMessage(code, args)
    }

    /** Codes that only inform the user about a refresh which still completed in full. */
    val NOTICE_CODES: Set<SyncMessageCode> = setOf(
        SyncMessageCode.WARN_M3U_INSECURE_STREAMS,
        SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES,
        // These say how the channels were loaded. A category that failed or was cut short has a
        // warning of its own.
        SyncMessageCode.WARN_LIVE_BULK_RECOVERED_PER_CATEGORY,
        SyncMessageCode.WARN_LIVE_SEQUENTIAL_MODE,
    )

    /** True when [raw] is an informational notice rather than a sign of an incomplete refresh. */
    fun isNotice(raw: String?): Boolean = decode(raw)?.code in NOTICE_CODES

    /** English text of [raw]: the rendered text of a tokenized message, or [raw] itself. */
    fun english(raw: String): String = decode(raw)?.english ?: raw

    /** Maps an English section label produced by the sync pipeline to a section argument. */
    fun section(label: String): String = when (label.trim().lowercase()) {
        "live tv", "live" -> SECTION_LIVE
        "movies", "movie" -> SECTION_MOVIES
        "series" -> SECTION_SERIES
        "epg" -> SECTION_EPG
        else -> label
    }

    internal fun sectionLabel(argument: String): String = when (argument) {
        SECTION_LIVE -> "Live TV"
        SECTION_MOVIES -> "Movies"
        SECTION_SERIES -> "Series"
        SECTION_EPG -> "EPG"
        else -> argument
    }

    internal fun render(code: SyncMessageCode, args: List<String>): String {
        val resolved = args.map { sectionLabelIfToken(it) }
        var text = code.english
        resolved.forEachIndexed { index, value -> text = text.replace("%${index + 1}\$s", value) }
        return text
    }

    private fun sectionLabelIfToken(value: String): String =
        if (value == SECTION_LIVE || value == SECTION_MOVIES || value == SECTION_SERIES || value == SECTION_EPG) {
            sectionLabel(value)
        } else value

    private fun clean(value: String): String =
        value.replace('|', '/').replace(']', ')').replace('\n', ' ').replace('\r', ' ')
}
