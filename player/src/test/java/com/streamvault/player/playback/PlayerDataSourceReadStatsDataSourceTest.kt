package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerDataSourceReadStatsDataSourceTest {

    @Test
    fun `logging flag is evaluated once per open and not per read`() {
        var evaluations = 0
        val source = PlayerDataSourceReadStatsDataSource(
            upstream = FakeUpstream(),
            resolvedStreamType = ResolvedStreamType.HLS,
            initialTargetUrl = "https://example.test/a.m3u8",
            clockMs = { 0L },
            livePlaybackByteTap = null,
            livePlaybackIdentity = null,
            sensitiveTargetOrigin = null,
            livePlaybackRequestFingerprint = null,
            livePlaybackByteTapEnabled = { true },
            readStatsLoggingEnabledProvider = { evaluations++; false }
        )

        source.open(DataSpec(Uri.parse("https://example.test/a.m3u8")))
        repeat(50) { source.read(ByteArray(16), 0, 16) }
        source.close()
        assertThat(evaluations).isEqualTo(1)

        source.open(DataSpec(Uri.parse("https://example.test/b.m3u8")))
        repeat(50) { source.read(ByteArray(16), 0, 16) }
        source.close()
        assertThat(evaluations).isEqualTo(2)
    }

    private class FakeUpstream : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long = C.LENGTH_UNSET.toLong()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = length
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}
