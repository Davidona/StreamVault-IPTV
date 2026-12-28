package com.streamvault.data.provider

import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.repository.ProviderSnapshotRepository

/**
 * Snapshot for callers that only need the provider's type, settings or identity. The device can
 * lose the key of the stored password; that must not break work that never signs in, so the
 * password is blank then. Anything that signs in uses [ProviderSnapshotRepository.getSnapshot].
 */
internal suspend fun ProviderSnapshotRepository.getMetadataSnapshot(providerId: Long): ProviderSnapshot? = try {
    getSnapshot(providerId)
} catch (_: CredentialDecryptionException) {
    getSnapshotWithoutCredentials(providerId)
}

/** See [getMetadataSnapshot]. */
internal suspend fun ProviderCapabilityResolver.metadataSnapshot(providerId: Long): ProviderSnapshot? = try {
    snapshot(providerId)
} catch (_: CredentialDecryptionException) {
    snapshotWithoutCredentials(providerId)
}
