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
