package com.streamvault.data.parser

import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Stable, destination-independent identity for an M3U entry
 * (docs/review/PLAN-stable-content-identity.md section 5, "identity v2").
 *
 * - With a tvg-id (or tvg-name): `"$providerId|external=<tvg>|url=<urlKey>"`.
 * - Without one: `"$providerId|v2|url=<urlKey>"`; the title is not part of it, so a rename keeps
 *   the id.
 * - Movies always use the URL-only form: [MovieEntity] does not store the tvg-id, so the importer
 *   and [fromMovie] can only agree on an id that a movie row can recompute.
 *
 * The `legacy*` functions reproduce the v1 formula. They are used only by the one-time re-key
 * ([com.streamvault.data.sync.M3uIdentityRekeyer]) and the importer's legacy override lookup, and
 * go away with the v1 path (plan section 9, step 5).
 */
internal object M3uSourceIdentity {
    /** Value of `sync_metadata.m3u_identity_version` once a provider has been re-keyed. */
    const val CURRENT_VERSION = 2

    /** v1 strip list, kept verbatim for [legacyIdentity]. */
    private val legacyVolatileQueryKeys = setOf("token", "auth", "password", "username")

    /** Lowercase query parameter names stripped by [urlKey]; `x-amz-*` is matched by prefix. */
    private val volatileQueryKeys = setOf(
        "token", "auth", "password", "username", "user", "pass", "expires", "exp", "e", "st",
        "hash", "sig", "signature", "signed", "key", "ts", "wmsauthsign", "hdnts", "policy",
        "key-pair-id"
    )
    private const val VOLATILE_KEY_PREFIX = "x-amz-"

    /**
     * Names in [volatileQueryKeys] that many panels use to pick the stream (`play.php?key=101`).
     * They are kept, unless the value is a timestamp or a signature, to tell apart two entries of
     * one playlist that would otherwise merge ([CollisionResolver]). Signatures change on every
     * refresh and so would the id. Login and signature names stay stripped.
     */
    private val streamSelectorKeys = setOf("key", "ts", "st", "e", "user")
    private const val MAX_SELECTOR_LENGTH = 15

    private val epochSecondsShape = Regex("\\d{10}")
    private val epochMillisShape = Regex("\\d{13}")
    private val hexTokenShape = Regex("[0-9a-fA-F]{24,}")
    private val base64TokenShape = Regex("[A-Za-z0-9+/_-]{24,}={0,2}")
    private val digit = Regex("\\d")
    private val letter = Regex("[A-Za-z]")

    // Epoch-shaped values are volatile only when they are plausible timestamps (2001..2100), so a
    // ten-digit numeric content id outside that range still tells two streams apart.
    private const val MIN_EPOCH_SECONDS = 1_000_000_000L
    private const val MAX_EPOCH_SECONDS = 4_102_444_800L

    /**
     * [stripShapes] = false keeps query values that are only volatile by shape (hex / base64 /
     * epoch), see [urlKey]. The importer uses it solely for an entry whose default identity
     * collides with a different URL earlier in the same playlist ([CollisionResolver]).
     */
    // Entry identity is derived from M3uEntry.identityExternalId (the raw `tvg-id ?: tvg-name`),
    // not from the blank-normalized tvgId/tvgName used for EPG mapping: normalizing must not
    // re-key channels whose tvg-id was blank.
    fun fromEntry(providerId: Long, entry: M3uParser.M3uEntry, stripShapes: Boolean = true): String =
        hex(identity(providerId, entry.identityExternalId, entry.identityUrl, stripShapes))

    fun stableLongId(providerId: Long, entry: M3uParser.M3uEntry, stripShapes: Boolean = true): Long =
        longFromIdentity(identity(providerId, entry.identityExternalId, entry.identityUrl, stripShapes))

    /** Source key of [entry] when it is imported as a movie (URL only, see the class comment). */
    fun movieSourceKey(providerId: Long, entry: M3uParser.M3uEntry, stripShapes: Boolean = true): String =
        hex(identity(providerId, null, entry.identityUrl, stripShapes))

    /** Stream id of [entry] when it is imported as a movie (URL only, see the class comment). */
    fun movieStableLongId(providerId: Long, entry: M3uParser.M3uEntry, stripShapes: Boolean = true): Long =
        longFromIdentity(identity(providerId, null, entry.identityUrl, stripShapes))

    /** Identity of one entry in both its live and movie forms. */
    data class EntryIds(
        val sourceKey: String,
        val sourceStableId: Long,
        val movieSourceKey: String,
        val movieStableId: Long
    )

