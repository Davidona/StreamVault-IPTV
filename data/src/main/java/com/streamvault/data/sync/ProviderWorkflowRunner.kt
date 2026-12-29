package com.streamvault.data.sync

import android.database.sqlite.SQLiteException
import android.util.Log
import com.streamvault.data.local.dao.ProviderWorkflowDao
import com.streamvault.data.local.dao.ProviderWorkflowLease
import com.streamvault.data.local.entity.ProviderWorkflowPhase
import com.streamvault.data.local.entity.ProviderWorkflowReason
import com.streamvault.data.remote.jellyfin.JellyfinCatalogLimitException
import com.streamvault.data.remote.jellyfin.JellyfinItemLimitException
import com.streamvault.data.remote.jellyfin.JellyfinPaginationException
import com.streamvault.data.remote.jellyfin.JellyfinResponseTooLargeException
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ProviderWorkflowOutcome {
    /** Cooperative scheduling control, not a provider or network failure. */
    data object Deferred : ProviderWorkflowOutcome
    data class Success(
        val checkpoint: String? = null,
        val partial: Boolean = false
    ) : ProviderWorkflowOutcome

    data class Failure(
        val code: String,
        val message: String?,
        val cause: Throwable? = null,
        val retryable: Boolean = ProviderWorkFailureClassifier.isRetryable(cause)
    ) : ProviderWorkflowOutcome
}

enum class ProviderWorkflowDisposition {
    SUCCEEDED,
    RETRY,
    FAILED,
    BUSY,
    SUPERSEDED
}

object ProviderWorkFailureClassifier {
    fun isRetryable(error: Throwable?): Boolean = when (error) {
        is JellyfinPaginationException,
        is JellyfinCatalogLimitException,
        is JellyfinResponseTooLargeException,
        is JellyfinItemLimitException -> false
        is IOException -> true
        is SQLiteException -> error.message.orEmpty().contains("locked", ignoreCase = true) ||
            error.message.orEmpty().contains("busy", ignoreCase = true)
        else -> false
    }
}

/**
 * Executes one provider phase while maintaining its persisted lease.
 *
 * The Room generation/token checks are the authority. WorkManager uniqueness and the in-process
 * mutex remain useful admission controls, but neither is relied on to prove ownership.
 */
