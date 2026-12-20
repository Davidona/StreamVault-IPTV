package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackQualityLimit
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What Media3 really selects with the parameters used for limits. */
@RunWith(RobolectricTestRunner::class)
class QualityLimitTrackSelectionTest {
    private val appContext = RuntimeEnvironment.getApplication()

    private val videoRenderer = object : RendererCapabilities {
        override fun getName() = "video"
        override fun getTrackType() = C.TRACK_TYPE_VIDEO
        override fun supportsFormat(format: Format) = RendererCapabilities.create(
            C.FORMAT_HANDLED, RendererCapabilities.ADAPTIVE_SEAMLESS, RendererCapabilities.TUNNELING_NOT_SUPPORTED
        )
        override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_SEAMLESS
    }

    private fun selectedHeights(limit: PlaybackQualityLimit, vararg heights: Int): List<Int> {
        val selector = DefaultTrackSelector(appContext).apply {
            // The player and the preload manager both activate changed parameters this way.
            init(TrackSelector.InvalidationListener(::onParametersActivated), DefaultBandwidthMeter.getSingletonInstance(appContext))
            parameters = preloadSelectionParameters(
                parameters.buildUpon().clearViewportSizeConstraints().build(),
                limit
            )
        }
        val formats = heights.map {
            Format.Builder().setId("$it").setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(it * 16 / 9).setHeight(it).setAverageBitrate(it * 2_000).build()
        }
        val selection = selector.selectTracks(
            arrayOf<RendererCapabilities>(videoRenderer),
            TrackGroupArray(TrackGroup(*formats.toTypedArray())),
            MediaPeriodId(Any()),
            Timeline.EMPTY
        ).selections[0]!!
        return (0 until selection.length()).map { selection.getFormat(it).height }.sorted()
    }

    @Test
    fun `qualities above the limit are left out`() {
        assertThat(selectedHeights(PlaybackQualityLimit(1080), 2160, 1080, 720)).containsExactly(720, 1080)
    }

    @Test
    fun `the only quality plays even above the limit`() {
        assertThat(selectedHeights(PlaybackQualityLimit(1080), 2160)).containsExactly(2160)
    }

    @Test
    fun `the lowest quality plays when none fits`() {
        assertThat(selectedHeights(PlaybackQualityLimit(480), 2160, 720, 1080)).containsExactly(720)
        assertThat(selectedHeights(PlaybackQualityLimit(null, 1_000_000L), 2160, 720, 1080)).containsExactly(720)
    }

    @Test
    fun `no limit keeps every quality`() {
        assertThat(selectedHeights(PlaybackQualityLimit.NONE, 2160, 1080)).containsExactly(1080, 2160)
    }
}
