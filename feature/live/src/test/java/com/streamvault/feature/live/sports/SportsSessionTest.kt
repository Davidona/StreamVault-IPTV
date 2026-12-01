package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.feature.live.R
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test

class SportsSessionTest {

    @Test
    fun `parsed sessions are typed and their identity codes match the legacy English labels`() {
        // The identity used in event ids before sessions were typed was normalize("<English label>").
        val legacy = mapOf(
            SportsSession.Parsed(SportsSessionKind.ROUND, 3) to "Round 3",
            SportsSession.Parsed(SportsSessionKind.MAIN_CARD) to "Main Card",
            SportsSession.Parsed(SportsSessionKind.PRACTICE, 2) to "Practice 2",
            SportsSession.Parsed(SportsSessionKind.PRACTICE) to "Practice",
            SportsSession.Parsed(SportsSessionKind.ROUND_OF, 16) to "Round of 16",
            SportsSession.Parsed(SportsSessionKind.ETAPA, 6) to "Etapa 6",
            SportsSession.Parsed(SportsSessionKind.QUARTERFINAL_NUMBERED, 4) to "Quarterfinal 4",
            SportsSession.Parsed(SportsSessionKind.SPRINT_QUALIFYING) to "Sprint Qualifying",
        )
        legacy.forEach { (session, label) ->
            assertWithMessage(label).that(session.identityCode).isEqualTo(SportsTextNormalizer.normalize(label))
        }
    }

    @Test
    fun `the parser returns typed sessions`() {
        assertThat(SportsEventParser.extractSession("UFC 300: Main Card", SportType.MMA))
            .isEqualTo(SportsSession.Parsed(SportsSessionKind.MAIN_CARD))
        assertThat(SportsEventParser.extractSession("The Masters Round 3", SportType.GOLF))
            .isEqualTo(SportsSession.Parsed(SportsSessionKind.ROUND, 3))
        assertThat(SportsEventParser.extractSession("Formula 1 FP2", SportType.MOTORSPORT))
            .isEqualTo(SportsSession.Parsed(SportsSessionKind.PRACTICE, 2))
        assertThat(SportsEventParser.extractSession("Wimbledon Round of 16", SportType.TENNIS))
            .isEqualTo(SportsSession.Parsed(SportsSessionKind.ROUND_OF, 16))
        assertThat(SportsEventParser.extractSession("Evening News", SportType.OTHER)).isNull()
    }

    @Test
    fun `event identity uses the stable code, not a display label`() {
        val classification = SportsClassification(
            isSports = true, isCompetitiveEvent = true, sport = SportType.GOLF, displayTitle = "The Masters",
            competitors = emptyList(), league = null, categoryLabel = null, confidence = 0.9f, reasons = emptySet(),
            session = SportsSession.Parsed(SportsSessionKind.ROUND, 3),
        )
        assertThat(SportsEventParser.eventIdentity(classification, "1:2")).endsWith("|session:round 3")
    }

    @Test
    fun `provider text keeps its wording and matches the parsed session with the same identity`() {
        val provider = SportsSession.fromProvider("  Round 3 ")!!
        assertThat(provider).isEqualTo(SportsSession.ProviderText("Round 3"))
        assertThat(provider.isCompatibleWith(SportsSession.Parsed(SportsSessionKind.ROUND, 3))).isTrue()
        assertThat(provider.isCompatibleWith(SportsSession.Parsed(SportsSessionKind.ROUND, 4))).isFalse()
        assertThat(null.isCompatibleWith(provider)).isTrue()
        assertThat(SportsSession.fromProvider("  ")).isNull()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `numbered kinds need a number`() {
        SportsSession.Parsed(SportsSessionKind.ROUND)
    }

    @Test
    fun `every kind has a label whose placeholder matches whether it is numbered`() {
        val defaults = readStrings(resourcesRoot().resolve("values/strings.xml"))
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        SportsSessionKind.entries.forEach { kind ->
            val samples = when (kind.numbered) {
                true -> listOf(SportsSession.Parsed(kind, 2))
                false -> listOf(SportsSession.Parsed(kind))
                null -> listOf(SportsSession.Parsed(kind), SportsSession.Parsed(kind, 2))
            }
            samples.forEach { session ->
                val name = names.getValue(session.labelResource())
                val text = defaults.getValue(name)
                assertWithMessage("$kind ${session.number} -> $name")
                    .that(text.contains("%1\$d")).isEqualTo(session.number != null)
            }
        }
    }

    @Test
    fun `session labels are translated with the same placeholders in every advertised locale`() {
        val root = resourcesRoot()
        val defaults = readStrings(root.resolve("values/strings.xml")).filterKeys { it.startsWith("live_sports_session_") }
        assertThat(defaults).hasSize(20)
        advertisedLocales().filter { it != "en" }.forEach { locale ->
            val dir = if (locale == "zh-TW") "values-zh-rTW" else "values-$locale"
            val translated = readStrings(root.resolve("$dir/strings.xml"))
            defaults.forEach { (name, english) ->
                val value = translated[name]
                assertWithMessage("$name in $locale").that(value).isNotNull()
                assertWithMessage("$name in $locale").that(value!!.isNotBlank()).isTrue()
                assertWithMessage("$name placeholders in $locale")
                    .that(value.contains("%1\$d")).isEqualTo(english.contains("%1\$d"))
            }
        }
    }

    private fun repositoryRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "app/src/main/res/xml/locales_config.xml").isFile) return current
            current = current.parentFile
        }
        error("repository root not found")
    }

    private fun resourcesRoot(): File = repositoryRoot().resolve("feature/live/src/main/res")

    private fun documentBuilder() = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder()

    private fun readStrings(file: File): Map<String, String> {
        val nodes = documentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val node = nodes.item(i)
            node.attributes.getNamedItem("name").nodeValue to node.textContent
        }
    }

    private fun advertisedLocales(): List<String> {
        val nodes = documentBuilder().parse(repositoryRoot().resolve("app/src/main/res/xml/locales_config.xml"))
            .getElementsByTagName("locale")
        return (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("android:name").nodeValue }
    }
}
