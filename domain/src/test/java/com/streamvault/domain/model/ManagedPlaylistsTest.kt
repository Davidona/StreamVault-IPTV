package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ManagedPlaylistsTest {

    @Test
    fun `app-owned playlist file is managed`() {
        assertThat(
            ManagedPlaylists.isManagedPlaylistUrl(
                "file:///data/user/0/com.streamvault.app/files/user_playlists/3f2a.m3u"
            )
        ).isTrue()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("file:/data/files/user_playlists/a.M3U")).isTrue()
    }

    @Test
    fun `imported files, other folders and remote urls are not managed`() {
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("file:///data/files/m3u_1700000000.m3u")).isFalse()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("file:///data/files/user_playlists/a.m3u.tmp")).isFalse()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("file:///data/files/other/user_playlists.m3u")).isFalse()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("https://host/user_playlists/a.m3u")).isFalse()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl("")).isFalse()
        assertThat(ManagedPlaylists.isManagedPlaylistUrl(null)).isFalse()
    }

    @Test
    fun `only m3u providers with a managed url are managed playlists`() {
        val url = "file:///data/files/user_playlists/a.m3u"
        val m3u = LegacyProvider(name = "Mine", type = ProviderType.M3U, serverUrl = url, m3uUrl = url)
        assertThat(ManagedPlaylists.isManagedPlaylist(m3u)).isTrue()
        assertThat(ManagedPlaylists.isManagedPlaylist(m3u.copy(type = ProviderType.XTREAM_CODES))).isFalse()
        assertThat(
            ManagedPlaylists.isManagedPlaylist(m3u.copy(m3uUrl = "", serverUrl = "https://host/list.m3u"))
        ).isFalse()
    }
}
