package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Edge cases of the 1.2.7 parser fixes: title fallbacks, URL escaping, unsupported schemes, clamps. */
class M3uParserEdgeCasesTest {

    private val parser = M3uParser()

    private fun parse(text: String) = parser.parse(text.byteInputStream())

    private fun names(text: String) = parse(text).entries.map { it.name }

    @Test
    fun `title falls back to the url file name without its extension`() {
        val entries = parse(
            """
                #EXTM3U
                #EXTINF:-1,
                http://h.example.com/live/a.b.c.mp4
                #EXTINF:-1,
                http://h.example.com/live/BBC/
                #EXTINF:-1,
                http://h.example.com/live/stream
                #EXTINF:-1,
                http://h.example.com/.hidden
            """.trimIndent()
        ).entries

        assertThat(entries.map { it.name }).containsExactly("a.b.c", "BBC", "stream", ".hidden").inOrder()
    }

    @Test
    fun `title fallback decodes percent escapes from the url`() {
        val entries = parse(
            """
                #EXTM3U
                #EXTINF:-1,
                http://h.example.com/vod/My Movie.mkv
                #EXTINF:-1,
                http://h.example.com/vod/Other%20Movie.mkv
            """.trimIndent()
        ).entries

        assertThat(entries.map { it.name }).containsExactly("My Movie", "Other Movie").inOrder()
    }

    @Test
    fun `bare duration without title or comma keeps the entry named after the url`() {
        assertThat(names("#EXTM3U\n#EXTINF:-1\nhttp://h.example.com/live/Foo.ts"))
            .containsExactly("Foo")
    }

    @Test
    fun `blank tvg name falls back to tvg id for the title`() {
        assertThat(names("#EXTM3U\n#EXTINF:-1 tvg-id=\"bbc1\" tvg-name=\" \",\nhttp://h.example.com/x.ts"))
            .containsExactly("bbc1")
    }

    @Test
    fun `explicit title wins over tvg name and tvg id`() {
        assertThat(names("#EXTM3U\n#EXTINF:-1 tvg-id=\"bbc1\" tvg-name=\"BBC One\",Shown Title\nhttp://h.example.com/x.ts"))
            .containsExactly("Shown Title")
    }

    @Test
    fun `url without a usable name or path is reported as invalid`() = runBlocking<Unit> {
        var entries = 0
        var invalid = 0
        parser.parseStreaming(
            inputStream = "#EXTM3U\n#EXTINF:-1,\nhttp://h.example.com".byteInputStream(),
            onEntry = { entries++ },
            onInvalidEntry = { invalid++ }
        )
        assertThat(entries).isEqualTo(0)
        assertThat(invalid).isEqualTo(1)
    }

    @Test
    fun `unsupported scheme counts as invalid when no separate callback is given`() = runBlocking<Unit> {
        var invalid = 0
        parser.parseStreaming(
            inputStream = "#EXTM3U\n#EXTINF:-1,Ace\nacestream://0123456789abcdef".byteInputStream(),
            onEntry = { error("must not be imported") },
            onInvalidEntry = { invalid++ }
        )
        assertThat(invalid).isEqualTo(1)
    }

