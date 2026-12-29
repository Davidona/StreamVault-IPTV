package com.streamvault.app.player.external

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.ExternalPlaybackReport
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ExternalPlayerResultsTest {

    @Test
    fun `MX Player and Just Player report int times`() {
        val data = Intent("com.mxtech.intent.result.VIEW")
            .putExtra("position", 90_000).putExtra("duration", 600_000).putExtra("end_by", "user")

        assertThat(parseExternalPlayerResult(Activity.RESULT_OK, data))
            .isEqualTo(ExternalPlaybackReport(90_000L, 600_000L))
    }

    @Test
    fun `completion without a position means finished`() {
        val data = Intent().putExtra("end_by", "playback_completion")

        assertThat(parseExternalPlayerResult(Activity.RESULT_OK, data))
            .isEqualTo(ExternalPlaybackReport(null, null, completed = true))
    }

    @Test
    fun `VLC reports long times`() {
        val data = Intent().putExtra("extra_position", 90_000L).putExtra("extra_duration", 600_000L)

        assertThat(parseExternalPlayerResult(Activity.RESULT_CANCELED, data))
            .isEqualTo(ExternalPlaybackReport(90_000L, 600_000L))
    }

    @Test
    fun `Vimu tells completion and interruption apart by result code`() {
        val data = Intent("net.gtvbox.videoplayer.result").putExtra("position", 90_000).putExtra("duration", 600_000)

        assertThat(parseExternalPlayerResult(Activity.RESULT_CANCELED, data))
            .isEqualTo(ExternalPlaybackReport(90_000L, 600_000L))
        assertThat(parseExternalPlayerResult(Activity.RESULT_FIRST_USER, data)?.completed).isTrue()
        assertThat(parseExternalPlayerResult(4, data)).isNull()
    }

    @Test
    fun `a player that says nothing usable gives no report`() {
        assertThat(parseExternalPlayerResult(Activity.RESULT_CANCELED, null)).isNull()
        assertThat(parseExternalPlayerResult(Activity.RESULT_OK, Intent())).isNull()
        assertThat(parseExternalPlayerResult(Activity.RESULT_OK, Intent().putExtra("position", -1))).isNull()
        assertThat(parseExternalPlayerResult(Activity.RESULT_OK, Intent().putExtra("position", "90000"))).isNull()
    }

    @Test
    fun `position is an int except for VLC`() {
        val other = Intent().apply { putResumeExtras(90_000L, targetPackage = null) }
        val vlc = Intent().apply { putResumeExtras(90_000L, "org.videolan.vlc") }

        assertThat(other.getBooleanExtra("return_result", false)).isTrue()
        assertThat(other.extras?.get("position")).isEqualTo(90_000)
        assertThat(vlc.extras?.get("position")).isEqualTo(90_000L)
    }

    @Test
    fun `start over and an unknown position differ`() {
        val startOver = Intent().apply { putResumeExtras(0L, null) }
        val unknown = Intent().apply { putResumeExtras(null, null) }

        assertThat(startOver.getIntExtra("position", -1)).isEqualTo(0)
        assertThat(startOver.getBooleanExtra("from_start", false)).isTrue()
        assertThat(unknown.hasExtra("position")).isFalse()
    }

    @Test
    fun `a chooser carries VLC's own extras`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val player = ComponentName("org.example.player", "org.example.player.Play")
        shadowOf(activity.packageManager).apply {
            addActivityIfNotPresent(player)
            addIntentFilterForActivity(player, IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("http")
                addDataType("video/*")
            })
        }
        var started: Intent? = null

        val result = ExternalPlayerLauncher.launch(
            context = activity,
            url = "http://example.com/movie.mp4",
            chooserTitle = "Open with",
            resume = ExternalResumeRequest(90_000L),
            start = { started = it }
        )

        assertThat(result).isInstanceOf(ExternalPlayerLaunchResult.Success::class.java)
        val chooser = checkNotNull(started)
        @Suppress("DEPRECATION")
        val target = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertThat(target.extras?.get("position")).isEqualTo(90_000)
        val replacements = checkNotNull(chooser.getBundleExtra(Intent.EXTRA_REPLACEMENT_EXTRAS))
        assertThat((replacements.get("org.videolan.vlc") as Bundle).get("position")).isEqualTo(90_000L)
        assertThat(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(0)
    }
}
