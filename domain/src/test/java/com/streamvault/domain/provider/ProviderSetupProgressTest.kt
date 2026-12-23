package com.streamvault.domain.provider

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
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
        val coded = SyncMessages.encode(SyncMessageCode.PROGRESS_SAVING_LIVE_TV)
        assertThat(ProviderSetupProgress.Sync(coded).englishText).isEqualTo("Saving Live TV channels...")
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
