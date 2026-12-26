package com.streamvault.player.tracks

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.streamvault.domain.settings.SubtitleLanguageOrdering
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackConnectionType
import com.streamvault.domain.settings.PlaybackQualityConstraint
import com.streamvault.domain.settings.PlaybackQualityConstraintSource
import com.streamvault.domain.settings.PlaybackQualityPolicyInput
import com.streamvault.domain.settings.PlaybackQualityPolicyResolver
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.ResolvedPlaybackQualityPolicy
import com.streamvault.domain.settings.evaluate
import com.streamvault.player.DEVICE_SUBTITLE_TRACK_ID
import com.streamvault.player.ONLINE_SUBTITLE_TRACK_ID
import com.streamvault.player.PLAYER_TRACK_AUTO_ID
import com.streamvault.player.PlayerTrack
import com.streamvault.player.SIDECAR_SUBTITLE_TRACK_ID_PREFIX
import com.streamvault.player.R
import com.streamvault.player.getLocalizedPlayerString
import com.streamvault.player.SubtitleTrackSource
import com.streamvault.player.STREMIO_SUBTITLE_TRACK_ID
import com.streamvault.player.TrackType
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private val MERGED_ID_PREFIX = Regex("^(?:\\d+:)*")

internal fun externalSubtitleSourceOf(formatId: String?): SubtitleTrackSource? =
    when (formatId?.replace(MERGED_ID_PREFIX, "")) {
        ONLINE_SUBTITLE_TRACK_ID -> SubtitleTrackSource.ONLINE
        DEVICE_SUBTITLE_TRACK_ID -> SubtitleTrackSource.DEVICE
        STREMIO_SUBTITLE_TRACK_ID -> SubtitleTrackSource.STREMIO
        else -> null
    }

internal fun isSidecarSubtitleFormatId(formatId: String?): Boolean =
    formatId?.replace(MERGED_ID_PREFIX, "")?.startsWith(SIDECAR_SUBTITLE_TRACK_ID_PREFIX) == true

