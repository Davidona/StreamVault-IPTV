package com.streamvault.player.castbridge

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertThrows
import org.junit.Test

class AacEncodingAudioSinkTest {

    private class FakeEncoder : AacFrameEncoder {
        var sampleRate = 0
        var channels = 0
        val queued = mutableListOf<Pair<Long, Int>>()
        var flushed = 0
        var failOnQueue = false

        override fun configure(sampleRate: Int, channelCount: Int) {
            this.sampleRate = sampleRate
            channels = channelCount
        }

        override fun queue(pcm: ShortArray, ptsUs: Long) {
            if (failOnQueue) throw IllegalStateException("codec died")
            queued += ptsUs to pcm.size
        }

        var drains = 0
        override fun drain(output: AacFrameOutput) { drains++ }
        override fun finish(output: AacFrameOutput) = Unit
        override fun flush() { flushed++ }
        override fun release() = Unit
    }

    private class RecordingOutput : AacFrameOutput {
        var failures = 0
        override fun onAudioFormat(format: Format) = Unit
        override fun onAudioFrame(ptsUs: Long, data: ByteArray) = Unit
        override fun onEncoderFailure() { failures++ }
    }

    private val encoder = FakeEncoder()
    private val output = RecordingOutput()
    private var nowUs = 0L
    private var rate = 1f
    private val sink = AacEncodingAudioSink({ encoder }, output, { rate }, { nowUs })

    private fun pcmFormat(channels: Int = 2, sampleRate: Int = 48_000): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setPcmEncoding(C.ENCODING_PCM_16BIT)
        .setChannelCount(channels)
        .setSampleRate(sampleRate)
        .build()

