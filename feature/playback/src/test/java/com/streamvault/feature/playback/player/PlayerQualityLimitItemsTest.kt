package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.model.LiveChannelVariantAttributes
import com.streamvault.domain.settings.PlaybackQualityConstraintSource
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.feature.playback.R
import org.junit.Test

class PlayerQualityLimitItemsTest {
    private fun height(value: Int) =
        ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(value))

    private fun items(
        isLive: Boolean = true,
        height: Int? = 1080,
        bitrate: Long? = null,
        content: ScopedPlaybackQualityPreference? = null,
        provider: ScopedPlaybackQualityPreference? = null,
        temporary: ScopedPlaybackQualityPreference? = null,
        general: Boolean = false
    ) = buildPlayerQualityLimitItems(isLive, true, true, height, bitrate, content, provider, temporary, general)

    @Test
    fun `without saved limits only the three ways to set one are offered`() {
        assertThat(items().map { it.action }).containsExactly(
            PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.CONTENT, 1080),
            PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.PROVIDER, 1080),
            PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.PLAYBACK, 1080)
        ).inOrder()
    }

    @Test
    fun `saved limits can be removed first and are not offered again`() {
        val actions = items(content = height(1080), provider = height(720), temporary = height(1080)).map { it.action }

        assertThat(actions.take(3)).containsExactly(
            PlayerQualityLimitAction.Remove(PlayerQualityLimitTarget.CONTENT),
            PlayerQualityLimitAction.Remove(PlayerQualityLimitTarget.PROVIDER),
            PlayerQualityLimitAction.Remove(PlayerQualityLimitTarget.PLAYBACK)
        ).inOrder()
        assertThat(actions).containsNoneOf(
            PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.CONTENT, 1080),
            PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.PLAYBACK, 1080)
        )
        assertThat(actions).contains(PlayerQualityLimitAction.SetHeight(PlayerQualityLimitTarget.PROVIDER, 1080))
    }

    @Test
    fun `lifting limits is offered only when another limit applies`() {
        val lift = PlayerQualityLimitAction.LiftForContent
        assertThat(items().map { it.action }).doesNotContain(lift)
        assertThat(items(general = true).map { it.action }).contains(lift)
        assertThat(items(provider = height(720)).map { it.action }).contains(lift)
        assertThat(items(general = true, content = NO_QUALITY_LIMIT).map { it.action }).doesNotContain(lift)
    }

    @Test
    fun `bitrate is offered for the item and the provider only when known`() {
        val actions = items(height = null, bitrate = 6_000_000L).map { it.action }

        assertThat(actions).containsExactly(
            PlayerQualityLimitAction.SetBitrate(PlayerQualityLimitTarget.CONTENT, 6_000_000L),
            PlayerQualityLimitAction.SetBitrate(PlayerQualityLimitTarget.PROVIDER, 6_000_000L)
        ).inOrder()
    }

    @Test
    fun `movies and series are called titles`() {
        assertThat(items(isLive = false).first().label).isEqualTo(R.string.player_quality_limit_title)
    }

    @Test
    fun `a live limit belongs to the version and falls back to the older one for all versions`() {
        val scope = buildContentQualityScope(7L, ContentType.LIVE, null, null, "7_bein1", 42L)!!

        assertThat(scope.scope.type).isEqualTo(PlaybackQualityPreferenceScopeType.LIVE_REMOTE_CHANNEL)
        assertThat(scope.scope.key).isEqualTo("42")
        assertThat(scope.sharedLiveScope?.key).isEqualTo("bein1")
    }

    @Test
    fun `without a stream id the group holds the live limit`() {
        val scope = buildContentQualityScope(7L, ContentType.LIVE, null, null, "7_bein1", 0L)!!

        assertThat(scope.scope.type).isEqualTo(PlaybackQualityPreferenceScopeType.LIVE_CHANNEL_GROUP)
        assertThat(scope.sharedLiveScope).isNull()
    }

    @Test
    fun `movies and series need a provider key`() {
        assertThat(buildContentQualityScope(7L, ContentType.MOVIE, "12", null)?.scope?.key).isEqualTo("12")
        assertThat(buildContentQualityScope(7L, ContentType.MOVIE, null, null)).isNull()
        assertThat(buildContentQualityScope(7L, ContentType.SERIES_EPISODE, null, "34")?.scope?.key).isEqualTo("34")
        assertThat(buildContentQualityScope(0L, ContentType.MOVIE, "12", null)).isNull()
    }

    @Test
    fun `the notice offers the best other version known to fit`() {
        val channel = channel(
            variant(1L, declared = 2160), variant(2L, declared = 720), variant(3L, observed = 1080), variant(4L)
        )

        assertThat(versionWithinHeightLimit(channel, 1080)).isEqualTo(PlayerQualityVersion(3L, 1080))
        assertThat(versionWithinHeightLimit(channel, 720)).isEqualTo(PlayerQualityVersion(2L, 720))
        assertThat(versionWithinHeightLimit(channel, 480)).isNull()
        assertThat(versionWithinHeightLimit(channel, null)).isNull()
    }

    @Test
    fun `only limits saved outside Settings can be removed from the notice`() {
        assertThat(removableQualityLimitTarget(PlaybackQualityConstraintSource.PROVIDER_DEFAULT))
            .isEqualTo(PlayerQualityLimitTarget.PROVIDER)
        assertThat(removableQualityLimitTarget(PlaybackQualityConstraintSource.PROFILE)).isNull()
        assertThat(removableQualityLimitTarget(PlaybackQualityConstraintSource.CONNECTION)).isNull()
        assertThat(qualityNoticeSourceLabel(PlaybackQualityConstraintSource.CONNECTION, true))
            .isEqualTo(R.string.player_quality_source_settings)
        assertThat(qualityNoticeSourceLabel(PlaybackQualityConstraintSource.CONTENT_PREFERENCE, false))
            .isEqualTo(R.string.player_quality_source_title)
    }

    private fun variant(id: Long, declared: Int? = null, observed: Int = 0) = LiveChannelVariant(
        rawChannelId = id, logicalGroupId = "g", providerId = 7L, originalName = "v$id", canonicalName = "v",
        streamUrl = "https://example.org/$id", streamId = id,
        attributes = LiveChannelVariantAttributes(declaredHeight = declared),
        observedQuality = LiveChannelObservedQuality(lastObservedHeight = observed)
    )

    private fun channel(vararg variants: LiveChannelVariant) =
        Channel(id = 1L, name = "c", providerId = 7L, selectedVariantId = 1L, variants = variants.toList())
}
