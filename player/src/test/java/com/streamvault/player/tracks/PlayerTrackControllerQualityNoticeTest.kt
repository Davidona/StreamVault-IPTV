package com.streamvault.player.tracks

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackQualityConstraintSource
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.VideoQualityIssue
import com.streamvault.player.PlayerTrack
import com.streamvault.player.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerTrackControllerQualityNoticeTest {
    private val controller = PlayerTrackController(RuntimeEnvironment.getApplication())

    @Suppress("UNCHECKED_CAST")
    private fun offer(vararg qualities: Pair<Int?, Long?>) {
        val flow = PlayerTrackController::class.java.getDeclaredField("_availableVideoTracks")
            .apply { isAccessible = true }.get(controller) as MutableStateFlow<List<PlayerTrack>>
        flow.value = qualities.mapIndexed { index, (height, bitrate) ->
            PlayerTrack(
                id = "v$index", name = "v$index", language = null, type = TrackType.VIDEO, isSelected = index == 0,
                videoHeight = height, videoBitrateBps = bitrate
            )
        }
    }

    private fun limitTo(height: Int?, bitrate: Long? = null) {
        controller.setPlaybackQualityPreferences(
            PlaybackQualityPreferences(PlaybackQualityProfile.CUSTOM, PlaybackQualityLimit(height, bitrate))
        )
    }

    private fun notice(multiview: Boolean = false, compatibility: Boolean = false) =
        controller.playbackQualityNotice(multiview, compatibility)

    @Test
    fun `a single quality above the limit gives a notice naming the setting`() {
        limitTo(1080)
        offer(2160 to null)

        val notice = notice()!!

        assertThat(notice.videoHeight).isEqualTo(2160)
        assertThat(notice.limit.maxVideoHeight).isEqualTo(1080)
        assertThat(notice.exceeded).isEqualTo(VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT)
        assertThat(notice.source).isEqualTo(PlaybackQualityConstraintSource.PROFILE)
    }

    @Test
    fun `a provider limit below the general one is named as the source`() {
        limitTo(2160)
        controller.setScopedPlaybackQualityPreferences(
            ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(1080)), null, null
        )
        offer(2160 to null)

        assertThat(notice()?.source).isEqualTo(PlaybackQualityConstraintSource.PROVIDER_DEFAULT)
    }

    @Test
    fun `one quality that fits means no notice`() {
        limitTo(1080)
        offer(2160 to null, 1080 to null)

        assertThat(notice()).isNull()
    }

    @Test
    fun `the notice reports the lowest quality when several exceed the limit`() {
        limitTo(480)
        offer(2160 to null, 720 to null, 1080 to null)

        assertThat(notice()?.videoHeight).isEqualTo(720)
    }

    @Test
    fun `a bitrate above the limit is reported as bitrate`() {
        limitTo(null, 4_000_000L)
        offer(1080 to 9_000_000L)

        val notice = notice()!!

        assertThat(notice.exceeded).isEqualTo(VideoQualityIssue.EXCEEDS_BITRATE_LIMIT)
        assertThat(notice.videoBitrateBps).isEqualTo(9_000_000L)
    }

    @Test
    fun `an unknown height is not treated as above the limit`() {
        limitTo(720, 2_000_000L)
        offer(null to null)

        assertThat(notice()).isNull()
    }

    @Test
    fun `multiview and the compatibility decoder never give a notice by themselves`() {
        offer(2160 to null)

        assertThat(notice(multiview = true, compatibility = true)).isNull()
    }

    @Test
    fun `no tracks means no notice`() {
        limitTo(480)

        assertThat(notice()).isNull()
    }
}
