package com.streamvault.domain.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import org.junit.Test

class ArchivePlaybackTest {

    @Test
    fun `catch-up channel does not allow future program replay`() {
        val now = 1_000_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 2,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Late Bulletin",
            startTime = now + 60_000L,
            endTime = now + 120_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `catch-up channel allows completed program inside catch-up window`() {
        val now = 3 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 2,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Morning Update",
            startTime = now - 86_400_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `catch-up eligibility includes exact completion and window-start boundaries`() {
        val now = 3 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 2,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Boundary Bulletin",
            startTime = now - (2 * 86_400_000L),
            endTime = now
        )

        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `provider archive flag keeps replay enabled with replay metadata`() {
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Curated Replay",
            startTime = 100_000L,
            endTime = 200_000L,
            hasArchive = true
        )

        assertThat(channel.isArchivePlayable(program, now = 150_000L)).isTrue()
    }

    @Test
    fun `provider archive flag does not allow future programs`() {
        val now = 1_000_000L
        val channel = Channel(
            id = 42L, name = "News", providerId = 7L,
            streamUrl = "xtream://7/live/42", streamId = 42L
        )
        val program = Program(
            channelId = "news", title = "Later",
            startTime = now + 60_000L, endTime = now + 120_000L, hasArchive = true
        )

        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `provider archive flag does not bypass the catch-up window`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L, name = "News", providerId = 7L, catchUpSupported = true, catchUpDays = 2,
            streamUrl = "xtream://7/live/42", streamId = 42L
        )
        val program = Program(
            channelId = "news", title = "Old",
            startTime = now - (4 * 86_400_000L), endTime = now - (4 * 86_400_000L) + 60_000L,
            hasArchive = true
        )

        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `provider archive flag keeps in-progress program restartable`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L, name = "News", providerId = 7L, catchUpSupported = true, catchUpDays = 2,
            streamUrl = "xtream://7/live/42", streamId = 42L
        )
        val program = Program(
            channelId = "news", title = "Now",
            startTime = now - 60_000L, endTime = now + 60_000L, hasArchive = true
        )

        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `provider archive flag is not playable without replay metadata`() {
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L
        )
        val program = Program(
            channelId = "news",
            title = "Curated Replay",
            startTime = 100_000L,
            endTime = 200_000L,
            hasArchive = true
        )

