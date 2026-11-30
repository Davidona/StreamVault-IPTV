package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review 05#18: DASH rewind captures the default audio adaptation set, not only video. */
@RunWith(RobolectricTestRunner::class)
class DashTimeshiftManifestTest {

    private val mpd = """
        <?xml version="1.0" encoding="UTF-8"?>
        <MPD type="dynamic" minimumUpdatePeriod="PT2S" availabilityStartTime="2026-01-01T00:00:00Z">
          <Period id="p0">
            <AdaptationSet contentType="video" mimeType="video/mp4">
              <SegmentTemplate timescale="1000" initialization="v-${'$'}RepresentationID${'$'}-init.mp4" media="v-${'$'}RepresentationID${'$'}-${'$'}Time${'$'}.m4s">
                <SegmentTimeline><S t="0" d="2000" r="2"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="low" bandwidth="500000"/>
              <Representation id="mid" bandwidth="1500000"/>
              <Representation id="high" bandwidth="4000000"/>
            </AdaptationSet>
            <AdaptationSet contentType="audio" lang="de">
              <Role schemeIdUri="urn:mpeg:dash:role:2011" value="alternate"/>
              <Representation id="a-de" bandwidth="96000">
                <SegmentTemplate timescale="48000" initialization="a-de-init.mp4" media="a-de-${'$'}Number${'$'}.m4s" startNumber="10">
                  <SegmentTimeline><S t="0" d="96000" r="1"/></SegmentTimeline>
                </SegmentTemplate>
              </Representation>
            </AdaptationSet>
            <AdaptationSet mimeType="audio/mp4" lang="en" label="English">
              <Role schemeIdUri="urn:mpeg:dash:role:2011" value="main"/>
              <AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="2"/>
              <SegmentTemplate timescale="48000" initialization="a-${'$'}RepresentationID${'$'}-init.mp4" media="a-${'$'}RepresentationID${'$'}-${'$'}Number%03d${'$'}.m4s" startNumber="5">
                <SegmentTimeline><S t="0" d="96000" r="2"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="en" bandwidth="128000"/>
            </AdaptationSet>
          </Period>
        </MPD>
    """.trimIndent()

    @Test
    fun `parses the median video and the main audio adaptation set`() {
        val parsed = parseDashTimeshiftManifest("https://cdn.example/live/manifest.mpd", mpd, nowMs = 0L, depthMs = 60_000L)

        assertThat(parsed.isDynamic).isTrue()
        assertThat(parsed.minimumUpdatePeriodMs).isEqualTo(2_000L)
        assertThat(parsed.video.representationId).isEqualTo("mid")
        assertThat(parsed.video.initSegmentUrl).isEqualTo("https://cdn.example/live/v-mid-init.mp4")
        assertThat(parsed.video.mediaSegments.map { it.uri }).containsExactly(
            "https://cdn.example/live/v-mid-0.m4s",
            "https://cdn.example/live/v-mid-2000.m4s",
            "https://cdn.example/live/v-mid-4000.m4s"
        ).inOrder()

        val audio = parsed.audio!!
        assertThat(audio.representationId).isEqualTo("en")
        assertThat(audio.language).isEqualTo("en")
        assertThat(audio.label).isEqualTo("English")
        assertThat(audio.channels).isEqualTo("2")
        assertThat(audio.initSegmentUrl).isEqualTo("https://cdn.example/live/a-en-init.mp4")
        assertThat(audio.mediaSegments.map { it.uri }).containsExactly(
            "https://cdn.example/live/a-en-005.m4s",
            "https://cdn.example/live/a-en-006.m4s",
            "https://cdn.example/live/a-en-007.m4s"
        ).inOrder()
        assertThat(audio.mediaSegments.map { it.durationMs }.toSet()).containsExactly(2_000L)
    }

    @Test
    fun `first audio adaptation set is used without a main role, and video only manifests have no audio`() {
        val noMain = mpd.replace("value=\"main\"", "value=\"commentary\"")
        assertThat(parseDashTimeshiftManifest("https://cdn.example/m.mpd", noMain, 0L, 60_000L).audio?.representationId)
            .isEqualTo("a-de")

        val videoOnly = """
            <MPD type="dynamic"><Period>
              <AdaptationSet contentType="video">
                <SegmentTemplate timescale="1" duration="2" media="v-${'$'}Number${'$'}.m4s" startNumber="1"/>
                <Representation id="v" bandwidth="1"/>
              </AdaptationSet>
            </Period></MPD>
        """.trimIndent()
        val parsed = parseDashTimeshiftManifest("https://cdn.example/m.mpd", videoOnly, nowMs = 20_000L, depthMs = 4_000L)
        assertThat(parsed.audio).isNull()
        assertThat(parsed.video.mediaSegments).isNotEmpty()
        assertThat(parsed.video.mediaSegments.last().uri).isEqualTo("https://cdn.example/v-10.m4s")
    }

    @Test
    fun `adaptation set kind can come from the representation`() {
        val xml = """
            <MPD type="dynamic"><Period>
              <AdaptationSet>
                <SegmentTemplate timescale="1" media="x-${'$'}Number${'$'}.m4s"><SegmentTimeline><S t="0" d="2"/></SegmentTimeline></SegmentTemplate>
                <Representation id="v" bandwidth="1" mimeType="video/mp4"/>
              </AdaptationSet>
              <AdaptationSet>
                <SegmentTemplate timescale="1" media="y-${'$'}Number${'$'}.m4s"><SegmentTimeline><S t="0" d="2"/></SegmentTimeline></SegmentTemplate>
                <Representation id="a" bandwidth="1" mimeType="audio/mp4"/>
              </AdaptationSet>
            </Period></MPD>
        """.trimIndent()
        val parsed = parseDashTimeshiftManifest("https://cdn.example/m.mpd", xml, 0L, 60_000L)
        assertThat(parsed.video.mediaSegments.single().uri).isEqualTo("https://cdn.example/x-1.m4s")
        assertThat(parsed.audio!!.mediaSegments.single().uri).isEqualTo("https://cdn.example/y-1.m4s")
    }

    @Test
    fun `snapshot entries re-declare the init segment only when it changes`() {
        val init = File("/s/init-1.mp4")
        val init2 = File("/s/init-2.mp4")
        val segments = dashSnapshotPlaylistSegments(
            listOf(init to File("/s/a.mp4"), init to File("/s/b.mp4"), init2 to File("/s/c.mp4"), init2 to null),
            listOf(2_000L, 2_000L, 2_000L, 2_000L)
        )
        assertThat(segments.map { it.isInit }).containsExactly(true, false, false, true, false).inOrder()
        assertThat(dashSnapshotVariantAttributes(
            DashTimeshiftTrack("v", 1_000_000, null, emptyList()),
            DashTimeshiftTrack("a", 128_000, null, emptyList())
        )).containsExactly("BANDWIDTH", "1128000")
    }
}
