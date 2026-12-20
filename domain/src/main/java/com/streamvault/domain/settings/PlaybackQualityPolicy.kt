package com.streamvault.domain.settings

/** Product profile used as the global starting point for adaptive video selection. */
enum class PlaybackQualityProfile {
    AUTO,
    DATA_SAVER,
    BALANCED,
    CUSTOM
}

/** A maximum video height and advertised video bitrate. Null means no limit in that dimension. */
data class PlaybackQualityLimit(
    val maxVideoHeight: Int? = null,
    val maxVideoBitrateBps: Long? = null
) {
    fun normalized(): PlaybackQualityLimit = copy(
        maxVideoHeight = maxVideoHeight?.takeIf { it > 0 },
        maxVideoBitrateBps = maxVideoBitrateBps?.takeIf { it > 0L }
    )

    companion object {
        val NONE = PlaybackQualityLimit()
    }
}

/**
 * Persisted global quality controls. The existing Wi-Fi and Ethernet height values remain the
 * source of truth for those limits so upgrading does not duplicate or lose their settings.
 */
data class PlaybackQualityPreferences(
    val profile: PlaybackQualityProfile = PlaybackQualityProfile.AUTO,
    val customLimit: PlaybackQualityLimit = PlaybackQualityLimit.NONE,
    val wifiLimit: PlaybackQualityLimit = PlaybackQualityLimit.NONE,
    val ethernetLimit: PlaybackQualityLimit = PlaybackQualityLimit.NONE
) {
    fun normalized(): PlaybackQualityPreferences = copy(
        customLimit = customLimit.normalized(),
        wifiLimit = wifiLimit.normalized(),
        ethernetLimit = ethernetLimit.normalized()
    )

    fun profileLimit(): PlaybackQualityLimit = when (profile) {
        PlaybackQualityProfile.AUTO -> PlaybackQualityLimit.NONE
        PlaybackQualityProfile.DATA_SAVER -> PlaybackQualityLimit(480, 2_000_000L)
        PlaybackQualityProfile.BALANCED -> PlaybackQualityLimit(720, 4_000_000L)
        PlaybackQualityProfile.CUSTOM -> customLimit.normalized()
    }

    fun connectionLimit(connection: PlaybackConnectionType): PlaybackQualityLimit? = when (connection) {
        PlaybackConnectionType.WIFI -> wifiLimit.normalized()
        PlaybackConnectionType.ETHERNET -> ethernetLimit.normalized()
        PlaybackConnectionType.UNCLASSIFIED,
        PlaybackConnectionType.OFFLINE -> null
    }
}

enum class PlaybackConnectionType {
    WIFI,
    ETHERNET,
    UNCLASSIFIED,
    OFFLINE
}

/**
 * One field of a saved limit. Inherit keeps the less specific value, NoAdditionalLimit means no user limit
 * at all for this scope (the stored name predates that meaning), and Maximum replaces it.
 */
sealed interface QualityLimitOverride<out T> {
    data object Inherit : QualityLimitOverride<Nothing>
    data object NoAdditionalLimit : QualityLimitOverride<Nothing>
    data class Maximum<T>(val value: T) : QualityLimitOverride<T>
}

data class ScopedPlaybackQualityPreference(
    val maxVideoHeight: QualityLimitOverride<Int> = QualityLimitOverride.Inherit,
    val maxVideoBitrateBps: QualityLimitOverride<Long> = QualityLimitOverride.Inherit
)

/**
 * Durable preference identity. Content keys are provider supplied stable references, never local
 * Room row ids, so they can later be mapped safely during portable backup restore.
 */
