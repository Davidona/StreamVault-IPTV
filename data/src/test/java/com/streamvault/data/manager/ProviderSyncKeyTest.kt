package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class ProviderSyncKeyTest {
    private fun xtream(
        url: String = "http://Example.com:8080/",
        user: String = "alice",
        mac: String = "",
        type: ProviderType = ProviderType.XTREAM_CODES
    ) = LegacyProvider(
        name = "p",
        type = type,
        serverUrl = url,
        username = user,
        stalkerMacAddress = mac
    )

    @Test
    fun trailingSlashAndHostCaseDoNotChangeKey() {
        assertThat(providerSyncKey(xtream("HTTP://EXAMPLE.com:8080")))
            .isEqualTo(providerSyncKey(xtream("http://example.com:8080/")))
    }

    @Test
    fun defaultPortDoesNotChangeKey() {
        assertThat(providerSyncKey(xtream("http://example.com:80")))
            .isEqualTo(providerSyncKey(xtream("http://example.com")))
        assertThat(providerSyncKey(xtream("https://example.com:443/")))
            .isEqualTo(providerSyncKey(xtream("https://example.com")))
    }

    @Test
    fun usernameWhitespaceIsIgnoredButDifferentUsernameChangesKey() {
        assertThat(providerSyncKey(xtream(user = " alice ")))
            .isEqualTo(providerSyncKey(xtream(user = "alice")))
        assertThat(providerSyncKey(xtream(user = "bob")))
            .isNotEqualTo(providerSyncKey(xtream(user = "alice")))
    }

    @Test
    fun differentTypeChangesKey() {
        assertThat(providerSyncKey(xtream(type = ProviderType.STALKER_PORTAL)))
            .isNotEqualTo(providerSyncKey(xtream(type = ProviderType.XTREAM_CODES)))
    }

    @Test
    fun macIsCaseInsensitiveAndDifferentMacChangesKey() {
        val a = providerSyncKey(xtream(type = ProviderType.STALKER_PORTAL, mac = "00:1A:79:AA:BB:CC"))
        val b = providerSyncKey(xtream(type = ProviderType.STALKER_PORTAL, mac = " 00:1a:79:aa:bb:cc "))
        val c = providerSyncKey(xtream(type = ProviderType.STALKER_PORTAL, mac = "00:1a:79:aa:bb:dd"))
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
    }

    @Test
    fun m3uIgnoresUsername() {
        assertThat(providerSyncKey(xtream(type = ProviderType.M3U, user = "x")))
            .isEqualTo(providerSyncKey(xtream(type = ProviderType.M3U, user = "")))
    }

    @Test
    fun keyIsVersionedHashWithoutPlainTextParts() {
        val key = providerSyncKey(xtream("http://iptv.example.com:8080", "secretuser"))
        assertThat(key).startsWith("v1:")
        assertThat(key).matches("v1:[0-9a-f]{64}")
        assertThat(key).doesNotContain("example")
        assertThat(key).doesNotContain("secretuser")
        assertThat(key).doesNotContain("8080")
    }
}
