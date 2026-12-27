package com.streamvault.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.model.LiveChannelOrderScope
import com.streamvault.domain.repository.LiveChannelOrderSaveResult
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LiveChannelOrderRepositoryImplTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `identity migration copy preserves every scope and is retryable`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "identity-copy.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("combined:legacy-combined-1", "live:all")
        val target = old.copy(sourceKey = "combined:new-uuid")
        repository.reconcileCompleteCatalog(old.sourceKey, mapOf(old.categoryKey to listOf("stream:1", "stream:2")))
        val initial = repository.observe(old).first()
        repository.save(old, initial.revision, initial.copy(mode = LiveChannelOrderMode.MANUAL, manualKeys = listOf("stream:2", "stream:1")))
        repository.initializeIfAbsent(old.copy(categoryKey = "live:favorites"), LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:1")))
        repository.migrateSourceIdentity(old.sourceKey, target.sourceKey)
        repository.migrateSourceIdentity(old.sourceKey, target.sourceKey)
        assertThat(repository.observe(target).first()).isEqualTo(repository.observe(old).first())
        assertThat(repository.observe(target.copy(categoryKey = "live:favorites")).first())
            .isEqualTo(repository.observe(old.copy(categoryKey = "live:favorites")).first())
        val afterCopy = repository.observe(old).first()
        val moved = afterCopy.copy(manualKeys = listOf("stream:1", "stream:2"))
        assertThat(repository.save(old, afterCopy.revision, moved)).isInstanceOf(LiveChannelOrderSaveResult.Saved::class.java)
        repository.migrateSourceIdentity(old.sourceKey, target.sourceKey)
        assertThat(repository.observe(target).first().manualKeys).containsExactly("stream:1", "stream:2").inOrder()
    }

    @Test fun `provider identity migration keeps manual order readable under new identity`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "provider-edit.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("provider:old", "live:7")
        val edited = old.copy(sourceKey = "provider:new")
        repository.initializeIfAbsent(old, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:2", "stream:1")))
        repository.migrateSourceIdentity(old.sourceKey, edited.sourceKey)
        assertThat(repository.hasSavedOrder(edited)).isTrue()
        assertThat(repository.observe(edited).first().manualKeys).containsExactly("stream:2", "stream:1").inOrder()
    }

    @Test fun `same-named categories start from the saved order and then keep their own`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "same-named.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val shared = LiveChannelOrderScope("combined:profile", "live:category:a › news")
        val first = shared.copy(categoryKey = shared.categoryKey + "\u0000provider:one:1")
        val second = shared.copy(categoryKey = shared.categoryKey + "\u0000provider:two:1")
        val names = mapOf(shared.categoryKey to listOf(first.categoryKey, second.categoryKey))
        val old = LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("provider:two|stream:1", "provider:one|stream:1"))
        repository.initializeIfAbsent(shared, old)

        repository.settleCategoryScopes(shared.sourceKey, names)
        assertThat(repository.observe(first).first().manualKeys).isEqualTo(old.manualKeys)
        assertThat(repository.observe(second).first().mode).isEqualTo(LiveChannelOrderMode.MANUAL)

        val current = repository.observe(second).first()
        repository.save(second, current.revision, current.copy(mode = LiveChannelOrderMode.TITLE_DESC))
        repository.settleCategoryScopes(shared.sourceKey, names)
        assertThat(repository.observe(first).first().mode).isEqualTo(LiveChannelOrderMode.MANUAL)
        assertThat(repository.observe(second).first().mode).isEqualTo(LiveChannelOrderMode.TITLE_DESC)

        // One category left with the name: its own order goes back under the name.
        repository.settleCategoryScopes(shared.sourceKey, mapOf(shared.categoryKey to listOf(second.categoryKey)))
        assertThat(repository.observe(shared).first().mode).isEqualTo(LiveChannelOrderMode.TITLE_DESC)
        assertThat(repository.hasSavedOrder(second)).isFalse()
        assertThat(repository.observe(first).first().mode).isEqualTo(LiveChannelOrderMode.MANUAL)
    }

    @Test fun `a later choice under the name is not copied to a category that had none`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "no-old.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val shared = LiveChannelOrderScope("combined:profile", "live:category:a › news")
        val names = mapOf(shared.categoryKey to listOf("${shared.categoryKey}\u0000p:1", "${shared.categoryKey}\u0000p:2"))
        repository.settleCategoryScopes(shared.sourceKey, names)
        repository.initializeIfAbsent(shared, LiveChannelOrder(LiveChannelOrderMode.TITLE_ASC))
        repository.settleCategoryScopes(shared.sourceKey, names)
        assertThat(repository.observe(shared.copy(categoryKey = "${shared.categoryKey}\u0000p:2")).first().mode)
            .isEqualTo(LiveChannelOrderMode.USE_DEFAULT)
    }

    @Test fun `deleted provider and combined source leave no orders behind`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "removal.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val order = LiveChannelOrder(LiveChannelOrderMode.TITLE_ASC)
        val own = LiveChannelOrderScope("provider:one", "live:7")
        val combinedOne = LiveChannelOrderScope("combined:profile", "live:category:a › news\u0000provider:one:7")
        val combinedTwo = LiveChannelOrderScope("combined:profile", "live:category:a › news\u0000provider:two:7")
        listOf(own, combinedOne, combinedTwo).forEach { repository.initializeIfAbsent(it, order) }

        repository.removeProvider("provider:one")
        assertThat(repository.hasSavedOrder(own)).isFalse()
        assertThat(repository.hasSavedOrder(combinedOne)).isFalse()
        assertThat(repository.hasSavedOrder(combinedTwo)).isTrue()

        repository.removeSource("combined:profile")
        assertThat(store.data.first().asMap()).isEmpty()
    }

    @Test fun `changed provider identity keeps the order of its same-named category`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "own-identity.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("combined:profile", "live:category:a › news\u0000provider:old:7")
        repository.initializeIfAbsent(old, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("provider:old|stream:1")))
        repository.migrateMemberIdentity("provider:old", "provider:new")
        val moved = old.copy(categoryKey = "live:category:a › news\u0000provider:new:7")
        assertThat(repository.observe(moved).first().manualKeys).containsExactly("provider:new|stream:1")
        assertThat(repository.hasSavedOrder(old)).isFalse()
    }

    @Test fun `member identity migration rewrites combined keys only for the edited provider`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "member-edit.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val combined = LiveChannelOrderScope("combined:profile", "live:all")
        repository.initializeIfAbsent(
            combined,
            LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("provider:old|stream:1", "provider:other|stream:1", "provider:old|stream:2"))
        )
        repository.migrateMemberIdentity("provider:old", "provider:new")
        repository.migrateMemberIdentity("provider:old", "provider:new")
        assertThat(repository.observe(combined).first().manualKeys)
            .containsExactly("provider:new|stream:1", "provider:other|stream:1", "provider:new|stream:2").inOrder()
    }

    @Test fun `renamed provider keeps the channel order of its combined categories`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "provider-rename.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("combined:a", "live:category:joe@server:8080 › news")
        val other = LiveChannelOrderScope("combined:a", "live:category:bravo › news")
        repository.initializeIfAbsent(old, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("b", "a")))
        repository.initializeIfAbsent(other, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("c")))
        repeat(2) { repository.migrateCombinedProviderName("Joe@server:8080", "Server") }
        val renamed = repository.observe(old.copy(categoryKey = "live:category:server › news")).first()
        assertThat(renamed.mode).isEqualTo(LiveChannelOrderMode.MANUAL)
        assertThat(renamed.manualKeys).containsExactly("b", "a").inOrder()
        assertThat(repository.observe(other).first().manualKeys).containsExactly("c")
    }

    @Test fun `duplicate source copy preserves scopes and retry does not overwrite edits`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "duplicate-source.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("combined:legacy-combined-1", "live:all")
        val target = old.copy(sourceKey = "combined:copy")
        repository.initializeIfAbsent(old, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("a", "b")))
        repository.copySourceIdentity(old.sourceKey, target.sourceKey)
        val copied = repository.observe(target).first()
        assertThat(copied).isEqualTo(repository.observe(old).first())
        repository.save(target, copied.revision, copied.copy(manualKeys = listOf("b", "a")))
        repository.copySourceIdentity(old.sourceKey, target.sourceKey)
        assertThat(repository.observe(target).first().manualKeys).containsExactly("b", "a").inOrder()
        assertThat(repository.observe(old).first().manualKeys).containsExactly("a", "b").inOrder()
    }

    @Test fun `identity migration refuses to overwrite a destination order`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "identity-conflict.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val old = LiveChannelOrderScope("combined:legacy-combined-1", "live:all")
        val target = old.copy(sourceKey = "combined:existing")
        repository.initializeIfAbsent(old, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:1")))
        repository.initializeIfAbsent(target, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:2")))
        assertThat(runCatching { repository.migrateSourceIdentity(old.sourceKey, target.sourceKey) }.isFailure).isTrue()
        assertThat(repository.observe(old).first().manualKeys).containsExactly("stream:1")
        assertThat(repository.observe(target).first().manualKeys).containsExactly("stream:2")
    }

    @Test fun `mode sequence and revision persist together and scopes stay isolated`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "orders.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val scope = LiveChannelOrderScope("provider:one", "category:news")
        val manual = LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("remote:3", "remote:1"))
        assertThat(repository.save(scope, 0, manual)).isEqualTo(LiveChannelOrderSaveResult.Saved(manual.copy(revision = 1)))
        val reloaded = LiveChannelOrderRepositoryImpl(store).observe(scope).first()
        assertThat(reloaded).isEqualTo(manual.copy(revision = 1))
        assertThat(repository.observe(scope.copy(sourceKey = "provider:two")).first()).isEqualTo(LiveChannelOrder())
        assertThat(repository.observe(scope.copy(categoryKey = "category:sports")).first()).isEqualTo(LiveChannelOrder())
        repository.save(scope, 1, reloaded.copy(mode = LiveChannelOrderMode.USE_DEFAULT))
        assertThat(repository.observe(scope).first().manualKeys).isEqualTo(manual.manualKeys)
    }

    @Test fun `concurrent editors cannot silently overwrite and unchanged saves do not bump revision`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "race.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val scope = LiveChannelOrderScope("source", "category")
        assertThat(repository.save(scope, 0, LiveChannelOrder())).isEqualTo(LiveChannelOrderSaveResult.Saved(LiveChannelOrder()))
        val first = async { repository.save(scope, 0, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("a", "b"))) }
        val second = async { repository.save(scope, 0, LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("b", "a"))) }
        val results = listOf(first.await(), second.await())
        assertThat(results.filterIsInstance<LiveChannelOrderSaveResult.Saved>()).hasSize(1)
        assertThat(results.filterIsInstance<LiveChannelOrderSaveResult.Conflict>()).hasSize(1)
        assertThat(repository.observe(scope).first().revision).isEqualTo(1)
    }

    @Test fun `complete catalog reconciliation prunes removals and appends new members after saved slots`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "reconcile.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val scope = LiveChannelOrderScope("provider:one", "live:news")
        repository.reconcileCompleteCatalog(scope.sourceKey, mapOf(scope.categoryKey to listOf("stream:1", "stream:2", "stream:3")))

        val beforeSave = repository.observe(scope).first()
        assertThat(beforeSave.catalogRevision).isNotNull()
        val saved = repository.save(
            scope,
            beforeSave.revision,
            beforeSave.copy(mode = LiveChannelOrderMode.MANUAL, manualKeys = listOf("stream:3", "stream:1", "stream:2"))
        ) as LiveChannelOrderSaveResult.Saved
        repository.reconcileCompleteCatalog(scope.sourceKey, mapOf(scope.categoryKey to listOf("stream:1", "stream:3", "stream:4")))

        val reconciled = repository.observe(scope).first()
        assertThat(reconciled.manualKeys).containsExactly("stream:3", "stream:1", "stream:4").inOrder()
        assertThat(reconciled.revision).isEqualTo(saved.order.revision + 1)
        assertThat(reconciled.catalogRevision).isNotEqualTo(saved.order.catalogRevision)

        val staleSave = repository.save(scope, saved.order.revision, saved.order.copy(manualKeys = listOf("stream:2", "stream:1")))
        assertThat(staleSave).isInstanceOf(LiveChannelOrderSaveResult.Conflict::class.java)

        repository.reconcileCompleteCatalog(scope.sourceKey, mapOf(scope.categoryKey to listOf("stream:2", "stream:1", "stream:3", "stream:4")))
        assertThat(repository.observe(scope).first().manualKeys)
            .containsExactly("stream:3", "stream:1", "stream:4", "stream:2").inOrder()
    }

    @Test fun `catalog revision rejects stale drafts even when the saved sequence did not change`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "catalog-conflict.preferences_pb") }
        val repository = LiveChannelOrderRepositoryImpl(store)
        val scope = LiveChannelOrderScope("provider:two", "live:all")
        val staleDraft = repository.observe(scope).first()
        repository.reconcileCompleteCatalog(scope.sourceKey, mapOf(scope.categoryKey to listOf("stream:7", "stream:8")))

        val result = repository.save(
            scope,
            staleDraft.revision,
            staleDraft.copy(mode = LiveChannelOrderMode.MANUAL, manualKeys = listOf("stream:8", "stream:7"))
        )

        assertThat(result).isInstanceOf(LiveChannelOrderSaveResult.Conflict::class.java)
        assertThat((result as LiveChannelOrderSaveResult.Conflict).current.catalogRevision).isNotNull()
    }
}
