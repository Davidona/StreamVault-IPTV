package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import org.junit.Test

class LivePlaybackSessionRegistryTest {
    private val x = LivePlaybackIdentity(1L, 10L)
    private val y = LivePlaybackIdentity(1L, 11L)

    private fun session(identity: LivePlaybackIdentity, kind: LivePlaybackStreamKind = LivePlaybackStreamKind.MPEG_TS) =
        LivePlaybackSession(
            identity = identity,
            url = "https://p.example/live/${identity.channelId}.ts?token=abc",
            headers = mapOf("Referer" to "https://p.example"),
            userAgent = "UA/1",
            streamKind = kind
        )

    @Test
    fun everySidePlayerCountsForItsOwnProvider() {
        val registry = LivePlaybackSessionRegistry()
        val tiles = List(3) { Any() }
        registry.holdSide(tiles[0], x)
        registry.holdSide(tiles[1], x)
        registry.holdSide(tiles[2], LivePlaybackIdentity(2L, 10L))
        registry.register(Any(), session(y))

        // Two tiles of one channel are two connections.
        assertThat(registry.playerConnections(1L)).isEqualTo(3)
        assertThat(registry.playerConnections(1L, except = tiles[0])).isEqualTo(2)
        assertThat(registry.playerConnections(2L)).isEqualTo(1)
        // Side players are never what a recording reads from.
        assertThat(registry.currentFor(x)).isNull()
    }

    @Test
    fun aSidePlayerThatTurnsForegroundAndBackStaysOneConnection() {
        val registry = LivePlaybackSessionRegistry()
        val player = Any()
        registry.holdSide(player, x)
        assertThat(registry.playerConnections(1L)).isEqualTo(1)

        registry.register(player, session(x))
        assertThat(registry.playerConnections(1L)).isEqualTo(1)
        assertThat(registry.current.value?.identity).isEqualTo(x)

        registry.holdSide(player, x)
        assertThat(registry.playerConnections(1L)).isEqualTo(1)
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun clearingAPlayerOrAFailureFreesItsConnection() {
        val registry = LivePlaybackSessionRegistry()
        val tile = Any()
        val main = Any()
        var open = true
        registry.holdSide(tile, x, isOpen = { open })
        registry.register(main, session(y))

        open = false
        assertThat(registry.playerConnections(1L)).isEqualTo(1)
        open = true
        registry.clear(tile)
        assertThat(registry.playerConnections(1L)).isEqualTo(1)
        registry.clear(main)
        assertThat(registry.playerConnections(1L)).isEqualTo(0)
    }

    @Test
    fun yieldingStopsOnlyThePreviewsOfThatProvider() {
        val registry = LivePlaybackSessionRegistry()
        val stopped = mutableListOf<String>()
        registry.holdSide("preview", x, onYield = { { stopped += "preview" } })
        registry.holdSide("other provider", LivePlaybackIdentity(2L, 10L), onYield = { { stopped += "other" } })
        registry.holdSide("tile", y)
        assertThat(registry.previewConnections(1L)).isEqualTo(1)

        registry.yieldPreviews(1L)
        registry.yieldPreviews(1L)

        assertThat(stopped).containsExactly("preview")
        assertThat(registry.playerConnections(1L)).isEqualTo(1)
        assertThat(registry.playerConnections(2L)).isEqualTo(1)
    }

    @Test
    fun pausedOnlyCountsForTheChannelThePlayerHasOpen() {
        val registry = LivePlaybackSessionRegistry()
        val player = Any()
        var paused = false
        registry.register(player, session(x), isPaused = { paused })
        assertThat(registry.isPaused(x)).isFalse()

        paused = true
        assertThat(registry.isPaused(x)).isTrue()
        assertThat(registry.isPaused(y)).isFalse()

        registry.clear(player)
        assertThat(registry.isPaused(x)).isFalse()
        registry.register(Any(), session(x))
        assertThat(registry.isPaused(x)).isFalse()
    }

    @Test
    fun registerPublishesAndClearRemovesForTheOwner() {
        val registry = LivePlaybackSessionRegistry()
        val owner = Any()
        assertThat(registry.current.value).isNull()

        registry.register(owner, session(x))
        assertThat(registry.current.value?.identity).isEqualTo(x)
        assertThat(registry.currentFor(x)).isNotNull()
        assertThat(registry.currentFor(y)).isNull()

        registry.clear(owner)
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun switchingChannelReplacesAndStaleOwnerCannotClearNewerSession() {
        val registry = LivePlaybackSessionRegistry()
        val main = Any()
        val other = Any()
        registry.register(main, session(x))
        registry.register(main, session(y))
        assertThat(registry.current.value?.identity).isEqualTo(y)

        registry.clear(other)
        assertThat(registry.current.value?.identity).isEqualTo(y)
        registry.clear(main)
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun sessionFingerprintMatchesPlayerFingerprintAndToStringHidesCredentials() {
        val s = session(x)
        assertThat(s.requestFingerprint()).isEqualTo(
            livePlaybackRequestFingerprint(s.url, effectiveHttpRequestProperties(s.headers, s.userAgent))
        )
        assertThat(s.toString()).doesNotContain("token")
    }

    @Test
    fun directConnectionIsReleasedWhenPlayerRegistersSameChannelAndKind() {
        val registry = LivePlaybackSessionRegistry()
        val released = mutableListOf<LivePlaybackSession>()
        val handle = registry.registerDirectConnection(x, LivePlaybackStreamKind.MPEG_TS) { released += it }

        registry.register(Any(), session(y))
        registry.register(Any(), session(x, LivePlaybackStreamKind.HLS))
        assertThat(released).isEmpty()

        val player = session(x)
        registry.register(Any(), player)
        assertThat(released).containsExactly(player)

        handle.close()
        registry.register(Any(), player)
        assertThat(released).hasSize(1)
    }

    @Test
    fun directConnectionRegisteredWhilePlayerAlreadyOnChannelIsReleasedImmediately() {
        val registry = LivePlaybackSessionRegistry()
        registry.register(Any(), session(x))
        var released = 0
        registry.registerDirectConnection(x, LivePlaybackStreamKind.MPEG_TS) { released++ }
        assertThat(released).isEqualTo(1)
    }

    @Test
    fun throwingReleaseCallbackDoesNotBreakRegistration() {
        val registry = LivePlaybackSessionRegistry()
        registry.registerDirectConnection(x, LivePlaybackStreamKind.MPEG_TS) { error("boom") }
        registry.register(Any(), session(x))
        assertThat(registry.currentFor(x)).isNotNull()
    }

    @Test
    fun aSideConnectionIsRegisteredOnlyWhileNoPlayerIs() {
        val registry = LivePlaybackSessionRegistry()
        val player = Any()
        val capture = Any()
        registry.register(player, session(x))

        registry.registerIfIdle(capture, session(y))
        assertThat(registry.current.value?.identity).isEqualTo(x)

        registry.clear(player)
        registry.registerIfIdle(capture, session(y))
        assertThat(registry.current.value?.identity).isEqualTo(y)

        // The player takes over, and the late end of the side connection leaves it alone.
        registry.register(player, session(x))
        registry.clear(capture)
        assertThat(registry.current.value?.identity).isEqualTo(x)
    }
}
