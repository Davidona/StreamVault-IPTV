package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ChannelEntity
import org.junit.Test

class M3uSourceIdentityEdgeCasesTest {

    private val base = "https://cdn.example.com/live/a.m3u8"

    @Test
    fun `url key of null or blank input is null`() {
        assertThat(M3uSourceIdentity.urlKey(null)).isNull()
        assertThat(M3uSourceIdentity.urlKey("")).isNull()
        assertThat(M3uSourceIdentity.urlKey("   ")).isNull()
    }

    @Test
    fun `url key trims surrounding whitespace`() {
        assertThat(M3uSourceIdentity.urlKey("  $base  ")).isEqualTo(base)
    }

    @Test
    fun `url key drops the fragment`() {
        assertThat(M3uSourceIdentity.urlKey("$base#section")).isEqualTo(base)
    }

    @Test
    fun `url key of a value without scheme drops the fragment and keeps the rest`() {
        assertThat(M3uSourceIdentity.urlKey("relative/path?b=1#frag")).isEqualTo("relative/path?b=1")
    }

    @Test
    fun `url key of an unparseable url falls back to the text before the fragment`() {
        assertThat(M3uSourceIdentity.urlKey("http://h.example.com/a b#x")).isEqualTo("http://h.example.com/a b")
    }

    @Test
    fun `url key keeps a non default port and drops only the scheme default`() {
        assertThat(M3uSourceIdentity.urlKey("http://h.example.com:443/x")).isEqualTo("http://h.example.com:443/x")
        assertThat(M3uSourceIdentity.urlKey("https://h.example.com:80/x")).isEqualTo("https://h.example.com:80/x")
        assertThat(M3uSourceIdentity.urlKey("http://h.example.com:80")).isEqualTo("http://h.example.com")
    }

    @Test
    fun `url key drops empty query pairs and an empty query`() {
        assertThat(M3uSourceIdentity.urlKey("$base?&a=1&&")).isEqualTo("$base?a=1")
        assertThat(M3uSourceIdentity.urlKey("$base?")).isEqualTo(base)
    }

    @Test
    fun `url key strips a volatile parameter that has no value`() {
        assertThat(M3uSourceIdentity.urlKey("$base?token&id=7")).isEqualTo("$base?id=7")
        assertThat(M3uSourceIdentity.urlKey("$base?live")).isEqualTo("$base?live")
    }

    @Test
    fun `url key keeps case of non volatile names and values`() {
        assertThat(M3uSourceIdentity.urlKey("$base?Quality=HD")).isEqualTo("$base?Quality=HD")
        assertThat(M3uSourceIdentity.urlKey("$base?Quality=HD"))
            .isNotEqualTo(M3uSourceIdentity.urlKey("$base?quality=hd"))
    }

    @Test
    fun `url key sorts repeated names by their value`() {
        assertThat(M3uSourceIdentity.urlKey("$base?a=2&a=1")).isEqualTo("$base?a=1&a=2")
    }

    @Test
    fun `epoch seconds are volatile only up to the year 2100`() {
        assertThat(M3uSourceIdentity.urlKey("$base?v=4102444800")).isEqualTo(base)
        assertThat(M3uSourceIdentity.urlKey("$base?v=4102444801")).isEqualTo("$base?v=4102444801")
        assertThat(M3uSourceIdentity.urlKey("$base?v=1000000000")).isEqualTo(base)
        assertThat(M3uSourceIdentity.urlKey("$base?v=0999999999")).isEqualTo("$base?v=0999999999")
    }

    @Test
    fun `epoch milliseconds follow the same plausible range`() {
        assertThat(M3uSourceIdentity.urlKey("$base?v=4102444800000")).isEqualTo(base)
        assertThat(M3uSourceIdentity.urlKey("$base?v=4102444801000")).isEqualTo("$base?v=4102444801000")
        assertThat(M3uSourceIdentity.urlKey("$base?v=0999999999999")).isEqualTo("$base?v=0999999999999")
    }

    @Test
    fun `long values are tokens only when they mix letters and digits`() {
        // 24 hex characters mixing digits and letters: token.
        assertThat(M3uSourceIdentity.urlKey("$base?v=a1b2c3d4e5f6a1b2c3d4e5f6")).isEqualTo(base)
        // One character short of the 24 character minimum: kept.
        assertThat(M3uSourceIdentity.urlKey("$base?v=a1b2c3d4e5f6a1b2c3d4e5f"))
            .isEqualTo("$base?v=a1b2c3d4e5f6a1b2c3d4e5f")
        // Digits only (an id), and letters only (a slug): kept.
        assertThat(M3uSourceIdentity.urlKey("$base?v=123456789012345678901234"))
            .isEqualTo("$base?v=123456789012345678901234")
        assertThat(M3uSourceIdentity.urlKey("$base?v=abcdefghijklmnopqrstuvwx"))
            .isEqualTo("$base?v=abcdefghijklmnopqrstuvwx")
    }

    @Test
    fun `base64 token with plus signs is volatile`() {
        assertThat(M3uSourceIdentity.urlKey("$base?id=1&v=Ab1+Ab1+Ab1+Ab1+Ab1+Ab1+")).isEqualTo("$base?id=1")
    }

    @Test
    fun `stream ids are always positive and hashes are lowercase sha256 hex`() {
        val ids = (1..200).map { M3uSourceIdentity.stableLongIdOf(7L, null, "http://h.example.com/$it") }
        assertThat(ids.all { it >= 1L }).isTrue()
        assertThat(ids.toSet()).hasSize(ids.size)
        val key = M3uSourceIdentity.sourceKeyOf(7L, "abc", base)
        assertThat(key).matches("[0-9a-f]{64}")
    }

