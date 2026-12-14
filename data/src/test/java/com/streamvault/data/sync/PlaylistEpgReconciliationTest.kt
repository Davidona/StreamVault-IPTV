package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.model.ProviderEpgSourceAssignment
import org.junit.Test

class PlaylistEpgReconciliationTest {

    private val playlist = assignment(1, "https://a.example.com/guide.xml", EpgSourceOrigin.PLAYLIST)
    private val user = assignment(2, "https://u.example.com/guide.xml", EpgSourceOrigin.USER)
    private val current = listOf(playlist, user)

    @Test
    fun `empty header url set keeps playlist assignments`() {
        assertThat(playlistAssignmentsToRemove(current, emptySet())).isEmpty()
    }

    @Test
    fun `header without the url removes only the stale playlist assignment`() {
        val removed = playlistAssignmentsToRemove(current, setOf("https://other.example.com/g.xml"))
        assertThat(removed).containsExactly(playlist)
    }

    @Test
    fun `header advertising the url keeps it`() {
        assertThat(playlistAssignmentsToRemove(current, setOf(playlist.epgSourceUrl))).isEmpty()
    }

    private fun assignment(id: Long, url: String, origin: EpgSourceOrigin) = ProviderEpgSourceAssignment(
        id = id,
        providerId = 1L,
        epgSourceId = id,
        epgSourceUrl = url,
        epgSourceOrigin = origin
    )
}