data class PlaybackQualityPreferenceScope(
    val providerId: Long,
    val type: PlaybackQualityPreferenceScopeType,
    val key: String,
    val identityVersion: Int = 1
) {
    fun isValid(): Boolean = providerId > 0L && identityVersion > 0 && key.length <= MAX_KEY_LENGTH &&
        key == key.trim() && key.none { it.isISOControl() } && when (type) {
        PlaybackQualityPreferenceScopeType.PROVIDER_DEFAULT -> key == PROVIDER_DEFAULT_KEY
        else -> key.isNotBlank()
    }

    companion object {
        const val PROVIDER_DEFAULT_KEY = "default"

        /** One version (HD, 4K, ...) of a live channel. */
        fun liveChannel(providerId: Long, streamId: Long): PlaybackQualityPreferenceScope? =
            streamId.takeIf { it > 0L }?.let {
                PlaybackQualityPreferenceScope(
                    providerId, PlaybackQualityPreferenceScopeType.LIVE_REMOTE_CHANNEL, it.toString()
                )
            }?.takeIf { it.isValid() }

        /**
         * All versions of a live channel, as limits were saved before each version had its own. The normalizer
         * prefixes the group with the local provider row id; dropping it keeps the key valid after a restore.
         */
        fun liveChannelGroup(providerId: Long, logicalGroupId: String?): PlaybackQualityPreferenceScope? {
            val group = logicalGroupId?.trim()?.takeIf(String::isNotBlank) ?: return null
            val key = group.removePrefix("${providerId}_").takeIf(String::isNotBlank) ?: group
            return PlaybackQualityPreferenceScope(
                providerId, PlaybackQualityPreferenceScopeType.LIVE_CHANNEL_GROUP, key
            ).takeIf { it.isValid() }
        }
        private const val MAX_KEY_LENGTH = 512

        fun providerDefault(providerId: Long) = PlaybackQualityPreferenceScope(
            providerId = providerId,
            type = PlaybackQualityPreferenceScopeType.PROVIDER_DEFAULT,
            key = PROVIDER_DEFAULT_KEY
        )
    }
}

enum class PlaybackQualityPreferenceScopeType(val storageValue: String) {
    PROVIDER_DEFAULT("provider_default"),
    LIVE_CHANNEL_GROUP("live_channel_group"),
    LIVE_REMOTE_CHANNEL("live_remote_channel"),
    MOVIE("movie"),
    SERIES("series");

    companion object {
        fun fromStorage(value: String): PlaybackQualityPreferenceScopeType? =
            entries.firstOrNull { it.storageValue == value }
    }
}

enum class PlaybackQualityConstraintSource {
    PROFILE,
    CONNECTION,
    PROVIDER_DEFAULT,
    CONTENT_PREFERENCE,
    TEMPORARY_SELECTION,
    COMPATIBILITY_MODE,
    MULTIVIEW,
    DECODER_PRESSURE
}

data class PlaybackQualityConstraint(
    val source: PlaybackQualityConstraintSource,
    val limit: PlaybackQualityLimit
)

data class PlaybackQualityPolicyInput(
    val preferences: PlaybackQualityPreferences,
    val connection: PlaybackConnectionType = PlaybackConnectionType.UNCLASSIFIED,
    val providerDefault: ScopedPlaybackQualityPreference? = null,
    val contentPreference: ScopedPlaybackQualityPreference? = null,
    val temporarySelection: ScopedPlaybackQualityPreference? = null,
    val runtimeConstraints: List<PlaybackQualityConstraint> = emptyList()
)

data class ResolvedPlaybackQualityPolicy(
    val limit: PlaybackQualityLimit,
    /** The constraints that decided [limit], each holding only the fields it decided. */
    val constraints: List<PlaybackQualityConstraint>
) {
    /** Which setting decided the height limit, or null without one. */
    val heightSource: PlaybackQualityConstraintSource?
        get() = limit.maxVideoHeight?.let { height ->
            constraints.firstOrNull { it.limit.maxVideoHeight == height }?.source
        }

    /** Which setting decided the bitrate limit, or null without one. */
    val bitrateSource: PlaybackQualityConstraintSource?
        get() = limit.maxVideoBitrateBps?.let { bitrate ->
            constraints.firstOrNull { it.limit.maxVideoBitrateBps == bitrate }?.source
        }
}

/**
 * Pure policy resolver shared by storage, settings, recordings and player adapters.
 *
 * The most specific user setting wins per field: temporary, then channel or title, then provider, then the
 * lower of the general profile and connection limits. Runtime constraints (Multiview, compatibility decoder)
 * can only lower the result.
 */
