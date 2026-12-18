package com.streamvault.app.plugins

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PluginPackageChangeFilterTest {
    @Test
    fun `unrelated package is ignored`() {
        assertThat(shouldReconcileForPackageChange(resolvesPluginService = false, isOwnedPackage = false)).isFalse()
    }

    @Test
    fun `plugin package triggers reconcile`() {
        assertThat(shouldReconcileForPackageChange(resolvesPluginService = true, isOwnedPackage = false)).isTrue()
    }

    @Test
    fun `owned package triggers reconcile even when service no longer resolves`() {
        assertThat(shouldReconcileForPackageChange(resolvesPluginService = false, isOwnedPackage = true)).isTrue()
    }
}
