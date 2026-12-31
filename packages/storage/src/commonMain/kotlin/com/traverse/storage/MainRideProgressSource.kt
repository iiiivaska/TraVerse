package com.traverse.storage

import app.cash.sqldelight.Query
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ConfirmedProgressProjection
import com.traverse.domain.territory.ConfirmedProgressSnapshot
import com.traverse.domain.territory.ConfirmedRide
import com.traverse.storage.db.main.MainDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

class MainRideProgressSource internal constructor(
    private val db: MainDatabase,
    riderId: UuidV7,
    scope: CoroutineScope,
) {
    private data class Observation(
        val request: Long = 0,
        val history: Long = 0,
        val policy: Long = 0,
        val snapshot: ConfirmedProgressSnapshot? = null,
        val projection: ConfirmedProgressProjection? = null,
    )

    private val state = MutableStateFlow(Observation())
    private val rides = db.mainDatabaseQueries.selectConfirmedProgressRides(riderId.value)
    private val witnessedHexes = db.mainDatabaseQueries.selectConfirmedProgressHexIds(riderId.value)
    private val activeZones = db.mainDatabaseQueries.countActiveProgressPrivacyZones()

    private val observationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val onRideCommit = Query.Listener {
            state.update { it.copy(request = it.request + 1, history = it.history + 1, snapshot = null, projection = null) }
        }
        val onPolicyCommit = Query.Listener {
            state.update { it.copy(request = it.request + 1, policy = it.policy + 1, snapshot = null, projection = null) }
        }
        witnessedHexes.addListener(onRideCommit)
        activeZones.addListener(onPolicyCommit)
        try {
            yield()
            state.map { it.request }.distinctUntilChanged().collect { request ->
                val observation = state.value
                if (observation.request != request) return@collect
                val snapshot = try {
                    readSnapshot(observation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                val projection = snapshot?.project()
                ensureActive()
                state.update { if (it.request == request) it.copy(snapshot = snapshot, projection = projection) else it }
            }
        } finally {
            witnessedHexes.removeListener(onRideCommit)
            activeZones.removeListener(onPolicyCommit)
            state.update { it.copy(snapshot = null, projection = null) }
        }
    }

    fun currentSnapshot(): ConfirmedProgressSnapshot? = state.value.snapshot

    fun currentProjection(): ConfirmedProgressProjection? = state.value.projection

    val projectionRevisions = state.map { it.projection?.revision }.distinctUntilChanged()

    internal suspend fun observeProjectionChanges(onChange: () -> Unit) {
        projectionRevisions.collect { onChange() }
    }

    fun close() {
        observationJob.cancel()
        requestRefresh()
    }

    internal suspend fun closeAndJoin() {
        close()
        observationJob.join()
    }

    fun requestRefresh() {
        state.update { it.copy(request = it.request + 1, snapshot = null, projection = null) }
    }

    private fun readSnapshot(observation: Observation): ConfirmedProgressSnapshot = db.transactionWithResult {
        // INVARIANT: an active zone needs the existing full-footprint policy, unavailable at this SQL boundary.
        val policy = observation.policy.takeIf { activeZones.executeAsOne() == 0L }
        val revision = ConfirmedProgressRevision(
            historyVersion = observation.history,
            discoveriesVersion = observation.history,
            installedCoverageVersion = null,
            policyVersion = policy,
            ruleVersion = 1,
            h3Resolution = 10,
            observationVersion = observation.request,
        )
        ConfirmedProgressSnapshot(
            revision = revision,
            authorizedDiscoveries = policy?.let { witnessedHexes.executeAsList().mapTo(HashSet(), ::HexId) },
            installedAreas = null,
            confirmedRides = policy?.let { rides.executeAsList().map { ConfirmedRide(UuidV7(it.id), it.ended_at_ms) } },
            openingDeltas = emptyList(),
        )
    }
}
