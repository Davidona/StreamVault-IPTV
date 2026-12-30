package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3uSourceIdentityTest {

    @Test
    fun `tvg id is the stable identity across title and URL refresh changes`() {
        val first = entry(
            tvgId = "movie-42",
            name = "Movie 42",
            url = "https://cdn.example.com/movie/42?token=old"
        )
        val refreshed = entry(
            tvgId = "MOVIE-42",
            name = "Movie 42 (HD)",
            url = "https://cdn.example.com/movie/42?token=new"
        )

        assertThat(M3uSourceIdentity.fromEntry(7L, first))
            .isEqualTo(M3uSourceIdentity.fromEntry(7L, refreshed))
        assertThat(M3uSourceIdentity.stableLongId(7L, first))
            .isEqualTo(M3uSourceIdentity.stableLongId(7L, refreshed))
    }

    @Test
    fun `different providers do not share source identities`() {
        val item = entry(tvgId = "same-id", name = "Same title", url = "https://cdn.example.com/item")

        assertThat(M3uSourceIdentity.fromEntry(7L, item))
            .isNotEqualTo(M3uSourceIdentity.fromEntry(8L, item))
    }

    @Test
    fun `same tvg id with different URLs keeps multi-source entries distinct`() {
        val primary = entry(
            tvgId = "news-hd",
            name = "News HD",
            url = "https://primary.example.com/live/news.m3u8?token=first"
        )
        val backup = entry(
            tvgId = "news-hd",
            name = "News HD backup",
            url = "https://backup.example.com/live/news.m3u8?token=second"
        )

        assertThat(M3uSourceIdentity.fromEntry(7L, primary))
            .isNotEqualTo(M3uSourceIdentity.fromEntry(7L, backup))
        assertThat(M3uSourceIdentity.stableLongId(7L, primary))
            .isNotEqualTo(M3uSourceIdentity.stableLongId(7L, backup))
    }

    @Test
    fun `digit-leading acestream hashes remain part of source identity`() {
        val first = entry(
            tvgId = "ace-live",
            name = "Ace Live",
            url = "acestream://1234567890abcdef1234567890abcdef12345678"
        )
        val second = entry(
            tvgId = "ace-live",
            name = "Ace Live backup",
            url = "acestream://2234567890abcdef1234567890abcdef12345678"
        )

        assertThat(M3uSourceIdentity.fromEntry(7L, first))
            .isNotEqualTo(M3uSourceIdentity.fromEntry(7L, second))
        assertThat(M3uSourceIdentity.stableLongId(7L, first))
            .isNotEqualTo(M3uSourceIdentity.stableLongId(7L, second))
    }

    @Test
    fun `group copy ids are stable per category and differ from the entry id`() {
        val item = entry(tvgId = "bbc-one", name = "BBC One", url = "https://cdn.example.com/bbc1")
        val baseId = M3uSourceIdentity.stableLongId(7L, item)

        val copyInSports = M3uSourceIdentity.groupCopyStreamId(7L, baseId, 2L)

        assertThat(copyInSports).isEqualTo(M3uSourceIdentity.groupCopyStreamId(7L, baseId, 2L))
        assertThat(copyInSports).isGreaterThan(0L)
        assertThat(copyInSports).isNotEqualTo(baseId)
        assertThat(copyInSports).isNotEqualTo(M3uSourceIdentity.groupCopyStreamId(7L, baseId, 3L))
        assertThat(copyInSports).isNotEqualTo(M3uSourceIdentity.groupCopyStreamId(8L, baseId, 2L))
    }

    @Test
    fun `url key ignores case of scheme and host, default port, query order and volatile tokens`() {
        val key = M3uSourceIdentity.urlKey("HTTP://CDN.Example.com:80/Live/a.m3u8?b=2&Token=x&a=1&password=p#frag")
        assertThat(key).isEqualTo("http://cdn.example.com/Live/a.m3u8?a=1&b=2")
        assertThat(M3uSourceIdentity.urlKey("http://cdn.example.com/Live/a.m3u8?a=1&b=2&token=y")).isEqualTo(key)
        assertThat(M3uSourceIdentity.urlKey("http://cdn.example.com:8080/Live/a.m3u8?a=1&b=2")).isNotEqualTo(key)
        assertThat(M3uSourceIdentity.urlKey("https://cdn.example.com:443/x")).isEqualTo("https://cdn.example.com/x")
        assertThat(M3uSourceIdentity.urlKey("  ")).isNull()
    }

    @Test
    fun `url key strips every volatile parameter name case-insensitively`() {
        val names = listOf(
            "token", "auth", "password", "username", "user", "pass", "expires", "exp", "e", "st",
            "hash", "sig", "signature", "signed", "key", "ts", "wmsAuthSign", "hdnts", "policy",
            "Key-Pair-Id", "X-Amz-Signature", "x-amz-credential", "TOKEN", "WMSAUTHSIGN"
        )
        names.forEach { name ->
            assertThat(M3uSourceIdentity.urlKey("https://cdn.example.com/live/a.m3u8?id=7&$name=v"))
                .isEqualTo("https://cdn.example.com/live/a.m3u8?id=7")
        }
    }

    @Test
    fun `url key strips epoch and token shaped values and keeps ordinary ones`() {
        val base = "https://cdn.example.com/live/a.m3u8"
        listOf(
            "1767225600",
            "1767225600123",
            "0123456789abcdef0123456789abcdef",
            "Zm9vYmFyMTIzNDU2Nzg5MGFiY2RlZg==",
            "a1b2c3d4e5f6g7h8i9j0k1l2m3%2Bn4%2F%3D"
        ).forEach { value ->
            assertThat(M3uSourceIdentity.urlKey("$base?id=7&v=$value")).isEqualTo("$base?id=7")
        }
        listOf("12345", "0123456789", "worldnewsinternationalhd", "hd").forEach { value ->
            assertThat(M3uSourceIdentity.urlKey("$base?v=$value")).isEqualTo("$base?v=$value")
        }
    }

    @Test
    fun `query order does not change the url key or the identity`() {
        assertThat(M3uSourceIdentity.urlKey("http://h.example.com/p?b=2&a=1&c=3"))
            .isEqualTo(M3uSourceIdentity.urlKey("http://h.example.com/p?c=3&a=1&b=2"))
        assertThat(M3uSourceIdentity.stableLongId(7L, entry(null, "A", "http://h.example.com/p?b=2&a=1")))
            .isEqualTo(M3uSourceIdentity.stableLongId(7L, entry(null, "A", "http://h.example.com/p?a=1&b=2")))
    }

    @Test
    fun `entries without tvg id keep their id across a rename and rotating tokens`() {
        val first = entry(null, "CNN", "http://cdn.example.com/live/cnn.ts?token=aaa&expires=1767225600")
        val renamed = entry(null, "CNN HD", "http://CDN.example.com:80/live/cnn.ts?expires=1767229200&token=bbb")

        assertThat(M3uSourceIdentity.fromEntry(7L, first)).isEqualTo(M3uSourceIdentity.fromEntry(7L, renamed))
        assertThat(M3uSourceIdentity.stableLongId(7L, first)).isEqualTo(M3uSourceIdentity.stableLongId(7L, renamed))
        // v1 included the title and the raw query.
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, null, first.url, first.name))
            .isNotEqualTo(M3uSourceIdentity.legacyStableLongId(7L, null, renamed.url, renamed.name))
    }

    @Test
    fun `different paths keep different ids`() {
        assertThat(M3uSourceIdentity.stableLongId(7L, entry(null, "A", "http://h.example.com/live/1.ts")))
            .isNotEqualTo(M3uSourceIdentity.stableLongId(7L, entry(null, "A", "http://h.example.com/live/2.ts")))
        assertThat(M3uSourceIdentity.urlKey("http://h.example.com/Live/1.ts"))
            .isNotEqualTo(M3uSourceIdentity.urlKey("http://h.example.com/live/1.ts"))
    }

    @Test
    fun `acestream url keys keep the content hash`() {
        assertThat(M3uSourceIdentity.urlKey("acestream://1234567890ABCDEF1234567890abcdef12345678"))
            .isEqualTo("acestream://1234567890abcdef1234567890abcdef12345678")
        val first = entry(null, "Ace", "acestream://1234567890abcdef1234567890abcdef12345678")
        val second = entry(null, "Ace", "acestream://2234567890abcdef1234567890abcdef12345678")
        assertThat(M3uSourceIdentity.stableLongId(7L, first)).isNotEqualTo(M3uSourceIdentity.stableLongId(7L, second))
    }

    @Test
    fun `tvg id entries without volatile parameters keep their v1 id`() {
        listOf(
            "https://cdn.example.com/live/bbc.m3u8",
            "https://cdn.example.com/live/bbc.m3u8?quality=hd",
            "https://cdn.example.com:8443/live/bbc.m3u8?a=1&b=2&token=t",
            "acestream://1234567890abcdef1234567890abcdef12345678"
        ).forEach { url ->
            val item = entry("bbc.uk", "BBC One", url)
            assertThat(M3uSourceIdentity.stableLongId(7L, item))
                .isEqualTo(M3uSourceIdentity.legacyStableLongId(7L, "bbc.uk", url, "BBC One"))
            assertThat(M3uSourceIdentity.fromEntry(7L, item))
                .isEqualTo(M3uSourceIdentity.legacySourceKey(7L, "bbc.uk", url, "BBC One"))
        }
    }

    @Test
    fun `movie identity is url only so the importer and fromMovie agree`() {
        val item = entry("film-42", "Film 42", "http://cdn.example.com/vod/42.mp4?token=x")
        val movie = com.streamvault.data.local.entity.MovieEntity(
            streamId = M3uSourceIdentity.movieStableLongId(7L, item),
            name = "Film 42 (2024)",
            streamUrl = "http://cdn.example.com/vod/42.mp4?token=y",
            providerId = 7L
        )

        assertThat(M3uSourceIdentity.fromMovie(movie)).isEqualTo(M3uSourceIdentity.movieSourceKey(7L, item))
        assertThat(M3uSourceIdentity.stableLongIdOf(7L, null, movie.streamUrl)).isEqualTo(movie.streamId)
        assertThat(M3uSourceIdentity.movieStableLongId(7L, item))
            .isEqualTo(M3uSourceIdentity.stableLongId(7L, entry(null, "Other", item.url)))
    }

    @Test
    fun `collision resolver keeps distinct urls that shape stripping would merge`() {
        val a = entry(null, "Ace A", "http://127.0.0.1:6878/ace/getstream?id=0123456789abcdef0123456789abcdef01234567")
        val b = entry(null, "Ace B", "http://127.0.0.1:6878/ace/getstream?id=89abcdef0123456789abcdef0123456789abcdef")
        assertThat(M3uSourceIdentity.stableLongId(7L, a)).isEqualTo(M3uSourceIdentity.stableLongId(7L, b))

        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        val first = resolver.claim(a, asMovie = false)
        val second = resolver.claim(b, asMovie = false)

        // First occurrence keeps the existing (v2) identity; only the colliding one changes.
        assertThat(first.sourceStableId).isEqualTo(M3uSourceIdentity.stableLongId(7L, a))
        assertThat(first.sourceKey).isEqualTo(M3uSourceIdentity.fromEntry(7L, a))
        assertThat(second.sourceStableId).isNotEqualTo(first.sourceStableId)
        assertThat(second.sourceKey).isNotEqualTo(first.sourceKey)

        // The movie id space is checked independently when the entries are imported as movies.
        val movieResolver = M3uSourceIdentity.CollisionResolver(7L)
        val firstMovie = movieResolver.claim(a, asMovie = true)
        val secondMovie = movieResolver.claim(b, asMovie = true)
        assertThat(firstMovie.movieStableId).isEqualTo(M3uSourceIdentity.movieStableLongId(7L, a))
        assertThat(secondMovie.movieStableId).isNotEqualTo(firstMovie.movieStableId)
    }

    @Test
    fun `collision resolver keeps streams apart that differ only in a stream selector parameter`() {
        val first = entry(null, "One", "http://panel.example.com/play.php?key=101&token=aaa")
        val second = entry(null, "Two", "http://panel.example.com/play.php?key=102&token=bbb")
        val secondAgain = entry(null, "Two", "http://panel.example.com/play.php?key=102&token=ccc")
        val resolver = M3uSourceIdentity.CollisionResolver(7L)

        for (asMovie in listOf(false, true)) {
            val ids = listOf(first, second, secondAgain).map { resolver.claim(it, asMovie) }
                .map { if (asMovie) it.movieStableId else it.sourceStableId }

            // The first entry keeps the id it had before; a rotated login token stays the same stream.
            assertThat(ids[0]).isEqualTo(
                if (asMovie) M3uSourceIdentity.movieStableLongId(7L, first) else M3uSourceIdentity.stableLongId(7L, first)
            )
            assertThat(ids[1]).isNotEqualTo(ids[0])
            assertThat(ids[2]).isEqualTo(ids[1])
        }
    }

    @Test
    fun `collision resolver ignores a differing timestamp`() {
        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        val a = resolver.claim(entry("n1", "News", "http://h.example.com/n.ts?ts=1700000000"), asMovie = false)
        val b = resolver.claim(entry("n1", "News", "http://h.example.com/n.ts?ts=1700000099"), asMovie = false)

        assertThat(b.sourceStableId).isEqualTo(a.sourceStableId)
    }

    @Test
    fun `collision resolver does not change non-colliding or truly duplicate entries`() {
        val rotatedA = entry("n1", "News", "https://cdn.example.com/n1.m3u8?token=aaa&exp=1")
        val rotatedB = entry("n1", "News", "https://cdn.example.com/n1.m3u8?token=bbb&exp=2")
        val other = entry(null, "Other", "https://cdn.example.com/other.m3u8?sid=0123456789abcdef0123456789abcdef")

        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        val ids = listOf(rotatedA, rotatedB, other).map { resolver.claim(it, asMovie = false) }

        assertThat(ids[0].sourceStableId).isEqualTo(M3uSourceIdentity.stableLongId(7L, rotatedA))
        assertThat(ids[1].sourceStableId).isEqualTo(ids[0].sourceStableId)
        assertThat(ids[2].sourceKey).isEqualTo(M3uSourceIdentity.fromEntry(7L, other))
        assertThat(ids[2].movieStableId).isEqualTo(M3uSourceIdentity.movieStableLongId(7L, other))
    }

    @Test
    fun `collision resolver keeps file md5 and uuid channel urls apart`() {
        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        val urls = listOf(
            "https://h.example.com/play?file=0123456789abcdef0123456789abcdef",
            "https://h.example.com/play?file=fedcba9876543210fedcba9876543210",
            "https://h.example.com/play?channelId=123e4567-e89b-12d3-a456-426614174000",
            "https://h.example.com/play?channelId=223e4567-e89b-12d3-a456-426614174000"
        )
        val ids = urls.map { resolver.claim(entry(null, "x", it), asMovie = false).sourceStableId }
        assertThat(ids.toSet()).hasSize(4)
    }

    @Test
    fun `live channels keep their ids when only the url-only movie form of their id clashes`() {
        // Distinct tvg-ids, URLs that differ only in a uuid value: the live ids differ already,
        // the movie-form ids (URL only) are equal. Neither live channel may be re-keyed.
        val a = entry("a", "A", "https://h.example.com/play?id=123e4567-e89b-12d3-a456-426614174000")
        val b = entry("b", "B", "https://h.example.com/play?id=223e4567-e89b-12d3-a456-426614174000")
        assertThat(M3uSourceIdentity.movieStableLongId(7L, a)).isEqualTo(M3uSourceIdentity.movieStableLongId(7L, b))
        assertThat(M3uSourceIdentity.stableLongId(7L, a)).isNotEqualTo(M3uSourceIdentity.stableLongId(7L, b))

        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        val first = resolver.claim(a, asMovie = false)
        val second = resolver.claim(b, asMovie = false)

        assertThat(first.sourceStableId).isEqualTo(M3uSourceIdentity.stableLongId(7L, a))
        assertThat(first.sourceKey).isEqualTo(M3uSourceIdentity.fromEntry(7L, a))
        assertThat(second.sourceStableId).isEqualTo(M3uSourceIdentity.stableLongId(7L, b))
        assertThat(second.sourceKey).isEqualTo(M3uSourceIdentity.fromEntry(7L, b))
    }

    @Test
    fun `collision resolver does not take a signature for a stream selector`() {
        val first = entry(null, "One", "http://h.example.com/play.php?st=AbCdEfGhIjKlMnOpQrStUv&e=1766480000")
        val second = entry(null, "Two", "http://h.example.com/play.php?st=ZyXwVuTsRqPoNmLkJiHgFe&e=1766480000")
        val resolver = M3uSourceIdentity.CollisionResolver(7L)

        val ids = listOf(first, second).map { resolver.claim(it, asMovie = false).sourceStableId }

        // A signature is new on every refresh, so an id built from it would be too.
        assertThat(ids[1]).isEqualTo(ids[0])
    }

    @Test
    fun `a movie clash switches only the movie id space`() {
        val a = entry("a", "A", "https://h.example.com/play?id=123e4567-e89b-12d3-a456-426614174000")
        val b = entry("b", "B", "https://h.example.com/play?id=223e4567-e89b-12d3-a456-426614174000")
        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        resolver.claim(a, asMovie = true)

        val second = resolver.peek(b)

        assertThat(second.movieStableId).isNotEqualTo(M3uSourceIdentity.movieStableLongId(7L, b))
        assertThat(second.sourceStableId).isEqualTo(M3uSourceIdentity.stableLongId(7L, b))
    }

    @Test
    fun `an unclaimed or live-claimed entry does not make a later movie switch ids`() {
        val a = entry(null, "A", "https://h.example.com/play?id=123e4567-e89b-12d3-a456-426614174000")
        val b = entry(null, "B", "https://h.example.com/play?id=223e4567-e89b-12d3-a456-426614174000")
        val resolver = M3uSourceIdentity.CollisionResolver(7L)
        resolver.claim(a, asMovie = false)

        // Same id value, but A lives in the channel table: B as a movie keeps the default id.
        assertThat(resolver.peek(b).movieStableId).isEqualTo(M3uSourceIdentity.movieStableLongId(7L, b))
    }

    private fun entry(tvgId: String?, name: String, url: String) = M3uParser.M3uEntry(
        name = name,
        groupTitle = "General",
        tvgId = tvgId,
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
