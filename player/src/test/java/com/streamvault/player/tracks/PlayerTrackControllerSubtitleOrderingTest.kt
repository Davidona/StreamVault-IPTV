package com.streamvault.player.tracks

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.google.common.truth.Truth.assertThat
import com.streamvault.player.SIDECAR_SUBTITLE_TRACK_ID_PREFIX
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerTrackControllerSubtitleOrderingTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val controller = PlayerTrackController(context)

    private fun textFormat(language: String) = Format.Builder()
        .setSampleMimeType("application/x-subrip")
        .setLanguage(language)
        .build()

    private val tracks = Tracks(
        listOf(
            Tracks.Group(
                TrackGroup("subs", textFormat("fra"), textFormat("eng"), textFormat("rus")),
                /* adaptiveSupported= */ false,
                /* trackSupport= */ IntArray(3) { C.FORMAT_HANDLED },
                /* trackSelected= */ booleanArrayOf(false, false, false)
            )
        )
    )

    @Test
    fun `subtitle tracks follow the pinned order after tracks change`() {
        controller.setPinnedSubtitleLanguages(listOf("ru", "en"))

        controller.onTracksChanged(tracks)

        assertThat(controller.availableSubtitleTracks.value.map { it.language })
            .containsExactly("ru", "en", "fr").inOrder()
    }

    @Test
    fun `pinned languages re-sort already available tracks`() {
        controller.onTracksChanged(tracks)
        assertThat(controller.availableSubtitleTracks.value.map { it.language })
            .containsExactly("fr", "en", "ru").inOrder()

        controller.setPinnedSubtitleLanguages(listOf("ru"))

        assertThat(controller.availableSubtitleTracks.value.map { it.language })
            .containsExactly("ru", "fr", "en").inOrder()
    }

    @Test
    fun `missing pinned language keeps the provider order`() {
        controller.setPinnedSubtitleLanguages(listOf("de"))

        controller.onTracksChanged(tracks)

        assertThat(controller.availableSubtitleTracks.value.map { it.language })
            .containsExactly("fr", "en", "ru").inOrder()
    }

    @Test
    fun `reset selections keeps the pinned preference`() {
        controller.setPinnedSubtitleLanguages(listOf("ru"))
        controller.resetSelections()

        controller.onTracksChanged(tracks)

        assertThat(controller.availableSubtitleTracks.value.map { it.language })
            .containsExactly("ru", "fr", "en").inOrder()
    }

    @Test
    fun `sidecar subtitles are listed first and named as external`() {
        val sidecar = Format.Builder()
            .setId("1:${SIDECAR_SUBTITLE_TRACK_ID_PREFIX}0")
            .setSampleMimeType("application/x-subrip")
            .setLanguage("ara")
            .build()
        val withSidecar = Tracks(
            listOf(
                tracks.groups.single(),
                Tracks.Group(
                    TrackGroup("sidecar", sidecar),
                    /* adaptiveSupported= */ false,
                    /* trackSupport= */ intArrayOf(C.FORMAT_HANDLED),
                    /* trackSelected= */ booleanArrayOf(false)
                )
            )
        )
        controller.setPinnedSubtitleLanguages(listOf("ru"))

        controller.onTracksChanged(withSidecar)

        val listed = controller.availableSubtitleTracks.value
        assertThat(listed.first().name).isEqualTo("Arabic (External)")
        assertThat(listed.drop(1).map { it.language }).containsExactly("ru", "fr", "en").inOrder()
        assertThat(listed.drop(1).none { it.name.contains("External") }).isTrue()
    }

    @Test
    fun `sidecar format ids are recognised with and without a merge prefix`() {
        assertThat(isSidecarSubtitleFormatId("${SIDECAR_SUBTITLE_TRACK_ID_PREFIX}2")).isTrue()
        assertThat(isSidecarSubtitleFormatId("1:${SIDECAR_SUBTITLE_TRACK_ID_PREFIX}2")).isTrue()
        assertThat(isSidecarSubtitleFormatId("streamvault-device-subtitle")).isFalse()
        assertThat(isSidecarSubtitleFormatId(null)).isFalse()
    }
}
