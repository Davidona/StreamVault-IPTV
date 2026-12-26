package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Test

class AudioPlaybackDiagnosticLogTest {

    private fun recordSample(
        log: AudioPlaybackDiagnosticLog,
        event: String,
        rawPcmCh: Int = 8,
        cappedPcmCh: Int = 2,
        verdict: String = "OK",
        level: String = "LEVEL_0_NOMINAL"
    ) {
        log.record(
            event = event,
            route = "HDMI_ARC",
            rawPcmCh = rawPcmCh,
            cappedPcmCh = cappedPcmCh,
            mode = "AUTO",
            mime = "audio/eac3",
            renderer = "ffmpeg",
            trackConfig = "enc=2/rate=48000/chMask=12/offload=false/tun=false/buf=16384",
            sessionId = 42,
            audioFocus = true,
            volume = 1f,
            watchdogVerdict = verdict,
            escalationLevel = level
        )
    }

    @Test
    fun `ring buffer retains only the newest 30 entries in order`() {
        val logged = mutableListOf<String>()
        var now = 100L
        val log = AudioPlaybackDiagnosticLog(
            maxEntries = 30,
            nowMs = { now++ },
            logWriter = { logged.add(it) }
        )

        repeat(35) { index -> recordSample(log, event = "EV_$index") }

        val snap = log.snapshot()
        assertThat(snap).hasSize(30)
        assertThat(snap.first().event).isEqualTo("EV_5")
        assertThat(snap.last().event).isEqualTo("EV_34")
        assertThat(logged).hasSize(35)
    }

    @Test
    fun `formatForSupportSnapshot emits header and structured single-line entries`() {
        val log = AudioPlaybackDiagnosticLog(
            maxEntries = 30,
            nowMs = { 500L },
            logWriter = {}
        )
        recordSample(
            log = log,
            event = "WATCHDOG_ESCALATE_L2",
            verdict = "DIGITAL_PCM_SILENCE",
            level = "LEVEL_2_SAFE_PCM16_STEREO"
        )

        val formatted = log.formatForSupportSnapshot()
        assertThat(formatted).contains("audioDiagnosticEvents=1")
        assertThat(formatted).contains(
            "t=500ms event=WATCHDOG_ESCALATE_L2 route=HDMI_ARC pcm=8->2 mode=AUTO mime=audio/eac3"
        )
        assertThat(formatted).contains("session=42 focus=true vol=1.0")
        assertThat(formatted).contains("verdict=DIGITAL_PCM_SILENCE level=LEVEL_2_SAFE_PCM16_STEREO")

        log.clear()
        assertThat(log.snapshot()).isEmpty()
    }

    @Test
    fun `concurrent record calls keep buffer bounded to maxEntries`() {
        val log = AudioPlaybackDiagnosticLog(maxEntries = 30, nowMs = { 1L }, logWriter = {})
        val start = CountDownLatch(1)
        val threads = 8
        val perThread = 20
        val done = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) { t ->
                executor.execute {
                    start.await()
                    repeat(perThread) { i -> recordSample(log, event = "T${t}_$i") }
                    done.countDown()
                }
            }
            start.countDown()
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        assertThat(log.snapshot()).hasSize(30)
    }
}
