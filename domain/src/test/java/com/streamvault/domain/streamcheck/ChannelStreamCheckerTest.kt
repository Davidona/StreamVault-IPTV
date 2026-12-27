package com.streamvault.domain.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ActiveRecordingConnection
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelStreamCheckerTest {
    private val hd = StreamQuality(1920, 1080, 6_200_000L)
    private val visible = StreamProbeOutcome.Video(hd, StreamPicture.VISIBLE)
    private val black = StreamProbeOutcome.Video(hd, StreamPicture.BLACK)
    private fun failed(failure: StreamFailure) = StreamProbeOutcome.Failed(failure)

    private val script = mutableMapOf<Long, MutableList<StreamProbeOutcome>>()
    private val probed = mutableListOf<Long>()
    private val sessions = LivePlaybackSessionRegistry()
    private var connectionLimit: Int? = null
    private var recordings = emptyList<ActiveRecordingConnection>()

    @Test
    fun `a working channel is reported after one look`() = runTest {
        script(1L, visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Working(hd))
        assertThat(probed).containsExactly(1L)
        assertThat(checker.progress.value).isNull()
    }

    @Test
    fun `one failed look is not enough to call a channel broken`() = runTest {
        script(1L, failed(StreamFailure.TIMED_OUT), visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Working(hd))
    }

    @Test
    fun `two failed looks some time apart call a channel broken`() = runTest {
        script(1L, failed(StreamFailure.NOT_FOUND), failed(StreamFailure.NOT_FOUND))
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.NotWorking(StreamFailure.NOT_FOUND))
        assertThat(currentTime).isAtLeast(ChannelStreamChecker.RECHECK_DELAY_MS)
    }

    @Test
    fun `black needs two looks and one visible look clears it`() = runTest {
        script(1L, black, black)
        script(2L, black, visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(2L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.BlackScreen(hd))
        assertThat(checker.stateOf(2L)).isEqualTo(ChannelCheckState.Working(hd))
    }

    @Test
    fun `black on a device not yet known to read frames needs two proven looks`() = runTest {
        val unproven = StreamProbeOutcome.Video(hd, StreamPicture.BLACK_UNPROVEN)
        script(1L, unproven, black, black)
        script(2L, unproven, unproven, unproven)
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(2L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.BlackScreen(hd))
        assertThat(checker.stateOf(2L)).isEqualTo(ChannelCheckState.Working(hd))
    }

    @Test
    fun `an unverified picture counts as working, never as black`() = runTest {
        script(1L, StreamProbeOutcome.Video(hd, StreamPicture.UNVERIFIED))
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Working(hd))
    }

    @Test
    fun `refusals are not blamed on the channel while nothing of the provider works`() = runTest {
        script(1L, failed(StreamFailure.REFUSED), failed(StreamFailure.REFUSED))
        script(2L, failed(StreamFailure.REFUSED), failed(StreamFailure.REFUSED))
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(2L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.REFUSED))
        assertThat(checker.stateOf(2L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.REFUSED))
    }

    @Test
    fun `an earlier refusal is blamed on the channel once a sibling works, but not on another provider`() = runTest {
        script(1L, failed(StreamFailure.REFUSED), failed(StreamFailure.REFUSED))
        script(2L, failed(StreamFailure.REFUSED), failed(StreamFailure.REFUSED))
        script(3L, visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(2L, providerId = 8L)))
        advanceUntilIdle()
        checker.start(this, listOf(channel(3L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.NotWorking(StreamFailure.REFUSED))
        assertThat(checker.stateOf(2L, providerId = 8L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.REFUSED))
    }

    @Test
    fun `account and device problems never call a channel broken`() = runTest {
        StreamFailure.entries.filter { it.isInconclusive }.forEachIndexed { index, failure ->
            val id = 10L + index
            script(99L, visible)
            script(id, failed(failure), failed(failure), failed(failure))
            val checker = checker()
            checker.start(this, listOf(channel(99L), channel(id)))
            advanceUntilIdle()
            assertThat(checker.stateOf(id)).isEqualTo(ChannelCheckState.Unknown(failure))
        }
    }

    @Test
    fun `looks that disagree about the problem end as unknown`() = runTest {
        script(1L, black, failed(StreamFailure.TIMED_OUT), failed(StreamFailure.PROVIDER_BUSY))
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.PROVIDER_BUSY))
        assertThat(probed).hasSize(ChannelStreamChecker.MAX_LOOKS)
    }

    @Test
    fun `no stream is opened when playback or a recording holds the only connection`() = runTest {
        connectionLimit = 1
        recordings = listOf(ActiveRecordingConnection("r", PROVIDER, 50L, "Recorded"))
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()
        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.PROVIDER_BUSY))

        recordings = emptyList()
        sessions.register(this, LivePlaybackSession(LivePlaybackIdentity(PROVIDER, 51L), "http://p.example/1"))
        checker.start(this, listOf(channel(2L)))
        advanceUntilIdle()
        assertThat(checker.stateOf(2L)).isEqualTo(ChannelCheckState.Unknown(StreamFailure.PROVIDER_BUSY))
        assertThat(probed).isEmpty()
    }

    @Test
    fun `a preview stops for a check, a split screen tile does not`() = runTest {
        connectionLimit = 1
        var stopped = 0
        sessions.holdSide("preview", LivePlaybackIdentity(PROVIDER, 50L), onYield = { { stopped++ } })
        script(1, visible)

        checker().start(this, listOf(channel(1)))
        advanceUntilIdle()
        assertThat(stopped).isEqualTo(1)
        assertThat(probed).containsExactly(1L)

        sessions.holdSide("tile", LivePlaybackIdentity(PROVIDER, 50L))
        checker().start(this, listOf(channel(2)))
        advanceUntilIdle()
        assertThat(probed).containsExactly(1L)
    }

    @Test
    fun `stopping closes the open stream, keeps finished results and clears the rest`() = runTest {
        script(1L, visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(HANGING), channel(3L)))
        testScheduler.advanceTimeBy(ChannelStreamChecker.PAUSE_MS + 1L)
        runCurrent()
        assertThat(checker.progress.value).isEqualTo(ChannelCheckProgress(1, 3))
        assertThat(checker.stateOf(HANGING)).isEqualTo(ChannelCheckState.Checking)

        checker.stop()
        advanceUntilIdle()
        assertThat(checker.progress.value).isNull()
        assertThat(checker.states.value.keys).containsExactly(ChannelCheckKey(PROVIDER, 1L))
        assertThat(hangingClosed).isTrue()
    }

    @Test
    fun `a new check waits for the previous stream to close`() = runTest {
        script(2L, visible)
        val checker = checker()
        checker.start(this, listOf(channel(HANGING)))
        runCurrent()
        checker.start(this, listOf(channel(2L)))
        advanceUntilIdle()

        assertThat(hangingClosed).isTrue()
        assertThat(checker.states.value.keys).containsExactly(ChannelCheckKey(PROVIDER, 2L))
    }

    @Test
    fun `every stream that was opened is released, also when the check stops`() = runTest {
        script(1L, failed(StreamFailure.NOT_FOUND), failed(StreamFailure.NOT_FOUND))
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()
        assertThat(released).containsExactly(1L, 1L)

        released.clear()
        checker.start(this, listOf(channel(HANGING)))
        runCurrent()
        assertThat(released).isEmpty()
        checker.stop()
        advanceUntilIdle()
        assertThat(released).containsExactly(HANGING)
    }

    @Test
    fun `the address the player is on is left running`() = runTest {
        script(1L, visible)
        sessions.register(Any(), LivePlaybackSession(LivePlaybackIdentity(99L, 1L), "http://p.example/live/1"))

        checker().start(this, listOf(channel(1L)))
        advanceUntilIdle()

        assertThat(probed).containsExactly(1L)
        assertThat(released).isEmpty()
    }

    @Test
    fun `old results are forgotten`() = runTest {
        script(1L, visible)
        val checker = checker()
        checker.start(this, listOf(channel(1L)))
        advanceUntilIdle()
        checker.dropStaleResults()
        assertThat(checker.states.value).hasSize(1)

        testScheduler.advanceTimeBy(ChannelStreamChecker.RESULT_LIFETIME_MS + 1L)
        checker.dropStaleResults()
        assertThat(checker.states.value).isEmpty()
    }

    private var hangingClosed = false
    private val released = mutableListOf<Long>()

    private fun TestScope.checker() = ChannelStreamChecker(
        source = object : ChannelStreamSource {
            override suspend fun resolve(channel: Channel): Result<StreamInfo> =
                Result.success(StreamInfo(url = "http://p.example/live/${channel.id}"))

            override fun release(streamInfo: StreamInfo) {
                released += streamInfo.url.substringAfterLast('/').toLong()
            }
        },
        probe = object : ChannelStreamProbe {
            override suspend fun probe(streamInfo: StreamInfo): StreamProbeOutcome {
                val id = streamInfo.url.substringAfterLast('/').toLong()
                probed += id
                if (id == HANGING) {
                    try {
                        awaitCancellation()
                    } finally {
                        hangingClosed = true
                    }
                }
                return script.getValue(id).removeAt(0)
            }
        },
        recordingManager = fakeRecordingManager(),
        playbackSessions = sessions,
        clockMs = { testScheduler.currentTime }
    )

    /** Only the two connection questions are answered; anything else is a test failure. */
    private fun fakeRecordingManager(): RecordingManager = Proxy.newProxyInstance(
        RecordingManager::class.java.classLoader,
        arrayOf(RecordingManager::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "getProviderConnectionLimit" -> connectionLimit
            "getActiveRecordingConnections" -> recordings
            else -> error("Unexpected call: ${method.name}")
        }
    } as RecordingManager

    private fun script(id: Long, vararg outcomes: StreamProbeOutcome) {
        script[id] = outcomes.toMutableList()
    }

    private fun ChannelStreamChecker.stateOf(id: Long, providerId: Long = PROVIDER) =
        states.value[ChannelCheckKey(providerId, id)]

    private fun channel(id: Long, providerId: Long = PROVIDER) =
        Channel(id = id, name = "Channel $id", streamUrl = "http://p.example/$id", providerId = providerId)

    private companion object {
        const val PROVIDER = 7L
        const val HANGING = 777L
    }

    @Test
    fun `the ranking changes only when a check ends, also one stopped half way`() = runTest {
        script(1L, visible)
        script(2L, failed(StreamFailure.NOT_FOUND), failed(StreamFailure.NOT_FOUND))
        val checker = checker()
        checker.start(this, listOf(channel(1L), channel(2L)))
        runCurrent()
        assertThat(checker.stateOf(1L)).isEqualTo(ChannelCheckState.Working(hd))
        assertThat(checker.ranking.value).isEmpty()

        checker.stop()
        advanceUntilIdle()
        assertThat(checker.ranking.value).containsExactly(channel(1L).streamCheckKey, ChannelCheckState.Working(hd))

        checker.start(this, listOf(channel(2L)))
        advanceUntilIdle()
        assertThat(checker.ranking.value.keys).containsExactly(channel(1L).streamCheckKey, channel(2L).streamCheckKey)
        assertThat(checker.ranking.value).isEqualTo(checker.states.value)
    }

    @Test
    fun `tally counts audio as working, black as a problem, and ignores unfinished channels`() {
        val channels = (1L..7L).map { Channel(id = it, name = "C$it", providerId = 9L) }
        val results = listOf(
            ChannelCheckState.Working(StreamQuality()),
            ChannelCheckState.AudioOnly,
            ChannelCheckState.BlackScreen(StreamQuality()),
            ChannelCheckState.NotWorking(StreamFailure.NOT_FOUND),
            ChannelCheckState.Unknown(StreamFailure.REFUSED),
            ChannelCheckState.Checking
        )
        val states = channels.zip(results).associate { (channel, state) -> channel.streamCheckKey to state }

        assertThat(states.tally(channels)).isEqualTo(ChannelCheckTally(working = 2, problems = 2, unknown = 1))
        assertThat(states.tally(channels.take(1))).isEqualTo(ChannelCheckTally(working = 1))
    }
}
