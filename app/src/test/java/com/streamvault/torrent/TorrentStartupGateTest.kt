package com.streamvault.torrent

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertThrows
import org.junit.Test

class TorrentStartupGateTest {
    @Test
    fun `timeout clears pending future so the next call restarts the service`() {
        val gate = StartupGate<String>()
        var starts = 0

        assertThrows(TimeoutException::class.java) {
            gate.await(50, TimeUnit.MILLISECONDS, ready = { null }) { starts++ }
        }
        assertThrows(TimeoutException::class.java) {
            gate.await(50, TimeUnit.MILLISECONDS, ready = { null }) { starts++ }
        }

        assertThat(starts).isEqualTo(2)
    }

    @Test
    fun `start failure is reported and does not wedge the gate`() {
        val gate = StartupGate<String>()

        assertThrows(ExecutionException::class.java) {
            gate.await(50, TimeUnit.MILLISECONDS, ready = { null }) { error("boom") }
        }
        val result = gate.await(1, TimeUnit.SECONDS, ready = { "ready" }) { error("unused") }

        assertThat(result).isEqualTo("ready")
    }

    @Test
    fun `complete releases waiter`() {
        val gate = StartupGate<String>()
        val result = gate.await(1, TimeUnit.SECONDS, ready = { null }) { gate.complete("up") }
        assertThat(result).isEqualTo("up")
    }

    @Test
    fun `abi support requires a bundled architecture`() {
        assertThat(TorrentAbiSupport.isSupported(arrayOf("arm64-v8a", "armeabi-v7a"))).isTrue()
        assertThat(TorrentAbiSupport.isSupported(arrayOf("mips"))).isFalse()
        assertThat(TorrentAbiSupport.isSupported(emptyArray())).isFalse()
    }
}