    /** [frames] of stereo silence. */
    private fun pcm(frames: Int, channels: Int = 2): ByteBuffer =
        ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun `only 16-bit pcm is accepted, so encoded audio gets decoded first`() {
        assertThat(sink.supportsFormat(pcmFormat())).isTrue()
        assertThat(sink.supportsFormat(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).build())).isFalse()
        val float = pcmFormat().buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
        assertThat(sink.getFormatSupport(float)).isEqualTo(AudioSink.SINK_FORMAT_UNSUPPORTED)
    }

    @Test
    fun `surround input is encoded as stereo`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat(channels = 6)).build())

        assertThat(encoder.channels).isEqualTo(2)
        assertThat(encoder.sampleRate).isEqualTo(48_000)
    }

    @Test
    fun `rates that cannot be divided down to AAC-LC's are refused`() {
        assertThrows(AudioSink.ConfigurationException::class.java) {
            sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat(sampleRate = 96_001)).build())
        }
    }

    @Test
    fun `high sample rates are encoded at half or a quarter, on the same timeline`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat(sampleRate = 88_200)).build())
        assertThat(encoder.sampleRate).isEqualTo(44_100)
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat(sampleRate = 192_000)).build())
        assertThat(encoder.sampleRate).isEqualTo(48_000)
        sink.play()

        // 4 801 frames leave the next kept frame three into the following buffer.
        sink.handleBuffer(pcm(4_801), 0L, 1)
        sink.handleBuffer(pcm(4_799), 25_005L, 1)

        assertThat(encoder.queued.map { it.second }).containsExactly(1_201 * 2, 1_199 * 2).inOrder()
        assertThat(encoder.queued[1].first).isEqualTo(25_020L)
    }

    @Test
    fun `decimation keeps the level of the signal across buffers`() {
        val decimator = PcmDecimator(channels = 1, factor = 2)

        decimator.process(ShortArray(101) { 10_000 })
        val settled = decimator.process(ShortArray(100) { 10_000 })

        assertThat(settled).hasLength(50)
        assertThat(settled.all { it in 9_999..10_001 }).isTrue()
    }

    @Test
    fun `position follows the wall clock and stops at what was written`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(AudioSink.CURRENT_POSITION_NOT_SET)

        assertThat(sink.handleBuffer(pcm(24_000), 1_000_000L, 1)).isTrue() // 500 ms
        sink.play()
        nowUs += 200_000L
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(1_200_000L)
        nowUs += 1_000_000L
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(1_500_000L)
        assertThat(sink.hasPendingData()).isFalse()
    }

    @Test
    fun `no more than the buffer allowance is accepted ahead of the position`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        sink.play()
        var accepted = 0
        var pts = 0L
        while (sink.handleBuffer(pcm(4_800), pts, 1)) { // 100 ms each
            accepted++
            pts += 100_000L
            if (accepted > 50) break
        }

        assertThat(accepted).isEqualTo(8) // 0..700 ms written; 800 ms is past the 750 ms allowance
        nowUs += 300_000L
        assertThat(sink.handleBuffer(pcm(4_800), pts, 1)).isTrue()
    }

    @Test
    fun `clock rate zero holds the position`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        sink.handleBuffer(pcm(48_000), 0L, 1)
        sink.play()
        rate = 0f
        nowUs += 500_000L
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(0L)
        rate = 2f
        nowUs += 100_000L
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(200_000L)
    }

    @Test
    fun `encoder timestamps are on the media timeline`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        sink.setOutputStreamOffsetUs(1_000_000_000L)
        sink.handleBuffer(pcm(1_024), 1_000_500_000L, 1)
        sink.handleBuffer(pcm(1_024), 1_000_521_333L, 1)

        assertThat(encoder.queued.map { it.first }).containsExactly(500_000L, 521_333L).inOrder()
    }

    @Test
    fun `encoded frames are collected while the sink is full and while the position is polled`() {
        // MediaCodec returns frames some time after their input, so a full sink must still drain it.
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        while (sink.handleBuffer(pcm(4_800), encoder.queued.size * 100_000L, 1)) Unit
        val drainsWhenFull = encoder.drains
        assertThat(sink.handleBuffer(pcm(4_800), 5_000_000L, 1)).isFalse()
        val drainsAfterRefusal = encoder.drains
        assertThat(drainsAfterRefusal).isGreaterThan(drainsWhenFull)
        sink.getCurrentPositionUs(false)
        assertThat(encoder.drains).isGreaterThan(drainsAfterRefusal)
    }

    @Test
    fun `flush resets position and encoder`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        sink.handleBuffer(pcm(4_800), 0L, 1)
        sink.flush()

        assertThat(encoder.flushed).isEqualTo(1)
        assertThat(sink.getCurrentPositionUs(false)).isEqualTo(AudioSink.CURRENT_POSITION_NOT_SET)
    }

    @Test
    fun `an encoder failure is reported once and playback continues`() {
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        encoder.failOnQueue = true

        assertThat(sink.handleBuffer(pcm(1_024), 0L, 1)).isTrue()
        assertThat(sink.handleBuffer(pcm(1_024), 21_333L, 1)).isTrue()
        assertThat(output.failures).isEqualTo(1)
    }

    @Test
    fun `5_1 downmix keeps front channels and drops lfe`() {
        val mixer = StereoDownmixer(6)
        // FL FR FC LFE BL BR
        val out = mixer.process(shortArrayOf(1000, 0, 0, 30000, 0, 0))

        assertThat(out[0]).isEqualTo(600.toShort())
        assertThat(out[1]).isEqualTo(0.toShort())
    }

    @Test
    fun `downmix clips instead of wrapping`() {
        val out = StereoDownmixer(6).process(shortArrayOf(32767, 32767, 32767, 0, 32767, 32767))

        assertThat(out[0]).isEqualTo(Short.MAX_VALUE)
    }

    @Test
    fun `stereo and mono pass through untouched`() {
        val stereo = shortArrayOf(1, 2, 3, 4)
        assertThat(StereoDownmixer(2).process(stereo)).isSameInstanceAs(stereo)
        assertThat(StereoDownmixer(1).outputChannels).isEqualTo(1)
    }

    @Test
    fun `pcm timeline stays continuous and re-anchors on a jump`() {
        val timeline = PcmTimeline(toleranceUs = 200_000L)

        assertThat(timeline.place(1_000_000L, 1_024, 48_000)).isEqualTo(1_000_000L)
        // Decoder jitter within tolerance keeps the sample-count timeline.
        assertThat(timeline.place(1_021_400L, 1_024, 48_000)).isEqualTo(1_021_333L)
        assertThat(timeline.place(5_000_000L, 1_024, 48_000)).isEqualTo(5_000_000L)
    }

    @Test
    fun `aac-lc config is built for encoders that never report one`() {
        assertThat(aacLcAudioSpecificConfig(48_000, 2)).isEqualTo(byteArrayOf(0x11, 0x90.toByte()))
        assertThat(aacLcAudioSpecificConfig(44_100, 1)).isEqualTo(byteArrayOf(0x12, 0x08))
    }
}