        assertThat(channel.isArchivePlayable(program, now = 150_000L)).isFalse()
    }

    @Test
    fun `catch-up window excludes expired programs`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 2,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Old Bulletin",
            startTime = now - (3 * 86_400_000L),
            endTime = now - (3 * 86_400_000L) + 60_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `unknown catch-up window requires provider-marked archive program`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 0,
            streamUrl = "stalker://7/live/42?cmd=ffmpeg%20http%3A%2F%2Flocalhost%2Fch%2F42_"
        )
        val ordinaryProgram = Program(
            channelId = "news",
            title = "Unmarked Bulletin",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )
        val archivedProgram = ordinaryProgram.copy(hasArchive = true)

        assertThat(channel.isArchivePlayable(ordinaryProgram, now)).isFalse()
        assertThat(channel.isArchivePlayable(archivedProgram, now)).isTrue()
    }

    @Test
    fun `catchup id template is not offered before programme identifiers are mapped`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            streamUrl = "https://live.example.com/channel.m3u8",
            catchUpSupported = true,
            catchUpSource = "https://archive.example.com/program/{catchup-id}.m3u8",
            catchUpType = "vod"
        )
        val program = Program(
            channelId = "news",
            title = "Replay with identifier",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `catchup id template variants are not offered before programme identifiers are mapped`() {
        val now = 5 * 86_400_000L
        val program = Program(
            channelId = "news",
            title = "Replay with identifier",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )
        val sources = listOf(
            "https://archive.example.com/program/${'$'}{catchup-id}.m3u8",
            "https://archive.example.com/program/{catchup-id:raw}.m3u8"
        )

        sources.forEach { source ->
            val channel = Channel(
                id = 42L,
                name = "News",
                providerId = 7L,
                streamUrl = "https://live.example.com/channel.m3u8",
                catchUpSupported = true,
                catchUpSource = source,
                catchUpType = "append"
            )

            assertThat(channel.archivePlaybackCapability().canBuildReplayCandidate).isFalse()
            assertThat(channel.isArchivePlayable(program, now)).isFalse()
        }
    }

    @Test
    fun `auto mode is not offered for a template that still needs a programme identifier`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            streamUrl = "https://live.example.com/channel.m3u8",
            catchUpSupported = true,
            catchUpSource = "https://archive.example.com/program/{catchup-id}.m3u8",
            catchUpType = "append"
        )
        val program = Program(
            channelId = "news",
            title = "Replay with identifier",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.archivePlaybackCapability().canBuildReplayCandidate).isFalse()
        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `source-less append is not offered when the fallback format is disabled`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            streamUrl = "https://live.example.com/news.ts",
            catchUpSupported = true,
            catchUpType = "append",
            catchUpFallbackAvailable = false
        )
        val program = Program(
            channelId = "news",
            title = "Unmarked Bulletin",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.archivePlaybackCapability().canBuildReplayCandidate).isFalse()
        assertThat(channel.isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `source-less append is offered when the fallback format is configured`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            streamUrl = "https://live.example.com/news.ts",
            catchUpSupported = true,
            catchUpType = "append",
            catchUpFallbackAvailable = true
        )
        val program = Program(
            channelId = "news",
            title = "Unmarked Bulletin",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.archivePlaybackCapability().canBuildReplayCandidate).isTrue()
        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `unknown M3U catch-up window allows completed guide programme`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 0,
            catchUpType = "shift",
            streamUrl = "https://live.example.com/news.ts"
        )
        val program = Program(
            channelId = "news",
            title = "Unmarked Bulletin",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `unknown Xtream catch-up window allows completed guide programme`() {
        val now = 5 * 86_400_000L
        val channel = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 0,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        )
        val program = Program(
            channelId = "news",
            title = "Unmarked Bulletin",
            startTime = now - 60_000L,
            endTime = now - 30_000L
        )

        assertThat(channel.isArchivePlayable(program, now)).isTrue()
    }

    @Test
    fun `capability classifies xtream stream id replay`() {
        val capability = Channel(
            id = 42L,
            name = "News",
            providerId = 7L,
            catchUpSupported = true,
            catchUpDays = 3,
            streamUrl = "xtream://7/live/42",
            streamId = 42L
        ).archivePlaybackCapability()

        assertThat(capability.mechanism).isEqualTo(ArchiveReplayMechanism.XTREAM_STREAM_ID)
        assertThat(capability.canBuildReplayCandidate).isTrue()
        assertThat(capability.windowDays).isEqualTo(3)
    }

    private val day = 86_400_000L

    private fun xtreamChannel(catchUpDays: Int) = Channel(
        id = 42L, name = "News", providerId = 7L, catchUpSupported = true, catchUpDays = catchUpDays,
        streamUrl = "xtream://7/live/42", streamId = 42L
    )

    @Test
    fun `missing archive duration does not allow three month old program without archive flag`() {
        val now = 100 * day
        val program = Program(
            channelId = "news", title = "Old", startTime = now - 90 * day,
            endTime = now - 90 * day + 60_000L, hasArchive = true
        )
        // The provider's per-program archive flag is trusted when the channel window is unknown.
        assertThat(xtreamChannel(catchUpDays = 0).isArchivePlayable(program, now)).isTrue()
        assertThat(xtreamChannel(catchUpDays = 0).isArchivePlayable(program.copy(hasArchive = false), now)).isFalse()
        // A known window still bounds flagged programs.
        assertThat(xtreamChannel(catchUpDays = 7).isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `missing archive duration allows past program within default window`() {
        val now = 100 * day
        val program = Program(
            channelId = "news", title = "Recent", startTime = now - 3 * day,
            endTime = now - 3 * day + 60_000L
        )
        assertThat(xtreamChannel(catchUpDays = 0).isArchivePlayable(program, now)).isTrue()
        assertThat(xtreamChannel(catchUpDays = 0).isArchivePlayable(program.copy(hasArchive = true), now)).isTrue()
    }

    @Test
    fun `explicit longer duration is not capped by the default window`() {
        val now = 100 * day
        val program = Program(
            channelId = "news", title = "Ten days", startTime = now - 10 * day,
            endTime = now - 10 * day + 60_000L
        )
        assertThat(xtreamChannel(catchUpDays = 14).isArchivePlayable(program, now)).isTrue()
        assertThat(xtreamChannel(catchUpDays = 0).isArchivePlayable(program, now)).isFalse()
    }

    @Test
    fun `an Xtream or Stalker channel offers catch-up only when the provider says so`() {
        listOf("xtream://1/live/5", "stalker://1/live/5").forEach { url ->
            val channel = Channel(id = 5L, name = "News", providerId = 1L, streamId = 5L, streamUrl = url)

            assertThat(channel.archivePlaybackCapability().offersCatchUp).isFalse()
            assertThat(channel.copy(catchUpSupported = true).archivePlaybackCapability().offersCatchUp).isTrue()
        }
        val templated = Channel(
            id = 6L, name = "M3U", providerId = 1L, streamUrl = "http://example.test/live.m3u8",
            catchUpSource = "http://example.test/archive?start={utc}"
        )
        assertThat(templated.archivePlaybackCapability().offersCatchUp).isTrue()
    }
}