    /**
     * Per-playlist guard against stripping merging two different URLs into one identity
     * (AceStream `?id=<40-hex>`, `?file=<md5>`, `?channelId=<uuid>`, `?key=101`...).
     *
     * Every entry gets its normal v2 identity, so existing identities never change. Only when
     * that identity was already taken, in the id space the entry is imported under (live or
     * movie), by an earlier entry with a different shape-preserving URL key does the later entry
     * switch to the identity that keeps shape-only parameters, or, if that is taken as well, the
     * [streamSelectorKeys] too, and only that id space switches.
     * Those later entries were previously dropped as duplicates, so no stored row or user content
     * exists under the new key. A clash in the space the entry is not imported under is ignored:
     * a live channel must keep its id when only its movie-form id clashes. Not thread-safe;
     * create one per import attempt.
     *
     * Use [peek] to read the ids (for the override lookup) before the entry is classified, then
     * [claim] once the entry is actually imported. The map stores a 64-bit hash of the strict URL
     * key instead of the string, so it stays small on very large playlists.
     */
    class CollisionResolver(private val providerId: Long) {
        private val liveSeen = HashMap<Long, Long>()
        private val movieSeen = HashMap<Long, Long>()

        /** Ids of [entry] given what was claimed so far; records nothing. */
        fun peek(entry: M3uParser.M3uEntry): EntryIds {
            val strictHash = strictHash(entry)
            val live = freeIdentity(liveSeen, entry.identityExternalId, entry.identityUrl, strictHash)
            val movie = freeIdentity(movieSeen, null, entry.identityUrl, strictHash)
            return EntryIds(
                sourceKey = hex(live),
                sourceStableId = longFromIdentity(live),
                movieSourceKey = hex(movie),
                movieStableId = longFromIdentity(movie)
            )
        }

        /** The least specific identity not claimed by a different URL. */
        private fun freeIdentity(
            seen: Map<Long, Long>,
            externalId: String?,
            url: String,
            strictHash: Long
        ): String {
            fun isTaken(candidate: String) =
                seen[longFromIdentity(candidate)]?.let { it != strictHash } == true
            val default = identity(providerId, externalId, url)
            if (!isTaken(default)) return default
            val withShapes = identity(providerId, externalId, url, stripShapes = false)
            if (!isTaken(withShapes)) return withShapes
            return identity(providerId, externalId, url, stripShapes = false, keepSelectors = true)
        }

        /** Records that [entry] is imported as a live channel ([asMovie] false) or a movie. */
        fun claim(entry: M3uParser.M3uEntry, asMovie: Boolean): EntryIds {
            val ids = peek(entry)
            val strictHash = strictHash(entry)
            if (asMovie) movieSeen.putIfAbsent(ids.movieStableId, strictHash)
            else liveSeen.putIfAbsent(ids.sourceStableId, strictHash)
            return ids
        }

        private fun strictHash(entry: M3uParser.M3uEntry): Long {
            val strictUrl = urlKey(entry.identityUrl, stripShapes = false, keepSelectors = true)
                ?: entry.identityUrl.trim()
            // FNV-1a, 64 bit.
            var hash = -0x340d631b7bdddcdbL
            for (ch in strictUrl) {
                hash = (hash xor ch.code.toLong()) * 0x100000001b3L
            }
            return hash
        }
    }

    fun fromChannel(channel: ChannelEntity): String =
        hex(identity(channel.providerId, channel.epgChannelId, channel.streamUrl))

    fun fromMovie(movie: MovieEntity): String =
        hex(identity(movie.providerId, null, movie.streamUrl))

    /** v2 stream id of a stored row; [externalId] is `channels.epg_channel_id`, null for movies. */
    fun stableLongIdOf(providerId: Long, externalId: String?, url: String): Long =
        longFromIdentity(identity(providerId, externalId, url))

    /** v2 source key of a stored row; [externalId] is `channels.epg_channel_id`, null for movies. */
    fun sourceKeyOf(providerId: Long, externalId: String?, url: String): String =
        hex(identity(providerId, externalId, url))

    /** v1 source key (`tvgId ?: tvgName`, URL and title), for the legacy override lookup. */
    fun legacySourceKey(providerId: Long, externalId: String?, url: String, title: String): String =
        hex(legacyIdentity(providerId, externalId, url, title))

    /** v1 stream id, for the one-time re-key and the legacy override lookup. */
    fun legacyStableLongId(providerId: Long, externalId: String?, url: String, title: String): Long =
        longFromIdentity(legacyIdentity(providerId, externalId, url, title))

    fun groupKey(groupTitle: String?): String = normalize(groupTitle.orEmpty())

    /**
     * Stable id for a repeat of [streamId] listed in another category. The input is
     * domain-separated from [identity], so it cannot coincide with an entry's own id.
     */
    fun groupCopyStreamId(providerId: Long, streamId: Long, categoryId: Long?): Long =
        longFromIdentity("$providerId|group-copy|stream=$streamId|category=${categoryId ?: "none"}")

