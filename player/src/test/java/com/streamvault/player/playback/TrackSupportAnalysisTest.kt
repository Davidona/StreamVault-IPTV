@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackSupportAnalysisTest {
    private fun group(type: Int, mime: String, support: Int): Tracks.Group {
        val format = Format.Builder().setSampleMimeType(mime).build()
        return Tracks.Group(TrackGroup(format), false, intArrayOf(support), booleanArrayOf(false))
    }

    private fun tracks(vararg groups: Tracks.Group) = Tracks(groups.toList())

    @Test
    fun `no tracks of the type is absent so audio only and unknown streams never error`() {
        assertThat(analyzeTrackTypeSupport(Tracks.EMPTY, C.TRACK_TYPE_VIDEO)).isEqualTo(TrackTypeSupport.ABSENT)
        val audioOnly = tracks(group(C.TRACK_TYPE_AUDIO, MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED))
        assertThat(analyzeTrackTypeSupport(audioOnly, C.TRACK_TYPE_VIDEO)).isEqualTo(TrackTypeSupport.ABSENT)
    }

    @Test
    fun `a handled track makes the type playable`() {
        val t = tracks(
            group(C.TRACK_TYPE_VIDEO, MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_TYPE),
            group(C.TRACK_TYPE_VIDEO, MimeTypes.VIDEO_H264, C.FORMAT_HANDLED)
        )
        assertThat(analyzeTrackTypeSupport(t, C.TRACK_TYPE_VIDEO)).isEqualTo(TrackTypeSupport.PLAYABLE)
    }

    @Test
    fun `unsupported codec and missing drm keys are told apart`() {
        val codec = tracks(group(C.TRACK_TYPE_VIDEO, MimeTypes.VIDEO_AV1, C.FORMAT_UNSUPPORTED_TYPE))
        val drm = tracks(group(C.TRACK_TYPE_AUDIO, MimeTypes.AUDIO_AAC, C.FORMAT_UNSUPPORTED_DRM))
        assertThat(analyzeTrackTypeSupport(codec, C.TRACK_TYPE_VIDEO)).isEqualTo(TrackTypeSupport.UNPLAYABLE_CODEC)
        assertThat(analyzeTrackTypeSupport(drm, C.TRACK_TYPE_AUDIO)).isEqualTo(TrackTypeSupport.UNPLAYABLE_DRM)
    }

    @Test
    fun `exceeding capabilities counts as playable only when allowed`() {
        val heavy = tracks(group(C.TRACK_TYPE_VIDEO, MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES))
        assertThat(analyzeTrackTypeSupport(heavy, C.TRACK_TYPE_VIDEO)).isEqualTo(TrackTypeSupport.UNPLAYABLE_CODEC)
        assertThat(analyzeTrackTypeSupport(heavy, C.TRACK_TYPE_VIDEO, allowExceedsCapabilities = true))
            .isEqualTo(TrackTypeSupport.PLAYABLE)
    }

    @Test
    fun `mime types are listed per track type`() {
        val t = tracks(
            group(C.TRACK_TYPE_VIDEO, MimeTypes.VIDEO_H264, C.FORMAT_HANDLED),
            group(C.TRACK_TYPE_AUDIO, MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED)
        )
        assertThat(trackMimeTypes(t, C.TRACK_TYPE_VIDEO)).containsExactly(MimeTypes.VIDEO_H264)
    }
}
