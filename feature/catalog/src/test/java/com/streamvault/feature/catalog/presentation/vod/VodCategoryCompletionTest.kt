package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.VodCategoryHydration
import org.junit.Test

class VodCategoryCompletionTest {

    @Test
    fun `waits only while more of the category can still arrive`() {
        assertThat(isStillCompleting(null)).isTrue()
        assertThat(isStillCompleting(VodCategoryHydration(itemCount = 20))).isTrue()
        assertThat(isStillCompleting(VodCategoryHydration(isLoading = true, error = "earlier failure"))).isTrue()
        assertThat(isStillCompleting(VodCategoryHydration(isComplete = true))).isFalse()
        assertThat(isStillCompleting(VodCategoryHydration(itemCount = 20, isTruncated = true))).isFalse()
        assertThat(isStillCompleting(VodCategoryHydration(itemCount = 20, error = "failed"))).isFalse()
    }
}