    @Test
    fun `unsupported schemes are matched case-insensitively and ftp is unsupported`() = runBlocking<Unit> {
        var invalid = 0
        var unsupported = 0
        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Upper
                ACESTREAM://abcdef0123456789
                #EXTINF:-1,Ftp
                ftp://files.example.com/movie.mkv
            """.trimIndent().byteInputStream(),
            onEntry = { error("must not be imported") },
            onInvalidEntry = { invalid++ },
            onUnsupportedUrl = { unsupported++ }
        )
        assertThat(unsupported).isEqualTo(2)
        assertThat(invalid).isEqualTo(0)
    }

    @Test
    fun `multicast udp and rtp channels are imported`() = runBlocking<Unit> {
        val urls = mutableListOf<String>()
        var unsupported = 0
        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Udp
                udp://@239.0.0.1:1234
                #EXTINF:-1,Rtp
                rtp://@232.1.1.1:5000
            """.trimIndent().byteInputStream(),
            onEntry = { urls += it.url },
            onInvalidEntry = { },
            onUnsupportedUrl = { unsupported++ }
        )
        assertThat(urls).containsExactly("udp://@239.0.0.1:1234", "rtp://@232.1.1.1:5000").inOrder()
        assertThat(unsupported).isEqualTo(0)
    }

    @Test
    fun `overlong urls are invalid rather than unsupported`() = runBlocking<Unit> {
        var invalid = 0
        var unsupported = 0
        val filler = "a".repeat(9_000)
        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Long http
                http://h.example.com/$filler
                #EXTINF:-1,Long ace
                acestream://$filler
            """.trimIndent().byteInputStream(),
            onEntry = { error("must not be imported") },
            onInvalidEntry = { invalid++ },
            onUnsupportedUrl = { unsupported++ }
        )
        assertThat(invalid).isEqualTo(2)
        assertThat(unsupported).isEqualTo(0)
    }

    @Test
    fun `urls with encoded line breaks are invalid even though the scheme is allowed`() = runBlocking<Unit> {
        var invalid = 0
        var unsupported = 0
        parser.parseStreaming(
            inputStream = "#EXTM3U\n#EXTINF:-1,Evil\nhttp://h.example.com/a%0Ab.ts".byteInputStream(),
            onEntry = { error("must not be imported") },
            onInvalidEntry = { invalid++ },
            onUnsupportedUrl = { unsupported++ }
        )
        assertThat(invalid).isEqualTo(1)
        assertThat(unsupported).isEqualTo(0)
    }

    @Test
    fun `braces carets and spaces in a url are escaped and valid escapes are kept`() {
        val entry = parse(
            """
                #EXTM3U
                #EXTINF:-1,Movie
                http://h.example.com/vod/A{b}^c d%20e.mkv?x=1
            """.trimIndent()
        ).entries.single()

        assertThat(entry.url).isEqualTo("http://h.example.com/vod/A%7Bb%7D%5Ec%20d%20e.mkv?x=1")
    }

    @Test
    fun `a valid url is imported byte for byte`() {
        val url = "http://h.example.com/live/a.m3u8?token=a%2Bb&x=1"
        assertThat(parse("#EXTM3U\n#EXTINF:-1,A\n$url").entries.single().url).isEqualTo(url)
    }

    @Test
    fun `two broken extinf lines are each counted once`() = runBlocking<Unit> {
        var invalid = 0
        val entries = mutableListOf<M3uParser.M3uEntry>()
        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF
                http://h.example.com/one.ts
                #EXTINF
                http://h.example.com/two.ts
                #EXTINF:-1,Good
                http://h.example.com/good.ts
            """.trimIndent().byteInputStream(),
            onEntry = entries::add,
            onInvalidEntry = { invalid++ }
        )
        assertThat(entries.map { it.name }).containsExactly("Good")
        assertThat(invalid).isEqualTo(2)
    }

    @Test
    fun `name and group title are capped`() {
        val longName = "N".repeat(600)
        val longGroup = "g".repeat(250)
        val entry = parse(
            "#EXTM3U\n#EXTINF:-1 group-title=\"$longGroup\",$longName\nhttp://h.example.com/a.ts"
        ).entries.single()
        assertThat(entry.name).hasLength(500)
        assertThat(entry.groupTitle).hasLength(200)
    }

    @Test
    fun `missing group title is uncategorized`() {
        assertThat(parse("#EXTM3U\n#EXTINF:-1,A\nhttp://h.example.com/a.ts").entries.single().groupTitle)
            .isEqualTo("Uncategorized")
    }

    @Test
    fun `channel numbers outside 1 to 99999 are dropped`() {
        val entries = parse(
            """
                #EXTM3U
                #EXTINF:-1 tvg-chno="0",Zero
                http://h.example.com/0.ts
                #EXTINF:-1 tvg-chno="-5",Negative
                http://h.example.com/1.ts
                #EXTINF:-1 tvg-chno="100000",Huge
                http://h.example.com/2.ts
                #EXTINF:-1 tvg-chno="99999",Max
                http://h.example.com/3.ts
                #EXTINF:-1 tvg-chno="12",Normal
                http://h.example.com/4.ts
                #EXTINF:-1 tvg-chno="abc",Text
                http://h.example.com/5.ts
            """.trimIndent()
        ).entries

        assertThat(entries.map { it.tvgChno }).containsExactly(null, null, null, 99999, 12, null).inOrder()
    }

    @Test
    fun `catch-up days outside 1 to 365 fall back to a valid timeshift or null`() {
        val entries = parse(
            """
                #EXTM3U
                #EXTINF:-1 catchup-days="0",Zero days
                http://h.example.com/0.ts
                #EXTINF:-1 catchup-days="366",Too many
                http://h.example.com/1.ts
                #EXTINF:-1 catchup-days="366" timeshift="7",Too many with timeshift
                http://h.example.com/2.ts
                #EXTINF:-1 catchup-days="-1",Negative
                http://h.example.com/3.ts
                #EXTINF:-1 timeshift="400",Huge timeshift
                http://h.example.com/4.ts
                #EXTINF:-1 catchup-days="365",Boundary
                http://h.example.com/5.ts
            """.trimIndent()
        ).entries

        assertThat(entries.map { it.catchUpDays }).containsExactly(null, null, 7, null, null, 365).inOrder()
    }

    @Test
    fun `catch-up type is lowercased and trimmed`() {
        val entry = parse(
            "#EXTM3U\n#EXTINF:-1 catchup=\"Append\" catchup-source=\"http://c.example.com/{utc}\",A\nhttp://h.example.com/a.ts"
        ).entries.single()

        assertThat(entry.catchUp).isEqualTo("Append")
        assertThat(entry.catchUpType).isEqualTo("append")
    }

    @Test
    fun `catch-up correction is clamped to the supported hour range`() {
        val result = parse(
            """
                #EXTM3U catchup-correction="-20"
                #EXTINF:-1,Uses header
                http://h.example.com/0.ts
                #EXTINF:-1 catchup-correction="20",Too late
                http://h.example.com/1.ts
                #EXTINF:-1 catchup-correction="-13",Too early
                http://h.example.com/2.ts
                #EXTINF:-1 catchup-correction="abc",Not a number
                http://h.example.com/3.ts
                #EXTINF:-1 catchup-correction="NaN",Not finite
                http://h.example.com/4.ts
            """.trimIndent()
        )

        assertThat(result.header.catchUpCorrectionSeconds).isEqualTo(-43_200)
        assertThat(result.entries.map { it.catchUpCorrectionSeconds })
            .containsExactly(-43_200, 50_400, -43_200, -43_200, -43_200).inOrder()
    }

    @Test
    fun `cr only lf crlf and mixed terminators all pair extinf with urls`() {
        val lf = "#EXTM3U\n#EXTINF:-1,A\nhttp://h.example.com/a.ts\n#EXTINF:-1,B\nhttp://h.example.com/b.ts\n"
        val variants = listOf(
            lf,
            lf.replace("\n", "\r"),
            lf.replace("\n", "\r\n"),
            "#EXTM3U\r#EXTINF:-1,A\r\nhttp://h.example.com/a.ts\n#EXTINF:-1,B\rhttp://h.example.com/b.ts\r\n"
        )
        variants.forEach { text ->
            val result = parse(text)
            assertThat(result.entries.map { it.name }).containsExactly("A", "B").inOrder()
            assertThat(result.entries.map { it.url })
                .containsExactly("http://h.example.com/a.ts", "http://h.example.com/b.ts").inOrder()
        }
    }

    @Test
    fun `cr only playlist with a declared charset parses the same`() {
        val text = "#EXTM3U\r#EXTINF:-1,A\rhttp://h.example.com/a.ts\r"
        val result = parser.parse(text.byteInputStream(), Charsets.UTF_8)
        assertThat(result.entries.single().name).isEqualTo("A")
    }

    @Test
    fun `backslashes in quoted attribute values are kept literally`() {
        val entry = parse("#EXTINF:-1 group-title=\"Movies\\Action\",X\nhttp://h.example.com/a.ts\n").entries.single()
        assertThat(entry.groupTitle).isEqualTo("Movies\\Action")
    }

    @Test
    fun `value ending in a backslash does not swallow the next attribute`() {
        val entry = parse(
            "#EXTINF:-1 tvg-name=\"C:\\path\\\" group-title=\"X\",Name\nhttp://h.example.com/a.ts\n"
        ).entries.single()
        assertThat(entry.tvgName).isEqualTo("C:\\path\\")
        assertThat(entry.groupTitle).isEqualTo("X")
        assertThat(entry.name).isEqualTo("Name")
    }

    @Test
    fun `escaped quotes inside a value are unescaped`() {
        val entry = parse(
            "#EXTINF:-1 tvg-name=\"say \\\"hi\\\" now\" group-title=\"G\",Name\nhttp://h.example.com/a.ts\n"
        ).entries.single()
        assertThat(entry.tvgName).isEqualTo("say \"hi\" now")
        assertThat(entry.groupTitle).isEqualTo("G")
    }

    @Test
    fun `windows line endings are handled`() {
        val result = parse("#EXTM3U\r\n#EXTINF:-1 group-title=\"News\",CRLF Channel\r\nhttp://h.example.com/a.ts\r\n")
        val entry = result.entries.single()
        assertThat(entry.name).isEqualTo("CRLF Channel")
        assertThat(entry.url).isEqualTo("http://h.example.com/a.ts")
        assertThat(entry.groupTitle).isEqualTo("News")
    }

    @Test
    fun `identity input of an attribute-first extinf keeps the legacy reading while the entry reads all attributes`() {
        val entry = parse(
            "#EXTM3U\n" +
                "#EXTINF:tvg-id=\"x\" tvg-name=\"Y\",Name\n" +
                "http://h.example.com/live/a.ts\n"
        ).entries.single()

        // 1.2.8 dropped the first token, so stored identities came from tvg-name.
        assertThat(entry.identityExternalId).isEqualTo("Y")
        assertThat(entry.tvgId).isEqualTo("x")
        assertThat(entry.tvgName).isEqualTo("Y")
    }

    @Test
    fun `identity input of an attribute-first extinf with only a tvg-id stays null like legacy`() {
        val entry = parse(
            "#EXTM3U\n#EXTINF:tvg-id=\"x\",Name\nhttp://h.example.com/live/a.ts\n"
        ).entries.single()

        assertThat(entry.identityExternalId).isNull()
        assertThat(entry.tvgId).isEqualTo("x")
    }

    @Test
    fun `identity input drops a backslash like legacy while the displayed attribute keeps it`() {
        val entry = parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\\b\" group-title=\"G\",Name\nhttp://h.example.com/live/a.ts\n"
        ).entries.single()

        assertThat(entry.identityExternalId).isEqualTo("ab")
        assertThat(entry.tvgId).isEqualTo("a\\b")
    }

    @Test
    fun `identity input is unchanged for a normal duration-first extinf`() {
        val entry = parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"x\" tvg-name=\"Y\",Name\nhttp://h.example.com/live/a.ts\n"
        ).entries.single()

        assertThat(entry.identityExternalId).isEqualTo("x")
    }
}
