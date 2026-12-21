package com.streamvault.player.tracks

import android.content.Context
import android.view.accessibility.CaptioningManager
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import com.streamvault.domain.settings.VodTrackPreferences

internal data class PreferredTextTrackPolicy(
    val preferredLanguageTag: String?,
    val selectTextByDefault: Boolean,
    val textDisabled: Boolean,
    /** Seed language and role flags from the system caption settings (only when they are enabled). */
    val useCaptioningManagerSettings: Boolean = false
)

/** True when the user switched system-wide captions on in Android accessibility settings. */
internal fun Context.areSystemCaptionsEnabled(): Boolean =
    (getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager)?.isEnabled == true

/**
 * Resolves how text tracks are selected when playback starts.
 *
 * - Explicit "Off" ([VodTrackPreference.disabled]): the text type is disabled.
 * - Saved language: that language is preferred and selected by default.
 * - No preference: text stays enabled with `selectTextByDefault=false`, so Media3 only picks forced tracks
 *   (and, when [systemCaptionsEnabled], tracks matching the system caption settings such as CEA-608/708).
 */
internal fun resolvePreferredTextTrackPolicy(
    preferences: VodTrackPreferences?,
    systemCaptionsEnabled: Boolean = false
): PreferredTextTrackPolicy {
    val subtitlePreference = preferences?.subtitle
    if (subtitlePreference?.disabled == true) {
        return PreferredTextTrackPolicy(
            preferredLanguageTag = null,
            selectTextByDefault = false,
            textDisabled = true
        )
    }
    val languageTag = subtitlePreference?.language
        ?.trim()
        ?.replace('_', '-')
        ?.takeIf(String::isNotBlank)

    return PreferredTextTrackPolicy(
        preferredLanguageTag = languageTag,
        selectTextByDefault = languageTag != null,
        textDisabled = false,
        useCaptioningManagerSettings = languageTag == null && systemCaptionsEnabled
    )
}

internal fun TrackSelectionParameters.Builder.applyPreferredTextTrackPolicy(
    policy: PreferredTextTrackPolicy,
    context: Context? = null
): TrackSelectionParameters.Builder = apply {
    if (policy.useCaptioningManagerSettings && context != null) {
        setPreferredTextLanguageAndRoleFlagsToCaptioningManagerSettings(context)
    } else {
        setPreferredTextLanguage(policy.preferredLanguageTag)
        setPreferredTextRoleFlags(0)
    }
    setSelectTextByDefault(policy.selectTextByDefault)
    setTrackTypeDisabled(C.TRACK_TYPE_TEXT, policy.textDisabled)
}
