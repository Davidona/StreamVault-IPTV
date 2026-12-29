package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

/**
 * Unit tests for [XmltvParser].
 *
 * All tests operate on in-memory XML strings.
 *
 * On the JVM test runner there is no Android XmlPullParser implementation registered
 * by default. We register kxml2 (a JVM-compatible XmlPull implementation) in setUp()
 * via the standard XmlPullParserFactory system property.
 *
 * Time reference: 2025-01-01 12:00:00 UTC = 1_735_732_800_000 ms epoch
 *                 2025-01-01 09:00:00 UTC = 1_735_722_000_000 ms epoch
 */
@OptIn(ExperimentalCoroutinesApi::class)
class XmltvParserTest {

    private lateinit var parser: XmltvParser

    @Before
    fun setUp() {
        // Register kxml2 so XmlPullParserFactory.newInstance() works on the JVM.
        System.setProperty(
            "org.xmlpull.v1.XmlPullParserFactory",
            "org.kxml2.io.KXmlParser"
        )
        parser = XmltvParser()
    }

    // ── Happy path ────────────────────────────────────────────────

    @Test
    fun `parse_validXmltv_returnsPrograms`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Morning News</title>
                <desc>Today's news</desc>
              </programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="ch1">
                <title>Tech Hour</title>
              </programme>
              <programme start="20250101140000 +0000" stop="20250101150000 +0000" channel="ch2">
                <title>Weather Report</title>
                <desc>Forecast</desc>
              </programme>
              <programme start="20250101150000 +0000" stop="20250101160000 +0000" channel="ch2">
                <title>Top Stories</title>
              </programme>
              <programme start="20250101160000 +0000" stop="20250101170000 +0000" channel="ch3">
                <title>Documentary</title>
                <desc>Natural World</desc>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream())

        assertThat(programs).hasSize(5)

        val first = programs[0]
        assertThat(first.channelId).isEqualTo("ch1")
        assertThat(first.title).isEqualTo("Morning News")
        assertThat(first.description).isEqualTo("Today's news")
        assertThat(first.startTime).isGreaterThan(0L)
        assertThat(first.endTime).isGreaterThan(first.startTime)
    }

    @Test
    fun `parse_multipleDateFormats_allParsed`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Format One</title>
              </programme>
              <programme start="20250101140000" stop="20250101150000" channel="ch1">
                <title>Format Two</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream(), timezoneId = "UTC")

        assertThat(programs).hasSize(2)
        // Both programs should have non-zero timestamps
        programs.forEach { prog ->
            assertThat(prog.startTime).isGreaterThan(0L)
            assertThat(prog.endTime).isGreaterThan(prog.startTime)
        }
    }

    @Test
    fun `parse_programMetadata_extracts_rating_icon_and_categories`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Metadata Show</title>
                <icon src="https://cdn.example.com/poster.jpg" />
                <category>Sports</category>
                <category>Football</category>
                <rating>
                  <value>PG-13</value>
                </rating>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream())

        assertThat(programs).hasSize(1)
        assertThat(programs.single().imageUrl).isEqualTo("https://cdn.example.com/poster.jpg")
        assertThat(programs.single().category).isEqualTo("Sports")
        assertThat(programs.single().genre).isEqualTo("Sports / Football")
        assertThat(programs.single().rating).isEqualTo("PG-13")
    }

    @Test
    fun `parse_timezoneOffset_correctUtc`() {
        // 2025-01-01 12:00:00 +03:00 == 2025-01-01 09:00:00 UTC
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0300" stop="20250101130000 +0300" channel="ch1">
                <title>Timezone Test</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream(), timezoneId = "Pacific/Honolulu")

        assertThat(programs).hasSize(1)
        val prog = programs[0]

        // Expected: 2025-01-01 09:00:00 UTC
        // = 2025-01-01 00:00:00 UTC (1_735_689_600_000) + 9h (32_400_000) = 1_735_722_000_000
        val expected09UTC = 1_735_722_000_000L
        assertThat(prog.startTime).isEqualTo(expected09UTC)
    }

    @Test
    fun `parse_noOffsetTimestamp_usesProvidedTimezone`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000" stop="20250101130000" channel="ch1">
                <title>Timezone Test</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream(), timezoneId = "America/New_York")

        assertThat(programs).hasSize(1)
        assertThat(programs.single().startTime).isEqualTo(1_735_750_800_000L)
    }

    @Test
    fun `parse_noOffsetTimestamp_isRejectedIndependentlyOfDeviceTimezone`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000" stop="20250101130000" channel="ch1">
                <title>Timezone Test</title>
              </programme>
            </tv>
        """.trimIndent()

        val original = TimeZone.getDefault()
        try {
            listOf("Asia/Jerusalem", "America/Los_Angeles").forEach { deviceZone ->
                TimeZone.setDefault(TimeZone.getTimeZone(deviceZone))
                assertThat(parser.parse(xml.byteInputStream())).isEmpty()
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `parse_explicitTimezone_appliesDstRules`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250115120000" stop="20250115130000" channel="ch1">
                <title>Winter</title>
              </programme>
              <programme start="20250715120000" stop="20250715130000" channel="ch1">
                <title>Summer</title>
              </programme>
            </tv>
        """.trimIndent()
        val zone = ZoneId.of("Europe/Amsterdam")

        val programs = parser.parse(xml.byteInputStream(), timezoneId = zone.id)

        assertThat(programs.map { it.startTime }).containsExactly(
            LocalDateTime.of(2025, 1, 15, 12, 0).atZone(zone).toInstant().toEpochMilli(),
            LocalDateTime.of(2025, 7, 15, 12, 0).atZone(zone).toInstant().toEpochMilli()
        ).inOrder()
    }

    @Test
    fun `parse_invalidTimezone_doesNotAbortAndKeepsExplicitOffsetProgrammes`() = runTest {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000" stop="20250101130000" channel="ch1">
                <title>No Offset</title>
              </programme>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Explicit Offset</title>
              </programme>
            </tv>
        """.trimIndent()

        val streamed = mutableListOf<com.streamvault.domain.model.Program>()
        parser.parseStreaming(xml.byteInputStream(), timezoneId = "Mars/Olympus") { streamed += it }

        assertThat(streamed.map { it.title }).containsExactly("Explicit Offset")
        assertThat(lookupXmltvZone("Mars/Olympus")).isNull()
        assertThat(lookupXmltvZone("Europe/Kyiv")).isNotNull()
    }

    @Test
    fun `parseStreaming_programmeWithoutStop_endsAtNextProgrammeStartOnSameChannel`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" channel="a"><title>A1</title></programme>
              <programme start="20250101121500 +0000" channel="b"><title>B1</title></programme>
              <programme start="20250101130000 +0000" channel="a"><title>A2</title></programme>
              <programme start="20250101140000 +0000" stop="20250101150000 +0000" channel="a"><title>A3</title></programme>
            </tv>
        """.trimIndent()

        val result = mutableListOf<com.streamvault.domain.model.Program>()
        parser.parseStreaming(xml.byteInputStream()) { result += it }

        val a1 = result.single { it.title == "A1" }
        val a2 = result.single { it.title == "A2" }
        val start = { s: String -> java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        assertThat(a1.endTime).isEqualTo(start("2025-01-01T13:00:00Z"))
        assertThat(a2.endTime).isEqualTo(start("2025-01-01T14:00:00Z"))
        assertThat(result.single { it.title == "A3" }.endTime).isEqualTo(start("2025-01-01T15:00:00Z"))
        // The last stop-less programme of a channel gets the capped default duration.
        assertThat(result.single { it.title == "B1" }.endTime)
            .isEqualTo(start("2025-01-01T12:15:00Z") + 60L * 60L * 1000L)
    }

    @Test
    fun `parseStreamingWithChannels_programmeWithoutStop_infersEndAndCapsLast`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" channel="a"><title>One</title></programme>
              <programme start="20250101130000 +0000" channel="a"><title>Two</title></programme>
            </tv>
        """.trimIndent()

        val result = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = {},
            onProgramme = { result += it }
        )

        assertThat(result.map { it.title }).containsExactly("One", "Two").inOrder()
        assertThat(result[0].endTime).isEqualTo(result[1].startTime)
        assertThat(result[1].endTime).isEqualTo(result[1].startTime + 60L * 60L * 1000L)
    }

    @Test
    fun `parseStreamingWithChannels_unparseableStop_infersEndLikeAMissingOne`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" stop="garbage" channel="a"><title>Bad</title></programme>
            </tv>
        """.trimIndent()

        val result = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(xml.byteInputStream(), onChannel = {}, onProgramme = { result += it })

        assertThat(result.single().endTime).isEqualTo(result.single().startTime + 60L * 60L * 1000L)
    }

    @Test
    fun `parseStreamingWithChannels_maxProgrammesCountsOnlyKeptProgrammes`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="skip"><title>S1</title></programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="skip"><title>S2</title></programme>
              <programme start="20250101140000 +0000" stop="20250101150000 +0000" channel="skip"><title>S3</title></programme>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="keep"><title>K1</title></programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="keep"><title>K2</title></programme>
            </tv>
        """.trimIndent()

        val kept = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = {},
            onProgramme = { kept += it },
            limits = XmltvIngestionLimits(maxProgrammes = 2),
            keepProgramme = { it == "keep" }
        )
        assertThat(kept.map { it.title }).containsExactly("K1", "K2")

        val failure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxProgrammes = 1),
                keepProgramme = { it == "keep" }
            )
        }.exceptionOrNull()
        assertThat((failure as XmltvLimitExceeded).kind).isEqualTo(XmltvLimitKind.PROGRAMMES)

        val rawFailure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxProgrammes = 10, maxRawProgrammes = 4),
                keepProgramme = { it == "keep" }
            )
        }.exceptionOrNull()
        assertThat(rawFailure).isInstanceOf(XmltvLimitExceeded::class.java)
    }

    @Test
    fun `parse_xmltvOffsetVariants_allParsedToSameInstant`() {
        // 2024-01-01 11:00:00 UTC expressed with every offset form XMLTV feeds use.
        val expected = 1_704_106_800_000L
        val variants = listOf(
            "20240101120000 +0100",
            "20240101120000+0100",
            "20240101120000 +01:00",
            "20240101120000+01:00",
            "20240101120000 +01",
            "202401011200 +0100",
            "2024010112 +0100",
            "20240101110000Z",
            "20240101110000 Z",
            "20240101060000 -0500"
        )

        variants.forEach { start ->
            val xml = """
                <?xml version="1.0"?>
                <tv>
                  <programme start="$start" stop="20240101130000 +0100" channel="ch1">
                    <title>Variant</title>
                  </programme>
                </tv>
            """.trimIndent()

            val programs = parser.parse(xml.byteInputStream())

            assertWithMessage(start).that(programs.map { it.startTime }).containsExactly(expected)
        }
    }

    @Test
    fun `parse_noOffsetTimestamp_utcPolicyParsesAsUtc`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20240101120000" stop="202401011300" channel="ch1">
                <title>Offset-less</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream(), timezoneId = "UTC")

        assertThat(programs.single().startTime).isEqualTo(1_704_110_400_000L)
        assertThat(programs.single().endTime).isEqualTo(1_704_114_000_000L)
    }

    @Test
    fun `parse_invalidCalendarFields_dropsProgramme`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20241301120000 +0000" stop="20241301130000 +0000" channel="ch1">
                <title>Month 13</title>
              </programme>
              <programme start="20230229120000 +0000" stop="20230229130000 +0000" channel="ch1">
                <title>Not a leap year</title>
              </programme>
              <programme start="20240229120000 +0000" stop="20240229130000 +0000" channel="ch1">
                <title>Leap day</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream(), timezoneId = "UTC")

        assertThat(programs.map { it.title }).containsExactly("Leap day")
    }

    @Test
    fun `parse_emptyStream_returnsEmpty`() {
        val xml = """<?xml version="1.0"?><tv></tv>"""

        val programs = parser.parse(xml.byteInputStream())

        assertThat(programs).isEmpty()
    }

    // ── Defensive / error handling ────────────────────────────────

    @Test
    fun `parse_missingTitle_skipsProgram`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <desc>No title here at all</desc>
              </programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="ch1">
                <title>Valid Program</title>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream())

        // Only the program with a title should be returned
        assertThat(programs).hasSize(1)
        assertThat(programs[0].title).isEqualTo("Valid Program")
    }

    @Test
    fun `parse_malformedXml_returnsPartialResults`() {
        // Valid programs first, then broken XML at the end
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Good Program 1</title>
              </programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="ch1">
                <title>Good Program 2</title>
              </programme>
              <programme start="20250101140000 +0000" stop="BROKEN_XML_FOLLOWS
        """.trimIndent() // deliberately truncated / broken

        val programs = parser.parse(xml.byteInputStream())

        // XmltvParser has a try/catch that returns partial results
        // At minimum, no exception should propagate
        assertThat(programs).isNotNull()
        // Depending on where the parser breaks, we expect 0–2 programs (not a crash)
        assertThat(programs.size).isAtMost(2)
    }

    @Test
    fun `parse_textWithBareAmpersand_returnsProgramInRelaxedMode`() {
        val xml = """
            <?xml version="1.0"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Law &amp; Order</title>
                <desc>Tom & Jerry investigate</desc>
              </programme>
            </tv>
        """.trimIndent()

        val programs = parser.parse(xml.byteInputStream())

        assertThat(programs).hasSize(1)
        assertThat(programs.single().title).isEqualTo("Law & Order")
        assertThat(programs.single().description).contains("Tom")
    }

    @Test
    fun `parse_sameInstance_isStableAcrossConcurrentCalls`() = runTest {
        val xml = """
          <?xml version="1.0"?>
          <tv>
            <programme start="20250101120000 +0300" stop="20250101130000 +0300" channel="ch1">
            <title>Concurrent Parse</title>
            </programme>
          </tv>
        """.trimIndent()

        val timestamps = (1..64).map {
          async(Dispatchers.Default) {
            parser.parse(xml.byteInputStream()).single().startTime
          }
        }.awaitAll()

        assertThat(timestamps.distinct()).containsExactly(1_735_722_000_000L)
    }

    @Test
    fun `parseStreaming_trimsChannelAttribute`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel=" bbc1.uk ">
                <title>News</title>
              </programme>
            </tv>
        """.trimIndent()
        val programs = mutableListOf<com.streamvault.domain.model.Program>()

        parser.parseStreaming(xml.byteInputStream()) { programs.add(it) }

        assertThat(programs.single().channelId).isEqualTo("bbc1.uk")
    }

    @Test
    fun `parseStreamingWithChannels_prefersFirstNonNumericDisplayNameAndKeepsAlternates`() = runTest {
        val names = (1..12).joinToString("") { "<display-name>Alt $it</display-name>" }
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="a"><display-name>101</display-name><display-name>BBC One</display-name><display-name>BBC One HD</display-name></channel>
              <channel id="b"><display-name>7</display-name><display-name> 8 </display-name></channel>
              <channel id="c">$names</channel>
            </tv>
        """.trimIndent()
        val channels = mutableListOf<XmltvChannel>()

        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { channels.add(it) },
            onProgramme = { }
        )

        assertThat(channels[0].displayName).isEqualTo("BBC One")
        assertThat(channels[0].displayNames).containsExactly("101", "BBC One", "BBC One HD").inOrder()
        // All-numeric names fall back to the first one.
        assertThat(channels[1].displayName).isEqualTo("7")
        assertThat(channels[2].displayNames).hasSize(8)
    }

    // ── parseStreamingWithChannels ─────────────────────────────────

    @Test
    fun `parseStreamingWithChannels_trimsIdsAndKeepsChannelsWithoutDisplayName`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id=" bbc1.uk "/>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel=" bbc1.uk ">
                <title>News</title>
              </programme>
            </tv>
        """.trimIndent()

        val channels = mutableListOf<XmltvChannel>()
        val programmes = mutableListOf<XmltvProgramme>()

        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { channels.add(it) },
            onProgramme = { programmes.add(it) }
        )

        assertThat(channels.single().id).isEqualTo("bbc1.uk")
        assertThat(channels.single().displayName).isEqualTo("bbc1.uk")
        assertThat(programmes.single().channelId).isEqualTo("bbc1.uk")
    }

    @Test
    fun `parseStreamingWithChannels_yieldsChannelsAndProgrammes`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="ch1">
                <display-name>BBC One</display-name>
                <icon src="http://example.com/bbc.png"/>
              </channel>
              <channel id="ch2">
                <display-name>CNN</display-name>
              </channel>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>News</title>
                <desc>Daily news</desc>
              </programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="ch2">
                <title>Sports</title>
              </programme>
            </tv>
        """.trimIndent()

        val channels = mutableListOf<XmltvChannel>()
        val programmes = mutableListOf<XmltvProgramme>()

        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { channels.add(it) },
            onProgramme = { programmes.add(it) }
        )

        assertThat(channels).hasSize(2)
        assertThat(channels[0].id).isEqualTo("ch1")
        assertThat(channels[0].displayName).isEqualTo("BBC One")
        assertThat(channels[0].iconUrl).isEqualTo("http://example.com/bbc.png")
        assertThat(channels[1].id).isEqualTo("ch2")
        assertThat(channels[1].displayName).isEqualTo("CNN")
        assertThat(channels[1].iconUrl).isNull()

        assertThat(programmes).hasSize(2)
        assertThat(programmes[0].channelId).isEqualTo("ch1")
        assertThat(programmes[0].title).isEqualTo("News")
        assertThat(programmes[1].channelId).isEqualTo("ch2")
        assertThat(programmes[1].title).isEqualTo("Sports")
    }

    @Test
    fun `parseStreamingWithChannels_multiLanguageKeepsFirstWhenNoLanguageMatches_andPrefersOnscreenEpisode`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title lang="xx">First</title>
                <title lang="yy">Second</title>
                <desc lang="xx">First desc</desc>
                <desc lang="yy">Second desc</desc>
                <episode-num system="xmltv_ns">0.4.</episode-num>
                <episode-num system="onscreen">S01E05</episode-num>
              </programme>
            </tv>
        """.trimIndent()

        val programmes = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { },
            onProgramme = { programmes.add(it) }
        )

        assertThat(programmes).hasSize(1)
        assertThat(programmes[0].title).isEqualTo("First")
        assertThat(programmes[0].lang).isEqualTo("xx")
        assertThat(programmes[0].description).isEqualTo("First desc")
        assertThat(programmes[0].episodeInfo).isEqualTo("S01E05")
    }

    @Test
    fun `parseStreamingWithChannels_multiLanguagePrefersDeviceLanguage`() = runTest {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.FRENCH)
        try {
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <tv>
                  <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                    <title lang="en">English</title>
                    <title lang="fr">Francais</title>
                    <desc lang="en">English desc</desc>
                    <desc lang="fr-CA">Desc fr</desc>
                  </programme>
                </tv>
            """.trimIndent()

            val programmes = mutableListOf<XmltvProgramme>()
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = { },
                onProgramme = { programmes.add(it) }
            )

            assertThat(programmes.single().title).isEqualTo("Francais")
            assertThat(programmes.single().lang).isEqualTo("fr")
            assertThat(programmes.single().description).isEqualTo("Desc fr")
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun `parseStreamingWithChannels_parsesSubtitleAndEpisodeInfo`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="ch1">
                <display-name>BBC One</display-name>
              </channel>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Doctor Who</title>
                <sub-title>The Christmas Invasion</sub-title>
                <episode-num system="xmltv_ns">1.2.0/1</episode-num>
                <desc>A holiday special</desc>
              </programme>
            </tv>
        """.trimIndent()

        val programmes = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { },
            onProgramme = { programmes.add(it) }
        )

        assertThat(programmes).hasSize(1)
        assertThat(programmes[0].subtitle).isEqualTo("The Christmas Invasion")
        assertThat(programmes[0].episodeInfo).isEqualTo("1.2.0/1")
    }

    @Test
    fun `parseStreamingWithChannels_emptyXml_yieldsNothing`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv></tv>
        """.trimIndent()

        val channels = mutableListOf<XmltvChannel>()
        val programmes = mutableListOf<XmltvProgramme>()

        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { channels.add(it) },
            onProgramme = { programmes.add(it) }
        )

        assertThat(channels).isEmpty()
        assertThat(programmes).isEmpty()
    }

    @Test
    fun `parseStreamingWithChannels_textWithBareAmpersand_returnsProgramme`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="ch1">
                <display-name>BBC One</display-name>
              </channel>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Fish & Chips</title>
                <desc>Salt & vinegar special</desc>
              </programme>
            </tv>
        """.trimIndent()

        val programmes = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { },
            onProgramme = { programmes.add(it) }
        )

        assertThat(programmes).hasSize(1)
        assertThat(programmes.single().title).contains("Fish")
        assertThat(programmes.single().description).contains("Salt")
    }

    @Test
    fun `parseStreamingWithChannels_skipsMalformedProgrammes`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="ch1">
                <display-name>BBC One</display-name>
              </channel>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="ch1">
                <title>Valid News</title>
              </programme>
              <programme start="20250101130000 +0000" channel="ch1">
                <title>Missing Stop</title>
              </programme>
              <programme start="invalid" stop="20250101150000 +0000" channel="ch1">
                <title>Invalid Start</title>
              </programme>
              <programme start="20250101160000 +0000" stop="20250101160000 +0000" channel="ch1">
                <title>Zero Length</title>
              </programme>
            </tv>
        """.trimIndent()

        val programmes = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { },
            onProgramme = { programmes.add(it) }
        )

        // A missing stop is valid XMLTV (inferred); the invalid start and zero-length ones are dropped.
        assertThat(programmes.map { it.title }).containsExactly("Valid News", "Missing Stop")
    }

    @Test
    fun `parseStreamingWithChannels_enforcesChannelAndProgrammeCounts`() = runTest {
        val twoChannels = """
            <tv>
              <channel id="one"><display-name>One</display-name></channel>
              <channel id="two"><display-name>Two</display-name></channel>
            </tv>
        """.trimIndent()
        val twoProgrammes = """
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="one"><title>One</title></programme>
              <programme start="20250101130000 +0000" stop="20250101140000 +0000" channel="one"><title>Two</title></programme>
            </tv>
        """.trimIndent()

        val channelFailure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = twoChannels.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxChannels = 1)
            )
        }.exceptionOrNull()
        val programmeFailure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = twoProgrammes.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxProgrammes = 1)
            )
        }.exceptionOrNull()

        assertThat(channelFailure).isInstanceOf(XmltvLimitExceeded::class.java)
        assertThat((channelFailure as XmltvLimitExceeded).kind).isEqualTo(XmltvLimitKind.CHANNELS)
        assertThat(programmeFailure).isInstanceOf(XmltvLimitExceeded::class.java)
        assertThat((programmeFailure as XmltvLimitExceeded).kind).isEqualTo(XmltvLimitKind.PROGRAMMES)
    }

    @Test
    fun `parseStreamingWithChannels_rejectsVeryLongPersistedText`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="one">
                <title>News</title><desc>${"x".repeat(33)}</desc>
              </programme>
            </tv>
        """.trimIndent()

        val failure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxFieldChars = 32)
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(XmltvLimitExceeded::class.java)
        assertThat((failure as XmltvLimitExceeded).kind).isEqualTo(XmltvLimitKind.FIELD_LENGTH)
    }

    @Test
    fun `parseStreamingWithChannels_rejectsExcessiveNesting`() = runTest {
        val xml = "<tv><programme><desc><b>nested</b></desc></programme></tv>"

        val failure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxXmlDepth = 3)
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(XmltvLimitExceeded::class.java)
        assertThat((failure as XmltvLimitExceeded).kind).isEqualTo(XmltvLimitKind.XML_DEPTH)
    }

    @Test
    fun `parseStreamingWithChannels_boundsCategoriesPerProgramme`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="one">
                <title>News</title><category>News</category><category>Current affairs</category>
              </programme>
            </tv>
        """.trimIndent()

        val failure = runCatching {
            parser.parseStreamingWithChannels(
                inputStream = xml.byteInputStream(),
                onChannel = {},
                onProgramme = {},
                limits = XmltvIngestionLimits(maxCategoriesPerProgramme = 1)
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(XmltvLimitExceeded::class.java)
        assertThat((failure as XmltvLimitExceeded).kind)
            .isEqualTo(XmltvLimitKind.CATEGORIES_PER_PROGRAMME)
    }

    @Test
    fun `maybeDecompressXmltv_plainUrl_returnsReadableStream`() {
        val original = "hello".byteInputStream()
        val result = parser.maybeDecompressXmltv("http://example.com/epg.xml", original)
      assertThat(String(result.readBytes(), Charsets.UTF_8)).isEqualTo("hello")
    }

    @Test
    fun `maybeDecompressXmltv_detectsGzipByMagicBytesWithoutSuffix`() {
      val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="myepg.ch1">
          <display-name>MyEPG Channel</display-name>
          </channel>
        </tv>
      """.trimIndent()

      val result = parser.maybeDecompressXmltv(
        "https://myepg.example/download?order=private&key=redacted",
        gzip(xml.toByteArray(Charsets.UTF_8)).inputStream()
      )

      assertThat(String(result.readBytes(), Charsets.UTF_8)).isEqualTo(xml)
    }

    @Test
    fun `maybeDecompressXmltv_detectsXzByMagicBytesWithoutSuffix`() {
        val xml = "<tv><channel id=\"example\"/></tv>"

        val result = parser.maybeDecompressXmltv(
            "https://example.com/epg",
            xz(xml.toByteArray(Charsets.UTF_8)).inputStream()
        )

        assertThat(String(result.readBytes(), Charsets.UTF_8)).isEqualTo(xml)
    }

    private fun gzip(bytes: ByteArray): ByteArray {
      val output = ByteArrayOutputStream()
      GZIPOutputStream(output).use { it.write(bytes) }
      return output.toByteArray()
    }

    private fun xz(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        XZOutputStream(output, LZMA2Options()).use { it.write(bytes) }
        return output.toByteArray()
    }

    // -- root end tag tracking (partial import detection) --

    private val rootFeed = """<tv><channel id="a"><display-name>A</display-name></channel>""" +
        """<programme start="20260101120000 +0000" stop="20260101130000 +0000" channel="a"><title>T</title></programme>"""

    @Test
    fun `parseStreaming reports rootClosed for a complete document`() = runTest {
        val result = parser.parseStreaming((rootFeed + "</tv>").byteInputStream()) {}
        assertThat(result.rootClosed).isTrue()
    }

    @Test
    fun `parseStreaming does not report rootClosed for a truncated document`() = runTest {
        val cut = rootFeed + """<programme start="20260101130000 +0000" stop="20260101140000 +0000" channel="a"><title>Cu"""
        val result = runCatching { parser.parseStreaming(cut.byteInputStream()) {} }.getOrNull()
        // Either the parser fails or it ends without having seen </tv>.
        if (result != null) assertThat(result.rootClosed).isFalse()
    }

    @Test
    fun `parseStreamingWithChannels reports rootClosed only when the root closes`() = runTest {
        val complete = parser.parseStreamingWithChannels((rootFeed + "</tv>").byteInputStream(), onChannel = {}, onProgramme = {})
        assertThat(complete.rootClosed).isTrue()
        val cut = rootFeed + """<programme start="20260101130000 +0000" channel="a"><ti"""
        val partial = runCatching {
            parser.parseStreamingWithChannels(cut.byteInputStream(), onChannel = {}, onProgramme = {})
        }.getOrNull()
        if (partial != null) assertThat(partial.rootClosed).isFalse()
    }

    @Test
    fun `parseStreaming applies the default zone with DST in winter and summer`() = runTest {
        val feed = """<tv>""" +
            """<programme start="20260115120000" stop="20260115130000" channel="w"><title>Winter</title></programme>""" +
            """<programme start="20260715120000" stop="20260715130000" channel="s"><title>Summer</title></programme></tv>"""
        val starts = mutableMapOf<String, Long>()
        parser.parseStreaming(feed.byteInputStream(), timezoneId = "Europe/Paris") { starts[it.channelId] = it.startTime }
        assertThat(starts["w"]).isEqualTo(java.time.Instant.parse("2026-01-15T11:00:00Z").toEpochMilli())
        assertThat(starts["s"]).isEqualTo(java.time.Instant.parse("2026-07-15T10:00:00Z").toEpochMilli())
    }

    @Test
    fun `nested rating and actor icons do not replace the programme image`() = runTest {
        val xml = """
            <tv>
              <programme start="20250101120000 +0000" stop="20250101130000 +0000" channel="a">
                <title>Film</title>
                <icon src="poster.png"/>
                <credits><actor>A<icon src="actor.png"/></actor></credits>
                <rating><value>12</value><icon src="rating.png"/></rating>
                <star-rating><value>4/5</value><icon src="stars.png"/></star-rating>
              </programme>
            </tv>
        """.trimIndent()

        val external = mutableListOf<XmltvProgramme>()
        parser.parseStreamingWithChannels(xml.byteInputStream(), onChannel = {}, onProgramme = { external += it })
        val native = mutableListOf<String?>()
        parser.parseStreaming(xml.byteInputStream()) { native += it.imageUrl }

        assertThat(external.single().imageUrl).isEqualTo("poster.png")
        assertThat(native).containsExactly("poster.png")
    }

    @Test
    fun `old and new codes of Hebrew and Indonesian are the same language`() {
        val original = java.util.Locale.getDefault()
        try {
            listOf("he" to "iw", "iw" to "he-IL", "id" to "in", "in" to "id").forEach { (device, feed) ->
                java.util.Locale.setDefault(java.util.Locale(device))
                assertThat(isPreferredXmltvLang(feed)).isTrue()
                assertThat(isPreferredXmltvLang("en")).isFalse()
            }
        } finally {
            java.util.Locale.setDefault(original)
        }
    }
}
