package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProviderSetupLocalM3uProtectionTest {
    private val old = "file:///data/files/m3u_old.m3u"
    private val new = "file:///data/files/m3u_new.m3u"
    private val other = "file:///data/files/m3u_other.m3u"

    @Test
    fun `saved resuming edit keeps the previous local file protected`() {
        val protected = protectedLocalM3uUris(
            knownLocalM3uUrls = setOf(old, other),
            previousLocal = old,
            selectedLocal = new,
            committed = false
        )

        assertThat(protected).containsExactly(old, other, new)
    }

    @Test
    fun `ready edit releases the superseded local file`() {
        val protected = protectedLocalM3uUris(
            knownLocalM3uUrls = setOf(old, other),
            previousLocal = old,
            selectedLocal = new,
            committed = true
        )

        assertThat(protected).containsExactly(other, new)
    }

    @Test
    fun `ready edit keeps the file when the same file is reselected`() {
        val protected = protectedLocalM3uUris(
            knownLocalM3uUrls = setOf(old),
            previousLocal = old,
            selectedLocal = old,
            committed = true
        )

        assertThat(protected).containsExactly(old)
    }
}
