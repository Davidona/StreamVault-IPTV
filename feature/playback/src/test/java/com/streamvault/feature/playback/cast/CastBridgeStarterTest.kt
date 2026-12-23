package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.CastBridgeFailure
import com.streamvault.player.castbridge.CastBridgeRequest
import com.streamvault.player.castbridge.CastBridgeResource
import com.streamvault.player.castbridge.CastBridgeSession
import com.streamvault.player.castbridge.CastBridgeState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CastBridgeStarterTest {

    private val log = mutableListOf<String>()
    private var initialState: CastBridgeState = CastBridgeState.Ready

    private val bridge = object : CastAudioBridge {
        override fun start(request: CastBridgeRequest): CastBridgeSession {
            log += "bridge start"
            return object : CastBridgeSession {
                override val state = MutableStateFlow(initialState)
                override val isLive = request.isLive
                override fun read(name: String): CastBridgeResource? = null
                override fun stop() {
                    log += "bridge stop"
                }
            }
        }
    }
    private val foreground = object : CastBridgeForegroundController {
        override fun start(receiverName: String?) {
            log += "service start"
        }

        override fun stop() {
            log += "service stop"
        }
    }
    private val starter = CastBridgeStarter(bridge, CastMediaServer { "127.0.0.1" }, foreground)
    private val request = CastBridgeRequest(StreamInfo(url = "http://provider.test/1.ts"), isLive = true)

    @Test
    fun `the service starts before the conversion and stops with it`() = runBlocking<Unit> {
        val started = starter.start(request, "TV")!!

        assertThat(log).containsExactly("service start", "bridge start").inOrder()

        starter.release(started)

        assertThat(log).containsExactly("service start", "bridge start", "bridge stop", "service stop").inOrder()
    }

    @Test
    fun `a conversion that fails leaves no service`() = runBlocking<Unit> {
        initialState = CastBridgeState.Failed(CastBridgeFailure.SOURCE_ERROR)

        assertThat(starter.start(request, "TV")).isNull()

        assertThat(log).containsExactly("service start", "bridge start", "bridge stop", "service stop").inOrder()
    }

    @Test
    fun `a cancelled start does not stop the service of the next one`() = runBlocking<Unit> {
        initialState = CastBridgeState.Starting
        val first = async(start = CoroutineStart.UNDISPATCHED) { starter.start(request, "TV") }
        initialState = CastBridgeState.Ready
        val second = async(start = CoroutineStart.UNDISPATCHED) { starter.start(request, "TV") }
        yield()

        first.cancelAndJoin()
        assertThat(second.await()).isNotNull()

        assertThat(log).contains("bridge stop")
        assertThat(log).doesNotContain("service stop")
    }

    @Test
    fun `a stop before the service is up is left to the service`() {
        val controller = DefaultCastBridgeForegroundController(RuntimeEnvironment.getApplication())
        controller.start("TV")

        controller.stop()

        assertThat(controller.onStartHandled()).isTrue()
        controller.start("TV")
        assertThat(controller.onStartHandled()).isFalse()
    }
}
