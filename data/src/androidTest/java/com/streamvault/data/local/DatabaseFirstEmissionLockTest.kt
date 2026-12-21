package com.streamvault.data.local

import android.content.Context
import android.os.SystemClock
import androidx.room.InvalidationTracker
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Plan H1/H2 (docs/startup-database-lock-plan.md): does a long write transaction on the shared
 * Room instance stop a screen's first Flow emission when nothing observed those tables before?
 *
 * Built like production: a file database in WAL mode on the framework open helper, one Room
 * instance shared by the "worker" holding the transaction and the "screen" collecting.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseFirstEmissionLockTest {
    private lateinit var context: Context
    private lateinit var db: StreamVaultDatabase
    private val dbName = "first-emission-lock-test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
        db = Room.databaseBuilder(context, StreamVaultDatabase::class.java, dbName)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
            .build()
        runBlocking {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Saved", type = ProviderType.M3U, isActive = true))
        }
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun firstEmission_waitsForAWriteTransaction_whenTablesWereNeverObserved() {
        val elapsed = holdWriteTransaction(HOLD_MS) { collectProviderListOnceMillis() }

        // H1: the provider list arrives only once the transaction ends.
        assertThat(elapsed).isAtLeast(HOLD_MS - TOLERANCE_MS)
    }

    @Test
    fun firstEmission_doesNotWait_whenTablesWereObservedBeforeTheTransaction() {
        db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(PROVIDER_TABLES) {
            override fun onInvalidated(tables: Set<String>) = Unit
        })

        val elapsed = holdWriteTransaction(HOLD_MS) { collectProviderListOnceMillis() }

        // H2: with triggers already set up, the read goes through a WAL reader connection.
        assertThat(elapsed).isLessThan(FAST_MS)
    }

    @Test
    fun firstEmission_doesNotWait_afterTheStartupWarmUp() {
        DatabaseObserverWarmUp.resetForTest()
        DatabaseObserverWarmUp.install(db)

        val elapsed = holdWriteTransaction(HOLD_MS) { collectProviderListOnceMillis() }

        // Fix B: the production warm-up gives the same result as H2.
        assertThat(elapsed).isLessThan(FAST_MS)
    }

    @Test
    fun warmUp_watchesScreenTables_butNotStagingOrSearchShadowTables() {
        val tables = DatabaseObserverWarmUp.watchedTables(db)

        assertThat(tables).containsAtLeast("providers", "provider_configs", "channels", "movies", "series", "favorites", "playback_history")
        assertThat(tables.filter { it.endsWith("_import_stage") || it.contains("_fts") || it.startsWith("room_") }).isEmpty()
    }

    /** Same four flows as ProviderObservationStreams.providers, collected until all have emitted. */
    private fun collectProviderListOnceMillis(): Long = runBlocking {
        withContext(Dispatchers.IO) {
            val started = SystemClock.elapsedRealtime()
            val snapshot = db.providerSnapshotDao()
            val providers = withTimeout(HOLD_MS * 4) {
                combine(
                    db.providerDao().getAll(),
                    snapshot.observeConfigs(),
                    snapshot.observeRuntimes(),
                    snapshot.observeStalkerPortalStates()
                ) { identities, _, _, _ -> identities }.first()
            }
            assertThat(providers.map { it.id }).containsExactly(1L)
            SystemClock.elapsedRealtime() - started
        }
    }

    /** Runs [block] while another thread holds the write transaction for [holdMs]. */
    private fun <T> holdWriteTransaction(holdMs: Long, block: () -> T): T {
        val acquired = CountDownLatch(1)
        val holder = Thread {
            val writable = db.openHelper.writableDatabase
            writable.beginTransaction()
            try {
                writable.execSQL("UPDATE providers SET name = name WHERE id = 1")
                acquired.countDown()
                SystemClock.sleep(holdMs)
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        }
        holder.start()
        assertThat(acquired.await(5, TimeUnit.SECONDS)).isTrue()
        try {
            return block()
        } finally {
            holder.join()
        }
    }

    private companion object {
        const val HOLD_MS = 3_000L
        const val TOLERANCE_MS = 500L
        const val FAST_MS = 1_000L
        val PROVIDER_TABLES = arrayOf(
            "providers",
            "provider_configs",
            "provider_account_runtime",
            "stalker_portal_state"
        )
    }
}
