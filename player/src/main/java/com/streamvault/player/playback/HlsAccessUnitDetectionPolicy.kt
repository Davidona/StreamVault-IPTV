@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/**
 * Plays HLS segments whose H.264 has no access unit delimiters (GitHub #423). Without detection
 * Media3 finds the format but never completes a picture, so the player stays on buffering with a
 * full buffer. Applies to every content kind, foreground, preload and Android TV-input playback.
 *
 * FLAG_ALLOW_NON_IDR_KEYFRAMES is left out on purpose, unlike for direct transport streams: with
 * it, HLS segments that use intra refresh and start without an IDR picture no longer start.
 */
fun HlsMediaSource.Factory.applyPlaybackAccessUnitDetectionPolicy(): HlsMediaSource.Factory =
    setExtractorFactory(AccessUnitDetectingHlsExtractorFactory())

/**
 * Detection also splits delimiters and parameter sets into samples of their own. The output wrapper
 * joins them with their picture again, so streams that have delimiters keep the samples they had.
 * Fragmented MP4 writes through a path that wrapper passes on unchanged.
 */
internal class AccessUnitDetectingHlsExtractorFactory : HlsExtractorFactory {
    private val upstream = DefaultHlsExtractorFactory(
        DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
        /* exposeCea608WhenMissingDeclarations = */ true
    )

    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId
    ): HlsMediaChunkExtractor = AccessUnitHlsMediaChunkExtractor(
        upstream.createExtractor(
            uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId
        )
    )

    // Kotlin's `by` does not forward Java default methods, and these carry the subtitle setup.
    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): HlsExtractorFactory =
        apply { upstream.setSubtitleParserFactory(subtitleParserFactory) }

    @OptIn(ExperimentalApi::class)
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun experimentalParseSubtitlesDuringExtraction(
        parseSubtitlesDuringExtraction: Boolean
    ): HlsExtractorFactory =
        apply { upstream.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction) }

    @OptIn(ExperimentalApi::class)
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): HlsExtractorFactory =
        apply { upstream.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs) }

    override fun getOutputTextFormat(sourceFormat: Format): Format = upstream.getOutputTextFormat(sourceFormat)
}

private class AccessUnitHlsMediaChunkExtractor(
    private val upstream: HlsMediaChunkExtractor
) : HlsMediaChunkExtractor by upstream {
    private var output: AvcAccessUnitExtractorOutput? = null

    override fun init(extractorOutput: ExtractorOutput) {
        upstream.init(AvcAccessUnitExtractorOutput(extractorOutput).also { output = it })
    }

    override fun recreate(): HlsMediaChunkExtractor = AccessUnitHlsMediaChunkExtractor(upstream.recreate())

    override fun onTruncatedSegmentParsed() {
        output?.reset()
        upstream.onTruncatedSegmentParsed()
    }
}