    @Test
    fun `blank external id falls back to the url only identity`() {
        assertThat(M3uSourceIdentity.stableLongIdOf(7L, "   ", base))
            .isEqualTo(M3uSourceIdentity.stableLongIdOf(7L, null, base))
        assertThat(M3uSourceIdentity.sourceKeyOf(7L, "", base))
            .isEqualTo(M3uSourceIdentity.sourceKeyOf(7L, null, base))
    }

    @Test
    fun `external id is trimmed and case insensitive`() {
        assertThat(M3uSourceIdentity.stableLongIdOf(7L, "  BBC.UK ", base))
            .isEqualTo(M3uSourceIdentity.stableLongIdOf(7L, "bbc.uk", base))
        assertThat(M3uSourceIdentity.stableLongIdOf(7L, "bbc.uk", base))
            .isNotEqualTo(M3uSourceIdentity.stableLongIdOf(7L, null, base))
    }

    @Test
    fun `tvg name is the external id when there is no tvg id`() {
        val byName = entry(tvgId = null, tvgName = "BBC One", url = base)
        assertThat(M3uSourceIdentity.stableLongId(7L, byName))
            .isEqualTo(M3uSourceIdentity.stableLongIdOf(7L, "bbc one", base))
    }

    @Test
    fun `tvg id wins over tvg name`() {
        val both = entry(tvgId = "bbc1", tvgName = "BBC One", url = base)
        assertThat(M3uSourceIdentity.stableLongId(7L, both))
            .isEqualTo(M3uSourceIdentity.stableLongIdOf(7L, "bbc1", base))
    }

    @Test
    fun `movie identity ignores tvg id and tvg name`() {
        val tagged = entry(tvgId = "film-1", tvgName = "Film", url = base)
        val untagged = entry(tvgId = null, tvgName = null, url = base)
        assertThat(M3uSourceIdentity.movieSourceKey(7L, tagged)).isEqualTo(M3uSourceIdentity.fromEntry(7L, untagged))
        assertThat(M3uSourceIdentity.movieStableLongId(7L, tagged))
            .isEqualTo(M3uSourceIdentity.stableLongId(7L, untagged))
    }

    @Test
    fun `channel identity uses its epg channel id and rotating tokens are ignored`() {
        val stored = ChannelEntity(
            name = "BBC One",
            streamUrl = "$base?token=old",
            epgChannelId = "BBC.uk",
            providerId = 7L
        )
        val imported = entry(tvgId = "bbc.uk", tvgName = null, url = "$base?token=new")

        assertThat(M3uSourceIdentity.fromChannel(stored)).isEqualTo(M3uSourceIdentity.fromEntry(7L, imported))
    }

    @Test
    fun `channel without an epg id uses the url only identity`() {
        val stored = ChannelEntity(name = "Plain", streamUrl = base, epgChannelId = null, providerId = 7L)
        assertThat(M3uSourceIdentity.fromChannel(stored)).isEqualTo(M3uSourceIdentity.sourceKeyOf(7L, null, base))
    }

    @Test
    fun `identity falls back to the trimmed raw url when the key is null`() {
        assertThat(M3uSourceIdentity.stableLongIdOf(7L, null, ""))
            .isEqualTo(M3uSourceIdentity.stableLongIdOf(7L, null, "   "))
    }

    @Test
    fun `legacy identity of an untagged entry normalizes the title but keeps the raw query`() {
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, null, base, "  CNN   HD "))
            .isEqualTo(M3uSourceIdentity.legacyStableLongId(7L, null, base, "cnn hd"))
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, null, "$base?token=a", "CNN"))
            .isNotEqualTo(M3uSourceIdentity.legacyStableLongId(7L, null, "$base?token=b", "CNN"))
    }

    @Test
    fun `legacy identity of a tagged entry strips only its four volatile names`() {
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, "x", "$base?token=a&auth=1", "T"))
            .isEqualTo(M3uSourceIdentity.legacyStableLongId(7L, "x", "$base?token=b&auth=2", "T"))
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, "x", "$base?expires=1", "T"))
            .isNotEqualTo(M3uSourceIdentity.legacyStableLongId(7L, "x", "$base?expires=2", "T"))
    }

    @Test
    fun `legacy and v2 ids differ for an untagged entry`() {
        assertThat(M3uSourceIdentity.legacyStableLongId(7L, null, base, "CNN"))
            .isNotEqualTo(M3uSourceIdentity.stableLongIdOf(7L, null, base))
        assertThat(M3uSourceIdentity.legacySourceKey(7L, null, base, "CNN"))
            .isNotEqualTo(M3uSourceIdentity.sourceKeyOf(7L, null, base))
    }

    @Test
    fun `group key trims lowercases and collapses whitespace`() {
        assertThat(M3uSourceIdentity.groupKey("  Sports   HD ")).isEqualTo("sports hd")
        assertThat(M3uSourceIdentity.groupKey(null)).isEmpty()
        assertThat(M3uSourceIdentity.groupKey("News\t\tTV")).isEqualTo("news tv")
    }

    @Test
    fun `group copy id distinguishes missing category from category zero and other streams`() {
        val none = M3uSourceIdentity.groupCopyStreamId(7L, 100L, null)
        assertThat(none).isEqualTo(M3uSourceIdentity.groupCopyStreamId(7L, 100L, null))
        assertThat(none).isNotEqualTo(M3uSourceIdentity.groupCopyStreamId(7L, 100L, 0L))
        assertThat(none).isNotEqualTo(M3uSourceIdentity.groupCopyStreamId(7L, 101L, null))
        assertThat(none).isGreaterThan(0L)
    }

    private fun entry(tvgId: String?, tvgName: String?, url: String) = M3uParser.M3uEntry(
        name = "Name",
        groupTitle = "General",
        tvgId = tvgId,
        tvgName = tvgName,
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
