package com.streamvault.app.trakt

import android.content.Context
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktFeaturePreferences
import com.streamvault.domain.trakt.TraktHistorySync
import com.streamvault.domain.trakt.TraktHistorySyncResult
import com.streamvault.domain.trakt.TraktSyncFailure
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Imports Trakt watch history (and uploads missing local completions) without the user opening
 * Settings. Runs every 12 hours while History import and upload is on, and once right after an
 * account is connected for the first time (see [TraktHistoryAutoSyncTrigger]).
 *
 * Uses the plain (Context, WorkerParameters) constructor so WorkManager's default factory can
 * create it; dependencies come from a Hilt [EntryPoint], like every other worker in the app.
 */
class TraktHistoryAutoSyncWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Entry {
        fun traktAccount(): TraktAccount
        fun traktHistorySync(): TraktHistorySync
        fun traktFeaturePreferences(): TraktFeaturePreferences
    }

    private class Dependencies(
        val account: TraktAccount,
        val sync: TraktHistorySync,
        val preferences: TraktFeaturePreferences
    )

    private var injected: Dependencies? = null

    internal constructor(
        context: Context,
        parameters: WorkerParameters,
        account: TraktAccount,
        sync: TraktHistorySync,
        preferences: TraktFeaturePreferences
    ) : this(context, parameters) {
        injected = Dependencies(account, sync, preferences)
    }

    private fun dependencies(): Dependencies = injected ?: EntryPointAccessors
        .fromApplication(applicationContext, Entry::class.java)
        .let { Dependencies(it.traktAccount(), it.traktHistorySync(), it.traktFeaturePreferences()) }
        .also { injected = it }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val deps = dependencies()
            if (!deps.preferences.historySyncEnabled.first()) return@withContext Result.success()
            var state = deps.account.state.value
            // A fresh process has not read the stored session yet; the username needs a profile read.
            if (!state.connected || state.username == null) {
                deps.account.load()
                state = deps.account.state.value
            }
            if (!state.connected) return@withContext Result.success()
            val username = state.username ?: return@withContext retryResult()
            var result = deps.sync.sync()
            // A marked season can be more than one upload takes.
            var rounds = 1
            while (result is TraktHistorySyncResult.Success && result.moreUploads && rounds < MAX_ROUNDS) {
                result = deps.sync.sync()
                rounds++
            }
            when (result) {
                is TraktHistorySyncResult.Success -> {
                    markImported(applicationContext, username)
                    Result.success()
                }
                is TraktHistorySyncResult.Failure ->
                    if (isRetryable(result.reason)) retryResult() else Result.success()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            retryResult()
        }
    }

    private fun retryResult() = if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()

    companion object {
        internal const val PERIODIC_WORK_NAME = "TraktHistoryAutoSync"
        internal const val NOW_WORK_NAME = "TraktHistoryAutoSyncNow"
        private const val PREFS = "trakt_history_auto_sync"
        private const val KEY_IMPORTED_ACCOUNT = "imported_account"
        private const val INTERVAL_HOURS = 12L
        internal const val AFTER_MARK_WORK_NAME = "TraktHistoryAutoSyncAfterMark"
        private const val AFTER_MARK_DELAY_SECONDS = 60L
        private const val MAX_RETRIES = 3
        private const val MAX_ROUNDS = 5

        /** Network failures are worth retrying; a signed-out account, incognito or an oversized history are not. */
        internal fun isRetryable(reason: TraktSyncFailure): Boolean = when (reason) {
            TraktSyncFailure.READ_FAILED,
            TraktSyncFailure.IMPORT_FAILED,
            TraktSyncFailure.UPLOAD_FAILED -> true
            TraktSyncFailure.DISCONNECTED,
            TraktSyncFailure.ACCOUNT_CHANGED,
            TraktSyncFailure.READ_LIMIT,
            TraktSyncFailure.INCOGNITO -> false
        }

        /** Whether a full import has finished for this Trakt account on this device. */
        internal fun hasImported(context: Context, username: String): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_IMPORTED_ACCOUNT, null) == accountKey(username)

        internal fun markImported(context: Context, username: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit(commit = true) { putString(KEY_IMPORTED_ACCOUNT, accountKey(username)) }
        }

        private fun accountKey(username: String): String = MessageDigest.getInstance("SHA-256")
            .digest(username.trim().lowercase(Locale.ROOT).toByteArray())
            .joinToString("") { "%02x".format(it) }

        private fun networkConstraints() =
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enqueuePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<TraktHistoryAutoSyncWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
                    .setConstraints(networkConstraints())
                    .build()
            )
        }

        /** After titles were marked by hand. Every further mark starts the wait again, so a series of them is one sync. */
        fun enqueueAfterMark(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                AFTER_MARK_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<TraktHistoryAutoSyncWorker>()
                    .setConstraints(networkConstraints())
                    .setInitialDelay(AFTER_MARK_DELAY_SECONDS, TimeUnit.SECONDS)
                    .build()
            )
        }

        fun enqueueNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<TraktHistoryAutoSyncWorker>()
                    .setConstraints(networkConstraints())
                    .build()
            )
        }
    }
}