class PlayerTrackController(
    private val context: Context
) {
    private val _availableAudioTracks = MutableStateFlow<List<PlayerTrack>>(emptyList())
    val availableAudioTracks: StateFlow<List<PlayerTrack>> = _availableAudioTracks.asStateFlow()

    private val _availableSubtitleTracks = MutableStateFlow<List<PlayerTrack>>(emptyList())
    val availableSubtitleTracks: StateFlow<List<PlayerTrack>> = _availableSubtitleTracks.asStateFlow()

    private val _availableVideoTracks = MutableStateFlow<List<PlayerTrack>>(emptyList())
    val availableVideoTracks: StateFlow<List<PlayerTrack>> = _availableVideoTracks.asStateFlow()

    private var selectedVideoTrackId: String = PLAYER_TRACK_AUTO_ID
    internal val isVideoAutoSelected: Boolean get() = selectedVideoTrackId == PLAYER_TRACK_AUTO_ID
    private var preferredAudioLanguageTag: String? = null
    private var playbackQualityPreferences: PlaybackQualityPreferences = PlaybackQualityPreferences()
    private var providerQualityPreference: ScopedPlaybackQualityPreference? = null
    private var contentQualityPreference: ScopedPlaybackQualityPreference? = null
    private var temporaryQualityPreference: ScopedPlaybackQualityPreference? = null
    private var vodTrackPreferences: VodTrackPreferences? = null
    private var pendingExternalSubtitleAutoSelect: SubtitleTrackSource? = null
    /** The user chose "Off" this session; survives the per-stream reset of [vodTrackPreferences] (live channel zaps). */
    private var sessionSubtitleOff: Boolean = false
    /** Audio track the user picked for the media that is playing; kept across its re-prepares, live TV too. */
    private var sessionAudioChoice: VodTrackPreference? = null
    private var sessionAudioMediaId: String? = null
    private var pinnedSubtitleLanguages: List<String> = emptyList()

    fun resetSelections(preserveVideoSelection: Boolean = false) {
        _availableAudioTracks.value = emptyList()
        _availableSubtitleTracks.value = emptyList()
        _availableVideoTracks.value = emptyList()
        if (!preserveVideoSelection) {
            selectedVideoTrackId = PLAYER_TRACK_AUTO_ID
        }
        pendingExternalSubtitleAutoSelect = null
    }

    /**
     * Call before each prepare. [sameContent] covers re-prepares that change the address: retries with
     * a fresh link and switches to and from a timeshift snapshot.
     */
    fun onMediaPrepared(mediaId: String, sameContent: Boolean) {
        if (!sameContent && mediaId != sessionAudioMediaId) sessionAudioChoice = null
        sessionAudioMediaId = mediaId
    }

    fun applyInitialParameters(
        player: ExoPlayer,
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean = false
    ) {
        val qualityPolicy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .setPreferredAudioLanguage(preferredAudioLanguageTag)
            .applyPreferredTextTrackPolicy(
                resolvePreferredTextTrackPolicy(
                    vodTrackPreferences ?: sessionOffPreferences(),
                    context.areSystemCaptionsEnabled()
                ),
                context
            )
            .setViewportSizeToPhysicalDisplaySize(true)
            .apply { applyVideoQualityLimit(qualityPolicy) }
            .build()
    }

    fun applyVideoQualityParameters(
        player: ExoPlayer,
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean = false
    ) {
        val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        revalidateVideoOverride(player, policy)
        val updated = player.trackSelectionParameters
            .buildUpon()
            .apply { applyVideoQualityLimit(policy) }
            .build()
        if (updated != player.trackSelectionParameters) player.trackSelectionParameters = updated
    }

    private fun sessionOffPreferences(): VodTrackPreferences? =
        if (sessionSubtitleOff) VodTrackPreferences(subtitle = VodTrackPreference(disabled = true)) else null

    fun setVodTrackPreferences(player: ExoPlayer?, preferences: VodTrackPreferences?) {
        vodTrackPreferences = preferences
        player?.let(::applyVodTrackPreferences)
    }

    fun applyVodTrackPreferences(player: ExoPlayer) {
        val preferences = vodTrackPreferences
        val audioPreference = sessionAudioChoice ?: preferences?.audio
        if (preferences == null && audioPreference == null) return
        val builder = player.trackSelectionParameters.buildUpon()
        if (preferences != null) {
            builder.applyPreferredTextTrackPolicy(
                resolvePreferredTextTrackPolicy(preferences, context.areSystemCaptionsEnabled()),
                context
            )
        }

        audioPreference?.let { preference ->
            val selected = resolvePreferredPlayerTrack(preference, _availableAudioTracks.value)
            if (selected != null) {
                findOverride(player.currentTracks, C.TRACK_TYPE_AUDIO, selected.id)?.let { override ->
                    builder
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .setOverrideForType(override)
                    _availableAudioTracks.update { tracks ->
                        tracks.map { track -> track.copy(isSelected = track.id == selected.id) }
                    }
                }
            }
        }

        preferences?.subtitle?.let { preference ->
            val selected = resolvePreferredPlayerTrack(preference, _availableSubtitleTracks.value)
            val waitingForExternal = preference.externalSubtitleDownloadId != null &&
                preference.trackId.isNullOrBlank()
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            if (preference.disabled || waitingForExternal) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                _availableSubtitleTracks.update { tracks -> tracks.map { it.copy(isSelected = false) } }
            } else if (selected == null) {
                // The saved subtitle is not in this video. Choose as without a preference, so forced lines show.
                builder.setPreferredTextLanguage(null)
                builder.applyPreferredTextTrackPolicy(
                    resolvePreferredTextTrackPolicy(null, context.areSystemCaptionsEnabled()),
                    context
                )
            } else {
                findOverride(player.currentTracks, C.TRACK_TYPE_TEXT, selected.id)?.let { override ->
                    builder
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(override)
                    _availableSubtitleTracks.update { tracks ->
                        tracks.map { track -> track.copy(isSelected = track.id == selected.id) }
                    }
                }
            }
        }

        val updatedParameters = builder.build()
        if (updatedParameters != player.trackSelectionParameters) {
            player.trackSelectionParameters = updatedParameters
        }
    }

    fun setPreferredAudioLanguage(player: ExoPlayer?, languageTag: String?) {
        preferredAudioLanguageTag = languageTag?.trim()?.takeIf { it.isNotBlank() }
        player?.trackSelectionParameters = player?.trackSelectionParameters
            ?.buildUpon()
            ?.setPreferredAudioLanguage(preferredAudioLanguageTag)
            ?.build()
            ?: return
    }

    fun setPinnedSubtitleLanguages(languages: List<String>) {
        pinnedSubtitleLanguages = SubtitleLanguageOrdering.normalizePinned(languages)
        _availableSubtitleTracks.update { tracks ->
            SubtitleLanguageOrdering.sortByPinned(
                pinnedTags = pinnedSubtitleLanguages,
                items = tracks,
                languageOf = PlayerTrack::language
            )
        }
    }

    fun setNetworkQualityPreferences(wifiMaxHeight: Int?, ethernetMaxHeight: Int?): Boolean {
        val updated = playbackQualityPreferences.copy(
            wifiLimit = playbackQualityPreferences.wifiLimit.copy(maxVideoHeight = wifiMaxHeight),
            ethernetLimit = playbackQualityPreferences.ethernetLimit.copy(maxVideoHeight = ethernetMaxHeight)
        ).normalized()
        if (updated == playbackQualityPreferences) return false
        playbackQualityPreferences = updated
        return true
    }

    fun setPlaybackQualityPreferences(preferences: PlaybackQualityPreferences): Boolean {
        val normalized = preferences.normalized()
        if (normalized == playbackQualityPreferences) return false
        playbackQualityPreferences = normalized
        return true
    }

    fun setScopedPlaybackQualityPreferences(
        providerDefault: ScopedPlaybackQualityPreference?,
        contentPreference: ScopedPlaybackQualityPreference?,
        temporarySelection: ScopedPlaybackQualityPreference? = null
    ): Boolean {
        if (providerDefault == providerQualityPreference &&
            contentPreference == contentQualityPreference &&
            temporarySelection == temporaryQualityPreference
        ) return false
        providerQualityPreference = providerDefault
        contentQualityPreference = contentPreference
        temporaryQualityPreference = temporarySelection
        return true
    }

    fun qualityPolicySnapshot(
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean
    ): ResolvedPlaybackQualityPolicy =
        resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)

    fun qualityPolicyDiagnostic(
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean
    ): String {
        val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        val activeConstraints = policy.constraints
            .filter { it.limit.maxVideoHeight != null || it.limit.maxVideoBitrateBps != null }
            .joinToString(separator = ",") { constraint ->
                buildString {
                    append(constraint.source.name)
                    constraint.limit.maxVideoHeight?.let { append(":height=$it") }
                    constraint.limit.maxVideoBitrateBps?.let { append(":bitrateBps=$it") }
                }
            }.ifBlank { "none" }
        return "effectiveHeight=${policy.limit.maxVideoHeight ?: "none"} " +
            "effectiveBitrateBps=${policy.limit.maxVideoBitrateBps ?: "none"} " +
            "constraints=$activeConstraints"
    }

    /**
     * Set when every available quality is above the user's limit, so the lowest one plays instead.
     * Limits choose between qualities; they never stop a stream that has nothing lower to offer.
     */
    fun playbackQualityNotice(
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean
    ): com.streamvault.player.PlaybackQualityNotice? {
        val tracks = _availableVideoTracks.value.filter { it.id != PLAYER_TRACK_AUTO_ID }
        if (tracks.isEmpty()) return null
        val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        // Multiview and the compatibility decoder are the app's own preferences: nothing to tell the user.
        val userConstraints = policy.constraints.filterNot { isRuntimeConstraint(it.source) }
        val userPolicy = ResolvedPlaybackQualityPolicy(
            limit = com.streamvault.domain.settings.PlaybackQualityLimit(
                maxVideoHeight = userConstraints.firstNotNullOfOrNull { it.limit.maxVideoHeight },
                maxVideoBitrateBps = userConstraints.firstNotNullOfOrNull { it.limit.maxVideoBitrateBps }
            ),
            constraints = userConstraints
        )
        if (tracks.any { userPolicy.evaluate(it.toVideoQualityCandidate()).isEligible }) return null
        val playing = lowestVideoTrack(tracks) ?: return null
        val issues = userPolicy.evaluate(playing.toVideoQualityCandidate()).issues
        val heightExceeded = com.streamvault.domain.settings.VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT in issues
        return com.streamvault.player.PlaybackQualityNotice(
            videoHeight = playing.videoHeight,
            videoBitrateBps = playing.videoBitrateBps,
            limit = userPolicy.limit,
            exceeded = if (heightExceeded) {
                com.streamvault.domain.settings.VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT
            } else {
                com.streamvault.domain.settings.VideoQualityIssue.EXCEEDS_BITRATE_LIMIT
            },
            source = (if (heightExceeded) userPolicy.heightSource else userPolicy.bitrateSource) ?: return null
        )
    }

    private fun lowestVideoTrack(tracks: List<PlayerTrack>): PlayerTrack? = tracks.minWithOrNull(
        compareBy<PlayerTrack> { it.videoHeight ?: Int.MAX_VALUE }
            .thenBy { it.videoBitrateBps ?: Long.MAX_VALUE }
    )

    /** A quality within the limits, or the lowest one when none is. */
    private fun ResolvedPlaybackQualityPolicy.allowsSelecting(track: PlayerTrack): Boolean {
        if (evaluate(track.toVideoQualityCandidate()).isEligible) return true
        val tracks = _availableVideoTracks.value.filter { it.id != PLAYER_TRACK_AUTO_ID }
        return tracks.none { evaluate(it.toVideoQualityCandidate()).isEligible } &&
            lowestVideoTrack(tracks)?.id == track.id
    }

    fun onTracksChanged(tracks: Tracks) {
        val audioTracks = mutableListOf<PlayerTrack>()
        val subtitleTracks = mutableListOf<PlayerTrack>()
        val sidecarSubtitleTrackIds = mutableSetOf<String>()
        val videoTracks = mutableListOf<PlayerTrack>()

        for (group in tracks.groups) {
            val type = group.mediaTrackGroup.type
            val isAudio = type == C.TRACK_TYPE_AUDIO
            val isText = type == C.TRACK_TYPE_TEXT
            val isVideo = type == C.TRACK_TYPE_VIDEO

            if (isAudio || isText || isVideo) {
                val closedCaptionIndices = if (isText) {
                    (0 until group.length).filter { index ->
                        isClosedCaptionFormat(group.mediaTrackGroup.getFormat(index))
                    }
                } else {
                    emptyList()
                }
                for (index in 0 until group.length) {
                    val format = group.mediaTrackGroup.getFormat(index)
                    val id = playerTrackId(format, type, group.mediaTrackGroup.hashCode(), index)
                    val captionNumber = if (isText) {
                        closedCaptionNumber(closedCaptionIndices.indexOf(index), closedCaptionIndices.size)
                    } else {
                        null
                    }
                    val track = PlayerTrack(
                        id = id,
                        name = buildTrackName(format, type, index, captionNumber),
                        language = format.language,
                        type = when {
                            isAudio -> TrackType.AUDIO
                            isText -> TrackType.TEXT
                            else -> TrackType.VIDEO
                        },
                        isSelected = if (isVideo) selectedVideoTrackId == id else group.isTrackSelected(index),
                        subtitleSource = externalSubtitleSourceOf(format.id)
                            ?: SubtitleTrackSource.PROVIDER,
                        videoHeight = format.height.takeIf { isVideo && it > 0 },
                        videoBitrateBps = format.bitrate.takeIf { isVideo && it > 0 }?.toLong(),
                        mimeType = format.sampleMimeType.takeIf { isAudio },
                    )
                    if (isText && isSidecarSubtitleFormatId(format.id)) sidecarSubtitleTrackIds += id
                    when {
                        // Media3 also plays audio that only exceeds the advertised capabilities.
                        isAudio && group.isTrackSupported(index, true) -> audioTracks += track
                        isText && group.isTrackSupported(index, false) -> subtitleTracks += track
                        isVideo && group.isTrackSupported(index, false) -> videoTracks += track
                    }
                }
            }
        }

        selectedVideoTrackId = normalizeSelectedVideoTrackId(
            selectedTrackId = selectedVideoTrackId,
            availableTrackIds = videoTracks.map(PlayerTrack::id)
        )

        _availableAudioTracks.value = audioTracks
        // Files the user keeps beside the video come before embedded tracks; sortedBy is stable,
        // so the pinned-language order is kept within each group.
        _availableSubtitleTracks.value = SubtitleLanguageOrdering.sortByPinned(
            pinnedTags = pinnedSubtitleLanguages,
            items = subtitleTracks,
            languageOf = PlayerTrack::language
        ).sortedBy { it.id !in sidecarSubtitleTrackIds }
        _availableVideoTracks.value = when {
            videoTracks.size > 1 -> listOf(
                PlayerTrack(
                    id = PLAYER_TRACK_AUTO_ID,
                    name = "",
                    language = null,
                    type = TrackType.VIDEO,
                    isSelected = selectedVideoTrackId == PLAYER_TRACK_AUTO_ID
                )
            ) + videoTracks
            videoTracks.size == 1 -> listOf(videoTracks.first().copy(isSelected = true))
            else -> emptyList()
        }
    }

    fun reapplyVideoSelection(
        player: ExoPlayer,
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean
    ) {
        if (selectedVideoTrackId == PLAYER_TRACK_AUTO_ID) return
        if (_availableVideoTracks.value.none { it.id != PLAYER_TRACK_AUTO_ID }) return
        val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        revalidateVideoOverride(player, policy)
        if (selectedVideoTrackId == PLAYER_TRACK_AUTO_ID) return
        val override = findOverride(player.currentTracks, C.TRACK_TYPE_VIDEO, selectedVideoTrackId)
            ?: run {
                selectVideoTrack(player, PLAYER_TRACK_AUTO_ID)
                return
            }
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setOverrideForType(override)
            .build()
        _availableVideoTracks.update { tracks ->
            tracks.map { track -> track.copy(isSelected = track.id == selectedVideoTrackId) }
        }
    }

    fun selectAudioTrack(player: ExoPlayer, trackId: String) {
        val override = findOverride(player.currentTracks, C.TRACK_TYPE_AUDIO, trackId) ?: return
        val choice = _availableAudioTracks.value.firstOrNull { it.id == trackId }
            ?.let { track -> VodTrackPreference(trackId = track.id, language = track.language, label = track.name) }
            ?: VodTrackPreference(trackId = trackId)
        sessionAudioChoice = choice
        // Keep the active VOD preference in step with a manual choice; otherwise the next
        // onTracksChanged pass re-applies the stale preferred audio track over the user's pick.
        vodTrackPreferences = vodTrackPreferences?.copy(audio = choice)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(override)
            .build()
    }

    fun selectVideoTrack(
        player: ExoPlayer,
        trackId: String,
        constrainResolutionForMultiView: Boolean = false,
        compatibilityMode: Boolean = false
    ): Boolean {
        if (trackId == PLAYER_TRACK_AUTO_ID) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
            selectedVideoTrackId = PLAYER_TRACK_AUTO_ID
        } else {
            val selectedTrack = _availableVideoTracks.value.firstOrNull { it.id == trackId } ?: return false
            val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
            if (!policy.allowsSelecting(selectedTrack)) return false
            val override = findOverride(player.currentTracks, C.TRACK_TYPE_VIDEO, trackId) ?: return false
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .setOverrideForType(override)
                .build()
            selectedVideoTrackId = trackId
        }
        _availableVideoTracks.update { tracks ->
            tracks.map { track ->
                track.copy(isSelected = track.id == selectedVideoTrackId)
            }
        }
        return true
    }

    fun canSelectVideoTrack(
        player: ExoPlayer,
        trackId: String,
        constrainResolutionForMultiView: Boolean = false,
        compatibilityMode: Boolean = false
    ): Boolean {
        if (trackId == PLAYER_TRACK_AUTO_ID) return true
        val track = _availableVideoTracks.value.firstOrNull { it.id == trackId } ?: return false
        val policy = resolveQualityPolicy(constrainResolutionForMultiView, compatibilityMode)
        return policy.allowsSelecting(track) &&
            findOverride(player.currentTracks, C.TRACK_TYPE_VIDEO, trackId) != null
    }

    fun selectSubtitleTrack(player: ExoPlayer, trackId: String?) {
        if (trackId == null) {
            sessionSubtitleOff = true
            vodTrackPreferences = (vodTrackPreferences ?: VodTrackPreferences()).copy(
                subtitle = VodTrackPreference(disabled = true)
            )
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            return
        }
        val override = findOverride(player.currentTracks, C.TRACK_TYPE_TEXT, trackId) ?: return
        sessionSubtitleOff = false
        val selectedTrack = _availableSubtitleTracks.value.firstOrNull { it.id == trackId }
        val currentPreferences = vodTrackPreferences ?: VodTrackPreferences()
        val preservedDownloadId = currentPreferences.subtitle
            ?.externalSubtitleDownloadId
            ?.takeIf { selectedTrack?.subtitleSource == SubtitleTrackSource.ONLINE }
        vodTrackPreferences = currentPreferences.copy(
            subtitle = selectedTrack?.let { track ->
                VodTrackPreference(
                    trackId = track.id,
                    language = track.language,
                    label = track.name,
                    externalSubtitleDownloadId = preservedDownloadId
                )
            } ?: VodTrackPreference(trackId = trackId, externalSubtitleDownloadId = preservedDownloadId)
        )
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(override)
            .build()
    }

    fun requestExternalSubtitleAutoSelect(source: SubtitleTrackSource) {
        pendingExternalSubtitleAutoSelect = source
    }

    fun applyPendingExternalSubtitleAutoSelect(player: ExoPlayer) {
        val source = pendingExternalSubtitleAutoSelect ?: return
        val track = _availableSubtitleTracks.value.lastOrNull { it.subtitleSource == source } ?: return
        val override = findOverride(player.currentTracks, C.TRACK_TYPE_TEXT, track.id) ?: return
        pendingExternalSubtitleAutoSelect = null
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setOverrideForType(override)
            .build()
        _availableSubtitleTracks.update { tracks ->
            tracks.map { existing -> existing.copy(isSelected = existing.id == track.id) }
        }
        val currentPreferences = vodTrackPreferences ?: VodTrackPreferences()
        val preservedDownloadId = currentPreferences.subtitle
            ?.externalSubtitleDownloadId
            ?.takeIf { source == SubtitleTrackSource.ONLINE }
        vodTrackPreferences = currentPreferences.copy(
            subtitle = VodTrackPreference(
                trackId = track.id,
                language = track.language,
                label = track.name,
                externalSubtitleDownloadId = preservedDownloadId
            )
        )
    }

    private fun findOverride(tracks: Tracks, trackType: Int, trackId: String): TrackSelectionOverride? {
        for (group in tracks.groups) {
            if (group.mediaTrackGroup.type != trackType) continue
            for (index in 0 until group.length) {
                val format = group.mediaTrackGroup.getFormat(index)
                val id = playerTrackId(format, trackType, group.mediaTrackGroup.hashCode(), index)
                if (id == trackId) {
                    return TrackSelectionOverride(group.mediaTrackGroup, listOf(index))
                }
            }
        }
        return null
    }

    @Volatile
    private var cachedConnectionType: PlaybackConnectionType? = null

    /**
     * The connection class the quality policy is resolved against. Served from a cache kept current by the
     * engine's default-network callback; only the first read (or one after [invalidateConnectionType])
     * performs the synchronous ConnectivityManager Binder calls.
     */
    fun currentPlaybackConnectionType(): PlaybackConnectionType {
        cachedConnectionType?.let { return it }
        return queryPlaybackConnectionType().also { cachedConnectionType = it }
    }

    /** Called from the default-network callback with the capabilities it was handed (no Binder call). */
    fun onDefaultNetworkCapabilities(capabilities: NetworkCapabilities?) {
        cachedConnectionType = classifyConnectionType(hasNetwork = capabilities != null, capabilities = capabilities)
    }

    fun onDefaultNetworkLost() {
        cachedConnectionType = PlaybackConnectionType.OFFLINE
    }

    /** Forget the cached value (callback unregistered or state unknown); the next read queries once. */
    fun invalidateConnectionType() {
        cachedConnectionType = null
    }

    private fun queryPlaybackConnectionType(): PlaybackConnectionType {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = connectivityManager?.activeNetwork
        val capabilities = if (connectivityManager != null && network != null) {
            connectivityManager.getNetworkCapabilities(network)
        } else {
            null
        }
        return classifyConnectionType(hasNetwork = network != null, capabilities = capabilities)
    }

    private fun classifyConnectionType(
        hasNetwork: Boolean,
        capabilities: NetworkCapabilities?
    ): PlaybackConnectionType = when {
        capabilities == null && !hasNetwork -> PlaybackConnectionType.OFFLINE
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> PlaybackConnectionType.ETHERNET
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> PlaybackConnectionType.WIFI
        else -> PlaybackConnectionType.UNCLASSIFIED
    }

    private fun resolveQualityPolicy(
        constrainResolutionForMultiView: Boolean,
        compatibilityMode: Boolean
    ): ResolvedPlaybackQualityPolicy {
        val connection = currentPlaybackConnectionType()
        val runtimeConstraints = buildList {
            if (constrainResolutionForMultiView) {
                add(
                    PlaybackQualityConstraint(
                        PlaybackQualityConstraintSource.MULTIVIEW,
                        com.streamvault.domain.settings.PlaybackQualityLimit(maxVideoHeight = 720)
                    )
                )
            }
            if (compatibilityMode) {
                add(
                    PlaybackQualityConstraint(
                        PlaybackQualityConstraintSource.COMPATIBILITY_MODE,
                        com.streamvault.domain.settings.PlaybackQualityLimit(maxVideoHeight = 720)
                    )
                )
            }
        }
        return PlaybackQualityPolicyResolver.resolve(
            PlaybackQualityPolicyInput(
                preferences = playbackQualityPreferences,
                connection = connection,
                providerDefault = providerQualityPreference,
                contentPreference = contentQualityPreference,
                temporarySelection = temporaryQualityPreference,
                runtimeConstraints = runtimeConstraints
            )
        )
    }

    private fun isRuntimeConstraint(source: PlaybackQualityConstraintSource): Boolean =
        source == PlaybackQualityConstraintSource.MULTIVIEW ||
            source == PlaybackQualityConstraintSource.COMPATIBILITY_MODE ||
            source == PlaybackQualityConstraintSource.DECODER_PRESSURE

    private fun PlayerTrack.toVideoQualityCandidate() =
        com.streamvault.domain.settings.VideoQualityCandidate(
            identity = id,
            height = videoHeight,
            advertisedBitrateBps = videoBitrateBps
        )

    private fun androidx.media3.common.TrackSelectionParameters.Builder.applyVideoQualityLimit(
        policy: ResolvedPlaybackQualityPolicy
    ) {
        policy.limit.maxVideoHeight?.let { maxHeight ->
            setMaxVideoSize(Int.MAX_VALUE, maxHeight)
        } ?: clearVideoSizeConstraints()
        setMaxVideoBitrate(
            policy.limit.maxVideoBitrateBps
                ?.coerceAtMost(Int.MAX_VALUE.toLong())
                ?.toInt()
                ?: Int.MAX_VALUE
        )
    }

    private fun revalidateVideoOverride(player: ExoPlayer, policy: ResolvedPlaybackQualityPolicy) {
        if (selectedVideoTrackId == PLAYER_TRACK_AUTO_ID) return
        val selected = _availableVideoTracks.value.firstOrNull { it.id == selectedVideoTrackId } ?: return
        if (!policy.allowsSelecting(selected)) selectVideoTrack(player, PLAYER_TRACK_AUTO_ID)
    }

    private fun buildTrackName(format: Format, trackType: Int, index: Int, captionNumber: Int?): String {
        val name = buildBaseTrackName(format, trackType, index, captionNumber)
        return if (trackType == C.TRACK_TYPE_TEXT && isSidecarSubtitleFormatId(format.id)) {
            context.getString(R.string.player_track_external_subtitle, name)
        } else {
            name
        }
    }

    private fun buildBaseTrackName(format: Format, trackType: Int, index: Int, captionNumber: Int?): String {
        if (trackType == C.TRACK_TYPE_VIDEO) return buildVideoTrackName(format, index)

        val explicitLabel = format.label
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.matches(Regex("(?i)^track\\s*\\d+$")) }
        if (explicitLabel != null) return explicitLabel

        val parts = mutableListOf<String>()
        format.language
            ?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
            ?.let { code ->
                val locale = Locale.forLanguageTag(code)
                val display = locale.getDisplayLanguage(Locale.getDefault())
                    .takeIf { it.isNotBlank() }
                    ?: locale.displayLanguage.takeIf { it.isNotBlank() }
                if (!display.isNullOrBlank()) {
                    parts += display.replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
                    }
                }
            }

        if (trackType == C.TRACK_TYPE_TEXT) {
            if ((format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0) {
                parts += context.getLocalizedPlayerString(R.string.player_track_forced)
            }
            if ((format.roleFlags and C.ROLE_FLAG_CAPTION) != 0) parts += "CC"
            if ((format.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0) parts += "SDH"
        }

        if (parts.isNotEmpty()) return parts.joinToString(" ")
        val closedCaption = isClosedCaptionFormat(format)
        return when (trackType) {
            C.TRACK_TYPE_AUDIO -> context.getLocalizedPlayerString(R.string.player_track_audio_numbered, index + 1)
            C.TRACK_TYPE_TEXT -> when {
                closedCaption && captionNumber != null ->
                    context.getLocalizedPlayerString(R.string.player_track_closed_captions_numbered, captionNumber)
                closedCaption -> context.getLocalizedPlayerString(R.string.player_track_closed_captions)
                else -> context.getLocalizedPlayerString(R.string.player_track_subtitle_numbered, index + 1)
            }
            else -> context.getLocalizedPlayerString(R.string.player_track_numbered, index + 1)
        }
    }

    private fun buildVideoTrackName(format: Format, index: Int): String {
        val parts = mutableListOf<String>()
        val explicitLabel = format.label
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.matches(Regex("(?i)^track\\s*\\d+$")) }
        val resolutionLabel = when {
            format.height > 0 -> "${format.height}p"
            format.width > 0 && format.height > 0 -> "${format.width}x${format.height}"
            else -> null
        }
        val bitrateLabel = format.bitrate.takeIf { it > 0 }
            ?.let { bitrate -> String.format(Locale.US, "%.1f Mbps", bitrate / 1_000_000f) }
        explicitLabel?.let(parts::add)
        if (!resolutionLabel.isNullOrBlank() && parts.none { it.contains(resolutionLabel, true) }) parts += resolutionLabel
        if (!bitrateLabel.isNullOrBlank()) parts += bitrateLabel
        return parts.firstOrNull()?.takeIf { parts.size == 1 }
            ?: parts.joinToString(" · ").ifBlank { context.getLocalizedPlayerString(R.string.player_track_quality_numbered, index + 1) }
    }
}

