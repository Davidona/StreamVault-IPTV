package com.streamvault.app.playback

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.api.ExternalPlaybackReport
import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalPlaybackTrackerTest {

    private class Registry : ActivityResultRegistry() {
        val requestCodes = mutableListOf<Int>()

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            requestCodes += requestCode
        }
    }

    private val saved = mutableListOf<Pair<ExternalPlaybackSubject, ExternalPlaybackReport>>()
    private fun tracker(registry: Registry) =
        ExternalPlaybackTracker(registry) { subject, report -> saved += subject to report }

    private val first = ExternalPlaybackSubject(contentId = 1L, contentType = ContentType.MOVIE, providerId = 2L)
    private val second = ExternalPlaybackSubject(
        contentId = 5L, contentType = ContentType.SERIES_EPISODE, providerId = 2L,
        seriesId = 9L, seasonNumber = 1, episodeNumber = 3
    )

    private fun answer(positionMs: Int) = Intent().putExtra("position", positionMs).putExtra("duration", 600_000)

    @Test
    fun `a result is saved for what was handed over and offered to the player once`() {
        val registry = Registry()
        val tracker = tracker(registry)
        tracker.launch(Intent(Intent.ACTION_VIEW), first)

        registry.dispatchResult(registry.requestCodes.single(), Activity.RESULT_OK, answer(90_000))

        assertThat(saved).containsExactly(first to ExternalPlaybackReport(90_000L, 600_000L))
        assertThat(tracker.takeReturn()?.positionMs).isEqualTo(90_000L)
        assertThat(tracker.takeReturn()).isNull()
    }

    @Test
    fun `a late answer to an earlier hand-off is not applied to the next title`() {
        val registry = Registry()
        val tracker = tracker(registry)
        tracker.launch(Intent(Intent.ACTION_VIEW), first)
        tracker.launch(Intent(Intent.ACTION_VIEW), second)

        registry.dispatchResult(registry.requestCodes[0], Activity.RESULT_OK, answer(90_000))
        assertThat(saved).isEmpty()

        registry.dispatchResult(registry.requestCodes[1], Activity.RESULT_OK, answer(30_000))
        assertThat(saved.single().first).isEqualTo(second)
    }

    @Test
    fun `the hand-off survives a recreated activity`() {
        val registry = Registry()
        val before = tracker(registry)
        before.launch(Intent(Intent.ACTION_VIEW), second)
        val registryState = Bundle().also(registry::onSaveInstanceState)
        val state = Bundle().also(before::save)

        val restored = Registry().apply { onRestoreInstanceState(registryState) }
        tracker(restored).restore(state)
        restored.dispatchResult(registry.requestCodes.single(), Activity.RESULT_OK, answer(90_000))

        assertThat(saved.single().first).isEqualTo(second)
    }

    @Test
    fun `a player that returns nothing changes nothing`() {
        val registry = Registry()
        val tracker = tracker(registry)
        tracker.launch(Intent(Intent.ACTION_VIEW), first)

        registry.dispatchResult(registry.requestCodes.single(), Activity.RESULT_CANCELED, null)

        assertThat(saved).isEmpty()
        assertThat(tracker.takeReturn()).isNull()
        assertThat(Bundle().also(tracker::save).isEmpty).isTrue()
    }
}
