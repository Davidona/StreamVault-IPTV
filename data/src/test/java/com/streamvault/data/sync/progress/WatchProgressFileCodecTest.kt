package com.streamvault.data.sync.progress

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.sync.progress.SyncedProgressEntry
import com.streamvault.domain.sync.progress.SyncedProgressRemoval
import org.junit.Test

class WatchProgressFileCodecTest {
    private fun entry(poster: String? = "https://img.example.com/p.jpg") = SyncedProgressEntry(
        providerKey = "v1:abc",
        contentType = ContentType.SERIES_EPISODE,
        remoteContentId = "88123",
        remoteSeriesId = "4410",
        seasonNumber = 2,
        episodeNumber = 5,
        resumePositionMs = 1_834_000,
        totalDurationMs = 2_700_000,
        watchedStatus = PlaybackWatchedStatus.IN_PROGRESS,
        watchCount = 2,
        lastWatchedAt = 1_766_049_000_000,
        title = "Episode",
        posterUrl = poster,
    )

    private fun file(vararg entries: SyncedProgressEntry) = WatchProgressFile(
        deviceId = "dev-1",
        deviceName = "Living room TV",
        writtenAt = 1_766_050_000_000,
        entries = entries.toList(),
        removed = listOf(SyncedProgressRemoval("v1:abc", ContentType.MOVIE, "5531", null, 1_766_040_000_000)),
    )

    @Test
    fun roundTripKeepsEverything() {
        val original = file(entry())
        assertThat(WatchProgressFileCodec.decode(WatchProgressFileCodec.encode(original))).isEqualTo(original)
    }

    @Test
    fun unknownFormatIsRejected() {
        val text = WatchProgressFileCodec.encode(file(entry())).toString(Charsets.UTF_8)
            .replace(WatchProgressFileCodec.FORMAT, "streamvault-progress-v2")
        assertThat(WatchProgressFileCodec.decode(text.toByteArray())).isNull()
    }

    @Test
    fun malformedIsRejected() {
        assertThat(WatchProgressFileCodec.decode("not json".toByteArray())).isNull()
        assertThat(WatchProgressFileCodec.decode("[]".toByteArray())).isNull()
    }

    @Test
    fun oversizeIsRejected() {
        val big = ByteArray((WatchProgressFileCodec.MAX_FILE_BYTES + 1).toInt()) { ' '.code.toByte() }
        assertThat(WatchProgressFileCodec.decode(big)).isNull()
    }

    @Test
    fun unknownFieldsAreIgnoredAndBadEntriesSkipped() {
        val json = """
            {"format":"streamvault-progress-v1","deviceId":"d","future":1,"entries":[
              {"provider":"k","type":"MOVIE","remoteId":"1","status":"IN_PROGRESS","positionMs":5,"durationMs":10,"extra":true},
              {"provider":"k","type":"LIVE","remoteId":"2","status":"IN_PROGRESS"},
              {"provider":"k","type":"MOVIE","remoteId":"3","status":"BOGUS"}
            ]}
        """.trimIndent()
        val decoded = WatchProgressFileCodec.decode(json.toByteArray())!!
        assertThat(decoded.entries.map { it.remoteContentId }).containsExactly("1")
    }

    @Test
    fun outputHasNoStreamUrlOrProviderUrlOrUsername() {
        val text = WatchProgressFileCodec.encode(file(entry())).toString(Charsets.UTF_8)
        assertThat(text).doesNotContain("streamUrl")
        assertThat(text).doesNotContain("serverUrl")
        assertThat(text).doesNotContain("username")
        assertThat(text).doesNotContain("password")
    }

    @Test
    fun unsafePosterUrlsAreDropped() {
        listOf(
            "http://user:pw@host.example/p.jpg",
            "http://host.example/p.jpg?username=a&password=b",
            "http://host.example/p.jpg?api_key=zzz",
            "ftp://host.example/p.jpg",
            "javascript:alert(1)",
            "not a url",
        ).forEach { assertThat(WatchProgressFileCodec.safePosterUrl(it)).isNull() }
        assertThat(WatchProgressFileCodec.safePosterUrl("https://img.example.com/p.jpg?w=300"))
            .isEqualTo("https://img.example.com/p.jpg?w=300")
        val decoded = WatchProgressFileCodec.decode(
            WatchProgressFileCodec.encode(file(entry("http://u:p@h.example/a.jpg")))
        )!!
        assertThat(decoded.entries.single().posterUrl).isNull()
    }
}
