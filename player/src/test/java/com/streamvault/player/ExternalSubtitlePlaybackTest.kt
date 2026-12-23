package com.streamvault.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.SidecarSubtitle
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalSubtitlePlaybackTest {

    @Test
    fun `external subtitle transition resumes from current playback position`() {
        val transition = buildExternalSubtitlePlaybackTransition(
            currentPositionMs = 123_456L,
            playWhenReady = true
        )

        assertThat(transition.resumePositionMs).isEqualTo(123_456L)
        assertThat(transition.playWhenReady).isTrue()
    }

    @Test
    fun `external subtitle transition enables text renderer`() {
        val textDisabledParameters = TrackSelectionParameters.DEFAULT
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()

        val subtitleEnabledParameters = textDisabledParameters.withExternalSubtitleEnabled()

        assertThat(subtitleEnabledParameters.disabledTrackTypes).doesNotContain(C.TRACK_TYPE_TEXT)
    }

    @Test
    fun `external subtitle configuration preserves language label and uses subrip`() {
        val configuration = buildExternalSubtitleConfiguration(
            subtitleUri = Uri.parse("https://example.test/subtitles/episode.srt"),
            language = "he",
            label = "episode.srt"
        )

        assertThat(configuration.uri.toString()).isEqualTo("https://example.test/subtitles/episode.srt")
        assertThat(configuration.mimeType).isEqualTo(MimeTypes.APPLICATION_SUBRIP)
        assertThat(configuration.language).isEqualTo("he")
        assertThat(configuration.label).isEqualTo("episode.srt")
        assertThat(configuration.id).isEqualTo(DEVICE_SUBTITLE_TRACK_ID)
        assertThat(configuration.selectionFlags).isEqualTo(C.SELECTION_FLAG_DEFAULT)
    }

    @Test
    fun `external subtitle configuration preserves label and detects webvtt`() {
        val configuration = buildExternalSubtitleConfiguration(
            subtitleUri = Uri.parse("https://example.test/private/path/captions.vtt?token=hidden"),
            language = "en",
            label = "English · Subtitles"
        )

        assertThat(configuration.mimeType).isEqualTo(MimeTypes.TEXT_VTT)
        assertThat(configuration.language).isEqualTo("en")
        assertThat(configuration.label).isEqualTo("English · Subtitles")
    }

    @Test
    fun `external subtitles use extraction based progressive media source`() {
        val configuration = buildExternalSubtitleConfiguration(
            subtitleUri = Uri.parse("https://example.test/subtitles/episode.srt"),
            language = "en"
        )
        val dataSourceFactory = DataSource.Factory { ByteArrayDataSource(byteArrayOf()) }
        assertThat(configuration.id).isEqualTo(ONLINE_SUBTITLE_TRACK_ID)

        val source = buildExternalSubtitleMediaSource(dataSourceFactory, configuration)

        assertThat(source).isInstanceOf(ProgressiveMediaSource::class.java)
    }

    @Test
    fun `external subtitle data source treats open failure as empty optional content`() {
        var closed = false
        val failingFactory = DataSource.Factory {
            object : DataSource {
                override fun addTransferListener(transferListener: TransferListener) = Unit
                override fun open(dataSpec: DataSpec): Long = throw IOException("missing subtitle")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    error("read must not reach failed delegate")
                override fun getUri(): Uri? = null
                override fun close() {
                    closed = true
                }
            }
        }
        val source = optionalExternalSubtitleDataSourceFactory(failingFactory).createDataSource()
        val dataSpec = DataSpec(Uri.parse("https://example.test/missing.srt"))

        assertThat(source.open(dataSpec)).isEqualTo(0L)
        assertThat(source.read(ByteArray(8), 0, 8)).isEqualTo(C.RESULT_END_OF_INPUT)
        source.close()

        assertThat(closed).isTrue()
    }

    @Test
    fun `external subtitle data source treats read failure as optional end of input`() {
        val failingFactory = DataSource.Factory {
            object : DataSource {
                override fun addTransferListener(transferListener: TransferListener) = Unit
                override fun open(dataSpec: DataSpec): Long = C.LENGTH_UNSET.toLong()
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    throw IOException("subtitle connection interrupted")
                override fun getUri(): Uri? = null
                override fun close() = Unit
            }
        }
        val source = optionalExternalSubtitleDataSourceFactory(failingFactory).createDataSource()
        source.open(DataSpec(Uri.parse("https://example.test/interrupted.srt")))

        assertThat(source.read(ByteArray(8), 0, 8)).isEqualTo(C.RESULT_END_OF_INPUT)
    }

    @Test
    fun `external subtitle data source serves a code page file as UTF-8`() {
        val expected = "1\n00:00:01,000 --> 00:00:02,000\nПривет\n".toByteArray(Charsets.UTF_8)
        val file = String(expected, Charsets.UTF_8).toByteArray(java.nio.charset.Charset.forName("windows-1251"))
        val source = optionalExternalSubtitleDataSourceFactory({ ByteArrayDataSource(file) }, "ru").createDataSource()

        assertThat(source.open(DataSpec(Uri.parse("https://example.test/ru.srt")))).isEqualTo(expected.size.toLong())
        val read = ByteArray(expected.size)
        var total = 0
        while (total < read.size) total += source.read(read, total, read.size - total)

        assertThat(read).isEqualTo(expected)
        assertThat(source.read(ByteArray(8), 0, 8)).isEqualTo(C.RESULT_END_OF_INPUT)
    }

    @Test
    fun `sidecar subtitle configurations get unique ids and are not auto selected`() {
        val first = buildSidecarSubtitleConfiguration(
            SidecarSubtitle(url = "https://media.test/Videos/a/s/Subtitles/3/Stream.srt", mimeType = MimeTypes.APPLICATION_SUBRIP, language = "eng", label = "English SDH"),
            position = 0
        )
        val second = buildSidecarSubtitleConfiguration(
            SidecarSubtitle(url = "https://media.test/Videos/a/s/Subtitles/4/Stream.ass", mimeType = MimeTypes.TEXT_SSA),
            position = 1
        )

        assertThat(first.id).isNotEqualTo(second.id)
        assertThat(first.selectionFlags).isEqualTo(0)
        assertThat(first.language).isEqualTo("eng")
        assertThat(first.label).isEqualTo("English SDH")
        assertThat(second.mimeType).isEqualTo(MimeTypes.TEXT_SSA)
        assertThat(second.language).isNull()
    }
}
