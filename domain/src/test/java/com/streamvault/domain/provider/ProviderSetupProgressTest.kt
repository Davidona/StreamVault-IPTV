package com.streamvault.domain.provider

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProviderSetupProgressTest {
    @Test
    fun `every step has non-blank english diagnostic text`() {
        ProviderSetupStep.values().forEach { step ->
            assertThat(ProviderSetupProgress.Step(step, "MAG250").englishText).isNotEmpty()
        }
    }

    @Test
    fun `argument is spliced into english text and sync text passes through`() {
        assertThat(ProviderSetupProgress.Step(ProviderSetupStep.TRYING_PROFILE, "MAG250").englishText)
            .isEqualTo("Trying MAG250")
        assertThat(ProviderSetupProgress.Sync("Syncing").englishText).isEqualTo("Syncing")
    }

    @Test
    fun `detail is found through the cause chain`() {
        val error = RuntimeException(
            "wrapped",
            ProviderSetupDetailException(ProviderSetupDetail.STALKER_MAC_PARTIAL, "x")
        )
        assertThat(error.findProviderSetupDetail()).isEqualTo(ProviderSetupDetail.STALKER_MAC_PARTIAL)
        assertThat(RuntimeException("none").findProviderSetupDetail()).isNull()
    }
}
