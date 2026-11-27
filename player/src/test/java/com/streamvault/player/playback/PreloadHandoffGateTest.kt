@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.player.stats.PlayerTransferByteCounter
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreloadHandoffGateTest {

    private class RecordingListener : TransferListener {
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

    @Test
    fun `gated listener ignores events before hand-off and forwards them after`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
        val recording = RecordingListener()
        val listener = HandoffGatedTransferListener(gate, recording)
        val source = androidx.media3.datasource.DefaultDataSource.Factory(RuntimeEnvironment.getApplication())
            .createDataSource()
        val spec = DataSpec(Uri.parse("https://example.test/movie.mp4"))

        listener.onTransferInitializing(source, spec, true)
        listener.onTransferStart(source, spec, true)
        listener.onBytesTransferred(source, spec, true, 100)
        assertThat(recording.events).isEmpty()

        gate.markHandedOff()
        // A transfer started during preload: its post-hand-off bytes count, its end is not forwarded unpaired.
        listener.onBytesTransferred(source, spec, true, 50)
        listener.onTransferEnd(source, spec, true)
        assertThat(recording.events).containsExactly("bytes:50").inOrder()

        listener.onTransferInitializing(source, spec, true)
        listener.onTransferStart(source, spec, true)
        listener.onBytesTransferred(source, spec, true, 7)
        listener.onTransferEnd(source, spec, true)
        assertThat(recording.events)
            .containsExactly("bytes:50", "init", "start", "bytes:7", "end").inOrder()
    }

    @Test
    fun `timeout profile switches from preload to foreground on hand-off`() {
        val gate = PreloadHandoffGate(PlayerTimeoutProfile.PROGRESSIVE)
        assertThat(gate.isHandedOff).isFalse()
        assertThat(gate.currentTimeoutProfile()).isEqualTo(PlayerTimeoutProfile.PRELOAD)

        gate.markHandedOff()

        assertThat(gate.isHandedOff).isTrue()
        assertThat(gate.currentTimeoutProfile()).isEqualTo(PlayerTimeoutProfile.PROGRESSIVE)
    }

    @Test
    fun `timeout interceptor applies foreground timeouts to requests after hand-off`() {
        val server = MockWebServer()
        server.start()
        try {
            repeat(2) { server.enqueue(MockResponse().setBody("ok")) }
            val gate = PreloadHandoffGate(PlayerTimeoutProfile.VOD)
            val observed = mutableListOf<Triple<Int, Int, Int>>()
            val preload = PlayerTimeoutProfile.PRELOAD
            val client = OkHttpClient.Builder()
                .connectTimeout(preload.connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(preload.readTimeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(preload.writeTimeoutMs, TimeUnit.MILLISECONDS)
                .addInterceptor(HandoffTimeoutInterceptor(gate))
                .addInterceptor(Interceptor { chain ->
                    observed += Triple(
                        chain.connectTimeoutMillis(),
                        chain.readTimeoutMillis(),
                        chain.writeTimeoutMillis()
                    )
                    chain.proceed(chain.request())
                })
                .build()
            val request = Request.Builder().url(server.url("/movie.mp4")).build()

            client.newCall(request).execute().close()
            gate.markHandedOff()
            client.newCall(request).execute().close()

            val vod = PlayerTimeoutProfile.VOD
            assertThat(observed).containsExactly(
                Triple(preload.connectTimeoutMs.toInt(), preload.readTimeoutMs.toInt(), preload.writeTimeoutMs.toInt()),
                Triple(vod.connectTimeoutMs.toInt(), vod.readTimeoutMs.toInt(), vod.writeTimeoutMs.toInt())
            ).inOrder()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `preloaded source counts foreground bytes only after hand-off`() {
        val server = MockWebServer()
        server.start()
        try {
            val body = "0123456789".repeat(20)
            repeat(2) { server.enqueue(MockResponse().setBody(body)) }
            val counter = PlayerTransferByteCounter()
            val provider = PlayerDataSourceFactoryProvider(
                context = RuntimeEnvironment.getApplication(),
                baseClient = OkHttpClient(),
                transferListener = counter
            )
            val streamInfo = StreamInfo(
                url = server.url("/movie.mp4").toString(),
                streamType = StreamType.PROGRESSIVE,
                playbackContentKind = PlaybackContentKind.ON_DEMAND
            )
            val gate = PreloadHandoffGate(PlayerTimeoutProfile.PROGRESSIVE)
            val (profile, factory) = provider.createFactory(
                streamInfo = streamInfo,
                resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
                preload = true,
                handoffGate = gate
            )
            assertThat(profile).isEqualTo(PlayerTimeoutProfile.PRELOAD)

            readFully(factory, streamInfo.url)
            assertThat(counter.totalNetworkBytes).isEqualTo(0L)

            gate.markHandedOff()
            readFully(factory, streamInfo.url)
            assertThat(counter.totalNetworkBytes).isEqualTo(body.length.toLong())
        } finally {
            server.shutdown()
        }
    }

    private fun readFully(factory: DataSource.Factory, url: String) {
        val dataSource = factory.createDataSource()
        try {
            dataSource.open(DataSpec(Uri.parse(url)))
            val buffer = ByteArray(64)
            while (dataSource.read(buffer, 0, buffer.size) != C.RESULT_END_OF_INPUT) Unit
        } finally {
            dataSource.close()
        }
    }
}
