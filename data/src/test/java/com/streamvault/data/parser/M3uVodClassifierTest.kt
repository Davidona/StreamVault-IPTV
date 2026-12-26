package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3uVodClassifierTest {

    private val classifier = M3uVodClassifier()

    @Test
    fun `file extensions ignore query fragment case and percent encoding`() {
        val urls = listOf(
            "https://cdn.example.com/film.MP4?token=abc",
            "https://cdn.example.com/show.mkv#preview",
            "https://cdn.example.com/archive.avi?token=abc#preview",
            "https://cdn.example.com/encoded%2Emp4?token=abc"
        )

        urls.forEach { url ->
            val result = classifier.classify(entry(url = url))
            assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
            assertThat(result.evidence).isEqualTo(M3uVodEvidence.FILE_EXTENSION)
            assertThat(result.confidence).isEqualTo(1.0f)
        }
    }

    @Test
    fun `extensionless and encoded movie paths classify as vod`() {
        val urls = listOf(
            "https://provider.example.com/movie/user/pass/12345",
            "https://provider.example.com/%6Dovie/user/pass/67890",
            "https://provider.example.com/vod/13579?token=abc"
        )

        urls.forEach { url ->
            val result = classifier.classify(entry(url = url))
            assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
            assertThat(result.evidence).isEqualTo(M3uVodEvidence.PATH_SEGMENT)
        }
    }

    @Test
    fun `localized group keywords classify extensionless entries as vod`() {
        listOf("Películas", "Filmes", "Фильмы", "电影", "映画", "أفلام", "סרטים").forEach { group ->
            val result = classifier.classify(
                entry(url = "https://provider.example.com/item/123", group = group)
            )
            assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
            assertThat(result.evidence).isEqualTo(M3uVodEvidence.GROUP_KEYWORD)
        }
    }

    @Test
    fun `name keyword classifies an otherwise ambiguous extensionless entry`() {
        val result = classifier.classify(
            entry(
                url = "https://provider.example.com/item/123",
                group = "General",
                name = "Classic Cinema"
            )
        )

        assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
        assertThat(result.evidence).isEqualTo(M3uVodEvidence.NAME_KEYWORD)
        assertThat(result.confidence).isEqualTo(0.55f)
    }

    @Test
    fun `strong live evidence beats a misleading movie label`() {
        val hls = classifier.classify(
            entry(url = "https://live.example.com/news.m3u8", group = "Movies Live")
        )
        val transportStream = classifier.classify(
            entry(url = "https://live.example.com/movie-news.ts", group = "Film Channel")
        )

        assertThat(hls.kind).isEqualTo(M3uMediaKind.LIVE)
        assertThat(hls.evidence).isEqualTo(M3uVodEvidence.LIVE_STREAM_EXTENSION)
        assertThat(transportStream.kind).isEqualTo(M3uMediaKind.LIVE)
        assertThat(transportStream.evidence).isEqualTo(M3uVodEvidence.LIVE_STREAM_EXTENSION)
    }

    @Test
    fun `live text hint beats weak group and name heuristics`() {
        val result = classifier.classify(
            entry(
                url = "https://provider.example.com/item/123",
                group = "Live Movies",
                name = "Film Channel"
            )
        )

        assertThat(result.kind).isEqualTo(M3uMediaKind.LIVE)
        assertThat(result.evidence).isEqualTo(M3uVodEvidence.LIVE_TEXT_HINT)
    }

    @Test
    fun `rules are configurable and report the matching evidence`() {
        val customClassifier = M3uVodClassifier(
            M3uVodRules(vodKeywords = setOf("ciné club"))
        )

        val result = customClassifier.classify(
            entry(url = "https://provider.example.com/item/123", group = "Ciné Club Français")
        )

        assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
        assertThat(result.evidence).isEqualTo(M3uVodEvidence.GROUP_KEYWORD)
        assertThat(result.confidence).isEqualTo(0.7f)
    }

    @Test
    fun `explicit override wins and repeated classification is stable`() {
        val movieEntry = entry(url = "https://cdn.example.com/film.mp4", group = "Movies")

        val overridden = classifier.classify(movieEntry, override = M3uMediaKind.LIVE)
        val first = classifier.classify(movieEntry)
        val second = classifier.classify(movieEntry)

        assertThat(overridden.kind).isEqualTo(M3uMediaKind.LIVE)
        assertThat(overridden.evidence).isEqualTo(M3uVodEvidence.EXPLICIT_OVERRIDE)
        assertThat(first).isEqualTo(second)
    }

    @Test
    fun `cached normalized keywords keep matching semantics for default and custom rules`() {
        val punctuated = M3uVodClassifier(
            M3uVodRules(vodKeywords = setOf("Pay-Per_View!", "  "), liveKeywords = setOf("24/7"))
        )
        val vod = punctuated.classify(entry(url = "https://h.example/x/1", group = "PAY per view"))
        assertThat(vod.evidence).isEqualTo(M3uVodEvidence.GROUP_KEYWORD)
        val live = punctuated.classify(entry(url = "https://h.example/x/1", name = "News 24 7"))
        assertThat(live.evidence).isEqualTo(M3uVodEvidence.LIVE_TEXT_HINT)
        assertThat(punctuated.classify(entry(url = "https://h.example/x/1", group = "pay")).evidence)
            .isEqualTo(M3uVodEvidence.DEFAULT_LIVE)

        listOf("Live TV" to M3uVodEvidence.LIVE_TEXT_HINT, "电影频道" to M3uVodEvidence.GROUP_KEYWORD,
            "Películas HD" to M3uVodEvidence.GROUP_KEYWORD, "Sports" to M3uVodEvidence.DEFAULT_LIVE
        ).forEach { (group, evidence) ->
            repeat(2) {
                assertThat(classifier.classify(entry(url = "https://h.example/x/1", group = group)).evidence)
                    .isEqualTo(evidence)
            }
        }
    }

    @Test
    fun `xtream series episode urls are flagged and not plain movies`() {
        listOf(
            "http://h.example.com:8080/series/user/pass/123.mkv",
            "http://h.example.com/xtream/series/user/pass/45678.mp4?x=1"
        ).forEach { url ->
            val result = classifier.classify(entry(url = url, name = "Show S01E01"))
            assertThat(result.isXtreamSeriesEpisode).isTrue()
        }
        assertThat(classifier.classify(entry(url = "http://h.example.com/movie/user/pass/123.mkv")).isXtreamSeriesEpisode)
            .isFalse()
        assertThat(classifier.classify(entry(url = "http://h.example.com/series/trailer.mkv")).isXtreamSeriesEpisode)
            .isFalse()
    }

    @Test
    fun `series folder on a plain file server is not an xtream episode when accounts are tracked`() {
        val accounts = M3uXtreamAccounts()
        val nas = entry(url = "http://nas/series/Friends/S01/01.mkv")
        accounts.observe(nas.url)

        val result = classifier.classify(nas, xtreamAccounts = accounts)

        assertThat(result.isXtreamSeriesEpisode).isFalse()
        assertThat(result.kind).isEqualTo(M3uMediaKind.VOD)
    }

    @Test
    fun `series url is an episode when its credentials match a live or movie entry or the source url`() {
        val accounts = M3uXtreamAccounts("http://h.example.com:8080/get.php?username=user&password=pass&type=m3u_plus")
        val episode = entry(url = "http://h.example.com:8080/series/user/pass/123.mkv")
        assertThat(classifier.classify(episode, xtreamAccounts = accounts).isXtreamSeriesEpisode).isTrue()

        val learned = M3uXtreamAccounts()
        learned.observe("http://x.example.com/live/bob/secret/9.ts")
        val other = entry(url = "http://x.example.com/series/bob/secret/55.mkv")
        assertThat(classifier.classify(other, xtreamAccounts = learned).isXtreamSeriesEpisode).isTrue()
        val stranger = entry(url = "http://x.example.com/series/Friends/S01/01.mkv")
        assertThat(classifier.classify(stranger, xtreamAccounts = learned).isXtreamSeriesEpisode).isFalse()
    }

    @Test
    fun `bare xtream live links teach the account but plain media files do not`() {
        val accounts = M3uXtreamAccounts()
        accounts.observe("http://h.example.com:8080/user/pass/101")
        accounts.observe("http://nas/Friends/S01/01.mkv")
        val episode = entry(url = "http://h.example.com:8080/series/user/pass/123.mkv")
        assertThat(classifier.classify(episode, xtreamAccounts = accounts).isXtreamSeriesEpisode).isTrue()
        val nasEpisode = entry(url = "http://nas/series/Friends/S01/02.mkv")
        assertThat(classifier.classify(nasEpisode, xtreamAccounts = accounts).isXtreamSeriesEpisode).isFalse()
    }

    @Test
    fun `bare xtream live link stays live whatever its group or name say`() {
        val accounts = M3uXtreamAccounts()
        val channel = entry(url = "http://h.example.com:8080/u/p/123", group = "DE | KINO", name = "Sky Cinema")
        accounts.observe(channel.url)

        val result = classifier.classify(channel, xtreamAccounts = accounts)

        assertThat(result.kind).isEqualTo(M3uMediaKind.LIVE)
        assertThat(result.evidence).isEqualTo(M3uVodEvidence.XTREAM_LIVE_PATH)
        val stranger = entry(url = "http://other.example.com/u/p/123", group = "DE | KINO")
        assertThat(classifier.classify(stranger, xtreamAccounts = accounts).kind).isEqualTo(M3uMediaKind.VOD)
    }

    @Test
    fun `explicit override beats the xtream series rule`() {
        val result = classifier.classify(
            entry(url = "http://h.example.com/series/u/p/1.mkv"),
            override = M3uMediaKind.VOD
        )
        assertThat(result.isXtreamSeriesEpisode).isFalse()
    }

    private fun entry(
        url: String,
        group: String = "General",
        name: String = "Item"
    ) = M3uParser.M3uEntry(
        name = name,
        groupTitle = group,
        tvgId = null,
        tvgName = null,
        tvgLogo = null,
        tvgChno = null,
        tvgLanguage = null,
        tvgCountry = null,
        catchUp = null,
        catchUpDays = null,
        catchUpSource = null,
        timeshift = null,
        url = url
    )
}
