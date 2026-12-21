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
 * `--es action theme --es theme light` switches the app theme (for screenshots).
 * `--el provider <id>` refreshes that provider instead of the active one.
 * With `--es action add_m3u --es url <playlist url>` it adds that M3U playlist as a provider (with
 * movie and series classification on), for the large-playlist runs.
 *
 * Guarded by android.permission.DUMP, so only adb (the shell user) can send it.
 */
class DebugDatabaseLockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getStringExtra(EXTRA_ACTION)) {
            ACTION_SYNC -> return startRefresh(context, intent.getLongExtra(EXTRA_PROVIDER, -1L))
            ACTION_THEME -> return setTheme(context, intent.getStringExtra(EXTRA_THEME).orEmpty())
            ACTION_ADD_M3U -> return addM3u(context, intent.getStringExtra(EXTRA_URL).orEmpty())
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

    private fun startRefresh(context: Context, requestedProviderId: Long) {
        val graph = EntryPointAccessors
            .fromApplication(context.applicationContext, XtreamSyncBenchmarkEntryPoint::class.java)
        Thread({
            kotlinx.coroutines.runBlocking {
                val providers = graph.database().providerDao().getAllSync()
                Log.i(TAG, "refresh: providers=${providers.map { "${it.id}:${it.type}" }}")
                val providerId = providers.firstOrNull { it.id == requestedProviderId }?.id
                    ?: providers.firstOrNull { it.isActive }?.id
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

    private fun setTheme(context: Context, value: String) {
        val theme = com.streamvault.domain.model.AppTheme.entries.firstOrNull { it.storageValue == value } ?: run {
            Log.w(TAG, "theme: unknown $value")
            return
        }
        val graph = EntryPointAccessors
            .fromApplication(context.applicationContext, XtreamSyncBenchmarkEntryPoint::class.java)
        kotlinx.coroutines.runBlocking { graph.preferences().setAppTheme(theme) }
        Log.i(TAG, "theme: set ${theme.storageValue}")
    }

    private fun addM3u(context: Context, url: String) {
        val graph = EntryPointAccessors
            .fromApplication(context.applicationContext, XtreamSyncBenchmarkEntryPoint::class.java)
        Thread({
            kotlinx.coroutines.runBlocking {
                val started = SystemClock.elapsedRealtime()
                Log.i(TAG, "add_m3u: started")
                val result = graph.setup().addM3u(
                    com.streamvault.domain.usecase.M3uProviderSetupCommand(
                        url = url,
                        name = "Large M3U",
                        m3uVodClassificationEnabled = true
                    )
                )
                Log.i(TAG, "add_m3u: finished result=${result::class.simpleName} after ${SystemClock.elapsedRealtime() - started}ms")
            }
        }, "debug-db-add-m3u").start()
    }

    private companion object {
        const val ACTION_ADD_M3U = "add_m3u"
        const val EXTRA_URL = "url"
        const val EXTRA_PROVIDER = "provider"
        const val ACTION_THEME = "theme"
        const val EXTRA_THEME = "theme"
        const val EXTRA_ACTION = "action"
        const val ACTION_SYNC = "sync"
        const val TAG = "DebugDatabaseLock"
        const val EXTRA_SECONDS = "seconds"
        const val DEFAULT_SECONDS = 60
        const val MAX_SECONDS = 600
    }
}