/**
 * In-band CEA-608/708 captions are declared without a label or language, so the MIME type is the
 * only signal that distinguishes them from an unnamed subtitle track.
 */
internal fun isClosedCaptionFormat(format: Format): Boolean =
    format.sampleMimeType == MimeTypes.APPLICATION_CEA608 ||
        format.sampleMimeType == MimeTypes.APPLICATION_CEA708

/** 1-based position among the group's closed captions, or null when there is only one. */
internal fun closedCaptionNumber(captionIndex: Int, captionCount: Int): Int? =
    if (captionCount > 1 && captionIndex in 0 until captionCount) captionIndex + 1 else null

internal fun normalizeSelectedVideoTrackId(
    selectedTrackId: String,
    availableTrackIds: List<String>
): String = when {
    selectedTrackId == PLAYER_TRACK_AUTO_ID -> PLAYER_TRACK_AUTO_ID
    availableTrackIds.isEmpty() -> selectedTrackId
    selectedTrackId in availableTrackIds -> selectedTrackId
    availableTrackIds.size == 1 -> availableTrackIds.first()
    else -> PLAYER_TRACK_AUTO_ID
}

internal fun playerTrackId(format: Format, trackType: Int, trackGroupHash: Int, index: Int): String =
    format.id ?: if (trackType == C.TRACK_TYPE_VIDEO) {
        listOf(
            "video",
            format.sampleMimeType.orEmpty(),
            format.codecs.orEmpty(),
            "${format.width}x${format.height}",
            format.bitrate,
            format.averageBitrate,
            format.frameRate.toBits(),
            format.rotationDegrees,
            format.roleFlags,
            format.selectionFlags,
            format.language.orEmpty(),
            format.label.orEmpty(),
            format.colorInfo?.hashCode() ?: 0,
            index
        ).joinToString(":")
    } else {
        "${trackGroupHash}_$index"
    }
