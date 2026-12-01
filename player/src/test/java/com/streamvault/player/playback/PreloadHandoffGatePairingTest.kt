@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Start/end pairing and idempotence of the preload hand-off gate. */
@RunWith(RobolectricTestRunner::class)
class PreloadHandoffGatePairingTest {

    private class Recorder : TransferListener {
        val events = mutableListOf<String>()
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            events += "init"
        }
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            events += "start"
        }
        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
            events += "bytes:$bytesTransferred"
        }
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            events += "end"
        }
    }

    private val spec = DataSpec(Uri.parse("https://example.test/movie.mp4"))

    private fun newSource(): DataSource =
        DefaultDataSource.Factory(RuntimeEnvironment.getApplication()).createDataSource()

    @Test
    fun `mark handed off is idempotent`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)

        gate.markHandedOff()
        gate.markHandedOff()

        assertThat(gate.isHandedOff).isTrue()
        assertThat(gate.currentTimeoutProfile()).isEqualTo(PlayerTimeoutProfile.VOD)
    }

    @Test
    fun `foreground profile is returned unchanged for every profile after hand-off`() {
        for (profile in PlayerTimeoutProfile.entries) {
            val gate = PreloadHandoffGate(profile)
            assertThat(gate.currentTimeoutProfile()).isEqualTo(PlayerTimeoutProfile.PRELOAD)
            gate.markHandedOff()
            assertThat(gate.currentTimeoutProfile()).isEqualTo(profile)
        }
    }

    @Test
    fun `a second end for the same source is not forwarded`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
        gate.markHandedOff()
        val recorder = Recorder()
        val listener = HandoffGatedTransferListener(gate, recorder)
        val source = newSource()

        listener.onTransferStart(source, spec, true)
        listener.onTransferEnd(source, spec, true)
        listener.onTransferEnd(source, spec, true)

        assertThat(recorder.events).containsExactly("start", "end").inOrder()
    }

    @Test
    fun `concurrent transfers each get their own paired end`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
        gate.markHandedOff()
        val recorder = Recorder()
        val listener = HandoffGatedTransferListener(gate, recorder)
        val first = newSource()
        val second = newSource()

        listener.onTransferStart(first, spec, true)
        listener.onTransferStart(second, spec, true)
        listener.onTransferEnd(second, spec, true)
        listener.onTransferEnd(first, spec, true)

        assertThat(recorder.events).containsExactly("start", "start", "end", "end").inOrder()
    }

    @Test
    fun `a transfer that started during preload never produces an unpaired end after hand-off`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
        val recorder = Recorder()
        val listener = HandoffGatedTransferListener(gate, recorder)
        val preloadSource = newSource()

        listener.onTransferStart(preloadSource, spec, true)
        gate.markHandedOff()
        listener.onTransferEnd(preloadSource, spec, true)

        assertThat(recorder.events).isEmpty()
    }

    @Test
    fun `initialising during preload and starting after hand-off forwards only start and onward`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
        val recorder = Recorder()
        val listener = HandoffGatedTransferListener(gate, recorder)
        val source = newSource()

        listener.onTransferInitializing(source, spec, true)
        gate.markHandedOff()
        listener.onTransferStart(source, spec, true)
        listener.onBytesTransferred(source, spec, true, 9)
        listener.onTransferEnd(source, spec, true)

        assertThat(recorder.events).containsExactly("start", "bytes:9", "end").inOrder()
    }
}
