package com.traverse.presentation.testsupport

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.Route
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.EntitlementProvider
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RecordingSessionStatusPort
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.QuotaTransactions
import com.traverse.domain.ports.StoragePort

internal class FakeClock(var currentMs: Long = 1_700_000_000_000L) : Clock {
    override fun nowEpochMs(): Long = currentMs

    fun advanceBy(deltaMs: Long) {
        currentMs += deltaMs
    }
}

internal class FakeRedactorPort : RedactorPort {
    private val coordRegex = Regex("""-?\d{1,3}\.\d{3,}""")
    val redactedInputs: MutableList<String> = mutableListOf()

    override fun redactMessage(raw: String): String {
        redactedInputs += raw
        return raw.replace(coordRegex, "[REDACTED_COORD]")
    }

    override fun redactAttributes(attributes: Map<String, String>): Map<String, String> =
        attributes.mapValues { (_, v) -> redactMessage(v) }
}

internal open class FakeStoragePort : StoragePort, QuotaTransactions {
    val rides = linkedMapOf<UuidV7, Ride>()
    val bikes = linkedMapOf<UuidV7, Bike>()
    val maintenanceSchedules = linkedMapOf<UuidV7, MaintenanceSchedule>()
    val privacyZones = linkedMapOf<UuidV7, PrivacyZone>()
    val regionPacks = linkedMapOf<String, RegionPack>()
    var entitlementState: PersistedEntitlementState = PersistedEntitlementState()
    var quotaState: QuotaState = QuotaState()

    var saveRideCalls: Int = 0
    var ingestRideCalls: Int = 0
    var savePrivacyZoneCalls: Int = 0
    var onSaveRide: (suspend (Ride) -> Unit)? = null
    var onSavePrivacyZone: (suspend (PrivacyZone) -> Unit)? = null
    var onGetAllPrivacyZones: (suspend () -> Unit)? = null
    var onGetAllBikes: (suspend () -> Unit)? = null
    var onGetLiveUnlockedHexes: (suspend () -> Unit)? = null
    var onGetRideById: (suspend (UuidV7) -> Unit)? = null
    var onIngestRide: (suspend (Ride) -> Unit)? = null
    var onGetEntitlementState: (suspend () -> Unit)? = null

    override suspend fun saveRide(ride: Ride) {
        onSaveRide?.invoke(ride)
        saveRideCalls++
        rides[ride.id] = ride
    }

    override suspend fun ingestRideWithDeduplication(
        incoming: Ride,
        deduplicator: MultiSourceDeduplicator,
    ): DeduplicationDecision {
        onIngestRide?.invoke(incoming)
        ingestRideCalls++
        val decision = deduplicator.evaluate(incoming, rides.values.toList())
        when (decision) {
            is DeduplicationDecision.KeepAsDistinct -> {
                rides[decision.incomingRide.id] = decision.incomingRide
                if (!decision.incomingRide.provenance.sourceProvider.isHealthKit) {
                    adjustBikeDistance(decision.incomingRide.bikeId, decision.incomingRide.distanceMeters)
                }
            }
            is DeduplicationDecision.IdempotentUpdate -> {
                rides[decision.incomingRide.id] = decision.incomingRide
                if (!decision.existingRide.provenance.sourceProvider.isHealthKit &&
                    !decision.incomingRide.provenance.sourceProvider.isHealthKit
                ) {
                    adjustBikeDistance(decision.existingRide.bikeId, -decision.existingRide.distanceMeters)
                    adjustBikeDistance(decision.incomingRide.bikeId, decision.incomingRide.distanceMeters)
                }
            }
            is DeduplicationDecision.MergeDuplicate -> {
                if (decision.upgradedExistingRide) {
                    rides.remove(decision.loser.id)
                    rides[decision.winner.id] = decision.winner
                    if (!decision.loser.provenance.sourceProvider.isHealthKit) {
                        adjustBikeDistance(decision.loser.bikeId, -decision.loser.distanceMeters)
                    }
                    if (!decision.winner.provenance.sourceProvider.isHealthKit) {
                        adjustBikeDistance(decision.winner.bikeId, decision.winner.distanceMeters)
                    }
                }
            }
            is DeduplicationDecision.SkipSelfWrite -> Unit
        }
        return decision
    }

