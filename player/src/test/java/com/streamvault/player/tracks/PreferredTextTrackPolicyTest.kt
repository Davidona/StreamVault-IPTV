package com.streamvault.player.tracks

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.settings.VodTrackPreferences
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferredTextTrackPolicyTest {

    @Test
    fun `no preference keeps text enabled without selecting by default`() {
        assertThat(resolvePreferredTextTrackPolicy(null)).isEqualTo(
            PreferredTextTrackPolicy(
                preferredLanguageTag = null,
                selectTextByDefault = false,
                textDisabled = false
            )
        )
    }

    @Test
    fun `saved subtitle language enables Media3 automatic text selection`() {
        val preferences = VodTrackPreferences(
            subtitle = VodTrackPreference(language = "en-US", label = "English")
        )

        assertThat(resolvePreferredTextTrackPolicy(preferences)).isEqualTo(
            PreferredTextTrackPolicy(
                preferredLanguageTag = "en-US",
                selectTextByDefault = true,
                textDisabled = false
            )
        )
    }

    @Test
    fun `explicitly disabled subtitles stay disabled`() {
        val preferences = VodTrackPreferences(
            subtitle = VodTrackPreference(language = "en", disabled = true)
        )

        assertThat(resolvePreferredTextTrackPolicy(preferences)).isEqualTo(
            PreferredTextTrackPolicy(
                preferredLanguageTag = null,
                selectTextByDefault = false,
                textDisabled = true
            )
        )
    }

    @Test
    fun `label-only preference leaves text enabled for the app-owned exact-track override`() {
        val preferences = VodTrackPreferences(
            subtitle = VodTrackPreference(label = "Commentary")
        )

        assertThat(resolvePreferredTextTrackPolicy(preferences)).isEqualTo(
            PreferredTextTrackPolicy(
                preferredLanguageTag = null,
                selectTextByDefault = false,
                textDisabled = false
            )
        )
    }

    @Test
    fun `media3 parameters enable the preferred text language`() {
        val parameters = TrackSelectionParameters.Builder()
            .applyPreferredTextTrackPolicy(
                PreferredTextTrackPolicy(
                    preferredLanguageTag = "en-US",
                    selectTextByDefault = true,
                    textDisabled = false
                )
            )
            .build()

        assertThat(parameters.preferredTextLanguages).containsExactly("en-us")
        assertThat(parameters.selectTextByDefault).isTrue()
        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `media3 parameters disable text when no automatic language is available`() {
        val parameters = TrackSelectionParameters.Builder()
            .applyPreferredTextTrackPolicy(
                PreferredTextTrackPolicy(
                    preferredLanguageTag = null,
                    selectTextByDefault = false,
                    textDisabled = true
                )
            )
            .build()

        assertThat(parameters.preferredTextLanguages).isEmpty()
        assertThat(parameters.selectTextByDefault).isFalse()
        assertThat(parameters.disabledTrackTypes).contains(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `media3 parameters keep text enabled and not default-selected with no preference`() {
        val parameters = TrackSelectionParameters.Builder()
            .applyPreferredTextTrackPolicy(resolvePreferredTextTrackPolicy(null))
            .build()

        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
        assertThat(parameters.selectTextByDefault).isFalse()
        assertThat(parameters.preferredTextLanguages).isEmpty()
    }

    @Test
    fun `system captions enabled seeds preferences from the captioning manager`() {
        val policy = resolvePreferredTextTrackPolicy(null, systemCaptionsEnabled = true)

        assertThat(policy.useCaptioningManagerSettings).isTrue()
        assertThat(policy.textDisabled).isFalse()
        val parameters = TrackSelectionParameters.Builder()
            .applyPreferredTextTrackPolicy(policy, RuntimeEnvironment.getApplication())
            .build()
        assertThat(parameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `explicit off wins over system captions`() {
        val off = VodTrackPreferences(subtitle = VodTrackPreference(disabled = true))
        val policy = resolvePreferredTextTrackPolicy(off, systemCaptionsEnabled = true)

        assertThat(policy.textDisabled).isTrue()
        assertThat(policy.useCaptioningManagerSettings).isFalse()
    }

    @Test
    fun `saved language wins over system captions seeding`() {
        val policy = resolvePreferredTextTrackPolicy(
            VodTrackPreferences(subtitle = VodTrackPreference(language = "fr")),
            systemCaptionsEnabled = true
        )

        assertThat(policy.useCaptioningManagerSettings).isFalse()
        assertThat(policy.preferredLanguageTag).isEqualTo("fr")
    }
}
