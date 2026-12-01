package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.DriveAccount
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveBackupSyncManager
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.feature.settings.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsDriveMessageMappingTest {
    private val driveManager: DriveBackupSyncManager = mock()
    private val importBackup: ImportBackup = mock()
    private val providerRepository: ProviderRepository = mock()

    private fun actions(ui: MutableStateFlow<SettingsUiState>) = SettingsDriveBackupActions(
        driveManager = driveManager,
        importBackup = importBackup,
        providerRepository = providerRepository,
        uiState = ui,
        appContext = fakeSettingsContext(),
    )

    private fun signedIn() = MutableStateFlow(
        SettingsUiState(driveAuthState = DriveAuthState.SignedIn(DriveAccount("id", "user@example.com")))
    )

    @Test
    fun `signed out push pull and manage ask the user to sign in first`() = runTest(StandardTestDispatcher()) {
        val ui = MutableStateFlow(SettingsUiState(driveAuthState = DriveAuthState.SignedOut))
        val actions = actions(ui)

        actions.pushBackup(this)
        advanceUntilIdle()
        assertThat(ui.value.userMessage).isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signin_first))

        ui.value = ui.value.copy(userMessage = null)
        actions.pullBackup(this)
        advanceUntilIdle()
        assertThat(ui.value.userMessage).isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signin_first))

        ui.value = ui.value.copy(userMessage = null)
        actions.manageBackups(this)
        advanceUntilIdle()
        assertThat(ui.value.userMessage).isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signin_first))

        verify(driveManager, never()).listBackups()
        verify(driveManager, never()).pushBackup(any(), any())
        assertThat(ui.value.driveIsBusy).isFalse()
    }

    @Test
    fun `pull with no snapshots reports the localized no backups reason`() = runTest(StandardTestDispatcher()) {
        val ui = signedIn()
        whenever(driveManager.listBackups()).thenReturn(Result.Success(emptyList()))

        actions(ui).pullBackup(this)
        advanceUntilIdle()

        assertThat(ui.value.userMessage).isEqualTo(
            fakeSettingsString(
                R.string.settings_drive_msg_pull_failed,
                fakeSettingsString(R.string.settings_drive_reason_no_backups)
            )
        )
        assertThat(ui.value.driveIsBusy).isFalse()
        assertThat(ui.value.driveBackupOptions).isEmpty()
    }

    @Test
    fun `pull list failure surfaces the provider message`() = runTest(StandardTestDispatcher()) {
        val ui = signedIn()
        whenever(driveManager.listBackups()).thenReturn(Result.Error("quota exceeded"))

        actions(ui).pullBackup(this)
        advanceUntilIdle()

        assertThat(ui.value.userMessage)
            .isEqualTo(fakeSettingsString(R.string.settings_drive_msg_pull_failed, "quota exceeded"))
        assertThat(ui.value.driveIsBusy).isFalse()
    }

    @Test
    fun `pull list loading result maps to the loading reason`() = runTest(StandardTestDispatcher()) {
        val ui = signedIn()
        whenever(driveManager.listBackups()).thenReturn(Result.Loading)

        actions(ui).pullBackup(this)
        advanceUntilIdle()

        assertThat(ui.value.userMessage).isEqualTo(
            fakeSettingsString(
                R.string.settings_drive_msg_pull_failed,
                fakeSettingsString(R.string.settings_drive_reason_loading)
            )
        )
    }

    @Test
    fun `manage backups failure and empty list use distinct messages`() = runTest(StandardTestDispatcher()) {
        val ui = signedIn()
        whenever(driveManager.listBackups()).thenReturn(Result.Error("offline"))
        actions(ui).manageBackups(this)
        advanceUntilIdle()
        assertThat(ui.value.userMessage)
            .isEqualTo(fakeSettingsString(R.string.settings_drive_msg_manage_failed, "offline"))
        assertThat(ui.value.driveBackupManagementOptions).isEmpty()

        whenever(driveManager.listBackups()).thenReturn(Result.Success(emptyList()))
        actions(ui).manageBackups(this)
        advanceUntilIdle()
        assertThat(ui.value.userMessage).isEqualTo(fakeSettingsString(R.string.settings_drive_msg_no_backups_found))
        assertThat(ui.value.driveIsBusy).isFalse()
    }

    @Test
    fun `push fails with the credentials reason when credential read throws without a message`() =
        runTest(StandardTestDispatcher()) {
            val ui = signedIn()
            whenever(providerRepository.getAllProviderCredentials()).thenThrow(IllegalStateException())

            actions(ui).pushBackup(this)
            advanceUntilIdle()

            assertThat(ui.value.userMessage).isEqualTo(
                fakeSettingsString(
                    R.string.settings_drive_msg_push_failed,
                    fakeSettingsString(R.string.settings_drive_reason_credentials_unavailable)
                )
            )
            assertThat(ui.value.driveIsBusy).isFalse()
        }

    @Test
    fun `push error from the manager is reported and busy flag cleared`() = runTest(StandardTestDispatcher()) {
        val ui = signedIn()
        whenever(providerRepository.getAllProviderCredentials()).thenReturn(emptyList())
        whenever(driveManager.pushBackup(any(), any())).thenReturn(Result.Error("disk full"))

        actions(ui).pushBackup(this)
        advanceUntilIdle()

        assertThat(ui.value.userMessage)
            .isEqualTo(fakeSettingsString(R.string.settings_drive_msg_push_failed, "disk full"))
        assertThat(ui.value.driveIsBusy).isFalse()
    }

    @Test
    fun `complete sign in reports the account email or the generic message`() = runTest(StandardTestDispatcher()) {
        val ui = MutableStateFlow(SettingsUiState())
        whenever(driveManager.completeSignIn(anyOrNull())).thenReturn(Result.Success(DriveAccount(email = "me@example.com", displayName = "1")))
        actions(ui).completeSignIn(this, null)
        advanceUntilIdle()
        assertThat(ui.value.userMessage)
            .isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signed_in_as, "me@example.com"))

        whenever(driveManager.completeSignIn(anyOrNull())).thenReturn(Result.Success(DriveAccount(email = null, displayName = "1")))
        actions(ui).completeSignIn(this, null)
        advanceUntilIdle()
        assertThat(ui.value.userMessage).isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signed_in))
        assertThat(ui.value.driveIsBusy).isFalse()
    }

    @Test
    fun `complete sign in failure reports the reason`() = runTest(StandardTestDispatcher()) {
        val ui = MutableStateFlow(SettingsUiState())
        whenever(driveManager.completeSignIn(anyOrNull())).thenReturn(Result.Error("denied"))

        actions(ui).completeSignIn(this, null)
        advanceUntilIdle()

        assertThat(ui.value.userMessage)
            .isEqualTo(fakeSettingsString(R.string.settings_drive_msg_signin_failed, "denied"))
        assertThat(ui.value.driveIsBusy).isFalse()
    }
}