    private fun adjustBikeDistance(bikeId: UuidV7?, deltaMeters: Double) {
        val id = bikeId ?: return
        val existing = bikes[id] ?: return
        bikes[id] = existing.copy(
            cumulativeDistanceMeters = (existing.cumulativeDistanceMeters + deltaMeters).coerceAtLeast(0.0),
        )
    }

    override suspend fun getRideById(rideId: UuidV7): Ride? {
        onGetRideById?.invoke(rideId)
        return rides[rideId]
    }

    override suspend fun getAllRides(): List<Ride> = rides.values.toList()

    override suspend fun getMainRidesOnly(): List<Ride> =
        rides.values.filter { !it.provenance.sourceProvider.isHealthKit }

    override suspend fun getHealthKitRidesOnly(): List<Ride> =
        rides.values.filter { it.provenance.sourceProvider.isHealthKit }

    override suspend fun deleteRide(rideId: UuidV7): Boolean = rides.remove(rideId) != null

    override suspend fun saveBike(bike: Bike) {
        bikes[bike.id] = bike
    }

    override suspend fun getBikeById(bikeId: UuidV7): Bike? = bikes[bikeId]

    override suspend fun getAllBikes(): List<Bike> {
        onGetAllBikes?.invoke()
        return bikes.values.toList()
    }

    override suspend fun deleteBike(bikeId: UuidV7): Boolean = bikes.remove(bikeId) != null

    override suspend fun updateRideMetadata(rideId: UuidV7, title: String?, bikeId: UuidV7?): Boolean {
        val existing = rides[rideId] ?: return false
        rides[rideId] = existing.copy(title = title, bikeId = bikeId)
        return true
    }

    override suspend fun saveMaintenanceSchedule(schedule: MaintenanceSchedule) {
        maintenanceSchedules[schedule.id] = schedule
    }

    override suspend fun getAllMaintenanceSchedules(): List<MaintenanceSchedule> =
        maintenanceSchedules.values.toList()

    override suspend fun getMaintenanceSchedulesForBike(bikeId: UuidV7): List<MaintenanceSchedule> =
        maintenanceSchedules.values.filter { it.bikeId == bikeId }

    override suspend fun deleteMaintenanceSchedule(scheduleId: UuidV7): Boolean =
        maintenanceSchedules.remove(scheduleId) != null

    override suspend fun deleteMaintenanceSchedulesForBike(bikeId: UuidV7) {
        maintenanceSchedules.values.removeAll { it.bikeId == bikeId }
    }

    override suspend fun savePrivacyZone(zone: PrivacyZone) {
        onSavePrivacyZone?.invoke(zone)
        savePrivacyZoneCalls++
        privacyZones[zone.id] = zone
    }

    override suspend fun getAllPrivacyZones(): List<PrivacyZone> {
        onGetAllPrivacyZones?.invoke()
        return privacyZones.values.toList()
    }

    override suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean = privacyZones.remove(zoneId) != null

    override suspend fun saveRegionPack(pack: RegionPack) {
        regionPacks[pack.packId] = pack
    }

    override suspend fun getAllRegionPacks(): List<RegionPack> = regionPacks.values.toList()

    override suspend fun saveEntitlementState(state: PersistedEntitlementState) {
        entitlementState = state
    }

    override suspend fun getEntitlementState(): PersistedEntitlementState {
        onGetEntitlementState?.invoke()
        return entitlementState
    }

    override suspend fun saveQuotaState(state: QuotaState) {
        quotaState = state
    }

    override suspend fun getQuotaState(): QuotaState = quotaState

    override fun editQuota(transform: (QuotaState, PersistedEntitlementState) -> QuotaState): QuotaState =
        transform(quotaState, entitlementState).also { quotaState = it }

    override suspend fun getLiveUnlockedHexes(): Set<Hex> {
        onGetLiveUnlockedHexes?.invoke()
        return rebuildUnlockedHexes()
    }

    override suspend fun rebuildUnlockedHexes(): Set<Hex> {
        val masks = linkedMapOf<HexId, Int>()
        val earliest = linkedMapOf<HexId, Long>()
        for (ride in rides.values) {
            val bit = ride.provenance.sourceProvider.provenanceBit
            for (hexId in ride.unlockedHexIds) {
                masks[hexId] = (masks[hexId] ?: 0) or bit
                val prev = earliest[hexId]
                if (prev == null || ride.startedAtMs < prev) {
                    earliest[hexId] = ride.startedAtMs
                }
            }
        }
        return masks.entries.mapTo(LinkedHashSet()) { (id, mask) ->
            Hex(id = id, firstUnlockedAtMs = earliest[id] ?: 0L, provenanceBitmask = mask)
        }
    }

