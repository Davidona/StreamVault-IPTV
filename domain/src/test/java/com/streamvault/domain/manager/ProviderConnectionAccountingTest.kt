package com.streamvault.domain.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import org.junit.Test

class ProviderConnectionAccountingTest {
    private fun rec(id: String, channel: Long, provider: Long = 1L) =
        ActiveRecordingConnection(id, provider, channel, "Channel $channel")

    private fun playing(channel: Long, provider: Long = 1L) = LivePlaybackIdentity(provider, channel)

    @Test
    fun recordingTheChannelBeingPlayedSharesTheConnection() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 5L), emptyList(), playing(5L), providerMaxConnections = 1
        )
        assertThat(check.allowed).isTrue()
        assertThat(check.connectionsInUse).isEqualTo(1)
        assertThat(check.blockedBy).isEqualTo(ConnectionBlocker.NONE)
    }

    @Test
    fun recordingAnotherChannelWhilePlayingIsBlockedByPlaybackOnOneConnection() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 6L), emptyList(), playing(5L), providerMaxConnections = 1
        )
        assertThat(check.allowed).isFalse()
        assertThat(check.connectionsInUse).isEqualTo(2)
        assertThat(check.blockedBy).isEqualTo(ConnectionBlocker.PLAYBACK)
        assertThat(check.playingChannelId).isEqualTo(5L)
    }

    @Test
    fun recordingWithNoPlaybackFitsOneConnection() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 6L), emptyList(), null, providerMaxConnections = 1
        )
        assertThat(check.allowed).isTrue()
    }

    @Test
    fun playbackOfOtherProviderDoesNotCount() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 6L), emptyList(), playing(5L, provider = 2L), providerMaxConnections = 1
        )
        assertThat(check.allowed).isTrue()
        assertThat(check.connectionsInUse).isEqualTo(1)
    }

    @Test
    fun switchingPlaybackAwayFromRecordedChannelIsBlockedAndNamesTheRecording() {
        val r = rec("r1", 5L)
        val check = connectionsInUseAfter(
            ConnectionChange.PlayChannel(1L, 6L), listOf(r), playing(5L), providerMaxConnections = 1
        )
        assertThat(check.allowed).isFalse()
        assertThat(check.blockedBy).isEqualTo(ConnectionBlocker.RECORDINGS)
        assertThat(check.connectionHoldingRecordings).containsExactly(r)
    }

    @Test
    fun playingTheChannelThatIsBeingRecordedIsAllowed() {
        val check = connectionsInUseAfter(
            ConnectionChange.PlayChannel(1L, 5L), listOf(rec("r1", 5L), rec("r2", 5L)), null, providerMaxConnections = 1
        )
        assertThat(check.allowed).isTrue()
        assertThat(check.connectionsInUse).isEqualTo(1)
        assertThat(check.connectionHoldingRecordings).isEmpty()
    }

    @Test
    fun otherRecordingsOfTheProviderEachUseOneConnection() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 7L), listOf(rec("r1", 5L)), null, providerMaxConnections = 1
        )
        assertThat(check.allowed).isFalse()
        assertThat(check.blockedBy).isEqualTo(ConnectionBlocker.RECORDINGS)
        assertThat(check.connectionsInUse).isEqualTo(2)
    }

    @Test
    fun recordingsOfOtherProvidersAreIgnored() {
        val check = connectionsInUseAfter(
            ConnectionChange.PlayChannel(1L, 6L), listOf(rec("r1", 5L, provider = 2L)), null, providerMaxConnections = 1
        )
        assertThat(check.allowed).isTrue()
    }

    @Test
    fun aConvertedCastCannotShareItsConnectionWithARecordingOfTheSameChannel() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 5L), emptyList(), playing(5L),
            providerMaxConnections = 1, playbackShareable = false
        )
        assertThat(check.allowed).isFalse()
        assertThat(check.connectionsInUse).isEqualTo(2)
        // No other channel to offer a switch from.
        assertThat(check.playingChannelId).isNull()

        val roomForBoth = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 5L), emptyList(), playing(5L),
            providerMaxConnections = 2, playbackShareable = false
        )
        assertThat(roomForBoth.allowed).isTrue()
    }

    @Test
    fun unknownLimitIsNeverFull() {
        val check = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 7L),
            listOf(rec("r1", 5L), rec("r2", 6L)),
            playing(8L),
            providerMaxConnections = null
        )
        assertThat(check.allowed).isTrue()
        assertThat(check.limit).isNull()
        assertThat(check.blockedBy).isEqualTo(ConnectionBlocker.NONE)
    }

    @Test
    fun limitOfTwoAllowsPlaybackPlusOneRecordingButNotTwo() {
        val oneRecording = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 7L), emptyList(), playing(5L), providerMaxConnections = 2
        )
        assertThat(oneRecording.allowed).isTrue()
        assertThat(oneRecording.connectionsInUse).isEqualTo(2)

        val twoRecordings = connectionsInUseAfter(
            ConnectionChange.StartRecording(1L, 8L), listOf(rec("r1", 7L)), playing(5L), providerMaxConnections = 2
        )
        assertThat(twoRecordings.allowed).isFalse()
        assertThat(twoRecordings.blockedBy).isEqualTo(ConnectionBlocker.PLAYBACK)
        assertThat(twoRecordings.connectionHoldingRecordings.map { it.recordingId }).containsExactly("r1")
    }
}
