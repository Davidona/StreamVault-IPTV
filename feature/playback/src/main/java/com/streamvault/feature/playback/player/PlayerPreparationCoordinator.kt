package com.streamvault.feature.playback.player

import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.feature.playback.api.PlaybackStreamPreparer
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.R
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result as DomainResult
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.player.PlayerEngine
import com.streamvault.player.playback.ResolvedStreamType
import com.streamvault.player.playback.StreamTypeResolver
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.player.playback.applyPlaybackTransportPolicy
import com.streamvault.player.playback.applyUnsafeTlsBypass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request as HttpRequest
import java.net.InetSocketAddress
import java.net.Proxy
import javax.inject.Inject

/** Owns the provider/plugin preparation and player configuration boundary. */
class PlayerPreparationCoordinator @Inject constructor(
    private val streamPreparer: PlaybackStreamPreparer,
    private val playerPreferencesCoordinator: PlayerPreferencesCoordinator,
    private val providerRepository: com.streamvault.domain.repository.ProviderRepository,
    private val okHttpClient: OkHttpClient,
    private val playerEngineCoordinator: PlayerEngineCoordinator,
    private val playerContentResolver: PlayerContentResolver
) {
    /** The prepared stream this player still has to release, and the address it came from. */
    private var heldStream: StreamInfo? = null
    private var heldSourceUrl: String? = null

    /** Releases everything this player holds, plus [current] if it was taken over from elsewhere. */
    internal fun stopPlayback(current: StreamInfo?) {
        val held = heldStream
        releaseHeldStream()
        current?.takeIf { it.url != held?.url }?.let(streamPreparer::stop)
    }

    /** Takes over a stream prepared elsewhere, so that leaving it releases it like any other. */
    internal fun adoptStream(streamInfo: StreamInfo) = holdPreparedStream(streamInfo.url, streamInfo)

    /** The live preview goes on playing [streamInfo] and stops it itself. */
    internal fun handBack(streamInfo: StreamInfo?) {
        if (heldStream?.url == streamInfo?.url) {
            heldStream = null
            heldSourceUrl = null
        } else {
            releaseHeldStream()
        }
    }

    private fun releaseHeldStream() {
        val held = heldStream ?: return
        heldStream = null
        heldSourceUrl = null
        streamPreparer.stop(held)
    }

    /** Takes over [prepared] and releases what the player moved away from. */
    private fun holdPreparedStream(sourceUrl: String, prepared: StreamInfo) {
        // Preparing the prepared address again starts nothing new.
        if (sourceUrl == heldStream?.url) return
        val previous = heldStream
        heldStream = prepared
        heldSourceUrl = sourceUrl
        // Preparing a magnet again takes another hold on the same output, so the old one still goes.
        if (previous != null && (previous.url != prepared.url || isMagnetUrl(sourceUrl))) {
            streamPreparer.stop(previous)
        }
    }

    internal data class Request(
        val streamInfo: StreamInfo,
        val contentType: ContentType,
        val providerId: Long,
        val currentStreamUrl: String?,
        val probePassedPlaybackKeys: Set<String>,
        val probeBeforePlayback: Boolean,
        val audioVideoOffsetMs: Int,
        val vodTrackPreferences: VodTrackPreferences? = null,
        val playbackQualityScope: ContentQualityScope? = null,
        val temporaryPlaybackQualityPreference: ScopedPlaybackQualityPreference? = null,
        val requiredSourceType: ResolvedStreamType? = null,
        /** When true and the prepared URL is externally launchable, the internal engine is left idle. */
        val deferEngineToExternalPlayer: Boolean = false
    )

    internal sealed interface Result {
        data class Success(
            val streamInfo: StreamInfo,
            val probeCacheKey: String?,
            /** False when the stream was handed to an external player instead of the internal engine. */
            val enginePrepared: Boolean = true
        ) : Result

        data class Failure(
            val message: UiMessage,
            val recoveryType: PlayerRecoveryType
        ) : Result
    }

    internal suspend fun prepare(
        request: Request,
        isCurrent: () -> Boolean
    ): Result? {
        if (!isCurrent()) return null

        val expiry = request.streamInfo.expirationTime
        if (expiry != null && expiry > 0L && expiry < System.currentTimeMillis()) {
            return Result.Failure(
                message = UiMessage.of(R.string.player_subscription_expired),
                recoveryType = PlayerRecoveryType.SOURCE
            )
        }

        val sourceUrl = request.streamInfo.url
        if (releasesBeforePreparing(heldSourceUrl, heldStream?.url, sourceUrl)) {
            // Free the old torrent's peers and storage before the next one is measured. The engine
            // stops first so that it does not report the ended stream as an error.
            playerEngineCoordinator.currentEngine.stop()
            releaseHeldStream()
        }

        var preparedStreamInfo = request.streamInfo
        var sourceResult = streamPreparer.prepare(request.streamInfo)
        if (sourceResult is DomainResult.Error && sourceUrl != heldSourceUrl &&
            isSameTorrent(heldSourceUrl, sourceUrl) && isCurrent()
        ) {
            // The other file of the held torrent may be what fills the storage; drop it and try once more.
            playerEngineCoordinator.currentEngine.stop()
            releaseHeldStream()
            sourceResult = streamPreparer.prepare(request.streamInfo)
        }
        when (val pluginPrepareResult = sourceResult) {
            is DomainResult.Error -> {
                return Result.Failure(
                    message = UiMessage.raw(pluginPrepareResult.message),
                    recoveryType = PlayerRecoveryType.NETWORK
                )
            }

            DomainResult.Loading -> Unit
            is DomainResult.Success -> {
                preparedStreamInfo = pluginPrepareResult.data.copy(
                    playbackContentKind = request.streamInfo.playbackContentKind,
                    livePlaybackIdentity = request.streamInfo.livePlaybackIdentity
                )
                holdPreparedStream(sourceUrl, preparedStreamInfo)
            }
        }

        var probeCacheKey: String? = null
        if (request.probeBeforePlayback && shouldProbePlaybackUrl(request, preparedStreamInfo.url)) {
            probePlaybackUrl(preparedStreamInfo)?.let { failure ->
                return Result.Failure(failure.message, failure.recoveryType)
            }
            probeCacheKey = resolvePlaybackProbeCacheKey(
                currentStreamUrl = request.currentStreamUrl,
                url = preparedStreamInfo.url
            )
        }

        if (!isCurrent()) return null
        if (request.requiredSourceType != null &&
            (StreamTypeResolver.resolve(preparedStreamInfo) != request.requiredSourceType ||
                preparedStreamInfo.playbackContentKind != PlaybackContentKind.ON_DEMAND)) {
            val notProgressive = if (request.contentType == ContentType.MOVIE) {
                R.string.player_movie_fallback_not_progressive
            } else {
                R.string.player_episode_fallback_not_progressive_ondemand
            }
            return Result.Failure(UiMessage.of(notProgressive), PlayerRecoveryType.SOURCE)
        }
        applyPlaybackPreferences(
            engine = playerEngineCoordinator.currentEngine,
            contentType = request.contentType,
            providerId = request.providerId,
            playbackQualityScope = request.playbackQualityScope,
            temporaryPlaybackQualityPreference = request.temporaryPlaybackQualityPreference,
            audioVideoOffsetMs = request.audioVideoOffsetMs,
            vodTrackPreferences = request.vodTrackPreferences
        )
        if (!isCurrent()) return null

        val engine = playerEngineCoordinator.currentEngine
        if (request.deferEngineToExternalPlayer && canHandToExternalPlayer(preparedStreamInfo)) {
            engine.stopLiveTimeshift()
            engine.stop()
            return Result.Success(
                streamInfo = preparedStreamInfo,
                probeCacheKey = probeCacheKey,
                enginePrepared = false
            )
        }
        engine.prepare(preparedStreamInfo)
        return Result.Success(
            streamInfo = preparedStreamInfo,
            probeCacheKey = probeCacheKey
        )
    }

    /**
     * Applies provider/plugin stream preparation without touching the foreground player.
     * Preload candidates use this path so request metadata is retained while probes,
     * preference changes, and foreground preparation remain side-effect free.
     */
    internal suspend fun prepareStreamForPreload(streamInfo: StreamInfo): StreamInfo? {
        val expiry = streamInfo.expirationTime
        if (expiry != null && expiry > 0L && expiry < System.currentTimeMillis()) {
            return null
        }
        // Preparing a magnet starts a torrent; a neighbor that may never play must not.
        if (isMagnetUrl(streamInfo.url)) return null
        val prepared = when (val result = streamPreparer.prepare(streamInfo)) {
            is DomainResult.Error -> return null
            DomainResult.Loading -> streamInfo
            is DomainResult.Success -> result.data.copy(
                playbackContentKind = streamInfo.playbackContentKind,
                livePlaybackIdentity = streamInfo.livePlaybackIdentity
            )
        }
        val preparedExpiry = prepared.expirationTime
        if (preparedExpiry != null && preparedExpiry > 0L && preparedExpiry < System.currentTimeMillis()) {
            return null
        }
        return prepared
    }

    /** Speed picked in the player. It lasts as long as the player and leaves the default setting alone. */
    internal var sessionPlaybackSpeed: Float? = null

    internal suspend fun applyPlaybackPreferences(
        engine: PlayerEngine,
        contentType: ContentType,
        audioVideoOffsetMs: Int,
        providerId: Long = -1L,
        playbackQualityScope: ContentQualityScope? = null,
        temporaryPlaybackQualityPreference: ScopedPlaybackQualityPreference? = null,
        vodTrackPreferences: VodTrackPreferences? = null,
        keepScopedQualityLimits: Boolean = false
    ) {
        engine.setMuted(playerPreferencesCoordinator.playerMuted.first())
        engine.setPlaybackSpeed(
            if (contentType == ContentType.LIVE) {
                1f
            } else {
                sessionPlaybackSpeed ?: playerPreferencesCoordinator.playerPlaybackSpeed.first()
            }
        )
        engine.setPreferredAudioLanguage(
            resolvePreferredAudioLanguage(
                preferredAudioLanguage = playerPreferencesCoordinator.preferredAudioLanguage.first(),
                appLanguage = playerPreferencesCoordinator.appLanguage.first()
            )
        )
        engine.setPinnedSubtitleLanguages(playerPreferencesCoordinator.pinnedSubtitleLanguages.first())
        engine.setVodTrackPreferences(vodTrackPreferences)
        engine.setPlaybackQualityPreferences(playerPreferencesCoordinator.playbackQualityPreferences.first())
        if (!keepScopedQualityLimits) {
            val providerQualityPreference = providerId.takeIf { it > 0L }
                ?.let(PlaybackQualityPreferenceScope::providerDefault)
                ?.let { scope -> playerPreferencesCoordinator.getPlaybackQualityPreference(scope).first() }
            val contentQualityPreference = playbackQualityScope
                ?.takeIf { it.scope.providerId == providerId }
                ?.let { scope -> playerPreferencesCoordinator.getPlaybackQualityPreference(scope).first() }
            engine.setScopedPlaybackQualityPreferences(
                providerDefault = providerQualityPreference,
                contentPreference = contentQualityPreference,
                temporarySelection = temporaryPlaybackQualityPreference
            )
        }
        engine.setSurfaceMode(playerPreferencesCoordinator.playerSurfaceMode.first())
        engine.setPlaybackBufferMode(playerPreferencesCoordinator.playerPlaybackBufferMode.first())
        engine.setVodHttpProtocolMode(playerPreferencesCoordinator.playerVodHttpProtocolMode.first())
        engine.setFastRetryOnTransientFailures(playerPreferencesCoordinator.playerFastRetryOnTransientFailures.first())
        // The switch comes first: an engine with sync off keeps every offset at zero.
        engine.setAudioVideoSyncEnabled(playerPreferencesCoordinator.playerAudioVideoSyncEnabled.first())
        engine.setAudioVideoOffsetMs(audioVideoOffsetMs)
    }

    internal suspend fun resolveVodTrackPreferences(
        contentType: ContentType,
        providerId: Long,
        contentId: Long,
        seriesId: Long?
    ): VodTrackPreferences? {
        val scope = buildVodTrackPreferenceScope(
            contentType = contentType,
            providerId = providerId,
            contentId = contentId,
            seriesId = seriesId
        ) ?: return null
        return playerPreferencesCoordinator.getVodTrackPreferences(scope).first()
            ?: playerPreferencesCoordinator.globalVodTrackPreferences.first()
    }

    private suspend fun shouldProbePlaybackUrl(request: Request, url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val providerId = request.providerId.takeIf { it > 0L } ?: return false
        val provider = providerRepository.getProvider(providerId) ?: return false
        val cacheKey = resolvePlaybackProbeCacheKey(
            currentStreamUrl = request.currentStreamUrl,
            url = url
        )
        val hasInternalSource =
            playerContentResolver.isInternalStreamUrl(request.currentStreamUrl) ||
                playerContentResolver.isInternalStreamUrl(url)
        return shouldProbeProviderStreamUrl(
            providerType = provider.type,
            url = url,
            hasInternalSource = hasInternalSource,
            probeAlreadyPassed = cacheKey in request.probePassedPlaybackKeys
        )
    }

    private suspend fun probePlaybackUrl(streamInfo: StreamInfo): PlaybackProbeFailure? {
        return runSuspendCatching {
            withContext(Dispatchers.IO) {
                val request = HttpRequest.Builder()
                    .url(streamInfo.url)
                    .get()
                    .header("Range", "bytes=0-0")
                    .apply {
                        streamInfo.userAgent?.takeIf { it.isNotBlank() }?.let { header("User-Agent", it) }
                        streamInfo.headers.forEach { (name, value) -> header(name, value) }
                    }
                    .build()
                val probeClient = if (
                    streamInfo.playbackTransportPolicy != null ||
                    streamInfo.allowInvalidSsl ||
                    streamInfo.proxyHost.isNotBlank()
                ) {
                    okHttpClient.newBuilder()
                        .apply {
                            val transportPolicy = streamInfo.playbackTransportPolicy
                            if (transportPolicy != null) {
                                applyPlaybackTransportPolicy(transportPolicy)
                            } else if (streamInfo.allowInvalidSsl) {
                                applyUnsafeTlsBypass()
                            }
                            streamInfo.httpProxy()?.let { proxy(it) }
                        }
                        .build()
                } else {
                    okHttpClient
                }
                probeClient.newCall(request).execute().use { response ->
                    resolvePlaybackProbeFailure(response.code)
                }
            }
        }.getOrNull()
    }

    private fun StreamInfo.httpProxy(): Proxy? {
        val host = proxyHost.trim().takeIf { it.isNotBlank() } ?: return null
        val port = proxyPort ?: return null
        return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
    }
}

private val MAGNET_INFO_HASH = Regex("[?&]xt=urn:btih:([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)

private fun isMagnetUrl(url: String): Boolean = url.trimStart().startsWith("magnet:", ignoreCase = true)

/**
 * Whether a held torrent is given up before [nextSourceUrl] is prepared rather than after. It stays
 * while the same item or another file of the same torrent is prepared, so that its session survives.
 * Other held streams are released once their successor is ready.
 */
internal fun releasesBeforePreparing(heldSourceUrl: String?, heldUrl: String?, nextSourceUrl: String): Boolean {
    if (heldUrl == null || heldSourceUrl == null || !isMagnetUrl(heldSourceUrl)) return false
    if (nextSourceUrl == heldUrl || nextSourceUrl == heldSourceUrl) return false
    return !isSameTorrent(heldSourceUrl, nextSourceUrl)
}

private fun isSameTorrent(first: String?, second: String): Boolean {
    val firstHash = first?.let { MAGNET_INFO_HASH.find(it)?.groupValues?.get(1) } ?: return false
    return firstHash.equals(MAGNET_INFO_HASH.find(second)?.groupValues?.get(1), ignoreCase = true)
}
