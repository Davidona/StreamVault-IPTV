package com.streamvault.domain.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackQualityPolicyTest {
    private val custom1080 = PlaybackQualityPreferences(
        profile = PlaybackQualityProfile.CUSTOM,
        customLimit = PlaybackQualityLimit(1080, 8_000_000L)
    )

    private fun height(value: Int) =
        ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(value))

    private val noLimit = ScopedPlaybackQualityPreference(
        QualityLimitOverride.NoAdditionalLimit, QualityLimitOverride.NoAdditionalLimit
    )

    @Test
    fun `the lower of the profile and connection limits applies`() {
        val preferences = custom1080.copy(wifiLimit = PlaybackQualityLimit(720), ethernetLimit = PlaybackQualityLimit(2160))

        val wifi = resolve(preferences, PlaybackConnectionType.WIFI)
        assertThat(wifi.limit).isEqualTo(PlaybackQualityLimit(720, 8_000_000L))
        assertThat(wifi.heightSource).isEqualTo(PlaybackQualityConstraintSource.CONNECTION)
        assertThat(wifi.bitrateSource).isEqualTo(PlaybackQualityConstraintSource.PROFILE)

        val ethernet = resolve(preferences, PlaybackConnectionType.ETHERNET)
        assertThat(ethernet.limit.maxVideoHeight).isEqualTo(1080)
        assertThat(ethernet.heightSource).isEqualTo(PlaybackQualityConstraintSource.PROFILE)
    }

    @Test
    fun `the most specific saved limit wins, higher or lower`() {
        val provider = resolve(custom1080, provider = height(2160))
        assertThat(provider.limit.maxVideoHeight).isEqualTo(2160)
        assertThat(provider.heightSource).isEqualTo(PlaybackQualityConstraintSource.PROVIDER_DEFAULT)

        val channel = resolve(custom1080, provider = height(720), content = height(2160))
        assertThat(channel.limit.maxVideoHeight).isEqualTo(2160)
        assertThat(channel.heightSource).isEqualTo(PlaybackQualityConstraintSource.CONTENT_PREFERENCE)

        val temporary = resolve(custom1080, content = height(2160), temporary = height(480))
        assertThat(temporary.limit.maxVideoHeight).isEqualTo(480)
        assertThat(temporary.heightSource).isEqualTo(PlaybackQualityConstraintSource.TEMPORARY_SELECTION)
    }

    @Test
    fun `height and bitrate are decided separately`() {
        val result = resolve(custom1080, provider = height(2160))

        assertThat(result.limit).isEqualTo(PlaybackQualityLimit(2160, 8_000_000L))
        assertThat(result.bitrateSource).isEqualTo(PlaybackQualityConstraintSource.PROFILE)
    }

    @Test
    fun `no limit also lifts the general limits`() {
        val result = resolve(custom1080, provider = height(720), content = noLimit)

        assertThat(result.limit).isEqualTo(PlaybackQualityLimit.NONE)
        assertThat(result.constraints).isEmpty()
    }

    @Test
    fun `runtime constraints still lower an unlimited or higher setting`() {
        val multiview = PlaybackQualityConstraint(PlaybackQualityConstraintSource.MULTIVIEW, PlaybackQualityLimit(720))

        val result = PlaybackQualityPolicyResolver.resolve(
            PlaybackQualityPolicyInput(
                preferences = custom1080, contentPreference = noLimit, runtimeConstraints = listOf(multiview)
            )
        )

        assertThat(result.limit.maxVideoHeight).isEqualTo(720)
        assertThat(result.heightSource).isEqualTo(PlaybackQualityConstraintSource.MULTIVIEW)
    }

    @Test
    fun `invalid saved values are ignored`() {
        assertThat(resolve(custom1080, provider = height(0)).limit.maxVideoHeight).isEqualTo(1080)
    }

    @Test
    fun `only known values above the limit are issues`() {
        val policy = resolve(custom1080)

        assertThat(policy.evaluate(VideoQualityCandidate("a", null, null)).issues).isEmpty()
        assertThat(policy.evaluate(VideoQualityCandidate("a", 1080, 8_000_000L)).issues).isEmpty()
        assertThat(policy.evaluate(VideoQualityCandidate("a", 2160, null)).issues)
            .containsExactly(VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT)
        assertThat(policy.evaluate(VideoQualityCandidate("a", null, 9_000_000L)).issues)
            .containsExactly(VideoQualityIssue.EXCEEDS_BITRATE_LIMIT)
    }

    @Test
    fun `live scopes separate versions and drop the local provider id from the group`() {
        assertThat(PlaybackQualityPreferenceScope.liveChannel(7L, 42L))
            .isEqualTo(PlaybackQualityPreferenceScope(7L, PlaybackQualityPreferenceScopeType.LIVE_REMOTE_CHANNEL, "42"))
        assertThat(PlaybackQualityPreferenceScope.liveChannel(7L, 0L)).isNull()
        assertThat(PlaybackQualityPreferenceScope.liveChannelGroup(7L, "7_beinsports1")?.key).isEqualTo("beinsports1")
        assertThat(PlaybackQualityPreferenceScope.liveChannelGroup(7L, " ")).isNull()
    }

    private fun resolve(
        preferences: PlaybackQualityPreferences,
        connection: PlaybackConnectionType = PlaybackConnectionType.UNCLASSIFIED,
        provider: ScopedPlaybackQualityPreference? = null,
        content: ScopedPlaybackQualityPreference? = null,
        temporary: ScopedPlaybackQualityPreference? = null
    ) = PlaybackQualityPolicyResolver.resolve(
        PlaybackQualityPolicyInput(
            preferences = preferences,
            connection = connection,
            providerDefault = provider,
            contentPreference = content,
            temporarySelection = temporary
        )
    )
}