    override suspend fun deleteAllHealthKitData() {
        val hkIds = rides.values.filter { it.provenance.sourceProvider.isHealthKit }.map { it.id }
        hkIds.forEach { rides.remove(it) }
    }
}

internal class FakeRecordingPort : RecordingPort, RecordingSessionStatusPort {
    var startRideCalls: Int = 0
    var appendFixCalls: Int = 0
    var finalizeRideCalls: Int = 0
    var startResult: Boolean = true
    var appendResult: Boolean = true
    var onStartRide: (suspend (UuidV7) -> Boolean)? = null
    var onAppendFix: (suspend (UuidV7, TrackPoint) -> Boolean)? = null
    var onFinalizeRide: (suspend (UuidV7) -> Track?)? = null

    private val recordedSegments = linkedMapOf<UuidV7, MutableList<TrackPoint>>()
    private val openRides = mutableSetOf<UuidV7>()

    override suspend fun isSessionOpen(rideId: UuidV7): Boolean = rideId in openRides

    override suspend fun startRide(rideId: UuidV7): Boolean {
        startRideCalls++
        val custom = onStartRide
        val ok = if (custom != null) custom(rideId) else startResult
        if (ok) {
            openRides.add(rideId)
            recordedSegments.getOrPut(rideId) { mutableListOf() }
        }
        return ok
    }

    override suspend fun appendFix(rideId: UuidV7, point: TrackPoint): Boolean {
        appendFixCalls++
        if (rideId !in openRides) return false
        val custom = onAppendFix
        val ok = if (custom != null) custom(rideId, point) else appendResult
        if (ok) {
            recordedSegments.getOrPut(rideId) { mutableListOf() }.add(point)
        }
        return ok
    }

    override suspend fun finalizeRide(rideId: UuidV7): Track? {
        finalizeRideCalls++
        val custom = onFinalizeRide
        if (custom != null) return custom(rideId).also { openRides.remove(rideId) }
        openRides.remove(rideId)
        val pts = recordedSegments[rideId] ?: return null
        return Track(
            id = UuidV7.generate(timestampMs = pts.firstOrNull()?.timestampMs ?: 1_700_000_000_000L),
            rideId = rideId,
            segments = if (pts.isEmpty()) emptyList() else listOf(TrackSegment(index = 0, points = pts.toList())),
        )
    }
}

internal class FakeRoutingEnginePort : RoutingEnginePort {
    var computeCalls: Int = 0
    var handler: (suspend (List<GeoCoordinate>) -> Route?) = { null }

    override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? {
        computeCalls++
        return handler(waypoints)
    }
}

internal class FakeCircleClipperPort : CircleClipperPort {
    var clipCalls: Int = 0
    var lastSeed: Long? = null
    var lastCircles: List<ClipCircle> = emptyList()
    var handler: ((Track, Set<HexId>, List<ClipCircle>, Double, Double, Long) -> ClippedTrackResult)? = null

    override fun clipTrackAndHexes(
        track: Track,
        rideHexIds: Set<HexId>,
        circles: List<ClipCircle>,
        extraTrimMinMeters: Double,
        extraTrimMaxMeters: Double,
        seed: Long,
    ): ClippedTrackResult {
        clipCalls++
        lastSeed = seed
        lastCircles = circles
        handler?.let { return it(track, rideHexIds, circles, extraTrimMinMeters, extraTrimMaxMeters, seed) }
        val trimmedSegments = track.segments.map { seg ->
            seg.copy(points = if (seg.points.size > 2) seg.points.drop(1).dropLast(1) else seg.points)
        }
        val survivingHexes = if (rideHexIds.size > 1) rideHexIds.drop(1).toSet() else rideHexIds
        return ClippedTrackResult(
            segments = trimmedSegments,
            survivingHexIds = survivingHexes,
            appliedTrimMeters = (extraTrimMinMeters + extraTrimMaxMeters) / 2.0,
        )
    }
}

internal class FakeEntitlementProvider : EntitlementProvider {
    var fetchCalls: Int = 0
    var handler: suspend () -> RemoteEntitlementSnapshot? = { null }

    override suspend fun fetchRemoteSnapshot(): RemoteEntitlementSnapshot? {
        fetchCalls++
        return handler()
    }
}
