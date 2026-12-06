package com.streamvault.app.tvinput

import android.media.tv.TvTrackInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvInputTracksTest {
    private fun audio(lang: String, channels: Int) = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage(lang).setChannelCount(channels).setSampleRate(48_000).build()

    private fun text(lang: String, label: String? = null) = Format.Builder()
        .setSampleMimeType(MimeTypes.TEXT_VTT).setLanguage(lang).setLabel(label).build()

    private fun group(vararg formats: Format, selected: Int = -1, supported: Boolean = true): Tracks.Group {
        val support = IntArray(formats.size) { if (supported) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE }
        val chosen = BooleanArray(formats.size) { it == selected }
        return Tracks.Group(TrackGroup(*formats), false, support, chosen)
    }

    private val tracks = Tracks(
        listOf(
            group(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build(), selected = 0),
            group(audio("en", 2), audio("de", 6), selected = 1),
            group(text("en", "English CC"), selected = -1),
            group(text("fr"), selected = -1, supported = false)
        )
    )

    @Test
    fun idsRoundTrip() {
        val id = tvTrackId(TvTrackInfo.TYPE_SUBTITLE, 3, 2)
        assertEquals(ParsedTvTrackId(TvTrackInfo.TYPE_SUBTITLE, 3, 2), parseTvTrackId(id))
        assertEquals(ParsedTvTrackId(TvTrackInfo.TYPE_AUDIO, 0, 1), parseTvTrackId(tvTrackId(TvTrackInfo.TYPE_AUDIO, 0, 1)))
        assertNull(parseTvTrackId(null))
        assertNull(parseTvTrackId(""))
        assertNull(parseTvTrackId("v0_0"))
        assertNull(parseTvTrackId("a1"))
        assertNull(parseTvTrackId("a-1_0"))
        assertNull(parseTvTrackId("ax_0"))
    }

    @Test
    fun describesSupportedAudioAndSubtitleTracksOnly() {
        val described = describeTvTracks(tracks)
        assertEquals(listOf("a0_0", "a0_1", "s0_0"), described.map { it.id })
        val german = described[1]
        assertEquals("de", german.language)
        assertEquals(6, german.audioChannelCount)
        assertEquals(48_000, german.audioSampleRate)
        assertTrue(german.selected)
        assertEquals("English CC", described[2].label)
        assertEquals("a0_1", selectedTvTrackId(described, TvTrackInfo.TYPE_AUDIO))
        assertNull(selectedTvTrackId(described, TvTrackInfo.TYPE_SUBTITLE))
    }

    @Test
    fun convertsToTvTrackInfo() {
        val info = describeTvTracks(tracks)[1].toTvTrackInfo()
        assertEquals(TvTrackInfo.TYPE_AUDIO, info.type)
        assertEquals("a0_1", info.id)
        assertEquals("de", info.language)
        assertEquals(6, info.audioChannelCount)
    }

    @Test
    fun selectingAudioOverridesThatTrackGroup() {
        val params = TrackSelectionParameters.DEFAULT.withTvTrackSelection(TvTrackInfo.TYPE_AUDIO, "a0_0", tracks)
        assertNotNull(params)
        val override = params!!.overrides.values.single()
        assertEquals(C.TRACK_TYPE_AUDIO, override.type)
        assertEquals(listOf(0), override.trackIndices)
    }

    @Test
    fun selectingSubtitleEnablesTextAndNullDisablesIt() {
        val disabledText = TrackSelectionParameters.DEFAULT.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        val selected = disabledText.withTvTrackSelection(TvTrackInfo.TYPE_SUBTITLE, "s0_0", tracks)!!
        assertFalse(C.TRACK_TYPE_TEXT in selected.disabledTrackTypes)
        val off = selected.withTvTrackSelection(TvTrackInfo.TYPE_SUBTITLE, null, tracks)!!
        assertTrue(C.TRACK_TYPE_TEXT in off.disabledTrackTypes)
    }

    @Test
    fun rejectsUnknownUnsupportedAndMismatchedSelections() {
        val base = TrackSelectionParameters.DEFAULT
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_AUDIO, "a0_9", tracks))
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_AUDIO, "a5_0", tracks))
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_AUDIO, "s0_0", tracks))
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_SUBTITLE, "s1_0", tracks))
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_AUDIO, null, tracks))
        assertNull(base.withTvTrackSelection(TvTrackInfo.TYPE_VIDEO, "a0_0", tracks))
    }
}