@Singleton
class ProviderWorkflowRunner @Inject constructor(
    private val workflowDao: ProviderWorkflowDao
) {
    /** Drops what an edit recovery that no longer applies left unfinished. */
    suspend fun closeObsoletePreparation(providerId: Long) {
        val now = System.currentTimeMillis()
        workflowDao.closeObsoletePreparation(providerId, now, now - STALE_HEARTBEAT_MILLIS)
    }

    suspend fun execute(
        providerId: Long,
        phase: ProviderWorkflowPhase,
        reason: ProviderWorkflowReason,
        force: Boolean = false,
        supersede: Boolean = false,
        priority: Int = 0,
        block: suspend () -> ProviderWorkflowOutcome
    ): ProviderWorkflowDisposition {
        val requestedAt = System.currentTimeMillis()
        val lease = workflowDao.acquire(
            providerId = providerId,
            phase = phase,
            reason = reason,
            token = UUID.randomUUID().toString(),
            now = requestedAt,
            leaseDurationMs = LEASE_DURATION_MILLIS,
            // request and claim share one threshold: a heartbeat queued behind a long finalize
            // must not be recovered as stale while the lease still counts as live.
            staleHeartbeatBefore = requestedAt - STALE_HEARTBEAT_MILLIS,
            supersede = supersede,
            priority = priority,
            force = force
        ) ?: return ProviderWorkflowDisposition.BUSY

        return try {
            val outcome = withContext(ProviderWorkflowExecutionContext(lease)) {
                runWithHeartbeat(lease, block)
            }
            publishOutcome(lease, outcome)
        } catch (lost: ProviderWorkflowLeaseLostException) {
            ProviderWorkflowDisposition.SUPERSEDED
        } catch (superseded: ProviderWorkflowSupersededException) {
            ProviderWorkflowDisposition.SUPERSEDED
        } catch (cancelled: CancellationException) {
            // Cancellation is owner control flow, not a provider failure. Leave the durable
            // lease running so the normal stale-lease recovery path can reclaim it without
            // publishing a retry/error/status update after the worker has stopped.
            throw cancelled
        } catch (error: Exception) {
            publishOutcome(
                lease,
                ProviderWorkflowOutcome.Failure(
                    code = error::class.java.simpleName.ifBlank { "UNEXPECTED" },
                    message = error.message,
                    cause = error
                )
            )
        }
    }

    private suspend fun runWithHeartbeat(
        lease: ProviderWorkflowLease,
        block: suspend () -> ProviderWorkflowOutcome
    ): ProviderWorkflowOutcome = coroutineScope {
        val heartbeat = launch {
            while (true) {
                delay(HEARTBEAT_INTERVAL_MILLIS)
                if (!renewLeaseTolerantOfBusyWriter(lease)) {
                    throw ProviderWorkflowLeaseLostException()
                }
            }
        }
        try {
            block()
        } finally {
            heartbeat.cancelAndJoin()
        }
    }

    /**
     * Returns false only when the lease row is definitely gone (renew affected 0 rows). A renewal
     * that throws, for example `database is locked` behind our own long catalog transaction
     * (SYNC-10), is retried on the next tick: the lease is long enough ([LEASE_DURATION_MILLIS])
     * to outlive the longest writer hold, so one failed or queued renewal must not kill the sync.
     */
    private suspend fun renewLeaseTolerantOfBusyWriter(lease: ProviderWorkflowLease): Boolean {
        val now = System.currentTimeMillis()
        return try {
            workflowDao.renewLease(
                providerId = lease.providerId,
                generation = lease.generation,
                phase = lease.phase,
                token = lease.token,
                now = now,
                expiresAt = now + LEASE_DURATION_MILLIS
            ) == 1
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Workflow lease renewal failed; retrying next heartbeat", error)
            true
        }
    }

    private suspend fun publishOutcome(
        lease: ProviderWorkflowLease,
        outcome: ProviderWorkflowOutcome
    ): ProviderWorkflowDisposition {
        val now = System.currentTimeMillis()
        return when (outcome) {
            ProviderWorkflowOutcome.Deferred -> if (workflowDao.defer(lease, now)) {
                ProviderWorkflowDisposition.RETRY
            } else ProviderWorkflowDisposition.SUPERSEDED
            is ProviderWorkflowOutcome.Success -> {
                if (
                    workflowDao.complete(
                        lease = lease,
                        now = now,
                        checkpoint = outcome.checkpoint,
                        partial = outcome.partial
                    )
                ) {
                    ProviderWorkflowDisposition.SUCCEEDED
                } else {
                    ProviderWorkflowDisposition.SUPERSEDED
                }
            }

            is ProviderWorkflowOutcome.Failure -> {
                val published = workflowDao.fail(
                    lease = lease,
                    now = now,
                    errorCode = outcome.code,
                    errorMessage = outcome.message,
                    retryable = outcome.retryable
                )
                when {
                    !published -> ProviderWorkflowDisposition.SUPERSEDED
                    outcome.retryable -> ProviderWorkflowDisposition.RETRY
                    else -> ProviderWorkflowDisposition.FAILED
                }
            }
        }
    }

    private class ProviderWorkflowLeaseLostException : IllegalStateException(
        "Provider workflow lease was superseded or reclaimed."
    )

    internal companion object {
        private const val TAG = "ProviderWorkflowRunner"
        const val HEARTBEAT_INTERVAL_MILLIS = 30_000L

        // Must outlive the longest writer hold by our own work (finalizeStagedImport, the M3U
        // re-key pass): a heartbeat queued behind that transaction cannot land, so another
        // worker would otherwise see a stale lease and start a second sync (SYNC-10).
        const val LEASE_DURATION_MILLIS = 10 * 60_000L
        const val STALE_HEARTBEAT_MILLIS = 10 * 60_000L
    }
}
