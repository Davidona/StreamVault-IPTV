package com.streamvault.app.plugins

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.PluginProviderOwnershipEntity
import com.streamvault.feature.system.api.StreamVaultPluginComponent
import com.streamvault.feature.system.api.StreamVaultPluginOwner
import org.junit.Test

class StreamVaultPluginOwnershipTest {
    @Test
    fun `manifest rename retains sole provider owned by the same component`() {
        val ownership = ownership(
            packageName = "com.example.plugin",
            serviceClassName = "PluginService",
            manifestId = "old-id",
            providerId = 42L
        )

        val selected = selectPluginOwnership(
            StreamVaultPluginOwner(
                "com.example.plugin",
                "PluginService",
                "new-id"
            ),
            listOf(ownership)
        )

        assertThat(selected).isEqualTo(ownership)
    }

    @Test
    fun `manifest rename never adopts an ambiguous component mapping`() {
        val owner = StreamVaultPluginOwner(
            "com.example.plugin",
            "PluginService",
            "new-id"
        )
        val ownerships = listOf(
            ownership(owner.packageName, owner.serviceClassName, "old-a", 41L),
            ownership(owner.packageName, owner.serviceClassName, "old-b", 42L)
        )

        assertThat(selectPluginOwnership(owner, ownerships)).isNull()
    }

    @Test
    fun `a renamed service takes over the provider of the service that is gone`() {
        val owner = StreamVaultPluginOwner("com.example.plugin", "NewPluginService", "shared-id")
        val old = ownership(owner.packageName, "OldPluginService", "shared-id", 42L)

        assertThat(selectRenamedServiceOwnership(owner, listOf(old), setOf(owner.component))).isEqualTo(old)
        // A second service of the same package that is still there keeps its own provider.
        val oldComponent = StreamVaultPluginComponent(old.packageName, old.serviceClassName)
        assertThat(selectRenamedServiceOwnership(owner, listOf(old), setOf(owner.component, oldComponent))).isNull()
        assertThat(selectRenamedServiceOwnership(owner, listOf(old.copy(manifestId = "other")), setOf(owner.component)))
            .isNull()
    }

    @Test
    fun `reconciliation keeps an installed plugin whose service no longer resolves`() {
        // A disabled app or a renamed service class: the package is still there.
        val ownership = ownership("com.example.plugin", "OldPluginService", "shared-id", 42L)

        val orphaned = orphanedPluginOwnerships(listOf(ownership)) { it == "com.example.plugin" }

        assertThat(orphaned).isEmpty()
    }

    @Test
    fun `reconciliation removes only ownership of an uninstalled package`() {
        val installed = ownership("com.example.installed", "PluginService", "shared-id", 41L)
        val removed = ownership("com.example.removed", "PluginService", "shared-id", 42L)

        val orphaned = orphanedPluginOwnerships(listOf(installed, removed)) { it == installed.packageName }

        assertThat(orphaned).containsExactly(removed)
    }

    @Test
    fun `a deleted provider is not imported again unless turning the plugin on never finished`() {
        assertThat(isPluginProviderRemovedByUser(pending = null, wasImported = true, hasOwnership = false)).isTrue()
        // Enabled before the import was remembered.
        assertThat(isPluginProviderRemovedByUser(pending = null, wasImported = false, hasOwnership = false)).isTrue()
        // A later refresh failed, and then the user deleted the provider.
        assertThat(isPluginProviderRemovedByUser(pending = true, wasImported = true, hasOwnership = false)).isTrue()
        // The process died or the import failed while turning the plugin on.
        assertThat(isPluginProviderRemovedByUser(pending = true, wasImported = false, hasOwnership = false)).isFalse()
        assertThat(isPluginProviderRemovedByUser(pending = null, wasImported = true, hasOwnership = true)).isFalse()
    }

    private fun ownership(
        packageName: String,
        serviceClassName: String,
        manifestId: String,
        providerId: Long
    ) = PluginProviderOwnershipEntity(
        packageName = packageName,
        serviceClassName = serviceClassName,
        manifestId = manifestId,
        providerId = providerId,
        createdAt = 1L
    )
}
