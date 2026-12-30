package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReusedRemoteIdTest {

    @Test
    fun `another title without a matching tmdb id is a reused id`() {
        assertThat(isReusedRemoteId("EN - The Matrix (1999)", 603L, "EN - The Godfather (1972)", 238L)).isTrue()
        assertThat(isReusedRemoteId("The Matrix", null, "Casablanca HD", null)).isTrue()
    }

    @Test
    fun `a renamed or retagged title is kept`() {
        assertThat(isReusedRemoteId("The Matrix", null, "FR | Matrix 4K (1999)", null)).isFalse()
        assertThat(isReusedRemoteId("Amélie", null, "Amelie HD", null)).isFalse()
        // A translated title is still the same film when the ids agree.
        assertThat(isReusedRemoteId("Die Hard", 562L, "Piège de cristal", 562L)).isFalse()
    }

    @Test
    fun `a name with nothing to compare is kept`() {
        assertThat(isReusedRemoteId("Up", null, "Her", null)).isFalse()
    }
}
