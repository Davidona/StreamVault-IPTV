@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import java.io.File
import java.time.Duration
import java.util.Collections
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Plays small real segments (64x48, three slices per picture, 10 fps, 8 s) through the app's own
 * HLS source. The renderers only record what they are given, so no decoder is involved.
 */
@RunWith(RobolectricTestRunner::class)
class HlsAccessUnitDetectionPolicyTest {

    @Test
    fun `live hls without access unit delimiters starts playing`() {
        val result = playHls(fixture("ts"), live = true, removeDelimiters = true)

        assertThat(result.error).isNull()
        assertThat(result.started).isTrue()
        assertThat(result.video).isNotEmpty()
    }

    @Test
    fun `hls without access unit delimiters delivers every picture`() {
        val reference = playHls(fixture("ts"), appExtractor = false)
        val result = playHls(fixture("ts"), removeDelimiters = true)

        // 80 pictures; Media3 never hands over the very last one of a finite transport stream.
        assertThat(reference.video).hasSize(79)
        assertThat(result.video.map { it.timeUs to it.keyFrame })
            .isEqualTo(reference.video.map { it.timeUs to it.keyFrame })
        assertThat(result.audio).isEqualTo(reference.audio)
    }

    @Test
    fun `hls with access unit delimiters keeps exactly the samples it had`() {
        val reference = playHls(fixture("ts"), appExtractor = false)
        val result = playHls(fixture("ts"))

        assertThat(result.video).isEqualTo(reference.video)
        assertThat(result.audio).isEqualTo(reference.audio)
    }

    @Test
    fun `fragmented mp4 hls keeps exactly the samples it had`() {
        val reference = playHls(fixture("fmp4"), appExtractor = false)
        val result = playHls(fixture("fmp4"))

        assertThat(reference.video).hasSize(80)
        assertThat(result.video).isEqualTo(reference.video)
        assertThat(result.audio).isEqualTo(reference.audio)
    }

    private fun fixture(name: String) =
        File(checkNotNull(javaClass.getResource("/hls-access-units/$name/m.m3u8")).toURI()).parentFile!!
}

internal data class HlsSample(val timeUs: Long, val keyFrame: Boolean, val size: Int, val contentHash: Int)

internal class HlsPlayResult(
    val started: Boolean,
    val error: PlaybackException?,
    val video: List<HlsSample>,
    val audio: List<HlsSample>
)

/** Plays until both tracks end, or for a live playlist until playback starts (at most 30 s). */
internal fun playHls(
    directory: File,
    live: Boolean = false,
    removeDelimiters: Boolean = false,
    appExtractor: Boolean = true
): HlsPlayResult {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val name = request.path.orEmpty().trimStart('/')
            if (name == "master.m3u8") {
                return MockResponse().setBody(
                    "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS=\"avc1.640028\"\nm.m3u8\n"
                )
            }
            val bytes = File(directory, name).readBytes()
            if (name == "m.m3u8") {
                val playlist = bytes.toString(Charsets.UTF_8)
                return MockResponse().setBody(if (live) playlist.replace("#EXT-X-ENDLIST", "") else playlist)
            }
            if (removeDelimiters) turnDelimitersIntoFiller(bytes)
            return MockResponse().setBody(Buffer().write(bytes))
        }
    }
    server.start()
    val context = RuntimeEnvironment.getApplication()
    val kind = if (live) PlaybackContentKind.LIVE else PlaybackContentKind.ON_DEMAND
    val url = server.url("/master.m3u8").toString()
    val info = StreamInfo(url = url, streamType = StreamType.HLS, playbackContentKind = kind)
    val timeout = PlayerTimeoutProfile.resolve(info, ResolvedStreamType.HLS, false)
    val factory = PlayerMediaSourceFactory(PlayerDataSourceFactoryProvider(context, OkHttpClient()))
        .createMediaSourceFactory(
            info, ResolvedStreamType.HLS,
            PlayerRetryPolicy(PlaybackRetryContext(ResolvedStreamType.HLS, timeout, kind)) { false }
        ).second as HlsMediaSource.Factory
    if (!appExtractor) factory.setExtractorFactory(DefaultHlsExtractorFactory())

    val video = RecordingRenderer(C.TRACK_TYPE_VIDEO)
    val audio = RecordingRenderer(C.TRACK_TYPE_AUDIO)
    val player = ExoPlayer.Builder(context, RenderersFactory { _, _, _, _, _ -> arrayOf<Renderer>(video, audio) }).build()
    var error: PlaybackException? = null
    var started = false
    player.addListener(object : Player.Listener {
        override fun onPlayerError(e: PlaybackException) { error = e }
        override fun onIsPlayingChanged(isPlaying: Boolean) { started = started || isPlaying }
    })
    try {
        player.setMediaSource(factory.createMediaSource(MediaItem.fromUri(url)))
        player.playWhenReady = true
        player.prepare()
        // The loader threads need real time, and a busy machine needs more of it. The player's clock stays close to
        // real time, so a slow load does not look like a live playlist that stopped updating.
        val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
        while (System.nanoTime() < deadline) {
            if (error != null || (if (live) started else video.ended && audio.ended)) break
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        }
    } finally {
        player.release()
        server.shutdown()
    }
    return HlsPlayResult(started, error, video.samples.toList(), audio.samples.toList())
}

/** NAL type 9 (delimiter) becomes type 12 (filler), which keeps every size and packet the same. */
private fun turnDelimitersIntoFiller(segment: ByteArray) {
    var replaced = 0
    for (i in 0 until segment.size - 3) {
        if (segment[i].toInt() == 0 && segment[i + 1].toInt() == 0 && segment[i + 2].toInt() == 1 &&
            segment[i + 3].toInt() == 9
        ) {
            segment[i + 3] = 12
            replaced++
        }
    }
    check(replaced > 0) { "The segment has no access unit delimiters to remove" }
}

private class RecordingRenderer(type: Int) : BaseRenderer(type) {
    val samples: MutableList<HlsSample> = Collections.synchronizedList(mutableListOf())
    @Volatile var ended = false
        private set
    private val holder = FormatHolder()
    private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun getName() = "Recording$trackType"

    override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
        if (MimeTypes.getTrackType(format.sampleMimeType) == trackType) C.FORMAT_HANDLED
        else C.FORMAT_UNSUPPORTED_TYPE
    )

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        while (!ended) {
            buffer.clear()
            when (readSource(holder, buffer, 0)) {
                C.RESULT_FORMAT_READ -> Unit
                C.RESULT_BUFFER_READ -> {
                    if (buffer.isEndOfStream) {
                        ended = true
                    } else {
                        buffer.flip()
                        val bytes = ByteArray(checkNotNull(buffer.data).remaining()).also { buffer.data!!.get(it) }
                        samples += HlsSample(buffer.timeUs, buffer.isKeyFrame, bytes.size, bytes.contentHashCode())
                    }
                }
                else -> return
            }
        }
    }

    override fun isReady() = samples.isNotEmpty()
    override fun isEnded() = ended
}