    /**
     * Comparison key for a stream URL (docs/review/PLAN-stable-content-identity.md section 5):
     * scheme and host lowercased, default port dropped, path kept, fragment dropped, query
     * parameters sorted and the volatile ones stripped, by name (case-insensitive) or by value
     * shape (plausible 10/13-digit epochs, hex or base64 tokens of 24+ characters mixing letters
     * and digits). Feeds the v2 identities above and the binder / restore URL matching.
     * Returns null for a blank URL.
     */
    fun urlKey(url: String?, stripShapes: Boolean = true, keepSelectors: Boolean = false): String? {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val parsed = URI(trimmed)
            val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return trimmed.substringBefore('#')
            buildString {
                append(scheme)
                append("://")
                val host = parsed.host?.lowercase(Locale.ROOT)
                if (host != null) {
                    append(host)
                    parsed.port.takeIf { it > 0 && it != defaultPorts[scheme] }?.let { append(':').append(it) }
                } else {
                    // Single-label hex hashes starting with a digit (e.g. acestream://<40-hex>)
                    // are parsed by java.net.URI as rawAuthority with host == null.
                    append(parsed.rawAuthority?.lowercase(Locale.ROOT).orEmpty())
                }
                append(parsed.rawPath.orEmpty())
                parsed.rawQuery
                    ?.split('&')
                    ?.filter { pair -> pair.isNotEmpty() && !isVolatileParameter(pair, stripShapes, keepSelectors) }
                    ?.sorted()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { append('?').append(it.joinToString("&")) }
            }
        }.getOrElse { trimmed.substringBefore('#') }
    }

    private fun isVolatileParameter(rawPair: String, stripShapes: Boolean, keepSelectors: Boolean): Boolean {
        val name = rawPair.substringBefore('=').lowercase(Locale.ROOT)
        if (keepSelectors && name in streamSelectorKeys) {
            val selector = rawPair.substringAfter('=', "")
            return isEpochShaped(selector) || selector.length > MAX_SELECTOR_LENGTH
        }
        if (name in volatileQueryKeys || name.startsWith(VOLATILE_KEY_PREFIX)) return true
        if (!stripShapes) return false
        val rawValue = rawPair.substringAfter('=', "")
        if (rawValue.isEmpty()) return false
        val value = runCatching { URLDecoder.decode(rawValue.replace("+", "%2B"), "UTF-8") }.getOrDefault(rawValue)
        return isEpochShaped(value) || isTokenShaped(value)
    }

    private fun isEpochShaped(value: String): Boolean = when {
        epochSecondsShape.matches(value) -> value.toLong() in MIN_EPOCH_SECONDS..MAX_EPOCH_SECONDS
        epochMillisShape.matches(value) -> value.toLong() / 1_000L in MIN_EPOCH_SECONDS..MAX_EPOCH_SECONDS
        else -> false
    }

    // A long hex/base64 value is a token only when it mixes letters and digits, so long readable
    // slugs ("worldnewsinternationalhd") are kept.
    private fun isTokenShaped(value: String): Boolean =
        (hexTokenShape.matches(value) || base64TokenShape.matches(value)) &&
            digit.containsMatchIn(value) && letter.containsMatchIn(value)

    private val defaultPorts = mapOf("http" to 80, "https" to 443)

    private fun hex(identity: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    private fun longFromIdentity(identity: String): Long {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        var result = 0L
        repeat(8) { index -> result = (result shl 8) or (digest[index].toLong() and 0xff) }
        return (result and Long.MAX_VALUE).coerceAtLeast(1L)
    }

    private fun identity(
        providerId: Long,
        externalId: String?,
        url: String,
        stripShapes: Boolean = true,
        keepSelectors: Boolean = false
    ): String {
        val normalizedExternalId = externalId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val key = urlKey(url, stripShapes, keepSelectors) ?: url.trim()
        return if (normalizedExternalId.isNotBlank()) {
            // Same shape as v1, so a tvg-id entry whose URL has no volatile parameter, default
            // port or unsorted query keeps its v1 id.
            "$providerId|external=$normalizedExternalId|url=$key"
        } else {
            "$providerId|v2|url=$key"
        }
    }

    private fun legacyIdentity(providerId: Long, externalId: String?, url: String, title: String): String {
        val normalizedExternalId = externalId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (normalizedExternalId.isNotBlank()) {
            "$providerId|external=$normalizedExternalId|url=${legacyCanonicalUrl(url, stripVolatileQueryParams = true)}"
        } else {
            "$providerId|url=${legacyCanonicalUrl(url)}|title=${normalize(title)}"
        }
    }

    private fun legacyCanonicalUrl(url: String, stripVolatileQueryParams: Boolean = false): String = runCatching {
        val parsed = URI(url)
        buildString {
            append(parsed.scheme?.lowercase(Locale.ROOT).orEmpty())
            append("://")
            val host = parsed.host?.lowercase(Locale.ROOT)
            if (host != null) {
                append(host)
                parsed.port.takeIf { it > 0 }?.let { append(':').append(it) }
            } else {
                append(parsed.rawAuthority?.lowercase(Locale.ROOT).orEmpty())
            }
            append(parsed.rawPath.orEmpty())
            val query = if (stripVolatileQueryParams) {
                parsed.rawQuery
                    ?.split('&')
                    ?.filter { pair ->
                        pair.substringBefore('=').lowercase(Locale.ROOT) !in legacyVolatileQueryKeys
                    }
                    ?.takeIf { it.isNotEmpty() }
                    ?.joinToString("&")
            } else {
                parsed.rawQuery
            }
            query?.takeIf { it.isNotEmpty() }?.let { append('?').append(it) }
        }
    }.getOrElse { url.substringBefore('#') }

    private fun normalize(value: String): String = value
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
}
