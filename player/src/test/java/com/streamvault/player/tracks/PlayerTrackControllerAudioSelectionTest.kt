package com.streamvault.player.tracks

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.settings.VodTrackPreferences
import java.lang.reflect.Proxy
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerTrackControllerAudioSelectionTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val controller = PlayerTrackController(context)

    private val englishGroup = audioGroup("audio-en", "en", "English")
    private val frenchGroup = audioGroup("audio-fr", "fr", "French")
    private val tracks = Tracks(
        listOf(
            Tracks.Group(englishGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
            Tracks.Group(frenchGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
        )
    )

    private var parameters = TrackSelectionParameters.Builder(context).build()
    private val player = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
        when (method.name) {
            "getCurrentTracks" -> tracks
            "getTrackSelectionParameters" -> parameters
            "setTrackSelectionParameters" -> {
                parameters = args!![0] as TrackSelectionParameters
                null
            }
            else -> when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        }
    } as ExoPlayer

    @Test
    fun `manual audio choice survives a later tracks changed pass with a stale preference`() {
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "en")))
        assertThat(parameters.overrides[englishGroup]?.trackIndices).containsExactly(0)

        controller.selectAudioTrack(player, "audio-fr")
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)

        controller.onTracksChanged(tracks)
        controller.applyVodTrackPreferences(player)

        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.overrides).doesNotContainKey(englishGroup)
    }

    @Test
    fun `a live audio choice is applied again after a re-prepare and dropped with the media`() {
        controller.onMediaPrepared("channel-1", sameContent = false)
        controller.onTracksChanged(tracks)
        controller.selectAudioTrack(player, "audio-fr")

        fun prepareAgain(mediaId: String, sameContent: Boolean) {
            controller.resetSelections()
            controller.onMediaPrepared(mediaId, sameContent)
            parameters = TrackSelectionParameters.Builder(context).build()
            controller.onTracksChanged(tracks)
            controller.applyVodTrackPreferences(player)
        }

        prepareAgain("channel-1", sameContent = false)
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
        prepareAgain("channel-1-fresh-link", sameContent = true)
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)

        prepareAgain("channel-2", sameContent = false)
        assertThat(parameters.overrides).isEmpty()
    }

    @Test
    fun `manual audio choice without a vod preference does not create one`() {
        controller.onTracksChanged(tracks)
        controller.selectAudioTrack(player, "audio-fr")
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)

        controller.onTracksChanged(tracks)
        controller.applyVodTrackPreferences(player)

        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `picking an audio track keeps the stored subtitle preference`() {
        controller.setVodTrackPreferences(
            player,
            VodTrackPreferences(
                audio = VodTrackPreference(trackId = "audio-en"),
                subtitle = VodTrackPreference(disabled = true)
            )
        )
        controller.onTracksChanged(tracks)

        controller.selectAudioTrack(player, "audio-fr")
        controller.applyVodTrackPreferences(player)

        assertThat(parameters.disabledTrackTypes).contains(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `audio that only exceeds the reported capabilities stays in the list`() {
        controller.onTracksChanged(
            Tracks(
                listOf(
                    Tracks.Group(
                        englishGroup,
                        false,
                        intArrayOf(C.FORMAT_EXCEEDS_CAPABILITIES),
                        booleanArrayOf(true)
                    ),
                    Tracks.Group(frenchGroup, false, intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(false))
                )
            )
        )

        assertThat(controller.availableAudioTracks.value.map { it.language }).containsExactly("en")
    }

    private fun audioGroup(id: String, language: String, label: String) = TrackGroup(
        id,
        Format.Builder()
            .setId(id)
            .setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setLanguage(language)
            .setLabel(label)
            .build()
    )
}
