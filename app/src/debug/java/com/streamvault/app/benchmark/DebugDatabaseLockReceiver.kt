package com.streamvault.app.benchmark

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import dagger.hilt.android.EntryPointAccessors

/**
 * Debug-only harness for docs/startup-database-lock-plan.md: holds the database write lock the way
 * a long catalog commit does, so the startup stall can be reproduced on demand.
 *
 * adb shell am broadcast -n com.streamvault.app.debug/com.streamvault.app.benchmark.DebugDatabaseLockReceiver --ei seconds 60
 *
 * With `--es action sync` it instead starts a forced catalog refresh of the active provider in this
 * process, the way a worker does at power-on, so a screen can be opened while it commits.
 *
 * Guarded by android.permission.DUMP, so only adb (the shell user) can send it.
 */
class DebugDatabaseLockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra(EXTRA_ACTION) == ACTION_SYNC) {
            startRefresh(context)
            return
        }
        val seconds = intent.getIntExtra(EXTRA_SECONDS, DEFAULT_SECONDS).coerceIn(1, MAX_SECONDS)
        val database = EntryPointAccessors
            .fromApplication(context.applicationContext, XtreamSyncBenchmarkEntryPoint::class.java)
            .database()
        Thread({
            val writable = database.openHelper.writableDatabase
            val started = SystemClock.elapsedRealtime()
            writable.beginTransaction()
            try {
                // A real write, so the lock is held exactly like a catalog commit holds it.
                writable.execSQL("UPDATE providers SET name = name WHERE id = (SELECT MIN(id) FROM providers)")
                Log.i(TAG, "holding database write lock for ${seconds}s")
                SystemClock.sleep(seconds * 1_000L)
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
                Log.i(TAG, "released database write lock after ${SystemClock.elapsedRealtime() - started}ms")
            }
        }, "debug-db-lock").start()
    }

    private fun startRefresh(context: Context) {
        val graph = EntryPointAccessors
            .fromApplication(context.applicationContext, XtreamSyncBenchmarkEntryPoint::class.java)
        Thread({
            kotlinx.coroutines.runBlocking {
                val providerId = graph.database().providerDao().getAllSync().firstOrNull { it.isActive }?.id
                if (providerId == null) {
                    Log.w(TAG, "refresh: no active provider")
                    return@runBlocking
                }
                val started = SystemClock.elapsedRealtime()
                Log.i(TAG, "refresh: started provider=$providerId")
                val result = graph.sync().sync(providerId = providerId, force = true)
                Log.i(TAG, "refresh: finished provider=$providerId ok=${result.isSuccess} after ${SystemClock.elapsedRealtime() - started}ms")
            }
        }, "debug-db-refresh").start()
    }

    private companion object {
        const val EXTRA_ACTION = "action"
        const val ACTION_SYNC = "sync"
        const val TAG = "DebugDatabaseLock"
        const val EXTRA_SECONDS = "seconds"
        const val DEFAULT_SECONDS = 60
        const val MAX_SECONDS = 600
    }
}
