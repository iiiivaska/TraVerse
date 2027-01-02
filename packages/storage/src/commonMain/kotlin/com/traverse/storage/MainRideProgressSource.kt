package com.traverse.storage

import app.cash.sqldelight.Query
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ConfirmedProgressProjection
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ConfirmedProgressSnapshot
import com.traverse.domain.territory.ConfirmedRide
import com.traverse.domain.territory.ConfirmedRideOpeningDelta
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
        val snapshot: ConfirmedProgressSnapshot? = null,
        val projection: ConfirmedProgressProjection? = null,
    )

    private val state = MutableStateFlow(Observation())
    private val rides = db.mainDatabaseQueries.selectConfirmedProgressRides(riderId.value)
    private val witnessedHexes = db.mainDatabaseQueries.selectConfirmedProgressHexIds(riderId.value)
    private val openingDeltas = db.mainDatabaseQueries.selectRideOpeningDeltasByRider(riderId.value)
    private val activeZones = db.mainDatabaseQueries.countActiveProgressPrivacyZones()
    private val revisionState = db.mainDatabaseQueries.selectProgressRevisionState()

    private val observationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val onDatabaseChange = Query.Listener {
            state.update { it.copy(request = it.request + 1, snapshot = null, projection = null) }
        }
        rides.addListener(onDatabaseChange)
        witnessedHexes.addListener(onDatabaseChange)
        openingDeltas.addListener(onDatabaseChange)
        activeZones.addListener(onDatabaseChange)
        revisionState.addListener(onDatabaseChange)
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
            rides.removeListener(onDatabaseChange)
            witnessedHexes.removeListener(onDatabaseChange)
            openingDeltas.removeListener(onDatabaseChange)
            activeZones.removeListener(onDatabaseChange)
            revisionState.removeListener(onDatabaseChange)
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
        val persistedRevision = revisionState.executeAsOneOrNull()
        val historyVersion = persistedRevision?.history_version ?: 0L
        val persistedPolicyVersion = persistedRevision?.policy_version ?: 0L
        // INVARIANT: an active zone needs the existing full-footprint policy, unavailable at this SQL boundary.
        val policy = persistedPolicyVersion.takeIf { activeZones.executeAsOne() == 0L }
        val revision = ConfirmedProgressRevision(
            historyVersion = historyVersion,
            discoveriesVersion = historyVersion,
            installedCoverageVersion = null,
            policyVersion = policy,
            ruleVersion = 1,
            h3Resolution = 10,
            observationVersion = observation.request,
        )
        val deltas = if (policy == null) {
            emptyList()
        } else {
            openingDeltas.executeAsList().mapNotNull { row ->
                if (row.policy_version != policy || row.history_version <= 0L) return@mapNotNull null
                val parsedRideId = UuidV7.parseOrNull(row.ride_id) ?: return@mapNotNull null
                val resolution = row.h3_resolution.toInt()
                if (resolution !in 0..15) return@mapNotNull null
                val creditedHexes = OpeningDeltaBlobCodec.decodeOrNull(row.credited_h3_blob, row.credited_hex_count)
                    ?: return@mapNotNull null
                val beforeRevision = ConfirmedProgressRevision(
                    historyVersion = row.history_version - 1L,
                    discoveriesVersion = row.history_version - 1L,
                    installedCoverageVersion = null,
                    policyVersion = row.policy_version,
                    ruleVersion = 1,
                    h3Resolution = resolution,
                )
                val afterRevision = beforeRevision.copy(
                    historyVersion = row.history_version,
                    discoveriesVersion = row.history_version,
                )
                ConfirmedRideOpeningDelta.afterDistinctCommit(
                    rideId = parsedRideId,
                    before = beforeRevision,
                    beforeDiscoveries = emptySet(),
                    after = afterRevision,
                    afterDiscoveries = creditedHexes,
                )
            }
        }
        ConfirmedProgressSnapshot(
            revision = revision,
            authorizedDiscoveries = policy?.let { witnessedHexes.executeAsList().mapTo(HashSet(), ::HexId) },
            installedAreas = null,
            confirmedRides = policy?.let { rides.executeAsList().map { ConfirmedRide(UuidV7(it.id), it.ended_at_ms) } },
            openingDeltas = deltas,
        )
    }
}
