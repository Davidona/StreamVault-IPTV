package com.streamvault.data.sync

import com.streamvault.domain.model.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicLong

/**
 * Independent status lanes of one provider. Catalog and guide runs can overlap (Stalker guide work
 * only holds the guide lock), so each owns its own session and terminal slot.
 */
internal enum class SyncStateLane { CATALOG, GUIDE }

/** Identifies one provider sync run for status publication. */
internal data class SyncStateSession(
    val providerId: Long,
    val epoch: Long,
    val lane: SyncStateLane = SyncStateLane.CATALOG
)

internal class SyncStateTracker {
    private data class ProviderStateSnapshot(
        val state: SyncState,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private val scope = CoroutineScope(Dispatchers.Default)
    private val stateMachine = SyncStateMachine()
    private val nextEpoch = AtomicLong(0L)
    private val lock = Any()
    private val activeSessions = mutableMapOf<Pair<Long, SyncStateLane>, SyncStateSession>()
    private val laneSnapshots = mutableMapOf<Long, MutableMap<SyncStateLane, ProviderStateSnapshot>>()
    private val providerSnapshots = MutableStateFlow<Map<Long, ProviderStateSnapshot>>(emptyMap())

    val statesByProvider: StateFlow<Map<Long, SyncState>> = providerSnapshots
        .map { snapshots -> snapshots.mapValues { it.value.state } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun current(providerId: Long): SyncState = providerSnapshots.value[providerId]?.state ?: SyncState.Idle

    fun begin(providerId: Long, lane: SyncStateLane = SyncStateLane.CATALOG): SyncStateSession {
        val session = SyncStateSession(providerId, nextEpoch.incrementAndGet(), lane)
        synchronized(lock) {
            activeSessions[providerId to lane] = session
            // A new run supersedes finished results of lanes that are no longer live; a live
            // lane keeps its own state so overlapping runs cannot overwrite each other.
            laneSnapshots[providerId]?.keys?.removeAll { other ->
                other != lane && !activeSessions.containsKey(providerId to other)
            }
        }
        return session
    }

    /** Returns false when a stale run attempts to publish after replacement. */
    fun publish(session: SyncStateSession, state: SyncState): Boolean {
        synchronized(lock) {
            if (activeSessions[session.providerId to session.lane] != session) return false
            val lanes = laneSnapshots.getOrPut(session.providerId) { mutableMapOf() }
            val current = lanes[session.lane]?.state ?: SyncState.Idle
            lanes[session.lane] = ProviderStateSnapshot(stateMachine.transition(current, state))
            publishReported(session.providerId)
            return true
        }
    }

    fun finish(session: SyncStateSession) {
        synchronized(lock) {
            activeSessions.remove(session.providerId to session.lane, session)
        }
    }

    /** Clears only the given run's lane; other live lanes of the provider are untouched. */
    fun reset(session: SyncStateSession) {
        synchronized(lock) {
            if (!activeSessions.remove(session.providerId to session.lane, session)) return
            laneSnapshots[session.providerId]?.remove(session.lane)
            publishReported(session.providerId)
        }
    }

    fun reset(providerId: Long? = null) {
        synchronized(lock) {
            if (providerId == null) {
                activeSessions.clear()
                laneSnapshots.clear()
            } else {
                SyncStateLane.values().forEach { activeSessions.remove(providerId to it) }
                laneSnapshots.remove(providerId)
            }
            providerSnapshots.update { snapshots ->
                if (providerId == null) emptyMap() else snapshots - providerId
            }
        }
    }

    /**
     * Reported provider state: a running lane wins; otherwise the catalog result is preferred so a
     * guide Partial/Error cannot replace the catalog run's final outcome.
     */
    private fun publishReported(providerId: Long) {
        val lanes = laneSnapshots[providerId].orEmpty()
        val reported = lanes.values.filter { it.state is SyncState.Syncing }.maxByOrNull { it.updatedAt }
            ?: lanes[SyncStateLane.CATALOG]?.takeIf { it.state !is SyncState.Idle }
            ?: lanes[SyncStateLane.GUIDE]?.takeIf { it.state !is SyncState.Idle }
            ?: lanes.values.maxByOrNull { it.updatedAt }
        providerSnapshots.update { snapshots ->
            if (reported == null) snapshots - providerId else snapshots + (providerId to reported)
        }
    }
}
