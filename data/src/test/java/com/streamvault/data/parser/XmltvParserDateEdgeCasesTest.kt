package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.time.Instant

/** Timestamp edge cases of the XMLTV compact-date fast path and its fallbacks. */
@OptIn(ExperimentalCoroutinesApi::class)
class XmltvParserDateEdgeCasesTest {

    private lateinit var parser: XmltvParser

    @Before
    fun setUp() {
        System.setProperty("org.xmlpull.v1.XmlPullParserFactory", "org.kxml2.io.KXmlParser")
        parser = XmltvParser()
    }

    private fun xml(start: String, stop: String, title: String = "Show", channel: String = "ch1") = """
        <?xml version="1.0"?>
        <tv>
          <programme start="$start" stop="$stop" channel="$channel">
            <title>$title</title>
          </programme>
        </tv>
    """.trimIndent()

    private fun starts(start: String, stop: String = "20491231235959 +0000", timezoneId: String? = null): List<Long> =
        parser.parse(xml(start, stop).byteInputStream(), timezoneId).map { it.startTime }

    private fun epoch(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun `out of range time fields drop the programme`() {
        listOf(
            "20240101240100 +0000",
            "20240101126000 +0000",
            "20240101120060 +0000",
            "20240100120000 +0000",
            "20240132120000 +0000",
            "20240431120000 +0000"
        ).forEach { start ->
            assertWithMessage(start).that(starts(start)).isEmpty()
        }
    }

    @Test
    fun `last second of the day and midnight are valid`() {
        assertThat(starts("20240101235959 +0000")).containsExactly(epoch("2024-01-01T23:59:59Z"))
        assertThat(starts("20240101000000 +0000")).containsExactly(epoch("2024-01-01T00:00:00Z"))
    }

    @Test
    fun `hour 24 is the midnight that ends the day`() {
        assertThat(starts("20240101240000 +0000")).containsExactly(epoch("2024-01-02T00:00:00Z"))
        assertThat(starts("202412312400 +0000")).containsExactly(epoch("2025-01-01T00:00:00Z"))
    }

    @Test
    fun `date only and short forms are accepted with an offset`() {
        assertThat(starts("20240101 +0000")).containsExactly(epoch("2024-01-01T00:00:00Z"))
        assertThat(starts("2024010113 +0100")).containsExactly(epoch("2024-01-01T12:00:00Z"))
    }

    @Test
    fun `century leap rules are applied to february 29`() {
        // 2100 is not a leap year, 2000 is.
        assertThat(starts("21000229120000 +0000", stop = "21000301120000 +0000")).isEmpty()
        assertThat(starts("20000229120000 +0000", stop = "20000301120000 +0000"))
            .containsExactly(epoch("2000-02-29T12:00:00Z"))
    }

    @Test
    fun `offsets up to plus and minus eighteen hours are accepted`() {
        assertThat(starts("20240101120000 +1800")).containsExactly(epoch("2023-12-31T18:00:00Z"))
        assertThat(starts("20240101120000 -1800")).containsExactly(epoch("2024-01-02T06:00:00Z"))
    }

    @Test
    fun `offsets beyond eighteen hours drop the programme`() {
        listOf("20240101120000 +1801", "20240101120000 +1900", "20240101120000 -1801")
            .forEach { start -> assertWithMessage(start).that(starts(start)).isEmpty() }
    }

    @Test
    fun `lowercase z and padded values are accepted`() {
        assertThat(starts("20240101120000z")).containsExactly(epoch("2024-01-01T12:00:00Z"))
        assertThat(starts("  20240101120000 +0000  ")).containsExactly(epoch("2024-01-01T12:00:00Z"))
    }

    @Test
    fun `trailing garbage after the offset drops the programme`() {
        listOf("20240101120000 +0000 extra", "20240101120000 +00000", "20240101120000 +0:00", "20240101120000 UTC")
            .forEach { start -> assertWithMessage(start).that(starts(start)).isEmpty() }
    }

    @Test
    fun `iso timestamp with offset is parsed without a configured timezone`() {
        assertThat(starts("2024-01-01T12:00:00+01:00")).containsExactly(epoch("2024-01-01T11:00:00Z"))
    }

    @Test
    fun `iso timestamp without offset needs a timezone`() {
        assertThat(starts("2024-01-01T12:00:00")).isEmpty()
        assertThat(starts("2024-01-01T12:00:00", timezoneId = "UTC"))
            .containsExactly(epoch("2024-01-01T12:00:00Z"))
    }

    @Test
    fun `explicit offset wins over the configured timezone`() {
        assertThat(starts("20240101120000 +0100", timezoneId = "Asia/Tokyo"))
            .containsExactly(epoch("2024-01-01T11:00:00Z"))
    }

    @Test
    fun `offset less date only value uses the configured timezone midnight`() {
        assertThat(starts("20240101", stop = "20240102", timezoneId = "Europe/Paris"))
            .containsExactly(epoch("2023-12-31T23:00:00Z"))
    }

    @Test
    fun `spring forward gap local time is shifted instead of dropped`() {
        // 02:30 does not exist in Paris on 2024-03-31; it resolves to 03:30 CEST (01:30 UTC).
        assertThat(starts("20240331023000", stop = "20240331050000", timezoneId = "Europe/Paris"))
            .containsExactly(epoch("2024-03-31T01:30:00Z"))
    }

    @Test
    fun `fall back overlap resolves to the earlier offset`() {
        // 02:30 happens twice in Paris on 2024-10-27; the first one is still CEST (UTC+2).
        assertThat(starts("20241027023000", stop = "20241027050000", timezoneId = "Europe/Paris"))
            .containsExactly(epoch("2024-10-27T00:30:00Z"))
    }

    @Test
    fun `half hour and quarter hour timezones are honored`() {
        assertThat(starts("20240101120000", timezoneId = "Asia/Kolkata"))
            .containsExactly(epoch("2024-01-01T06:30:00Z"))
        assertThat(starts("20240101120000", timezoneId = "Asia/Kathmandu"))
            .containsExactly(epoch("2024-01-01T06:15:00Z"))
    }

    @Test
    fun `timezone id with surrounding whitespace is accepted and blank means none`() {
        assertThat(starts("20240101120000", timezoneId = " UTC ")).containsExactly(epoch("2024-01-01T12:00:00Z"))
        assertThat(starts("20240101120000", timezoneId = "  ")).isEmpty()
    }

    @Test
    fun `programme whose stop is not after its start is dropped`() {
        assertThat(starts("20240101120000 +0000", stop = "20240101120000 +0000")).isEmpty()
        assertThat(starts("20240101120000 +0000", stop = "20240101110000 +0000")).isEmpty()
        assertThat(starts("20240101120000 +0000", stop = "20240101120001 +0000")).hasSize(1)
    }

    @Test
    fun `programme without a stop or start is dropped`() {
        val noStop = """<tv><programme start="20240101120000 +0000" channel="c"><title>T</title></programme></tv>"""
        val noStart = """<tv><programme stop="20240101120000 +0000" channel="c"><title>T</title></programme></tv>"""
        assertThat(parser.parse(noStop.byteInputStream())).isEmpty()
        assertThat(parser.parse(noStart.byteInputStream())).isEmpty()
    }

    @Test
    fun `many offset less timestamps without a timezone are all dropped and do not throw`() = runTest {
        val body = buildString {
            append("<tv>")
            repeat(500) { index ->
                append("<programme start=\"2024010112${(index % 60).toString().padStart(2, '0')}00\" ")
                append("stop=\"20240101235900\" channel=\"c$index\"><title>T$index</title></programme>")
            }
            append("</tv>")
        }
        val programs = mutableListOf<com.streamvault.domain.model.Program>()

        parser.parseStreaming(body.byteInputStream()) { programs += it }

        assertThat(programs).isEmpty()
    }

    @Test
    fun `streamed offset variants match the non streaming parser`() = runTest {
        val body = xml("20240101120000 +0100", "20240101130000+01:00")
        val streamed = mutableListOf<com.streamvault.domain.model.Program>()

        parser.parseStreaming(body.byteInputStream()) { streamed += it }

        val batch = parser.parse(body.byteInputStream())
        assertThat(streamed.map { it.startTime to it.endTime }).isEqualTo(batch.map { it.startTime to it.endTime })
        assertThat(streamed.single().startTime).isEqualTo(epoch("2024-01-01T11:00:00Z"))
        assertThat(streamed.single().endTime).isEqualTo(epoch("2024-01-01T12:00:00Z"))
    }
}
