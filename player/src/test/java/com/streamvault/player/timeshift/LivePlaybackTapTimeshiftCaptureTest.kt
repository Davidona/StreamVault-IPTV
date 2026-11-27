package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.util.LivePlaybackByteTap
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

class LivePlaybackTapTimeshiftCaptureTest {

    private val identity = LivePlaybackIdentity(providerId = 1L, channelId = 2L)
    private val fingerprint = "player-request"

    @Test
    fun `capture reads the player's bytes and re-attaches after the player reconnects`() = runBlocking {
        val tap = LivePlaybackByteTap()
        val output = ByteArrayOutputStream()
        val attached = Channel<Unit>(Channel.UNLIMITED)
        val detached = AtomicInteger()
        val firstSource = tap.begin(identity, fingerprint)

        val captureJob = launch(Dispatchers.IO) {
            captureFromLivePlaybackTap(
                attach = { tap.attach(identity, fingerprint)?.also { attached.trySend(Unit) } },
                onBytes = { bytes -> synchronized(output) { output.write(bytes) } },
                onDetached = { detached.incrementAndGet() },
                attachPollMs = 10L
            )
        }

        withTimeout(5_000L) { attached.receive() }
        firstSource.publish(ByteArray(TS_PACKET) { 1 }, 0, TS_PACKET)
        firstSource.close()

        // The player reconnects (retry, URL renewal): a new source replaces the closed one.
        val secondSource = tap.begin(identity, fingerprint)
        withTimeout(5_000L) { attached.receive() }
        secondSource.publish(ByteArray(TS_PACKET) { 2 }, 0, TS_PACKET)

        withTimeout(5_000L) {
            while (synchronized(output) { output.size() } < TS_PACKET * 2) delay(10L)
        }
        secondSource.close()
        withTimeout(5_000L) {
            while (detached.get() < 2) delay(10L)
        }
        captureJob.cancelAndJoin()

        val bytes = synchronized(output) { output.toByteArray() }
        assertThat(bytes.take(TS_PACKET).all { it == 1.toByte() }).isTrue()
        assertThat(bytes.drop(TS_PACKET).all { it == 2.toByte() }).isTrue()
        assertThat(bytes.size).isEqualTo(TS_PACKET * 2)
    }

    @Test
    fun `capture waits without data while the player has no live source open`() = runBlocking {
        val tap = LivePlaybackByteTap()
        val attachAttempts = AtomicInteger()
        val bytesSeen = AtomicInteger()

        val captureJob = launch(Dispatchers.IO) {
            captureFromLivePlaybackTap(
                attach = {
                    attachAttempts.incrementAndGet()
                    tap.attach(identity, fingerprint)
                },
                onBytes = { bytes -> bytesSeen.addAndGet(bytes.size) },
                onDetached = {},
                attachPollMs = 10L
            )
        }

        withTimeout(5_000L) {
            while (attachAttempts.get() < 3) delay(10L)
        }
        captureJob.cancelAndJoin()

        assertThat(bytesSeen.get()).isEqualTo(0)
    }

    private companion object {
        const val TS_PACKET = 188
    }
}
