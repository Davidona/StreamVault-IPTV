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

/** A manual audio choice must replace the active VOD preference, including among same-language tracks. */
@RunWith(RobolectricTestRunner::class)
class PlayerTrackControllerAudioPreferenceEdgeCasesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val controller = PlayerTrackController(context)

    private val mainGroup = audioGroup("audio-en-main", "en", "English")
    private val commentaryGroup = audioGroup("audio-en-commentary", "en", "English Commentary")
    private val frenchGroup = audioGroup("audio-fr", "fr", "French")
    private val tracks = Tracks(
        listOf(
            Tracks.Group(mainGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
            Tracks.Group(commentaryGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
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

    private fun audioGroup(id: String, language: String, label: String) = TrackGroup(
        id,
        Format.Builder()
            .setId(id)
            .setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setLanguage(language)
            .setLabel(label)
            .build()
    )

    private fun reapply() {
        controller.onTracksChanged(tracks)
        controller.applyVodTrackPreferences(player)
    }

    @Test
    fun `language preference initially picks the first track of that language`() {
        controller.onTracksChanged(tracks)

        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "en")))

        assertThat(parameters.overrides[mainGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.overrides).doesNotContainKey(commentaryGroup)
    }

    @Test
    fun `choosing another track of the preferred language keeps that exact track`() {
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "en")))

        controller.selectAudioTrack(player, "audio-en-commentary")
        reapply()

        assertThat(parameters.overrides[commentaryGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.overrides).doesNotContainKey(mainGroup)
    }

    @Test
    fun `switching away and back follows the latest manual choice`() {
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "en")))

        controller.selectAudioTrack(player, "audio-fr")
        reapply()
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)

        controller.selectAudioTrack(player, "audio-en-main")
        reapply()

        assertThat(parameters.overrides[mainGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.overrides).doesNotContainKey(frenchGroup)
    }

    @Test
    fun `selecting an unknown track id changes neither the selection nor the preference`() {
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "fr")))
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)

        controller.selectAudioTrack(player, "audio-does-not-exist")
        reapply()

        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.overrides).hasSize(1)
    }

    @Test
    fun `a manual audio choice leaves the subtitle preference alone`() {
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(
            player,
            VodTrackPreferences(
                audio = VodTrackPreference(language = "en"),
                subtitle = VodTrackPreference(disabled = true)
            )
        )
        assertThat(parameters.disabledTrackTypes).contains(C.TRACK_TYPE_TEXT)

        controller.selectAudioTrack(player, "audio-fr")
        reapply()

        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
        assertThat(parameters.disabledTrackTypes).contains(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `a manual audio choice re-enables a disabled audio renderer`() {
        controller.onTracksChanged(tracks)
        parameters = parameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()

        controller.selectAudioTrack(player, "audio-fr")

        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_AUDIO)
        assertThat(parameters.overrides[frenchGroup]?.trackIndices).containsExactly(0)
    }

    @Test
    fun `a saved subtitle language that is missing leaves text to the forced track policy`() {
        controller.onTracksChanged(tracks)

        controller.setVodTrackPreferences(
            player,
            VodTrackPreferences(subtitle = VodTrackPreference(language = "fr"))
        )

        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
        assertThat(parameters.preferredTextLanguages).isEmpty()
        assertThat(parameters.selectTextByDefault).isFalse()
    }

    @Test
    fun `another title does not get an earlier manual choice`() {
        controller.onMediaPrepared("first", sameContent = false)
        controller.onTracksChanged(tracks)
        controller.setVodTrackPreferences(player, VodTrackPreferences(audio = VodTrackPreference(language = "en")))
        controller.selectAudioTrack(player, "audio-fr")

        controller.onMediaPrepared("second", sameContent = false)
        controller.setVodTrackPreferences(player, null)
        parameters = parameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
        reapply()

        assertThat(parameters.overrides).isEmpty()
    }
}