object PlaybackQualityPolicyResolver {
    fun resolve(input: PlaybackQualityPolicyInput): ResolvedPlaybackQualityPolicy {
        val preferences = input.preferences.normalized()
        val general = listOfNotNull(
            PlaybackQualityConstraint(PlaybackQualityConstraintSource.PROFILE, preferences.profileLimit()),
            preferences.connectionLimit(input.connection)?.let {
                PlaybackQualityConstraint(PlaybackQualityConstraintSource.CONNECTION, it)
            }
        )
        val scoped = listOf(
            PlaybackQualityConstraintSource.TEMPORARY_SELECTION to input.temporarySelection,
            PlaybackQualityConstraintSource.CONTENT_PREFERENCE to input.contentPreference,
            PlaybackQualityConstraintSource.PROVIDER_DEFAULT to input.providerDefault
        )
        val height = resolveField(general, scoped, { it.maxVideoHeight }, { it.maxVideoHeight }) { it > 0 }
        val bitrate = resolveField(general, scoped, { it.maxVideoBitrateBps }, { it.maxVideoBitrateBps }) { it > 0L }

        val userConstraints = PlaybackQualityConstraintSource.entries.mapNotNull { source ->
            val limit = PlaybackQualityLimit(
                maxVideoHeight = height?.takeIf { it.first == source }?.second,
                maxVideoBitrateBps = bitrate?.takeIf { it.first == source }?.second
            )
            limit.takeIf { it != PlaybackQualityLimit.NONE }?.let { PlaybackQualityConstraint(source, it) }
        }
        val constraints = userConstraints + input.runtimeConstraints.map { it.copy(limit = it.limit.normalized()) }
        return ResolvedPlaybackQualityPolicy(
            limit = PlaybackQualityLimit(
                maxVideoHeight = constraints.mapNotNull { it.limit.maxVideoHeight }.minOrNull(),
                maxVideoBitrateBps = constraints.mapNotNull { it.limit.maxVideoBitrateBps }.minOrNull()
            ),
            constraints = constraints
        )
    }

    private fun <T : Comparable<T>> resolveField(
        general: List<PlaybackQualityConstraint>,
        scoped: List<Pair<PlaybackQualityConstraintSource, ScopedPlaybackQualityPreference?>>,
        generalValue: (PlaybackQualityLimit) -> T?,
        scopedValue: (ScopedPlaybackQualityPreference) -> QualityLimitOverride<T>,
        isPositive: (T) -> Boolean
    ): Pair<PlaybackQualityConstraintSource, T>? {
        scoped.forEach { (source, preference) ->
            when (val override = preference?.let(scopedValue)) {
                null, QualityLimitOverride.Inherit -> Unit
                QualityLimitOverride.NoAdditionalLimit -> return null
                is QualityLimitOverride.Maximum -> if (isPositive(override.value)) return source to override.value
            }
        }
        return general
            .mapNotNull { constraint -> generalValue(constraint.limit)?.let { constraint.source to it } }
            .minByOrNull { it.second }
    }
}

data class VideoQualityCandidate(
    val identity: String,
    val height: Int?,
    val advertisedBitrateBps: Long?
)

enum class VideoQualityIssue {
    EXCEEDS_HEIGHT_LIMIT,
    EXCEEDS_BITRATE_LIMIT
}

data class VideoQualityCandidateEvaluation(
    val candidate: VideoQualityCandidate,
    val issues: Set<VideoQualityIssue>
) {
    val isEligible: Boolean get() = issues.isEmpty()
}

/** Only a known value above the limit counts: many live streams never report a height or bitrate. */
fun ResolvedPlaybackQualityPolicy.evaluate(candidate: VideoQualityCandidate): VideoQualityCandidateEvaluation {
    val heightLimit = limit.maxVideoHeight
    val bitrateLimit = limit.maxVideoBitrateBps
    val issues = buildSet {
        if (heightLimit != null && (candidate.height ?: 0) > heightLimit) {
            add(VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT)
        }
        if (bitrateLimit != null && (candidate.advertisedBitrateBps ?: 0L) > bitrateLimit) {
            add(VideoQualityIssue.EXCEEDS_BITRATE_LIMIT)
        }
    }
    return VideoQualityCandidateEvaluation(candidate, issues)
}

/** One limit the user saved for a provider, channel, movie or series, for the list in Settings. */
data class SavedPlaybackQualityLimit(
    val scope: PlaybackQualityPreferenceScope,
    val preference: ScopedPlaybackQualityPreference,
    val providerName: String,
    /** Null for a whole provider, and when the item is no longer in the catalog. */
    val contentName: String?
)
