package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.provider.ProviderInternalStreamKind
import com.streamvault.domain.provider.ProviderInternalStreamUrl
import org.junit.Test

class PlayerAlternateStreamSupportTest {
    @Test
    fun buildXtreamLiveTsFallbackUrl_convertsLiveHlsInternalUrlToTs() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "m3u8"
        )

        val fallbackUrl = buildXtreamLiveTsFallbackUrl(
            currentStreamUrl = currentUrl,
            currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8"
        )

        assertThat(fallbackUrl).isEqualTo(
            ProviderInternalStreamUrl.build(
                providerId = 7,
                kind = ProviderInternalStreamKind.LIVE,
                streamId = 61351,
                containerExtension = "ts"
            )
        )
    }

    @Test
    fun buildXtreamLiveTsFallbackUrl_ignoresDirectHlsUrl() {
        assertThat(
            buildXtreamLiveTsFallbackUrl(
                currentStreamUrl = "http://example.test/hls/index.m3u8",
                currentResolvedPlaybackUrl = "http://example.test/hls/index.m3u8"
            )
        ).isNull()
    }

    @Test
    fun buildXtreamLiveTsFallbackUrl_ignoresDirectUrlShapedLikeAnXtreamPath() {
        assertThat(
            buildXtreamLiveTsFallbackUrl(
                currentStreamUrl = "http://example.test/live/user/pass/61351.m3u8",
                currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8?token=abc"
            )
        ).isNull()
    }

    @Test
    fun selectNextLiveRecoveryCandidate_offersNothingForSingleM3uHlsChannel() {
        val url = "http://example.test/hls/index.m3u8"
        val channel = Channel(id = 10, name = "Live", providerId = 7, streamId = 10, streamUrl = url)

        listOf(false, true).forEach { preferTsFallback ->
            assertThat(
                selectNextLiveRecoveryCandidate(
                    channel = channel,
                    currentVariantId = 10,
                    currentStreamUrl = url,
                    currentResolvedPlaybackUrl = url,
                    triedAlternativeStreams = setOf(url),
                    failedStreamsThisSession = mapOf(url to 1),
                    preferXtreamTsFallback = preferTsFallback
                )
            ).isNull()
        }
    }

    @Test
    fun selectNextLiveRecoveryCandidate_stillOffersAlternateForM3uHlsChannel() {
        val url = "http://example.test/hls/index.m3u8"
        val backup = "http://example.test/hls/backup.m3u8"
        val channel = Channel(
            id = 10,
            name = "Live",
            providerId = 7,
            streamId = 10,
            streamUrl = url,
            alternativeStreams = listOf(backup)
        )

        val candidate = selectNextLiveRecoveryCandidate(
            channel = channel,
            currentVariantId = 10,
            currentStreamUrl = url,
            currentResolvedPlaybackUrl = url,
            triedAlternativeStreams = emptySet(),
            failedStreamsThisSession = emptyMap(),
            preferXtreamTsFallback = true
        )

        assertThat(candidate?.kind).isEqualTo(LiveRecoveryCandidateKind.ALTERNATE)
        assertThat(candidate?.url).isEqualTo(backup)
    }

    @Test
    fun buildXtreamLiveTsFallbackUrl_ignoresNonLiveInternalUrl() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.MOVIE,
            streamId = 61351,
            containerExtension = "m3u8"
        )

        assertThat(
            buildXtreamLiveTsFallbackUrl(
                currentStreamUrl = currentUrl,
                currentResolvedPlaybackUrl = "http://example.test/movie/user/pass/61351.m3u8"
            )
        ).isNull()
    }

    @Test
    fun buildXtreamLiveTsFallbackUrl_ignoresUppercaseNonLiveInternalUrl() {
        assertThat(
            buildXtreamLiveTsFallbackUrl(
                currentStreamUrl = "xtream://7/MOVIE/61351?ext=m3u8",
                currentResolvedPlaybackUrl = "http://example.test/movie/user/pass/61351.m3u8"
            )
        ).isNull()
    }

    @Test
    fun buildXtreamLiveTsFallbackUrl_ignoresAlreadyTsLiveUrl() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "ts"
        )

        assertThat(
            buildXtreamLiveTsFallbackUrl(
                currentStreamUrl = currentUrl,
                currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.ts"
            )
        ).isNull()
    }

    @Test
    fun selectXtreamLiveTsFallbackUrl_skipsTriedFallback() {
        val fallbackUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "ts"
        )

        assertThat(
            selectXtreamLiveTsFallbackUrl(
                currentStreamUrl = "xtream://7/live/61351?ext=m3u8",
                currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8",
                triedAlternativeStreams = setOf(fallbackUrl),
                failedStreamsThisSession = emptyMap()
            )
        ).isNull()
    }

    @Test
    fun selectXtreamLiveTsFallbackUrl_skipsFailedFallback() {
        val fallbackUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "ts"
        )

        assertThat(
            selectXtreamLiveTsFallbackUrl(
                currentStreamUrl = "xtream://7/live/61351?ext=m3u8",
                currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8",
                triedAlternativeStreams = emptySet(),
                failedStreamsThisSession = mapOf(fallbackUrl to 1)
            )
        ).isNull()
    }

    @Test
    fun selectNextLiveRecoveryCandidate_prefersTsFallbackBeforeVariantsWhenRequested() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "m3u8"
        )
        val variantUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61352,
            containerExtension = "m3u8"
        )
        val channel = Channel(
            id = 10,
            name = "Live",
            providerId = 7,
            streamId = 61351,
            streamUrl = currentUrl,
            selectedVariantId = 10,
            variants = listOf(
                LiveChannelVariant(
                    rawChannelId = 11,
                    logicalGroupId = "live",
                    providerId = 7,
                    originalName = "Live HD",
                    canonicalName = "Live",
                    streamUrl = variantUrl,
                    streamId = 61352
                )
            )
        )

        val candidate = selectNextLiveRecoveryCandidate(
            channel = channel,
            currentVariantId = 10,
            currentStreamUrl = currentUrl,
            currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8",
            triedAlternativeStreams = emptySet(),
            failedStreamsThisSession = emptyMap(),
            preferXtreamTsFallback = true
        )

        assertThat(candidate?.kind).isEqualTo(LiveRecoveryCandidateKind.XTREAM_TS_FALLBACK)
        assertThat(candidate?.url).isEqualTo(
            ProviderInternalStreamUrl.build(
                providerId = 7,
                kind = ProviderInternalStreamKind.LIVE,
                streamId = 61351,
                containerExtension = "ts"
            )
        )
    }

    @Test
    fun selectNextLiveRecoveryCandidate_skipsTsFallbackWhenDisallowed() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "m3u8"
        )
        val channel = Channel(
            id = 10,
            name = "Live",
            providerId = 7,
            streamId = 61351,
            streamUrl = currentUrl,
            selectedVariantId = 10
        )

        val candidate = selectNextLiveRecoveryCandidate(
            channel = channel,
            currentVariantId = 10,
            currentStreamUrl = currentUrl,
            currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8",
            triedAlternativeStreams = emptySet(),
            failedStreamsThisSession = emptyMap(),
            preferXtreamTsFallback = true,
            allowXtreamTsFallback = false
        )

        assertThat(candidate).isNull()
    }

    @Test
    fun selectNextLiveRecoveryCandidate_keepsVariantPreferenceByDefault() {
        val currentUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61351,
            containerExtension = "m3u8"
        )
        val variantUrl = ProviderInternalStreamUrl.build(
            providerId = 7,
            kind = ProviderInternalStreamKind.LIVE,
            streamId = 61352,
            containerExtension = "m3u8"
        )
        val channel = Channel(
            id = 10,
            name = "Live",
            providerId = 7,
            streamId = 61351,
            streamUrl = currentUrl,
            selectedVariantId = 10,
            variants = listOf(
                LiveChannelVariant(
                    rawChannelId = 11,
                    logicalGroupId = "live",
                    providerId = 7,
                    originalName = "Live HD",
                    canonicalName = "Live",
                    streamUrl = variantUrl,
                    streamId = 61352
                )
            )
        )

        val candidate = selectNextLiveRecoveryCandidate(
            channel = channel,
            currentVariantId = 10,
            currentStreamUrl = currentUrl,
            currentResolvedPlaybackUrl = "http://example.test/live/user/pass/61351.m3u8",
            triedAlternativeStreams = emptySet(),
            failedStreamsThisSession = emptyMap(),
            preferXtreamTsFallback = false
        )

        assertThat(candidate?.kind).isEqualTo(LiveRecoveryCandidateKind.VARIANT)
        assertThat(candidate?.url).isEqualTo(variantUrl)
    }
}
