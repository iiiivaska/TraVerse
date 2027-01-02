package com.traverse.storage

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.QuotaTransactions
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.territory.TimedHexUnlock
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.hk.Hk_rides
import com.traverse.storage.db.hk.SelectAllHkRideSummaries
import com.traverse.storage.db.main.MainDatabase
import com.traverse.storage.db.main.Maintenance_history
import com.traverse.storage.db.main.Maintenance_schedule_meta
import com.traverse.storage.db.main.Maintenance_schedules
import com.traverse.storage.db.main.Rides
import com.traverse.storage.db.main.Saved_routes
import com.traverse.storage.db.main.SelectAllRideSummaries
import com.traverse.storage.backup.AtlasBackupService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import com.traverse.domain.ports.RouteRevision
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PersonalTimedHexUnlock(
    val hexId: Long,
    val unlockedAtMs: Long,
    val isSocialAndBackupEligible: Boolean,
) : Comparable<PersonalTimedHexUnlock> {
    override fun compareTo(other: PersonalTimedHexUnlock): Int {
        val tsCmp = unlockedAtMs.compareTo(other.unlockedAtMs)
        return if (tsCmp != 0) tsCmp else hexId.toULong().compareTo(other.hexId.toULong())
    }

    // INVARIANT: ADR-006 §5.2 — prevent accidental H3 cell or unlock timestamp leaks in logs/exceptions.
    override fun toString(): String = "PersonalTimedHexUnlock(<redacted>)"
}

data class AtlasDatabaseSummary(
    val mainRideCount: Int,
    val totalRideCount: Int,
    val unlockedHexCount: Int,
    val activePrivacyZoneCount: Int,
    val bikeCount: Int,
    val mainDatabaseSizeBytes: Long,
)

/**
 * Layer-2 SQLDelight implementation of [StoragePort] (ADR-001 §4.2 & ADR-003 §§2.1–2.2).
 *
 * Enforces strict Apple 5.1.3 storage isolation:
 * - `NATIVE_GPS` and `FILE_IMPORT_*` Rides live exclusively in [mainDb] (`main.sqlite`).
 * - `APPLE_HEALTHKIT` Rides live exclusively in [hkDb] (`hk.sqlite`).
 * - [cacheDb] (`unlocked_hexes`) is a deterministic rebuildable materialized cache merging witnesses
 *   from both databases while tracking HealthKit Graduation via `provenance_bitmask`.
 */
class StorageRepository(
    private val mainDb: MainDatabase,
    private val hkDb: HealthKitDatabase,
    private val cacheDb: UnlockedHexCacheDatabase,
    private val json: Json = DEFAULT_JSON,
) : StoragePort, QuotaTransactions, SavedRouteStorage, SmartGarageStorage {

    fun observeMainRideProgress(riderId: UuidV7, scope: CoroutineScope): MainRideProgressSource =
        MainRideProgressSource(mainDb, riderId, scope)

    internal fun <T> inStorageTransaction(block: suspend () -> T): T =
        policyGeneration.duringWrite { storageTransaction(block) }

    internal fun <T> inMainTransaction(block: suspend () -> T): T =
        mainDb.transactionWithResult { runBlocking { block() } }

    internal fun exportAtlasEntries(exportedAtMs: Long): Map<String, ByteArray> = mainDb.transactionWithResult {
        runBlocking { AtlasBackupService.Contents(this@StorageRepository).exportEntries(exportedAtMs) }
    }

    internal fun restoreAtlasEntries(entries: Map<String, ByteArray>): Int = inStorageTransaction {
        AtlasBackupService.Contents(this@StorageRepository).restoreEntries(
            entries, preserveLocal = true,
            hasLocalEntitlement = mainDb.mainDatabaseQueries.selectEntitlementState().executeAsOneOrNull() != null,
            hasLocalQuota = mainDb.mainDatabaseQueries.selectQuotaState().executeAsOneOrNull() != null,
        ).restoredRides
    }

    internal fun hasExternalWorkout(externalId: String): Boolean =
        hkDb.healthKitDatabaseQueries.hasExternalWorkout(externalId).executeAsOne()

    internal fun hasRideBlocking(rideId: String): Boolean =
        mainDb.mainDatabaseQueries.selectRideById(rideId).executeAsOneOrNull() != null ||
            hkDb.healthKitDatabaseQueries.selectHkRideById(rideId).executeAsOneOrNull() != null

    internal fun saveRideBlocking(ride: Ride, measureOpeningDelta: Boolean = true) = storageTransaction {
        saveRide(ride, measureOpeningDelta = measureOpeningDelta)
    }

    internal fun insertCheckedWalMainRideBlocking(
        ride: Ride,
        measureOpeningDelta: Boolean = true,
    ): Boolean {
        require(ride.provenance.sourceProvider == SourceProvider.NATIVE_GPS && ride.track != null)
        var committed = false
        var expectedBikeDistance: Double? = null
        val trackJson = ride.track?.let { json.encodeToString(it) }
        mainDb.transactionWithResult(noEnclosing = true) {
            val inserted = storageTransaction {
                if (getRideById(ride.id) != null) return@storageTransaction false
                expectedBikeDistance = ride.bikeId?.let { bikeId ->
                    mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull()?.let { row ->
                        if (ride.distanceMeters == 0.0) {
                            row.cumulative_distance_meters
                        } else {
                            (row.cumulative_distance_meters + ride.distanceMeters).coerceAtLeast(0.0)
                        }
                    }
                }
                commitMainRideInCurrentTransaction(
                    ride = ride,
                    trackJson = trackJson,
                    measureOpeningDelta = measureOpeningDelta,
                    existedInHkBefore = false,
                )
                adjustMainBikeDistanceInCurrentTransaction(ride.bikeId, ride.distanceMeters)
                recomputeCacheForAffectedHexes(ride.unlockedHexIds.mapTo(LinkedHashSet()) { it.raw })
                check(matchesCheckedWalMainRide(ride, expectedBikeDistance))
                true
            }
            afterCommit { committed = inserted }
        }
        return committed && mainDb.transactionWithResult { matchesCheckedWalMainRide(ride, expectedBikeDistance) }
    }

    internal fun matchesCommittedCheckedWalMainRide(expectedRide: Ride): Boolean {
        if (expectedRide.provenance.sourceProvider != SourceProvider.NATIVE_GPS) return false
        return mainDb.transactionWithResult {
            val queries = mainDb.mainDatabaseQueries
            val row = queries.selectRideById(expectedRide.id.value).executeAsOneOrNull()
                ?: return@transactionWithResult false
            if (row.id != expectedRide.id.value ||
                row.rider_id != expectedRide.riderId.value ||
                row.source_provider != SourceProvider.NATIVE_GPS.name ||
                row.started_at_ms != expectedRide.startedAtMs ||
                row.ended_at_ms != expectedRide.endedAtMs ||
                kotlin.math.abs(row.distance_meters - expectedRide.distanceMeters) > 1e-6
            ) {
                return@transactionWithResult false
            }
            val persistedTrack = row.track_json?.let { json.decodeFromString<Track>(it) }
            val expectedTrack = expectedRide.track
            if ((persistedTrack == null) != (expectedTrack == null)) return@transactionWithResult false
            if (persistedTrack != null && expectedTrack != null) {
                val persistedPoints = persistedTrack.allPoints
                val expectedPoints = expectedTrack.allPoints
                if (persistedPoints.size != expectedPoints.size) return@transactionWithResult false
                if (persistedPoints.isNotEmpty()) {
                    val pFirst = persistedPoints.first()
                    val eFirst = expectedPoints.first()
                    val pLast = persistedPoints.last()
                    val eLast = expectedPoints.last()
                    if (pFirst.timestampMs != eFirst.timestampMs ||
                        pLast.timestampMs != eLast.timestampMs ||
                        kotlin.math.abs(pFirst.latDeg - eFirst.latDeg) > 1e-6 ||
                        kotlin.math.abs(pFirst.lonDeg - eFirst.lonDeg) > 1e-6 ||
                        kotlin.math.abs(pLast.latDeg - eLast.latDeg) > 1e-6 ||
                        kotlin.math.abs(pLast.lonDeg - eLast.lonDeg) > 1e-6
                    ) {
                        return@transactionWithResult false
                    }
                }
            }
            val witnesses = queries.selectCheckedWalWitnesses(expectedRide.id.value).executeAsList()
            witnesses.size == expectedRide.unlockedHexIds.size &&
                witnesses.all {
                    HexId(it.h3_res10) in expectedRide.unlockedHexIds &&
                        it.provenance_bit == SourceProvider.NATIVE_GPS.provenanceBit.toLong()
                }
        }
    }

    private fun matchesCheckedWalMainRide(ride: Ride, expectedBikeDistance: Double? = null): Boolean {
        val queries = mainDb.mainDatabaseQueries
        val row = queries.selectRideById(ride.id.value).executeAsOneOrNull() ?: return false
        if (mapMainRide(row) != ride) return false
        if (expectedBikeDistance != null) {
            val bikeId = ride.bikeId ?: return false
            val bikeRow = queries.selectBikeById(bikeId.value).executeAsOneOrNull() ?: return false
            if (bikeRow.cumulative_distance_meters != expectedBikeDistance) return false
        }
        val witnesses = queries.selectCheckedWalWitnesses(ride.id.value).executeAsList()
        return witnesses.size == ride.unlockedHexIds.size &&
            witnesses.all { HexId(it.h3_res10) in ride.unlockedHexIds &&
                it.provenance_bit == SourceProvider.NATIVE_GPS.provenanceBit.toLong() }
    }

    internal fun ingestMainRideBlocking(ride: Ride): String = storageTransaction {
        require(!ride.provenance.sourceProvider.isHealthKit) {
            "APPLE_HEALTHKIT rides must be saved via importHealthKitRide"
        }
        when (val decision = ingestRideWithDeduplication(ride, MultiSourceDeduplicator())) {
            is DeduplicationDecision.KeepAsDistinct -> decision.incomingRide.id.value
            is DeduplicationDecision.IdempotentUpdate -> decision.existingRide.id.value
            is DeduplicationDecision.MergeDuplicate -> decision.winner.id.value
            is DeduplicationDecision.SkipSelfWrite -> decision.incomingRideId.value
        }
    }

    internal fun savePrivacyZoneBlocking(zone: PrivacyZone) = policyGeneration.duringWrite {
        mainDb.transaction {
            runBlocking { savePrivacyZone(zone) }
        }
    }

    internal fun activePrivacyZonesBlocking(): List<PrivacyZone> = mainDb.transactionWithResult {
        runBlocking { getAllPrivacyZones().filter { it.active } }
    }

    internal fun activePrivacyZonesJsonBlocking(): String =
        BRIDGE_JSON.encodeToString(activePrivacyZonesBlocking())

    internal fun deletePrivacyZoneBlocking(zoneId: String): Boolean = policyGeneration.duringWrite {
        mainDb.transactionWithResult {
            runBlocking { deletePrivacyZone(UuidV7(zoneId)) }
        }
    }

    internal fun saveMaintenanceScheduleBlocking(schedule: MaintenanceSchedule) = mainDb.transaction {
        runBlocking { saveMaintenanceSchedule(schedule) }
    }

    internal fun maintenanceSchedulesJsonBlocking(): String = mainDb.transactionWithResult {
        BRIDGE_JSON.encodeToString(runBlocking { getAllMaintenanceSchedules() })
    }

    internal fun maintenanceSchedulesForBikeJsonBlocking(bikeId: String): String = mainDb.transactionWithResult {
        BRIDGE_JSON.encodeToString(runBlocking { getMaintenanceSchedulesForBike(UuidV7(bikeId)) })
    }

    internal fun deleteMaintenanceScheduleBlocking(scheduleId: String): Boolean = mainDb.transactionWithResult {
        runBlocking { deleteMaintenanceSchedule(UuidV7(scheduleId)) }
    }

    internal fun deleteMaintenanceSchedulesForBikeBlocking(bikeId: String) = mainDb.transaction {
        runBlocking { deleteMaintenanceSchedulesForBike(UuidV7(bikeId)) }
    }

    internal fun upsertMaintenanceScheduleMetaBlocking(record: MaintenanceScheduleMetaRecord) =
        runBlocking { upsertMaintenanceScheduleMeta(record) }

    internal fun listMaintenanceScheduleMetaForBikeBlocking(bikeId: String): List<MaintenanceScheduleMetaRecord> =
        runBlocking { listMaintenanceScheduleMetaForBike(bikeId) }

    internal fun maintenanceScheduleMetaForBikeJsonBlocking(bikeId: String): String =
        BRIDGE_JSON.encodeToString(listMaintenanceScheduleMetaForBikeBlocking(bikeId))

    internal fun stampMaintenanceAlertCycleTokensBlocking(tokensByScheduleId: Map<String, String>) =
        runBlocking { stampMaintenanceAlertCycleTokens(tokensByScheduleId) }

    internal fun recordMaintenanceServiceAndHistoryBlocking(
        historyEntryId: String,
        bikeId: String,
        scheduleId: String,
        componentName: String,
        presetKind: String = MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND,
        actionLabel: String,
        servicedAtMs: Long,
        backupEligibleOdometerMeters: Double,
        notes: String? = null,
        newAlertCycleToken: String? = null,
    ): MaintenanceHistoryRecord = runBlocking {
        recordMaintenanceServiceAndHistory(
            historyEntryId = historyEntryId,
            bikeId = bikeId,
            scheduleId = scheduleId,
            componentName = componentName,
            presetKind = presetKind,
            actionLabel = actionLabel,
            servicedAtMs = servicedAtMs,
            backupEligibleOdometerMeters = backupEligibleOdometerMeters,
            notes = notes,
            newAlertCycleToken = newAlertCycleToken,
        )
    }

    internal fun undoMaintenanceServiceBlocking(
        historyEntryId: String,
        scheduleId: String,
        previousServicedAtMs: Long?,
        previousServicedOdometerMeters: Double,
        previousAlertCycleToken: String?,
    ): Boolean = runBlocking {
        undoMaintenanceService(
            historyEntryId = historyEntryId,
            scheduleId = scheduleId,
            previousServicedAtMs = previousServicedAtMs,
            previousServicedOdometerMeters = previousServicedOdometerMeters,
            previousAlertCycleToken = previousAlertCycleToken,
        )
    }

    internal fun listMaintenanceHistoryForBikeBlocking(bikeId: String): List<MaintenanceHistoryRecord> =
        runBlocking { listMaintenanceHistoryForBike(bikeId) }

    internal fun maintenanceHistoryForBikeJsonBlocking(bikeId: String): String =
        BRIDGE_JSON.encodeToString(listMaintenanceHistoryForBikeBlocking(bikeId))

    internal fun updateMaintenanceHistoryNotesBlocking(entryId: String, notes: String?): Boolean =
        runBlocking { updateMaintenanceHistoryNotes(entryId, notes) }

    internal fun deleteMaintenanceHistoryEntryBlocking(entryId: String): Boolean =
        runBlocking { deleteMaintenanceHistoryEntry(entryId) }

    internal fun allRideSummariesJsonBlocking(): String = mainDb.transactionWithResult {
        hkDb.transactionWithResult {
            BRIDGE_JSON.encodeToString(runBlocking { getAllRideSummaries() })
        }
    }

    internal fun shareSafeUnlockedHexTimelineJsonBlocking(): String = mainDb.transactionWithResult {
        val timeline = shareSafeUnlockedHexesBlocking()
            .map { hex -> TimedHexUnlock(hexId = hex.id, unlockedAtMs = hex.firstUnlockedAtMs) }
            .sorted()
        BRIDGE_JSON.encodeToString(timeline)
    }

    // INVARIANT: Apple 5.1.3 — personal on-device timeline merges main.sqlite + hk.sqlite witnesses,
    // preserving isSocialAndBackupEligible=false for HK-only hexes without touching main.sqlite or backups.
    fun personalUnlockedHexTimelineJson(): String = personalUnlockedHexTimelineJsonBlocking()

    internal fun personalUnlockedHexTimelineJsonBlocking(): String = mainDb.transactionWithResult {
        hkDb.transactionWithResult {
            val timeline = computeExpectedUnlockedHexesFromWitnesses()
                .map { hex ->
                    PersonalTimedHexUnlock(
                        hexId = hex.id.raw,
                        unlockedAtMs = hex.firstUnlockedAtMs,
                        isSocialAndBackupEligible = hex.isSocialAndBackupEligible,
                    )
                }
                .sorted()
            BRIDGE_JSON.encodeToString(timeline)
        }
    }

    internal fun rideByIdJsonBlocking(rideId: String): String? {
        val parsedId = UuidV7.parseOrNull(rideId) ?: return null
        return runBlocking { getRideById(parsedId) }?.let { BRIDGE_JSON.encodeToString(it) }
    }

    internal fun updateRideMetadataBlocking(rideId: String, title: String?, bikeId: String?): Boolean {
        val parsedRideId = UuidV7.parseOrNull(rideId) ?: return false
        val parsedBikeId = if (bikeId == null) null else UuidV7.parseOrNull(bikeId) ?: return false
        return runBlocking { updateRideMetadata(parsedRideId, title, parsedBikeId) }
    }

    internal fun updateRideTitleBlocking(rideId: String, title: String): Boolean =
        runBlocking { updateRideTitle(rideId, title) }

    internal fun saveSavedRouteBlocking(
        record: SavedRouteRecord,
        originSource: String = SavedRouteRecord.DEFAULT_ORIGIN_SOURCE,
    ) = runBlocking { saveSavedRoute(record, originSource) }

    internal fun listSavedRoutesBlocking(regionPackId: String? = null): List<SavedRouteRecord> =
        runBlocking { listSavedRoutes(regionPackId) }

    internal fun savedRoutesJsonBlocking(regionPackId: String? = null): String =
        BRIDGE_JSON.encodeToString(listSavedRoutesBlocking(regionPackId))

    internal fun getSavedRouteBlocking(id: String): SavedRouteRecord? =
        runBlocking { getSavedRoute(id) }

    internal fun savedRouteByIdJsonBlocking(id: String): String? =
        getSavedRouteBlocking(id)?.let { BRIDGE_JSON.encodeToString(it) }

    internal fun setSavedRouteFavoriteBlocking(id: String, isFavorite: Boolean): Boolean =
        runBlocking { setSavedRouteFavorite(id, isFavorite) }

    internal fun touchSavedRouteUsedBlocking(id: String, usedAtMs: Long): Boolean =
        runBlocking { touchSavedRouteUsed(id, usedAtMs) }

    internal fun renameSavedRouteBlocking(id: String, title: String): Boolean =
        runBlocking { renameSavedRoute(id, title) }

    internal fun deleteSavedRouteBlocking(id: String): Boolean =
        runBlocking { deleteSavedRoute(id) }

    internal fun deleteRideBlocking(rideId: String): Boolean {
        val parsedRideId = UuidV7.parseOrNull(rideId) ?: return false
        return storageTransaction { deleteRide(parsedRideId) }
    }

    internal fun importHealthKitRide(ride: Ride): Set<HexId>? = storageTransaction {
        require(ride.provenance.sourceProvider == SourceProvider.APPLE_HEALTHKIT)
        val externalId = requireNotNull(ride.provenance.externalSourceId)
        if (hasExternalWorkout(externalId)) return@storageTransaction null

        val newlyOpened = ride.unlockedHexIds.filterTo(mutableSetOf()) {
            cacheDb.unlockedHexCacheDatabaseQueries.selectUnlockedHexById(it.raw).executeAsOneOrNull() == null
        }
        when (val result = ingestRideWithDeduplication(ride, MultiSourceDeduplicator())) {
            is DeduplicationDecision.KeepAsDistinct -> newlyOpened
            is DeduplicationDecision.MergeDuplicate -> newlyOpened.takeIf { result.upgradedExistingRide }
            else -> null
        }
    }

    private fun <T> storageTransaction(block: suspend () -> T): T = mainDb.transactionWithResult {
        hkDb.transactionWithResult {
            cacheDb.transactionWithResult { runBlocking { block() } }
        }
    }

    override suspend fun saveRide(ride: Ride) {
        saveRide(ride, measureOpeningDelta = true)
    }

    suspend fun saveRide(ride: Ride, measureOpeningDelta: Boolean) {
        val rideIdStr = ride.id.value
        val affectedHexes = LinkedHashSet<Long>()

        // Capture any previous witnesses from either DB (handles idempotent updates or source upgrades).
        affectedHexes.addAll(mainDb.mainDatabaseQueries.selectHexIdsByRideId(rideIdStr).executeAsList())
        affectedHexes.addAll(hkDb.healthKitDatabaseQueries.selectHkHexIdsByRideId(rideIdStr).executeAsList())
        ride.unlockedHexIds.forEach { affectedHexes.add(it.raw) }

        val trackJson = ride.track?.let { json.encodeToString(it) }

        if (ride.provenance.sourceProvider.isHealthKit) {
            // Save into hkDb first, preserving any hk_supersedes_main_ride links across INSERT OR REPLACE cascade.
            hkDb.transaction {
                val preservedSupersededMainIds = hkDb.healthKitDatabaseQueries
                    .selectSupersededMainRideIdsByHkRideId(rideIdStr)
                    .executeAsList()
                writeHkRideInCurrentTransaction(ride, trackJson)
                preservedSupersededMainIds.forEach { mainId ->
                    hkDb.healthKitDatabaseQueries.insertHkSupersedesMainRide(
                        hk_ride_id = rideIdStr,
                        main_ride_id = mainId,
                    )
                }
            }
            // INVARIANT: Apple 5.1.3 — only touch main.sqlite if a stale non-HK copy of rideId existed there.
            if (mainDb.mainDatabaseQueries.selectRideById(rideIdStr).executeAsOneOrNull() != null) {
                mainDb.transaction {
                    deleteMainRideInCurrentTransaction(rideIdStr)
                }
            }
        } else {
            val existedInHkBefore = hkDb.healthKitDatabaseQueries
                .selectHkRideById(rideIdStr)
                .executeAsOneOrNull() != null
            // Save into mainDb first before cleaning any stale hkDb copy.
            mainDb.transaction {
                commitMainRideInCurrentTransaction(
                    ride = ride,
                    trackJson = trackJson,
                    measureOpeningDelta = measureOpeningDelta,
                    existedInHkBefore = existedInHkBefore,
                )
            }
            if (existedInHkBefore) {
                hkDb.transaction {
                    deleteHkRideInCurrentTransaction(rideIdStr)
                }
            }
        }

        recomputeCacheForAffectedHexes(affectedHexes)
    }

    override suspend fun ingestRideWithDeduplication(
        incoming: Ride,
        deduplicator: MultiSourceDeduplicator,
    ): DeduplicationDecision = ingestRideWithDeduplication(
        incoming = incoming,
        deduplicator = deduplicator,
        measureOpeningDelta = true,
    )

    suspend fun ingestRideWithDeduplication(
        incoming: Ride,
        deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
        measureOpeningDelta: Boolean,
    ): DeduplicationDecision {
        // Check exact ID across ALL stored rides (including visually superseded rides) for strict idempotency.
        val existingSameId = getRideById(incoming.id)
        if (existingSameId != null) {
            if (existingSameId != incoming) {
                val affectedHexes = LinkedHashSet<Long>()
                existingSameId.unlockedHexIds.forEach { affectedHexes.add(it.raw) }
                incoming.unlockedHexIds.forEach { affectedHexes.add(it.raw) }
                val trackJson = incoming.track?.let { json.encodeToString(it) }

                val existingIsHk = existingSameId.provenance.sourceProvider.isHealthKit
                val incomingIsHk = incoming.provenance.sourceProvider.isHealthKit

                when {
                    !existingIsHk && !incomingIsHk -> {
                        mainDb.transaction {
                            commitMainRideInCurrentTransaction(
                                ride = incoming,
                                trackJson = trackJson,
                                measureOpeningDelta = false,
                                existedInHkBefore = false,
                            )
                            adjustMainBikeDistanceInCurrentTransaction(existingSameId.bikeId, -existingSameId.distanceMeters)
                            adjustMainBikeDistanceInCurrentTransaction(incoming.bikeId, incoming.distanceMeters)
                        }
                    }

                    existingIsHk && incomingIsHk -> {
                        hkDb.transaction {
                            val preservedSupersededMainIds = hkDb.healthKitDatabaseQueries
                                .selectSupersededMainRideIdsByHkRideId(incoming.id.value)
                                .executeAsList()
                            writeHkRideInCurrentTransaction(incoming, trackJson)
                            preservedSupersededMainIds.forEach { mainId ->
                                hkDb.healthKitDatabaseQueries.insertHkSupersedesMainRide(
                                    hk_ride_id = incoming.id.value,
                                    main_ride_id = mainId,
                                )
                            }
                        }
                    }

                    else -> {
                        // Cross-DB source change on the same ID: save target first, then remove old copy.
                        saveRide(incoming, measureOpeningDelta = false)
                        if (!existingIsHk || !incomingIsHk) {
                            mainDb.transaction {
                                if (!existingIsHk) {
                                    adjustMainBikeDistanceInCurrentTransaction(
                                        existingSameId.bikeId,
                                        -existingSameId.distanceMeters,
                                    )
                                }
                                if (!incomingIsHk) {
                                    adjustMainBikeDistanceInCurrentTransaction(
                                        incoming.bikeId,
                                        incoming.distanceMeters,
                                    )
                                }
                            }
                        }
                    }
                }
                recomputeCacheForAffectedHexes(affectedHexes)
            }
            return DeduplicationDecision.IdempotentUpdate(
                existingRide = existingSameId,
                incomingRide = incoming,
            )
        }

        val existingRides = getAllRides()
        val decision = deduplicator.evaluate(incoming, existingRides)

        when (decision) {
            is DeduplicationDecision.SkipSelfWrite -> Unit
            is DeduplicationDecision.IdempotentUpdate -> Unit
            is DeduplicationDecision.KeepAsDistinct -> {
                val trackJson = decision.incomingRide.track?.let { json.encodeToString(it) }
                if (decision.incomingRide.provenance.sourceProvider.isHealthKit) {
                    hkDb.transaction {
                        writeHkRideInCurrentTransaction(decision.incomingRide, trackJson)
                    }
                } else {
                    mainDb.transaction {
                        commitMainRideInCurrentTransaction(
                            ride = decision.incomingRide,
                            trackJson = trackJson,
                            measureOpeningDelta = measureOpeningDelta,
                            existedInHkBefore = false,
                        )
                        adjustMainBikeDistanceInCurrentTransaction(
                            decision.incomingRide.bikeId,
                            decision.incomingRide.distanceMeters,
                        )
                    }
                }
                recomputeCacheForAffectedHexes(decision.incomingRide.unlockedHexIds.mapTo(LinkedHashSet()) { it.raw })
            }

            is DeduplicationDecision.MergeDuplicate -> {
                val winnerIsHk = decision.winner.provenance.sourceProvider.isHealthKit
                val loserIsHk = decision.loser.provenance.sourceProvider.isHealthKit

                if (decision.upgradedExistingRide) {
                    val affectedHexes = LinkedHashSet<Long>()
                    decision.loser.unlockedHexIds.forEach { affectedHexes.add(it.raw) }
                    decision.winner.unlockedHexIds.forEach { affectedHexes.add(it.raw) }
                    val winnerTrackJson = decision.winner.track?.let { json.encodeToString(it) }

                    when {
                        // HK upgrades a lower-priority main ride (GPX/TCX): keep main ride & its non-HK
                        // witnesses intact in main.sqlite (Graduation Rule), record visual supersession in hk.sqlite only.
                        winnerIsHk && !loserIsHk -> {
                            hkDb.transaction {
                                writeHkRideInCurrentTransaction(decision.winner, winnerTrackJson)
                                hkDb.healthKitDatabaseQueries.insertHkSupersedesMainRide(
                                    hk_ride_id = decision.winner.id.value,
                                    main_ride_id = decision.loser.id.value,
                                )
                            }
                            recomputeCacheForAffectedHexes(affectedHexes)
                        }

                        // Non-HK (NATIVE_GPS / FIT) upgrades an existing HK ride: commit winner + superseded main
                        // replacements atomically in mainDb FIRST, then remove the HK duplicate from hkDb.
                        !winnerIsHk && loserIsHk -> {
                            val previouslySupersededMainIds = hkDb.healthKitDatabaseQueries
                                .selectSupersededMainRideIdsByHkRideId(decision.loser.id.value)
                                .executeAsList()
                            val supersededRides = previouslySupersededMainIds.mapNotNull { idStr ->
                                mainDb.mainDatabaseQueries.selectRideById(idStr).executeAsOneOrNull()?.let { mapMainRide(it) }
                            }
                            supersededRides.forEach { sr -> sr.unlockedHexIds.forEach { affectedHexes.add(it.raw) } }

                            mainDb.transaction {
                                for (supersededRide in supersededRides) {
                                    deleteMainRideInCurrentTransaction(
                                        rideIdStr = supersededRide.id.value,
                                        advanceHistoryVersion = false,
                                    )
                                    adjustMainBikeDistanceInCurrentTransaction(
                                        supersededRide.bikeId,
                                        -supersededRide.distanceMeters,
                                    )
                                }
                                commitMainRideInCurrentTransaction(
                                    ride = decision.winner,
                                    trackJson = winnerTrackJson,
                                    measureOpeningDelta = false,
                                    existedInHkBefore = false,
                                )
                                adjustMainBikeDistanceInCurrentTransaction(
                                    decision.winner.bikeId,
                                    decision.winner.distanceMeters,
                                )
                            }
                            hkDb.transaction {
                                deleteHkRideInCurrentTransaction(decision.loser.id.value)
                            }
                            recomputeCacheForAffectedHexes(affectedHexes)
                        }

                        // Both in main.sqlite (e.g., FIT upgrades GPX): single atomic mainDb transaction!
                        !winnerIsHk && !loserIsHk -> {
                            mainDb.transaction {
                                deleteMainRideInCurrentTransaction(
                                    rideIdStr = decision.loser.id.value,
                                    advanceHistoryVersion = false,
                                )
                                adjustMainBikeDistanceInCurrentTransaction(
                                    decision.loser.bikeId,
                                    -decision.loser.distanceMeters,
                                )
                                commitMainRideInCurrentTransaction(
                                    ride = decision.winner,
                                    trackJson = winnerTrackJson,
                                    measureOpeningDelta = false,
                                    existedInHkBefore = false,
                                )
                                adjustMainBikeDistanceInCurrentTransaction(
                                    decision.winner.bikeId,
                                    decision.winner.distanceMeters,
                                )
                            }
                            hkDb.healthKitDatabaseQueries.deleteHkSupersedesByMainRideId(decision.loser.id.value)
                            recomputeCacheForAffectedHexes(affectedHexes)
                        }

                        // Both in hk.sqlite: single atomic hkDb transaction!
                        else -> {
                            hkDb.transaction {
                                val preservedSuperseded = hkDb.healthKitDatabaseQueries
                                    .selectSupersededMainRideIdsByHkRideId(decision.loser.id.value)
                                    .executeAsList()
                                deleteHkRideInCurrentTransaction(decision.loser.id.value)
                                writeHkRideInCurrentTransaction(decision.winner, winnerTrackJson)
                                preservedSuperseded.forEach { mainId ->
                                    hkDb.healthKitDatabaseQueries.insertHkSupersedesMainRide(
                                        hk_ride_id = decision.winner.id.value,
                                        main_ride_id = mainId,
                                    )
                                }
                            }
                            recomputeCacheForAffectedHexes(affectedHexes)
                        }
                    }
                } else {
                    // Existing winner stays canonical. If existing is HK and incoming is non-HK (GPX/TCX),
                    // persist incoming in main.sqlite atomically with Bike distance so its non-HK witnesses
                    // graduate Hexes per ADR-003 §2.2, then record visual supersession in hk.sqlite.
                    if (winnerIsHk && !loserIsHk) {
                        val existingSupersededMainIds = hkDb.healthKitDatabaseQueries
                            .selectSupersededMainRideIdsByHkRideId(decision.winner.id.value)
                            .executeAsList()
                        if (existingSupersededMainIds.isEmpty()) {
                            val loserTrackJson = decision.loser.track?.let { json.encodeToString(it) }
                            mainDb.transaction {
                                commitMainRideInCurrentTransaction(
                                    ride = decision.loser,
                                    trackJson = loserTrackJson,
                                    measureOpeningDelta = false,
                                    existedInHkBefore = false,
                                )
                                adjustMainBikeDistanceInCurrentTransaction(
                                    decision.loser.bikeId,
                                    decision.loser.distanceMeters,
                                )
                            }
                            hkDb.healthKitDatabaseQueries.insertHkSupersedesMainRide(
                                hk_ride_id = decision.winner.id.value,
                                main_ride_id = decision.loser.id.value,
                            )
                            recomputeCacheForAffectedHexes(
                                decision.loser.unlockedHexIds.mapTo(LinkedHashSet()) { it.raw },
                            )
                        }
                    }
                }
            }
        }
        return decision
    }

    /**
     * Computes display cumulative distance for a [Bike] combining backup-eligible `main.sqlite`
     * distance with non-duplicate `APPLE_HEALTHKIT` rides from `hk.sqlite` on the fly — without
     * ever storing HealthKit-derived mileage inside `main.sqlite` or `.zip` Atlas Backups (ADR-003 §2.1).
     */
    suspend fun getBikeDisplayDistanceMeters(bikeId: UuidV7): Double {
        val mainBike = getBikeById(bikeId) ?: return 0.0
        val hkRidesForBike = getHealthKitRidesOnly().filter { it.bikeId == bikeId }
        val hkAdditionalMeters = hkRidesForBike.sumOf { hkRide ->
            val supersededMainIds = hkDb.healthKitDatabaseQueries
                .selectSupersededMainRideIdsByHkRideId(hkRide.id.value)
                .executeAsList()
            val supersededMainMetersOnSameBike = supersededMainIds.sumOf { mainId ->
                val mainRide = mainDb.mainDatabaseQueries.selectRideById(mainId).executeAsOneOrNull()
                if (mainRide != null && mainRide.bike_id == bikeId.value) mainRide.distance_meters else 0.0
            }
            (hkRide.distanceMeters - supersededMainMetersOnSameBike).coerceAtLeast(0.0)
        }
        return mainBike.cumulativeDistanceMeters + hkAdditionalMeters
    }

    override suspend fun getRideById(rideId: UuidV7): Ride? {
        val mainRow = mainDb.mainDatabaseQueries.selectRideById(rideId.value).executeAsOneOrNull()
        if (mainRow != null) {
            return mapMainRide(mainRow)
        }
        val hkRow = hkDb.healthKitDatabaseQueries.selectHkRideById(rideId.value).executeAsOneOrNull()
        return hkRow?.let { mapHkRide(it) }
    }

    override suspend fun getAllRides(): List<Ride> {
        val supersededMainIds = hkDb.healthKitDatabaseQueries
            .selectAllSupersededMainRideIds()
            .executeAsList()
            .toHashSet()
        val visibleMainRides = getMainRidesOnly().filterNot { it.id.value in supersededMainIds }
        return (visibleMainRides + getHealthKitRidesOnly()).sortedWith(
            compareBy<Ride> { it.startedAtMs }.thenBy { it.id },
        )
    }

    override suspend fun getAllRideSummaries(): List<RideSummary> {
        val supersededMainIds = hkDb.healthKitDatabaseQueries
            .selectAllSupersededMainRideIds()
            .executeAsList()
            .toHashSet()
        val visibleMainSummaries = mainDb.mainDatabaseQueries
            .selectAllRideSummaries()
            .executeAsList()
            .asSequence()
            .filterNot { it.id in supersededMainIds }
            .map(::mapMainRideSummary)
            .toList()
        val hkSummaries = hkDb.healthKitDatabaseQueries
            .selectAllHkRideSummaries()
            .executeAsList()
            .map(::mapHkRideSummary)
        return (visibleMainSummaries + hkSummaries).sortedWith(
            compareByDescending<RideSummary> { it.startedAtMs }.thenByDescending { it.id },
        )
    }

    override suspend fun updateRideMetadata(
        rideId: UuidV7,
        title: String?,
        bikeId: UuidV7?,
    ): Boolean {
        val rideIdStr = rideId.value
        val mainResult = mainDb.transactionWithResult {
            val existing = mainDb.mainDatabaseQueries
                .selectRideMetadataById(rideIdStr)
                .executeAsOneOrNull() ?: return@transactionWithResult null
            if (bikeId != null && mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            val oldBikeId = existing.bike_id?.let(::UuidV7)
            mainDb.mainDatabaseQueries.updateRideMetadata(
                title = title,
                bike_id = bikeId?.value,
                id = rideIdStr,
            )
            if (oldBikeId != bikeId) {
                adjustMainBikeDistanceInCurrentTransaction(oldBikeId, -existing.distance_meters)
                adjustMainBikeDistanceInCurrentTransaction(bikeId, existing.distance_meters)
            }
            true
        }
        if (mainResult != null) return mainResult

        // INVARIANT: Apple 5.1.3 / ADR-003 §2.1 — hk.sqlite metadata edits NEVER touch main.sqlite or bikes odometer.
        return hkDb.transactionWithResult {
            if (hkDb.healthKitDatabaseQueries.selectHkRideExistsById(rideIdStr).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            hkDb.healthKitDatabaseQueries.updateHkRideMetadata(
                title = title,
                bike_id = bikeId?.value,
                id = rideIdStr,
            )
            true
        }
    }

    suspend fun updateRideTitle(rideId: String, title: String): Boolean {
        val parsedRideId = UuidV7.parseOrNull(rideId) ?: return false
        val normalizedTitle = title.trim().ifEmpty { null }
        val updatedInMain = mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectRideMetadataById(parsedRideId.value).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.updateRideTitle(
                title = normalizedTitle,
                id = parsedRideId.value,
            )
            true
        }
        if (updatedInMain) return true

        // INVARIANT: Apple 5.1.3 / ADR-003 §2.1 — hk.sqlite title edits NEVER touch main.sqlite or bikes odometer.
        return hkDb.transactionWithResult {
            val hkSummary = hkDb.healthKitDatabaseQueries
                .selectAllHkRideSummaries()
                .executeAsList()
                .firstOrNull { it.id == parsedRideId.value } ?: return@transactionWithResult false
            hkDb.healthKitDatabaseQueries.updateHkRideMetadata(
                title = normalizedTitle,
                bike_id = hkSummary.bike_id,
                id = parsedRideId.value,
            )
            true
        }
    }

    override suspend fun saveSavedRoute(record: SavedRouteRecord, originSource: String) {
        // INVARIANT: Apple 5.1.3 — reject APPLE_HEALTHKIT origin before any write to backup-eligible main.sqlite.
        require(!SavedRouteRecord.isForbiddenHealthKitSource(originSource)) {
            "Apple 5.1.3 violation: saved routes cannot originate from APPLE_HEALTHKIT"
        }
        require(!SavedRouteRecord.isForbiddenHealthKitSource(record.sourceKind)) {
            "Apple 5.1.3 violation: saved routes cannot have APPLE_HEALTHKIT sourceKind"
        }
        mainDb.transaction {
            mainDb.mainDatabaseQueries.upsertSavedRoute(
                id = record.id,
                title = record.title,
                region_pack_id = record.regionPackId,
                encoded_polyline6 = record.encodedPolyline6,
                waypoints_json = record.waypointsJson,
                distance_meters = record.distanceMeters,
                elevation_gain_meters = record.elevationGainMeters,
                estimated_minutes = record.estimatedMinutes.toLong(),
                bike_profile = record.bikeProfile,
                road_preference = record.roadPreference,
                route_optimization = record.routeOptimization,
                is_loop = if (record.isLoop) 1L else 0L,
                is_favorite = if (record.isFavorite) 1L else 0L,
                source_kind = record.sourceKind,
                created_at_ms = record.createdAtMs,
                last_used_at_ms = record.lastUsedAtMs,
            )
        }
    }

    override suspend fun listSavedRoutes(regionPackId: String?): List<SavedRouteRecord> {
        val rows = if (regionPackId == null) {
            mainDb.mainDatabaseQueries.selectAllSavedRoutes().executeAsList()
        } else {
            mainDb.mainDatabaseQueries.selectSavedRoutesByPack(regionPackId).executeAsList()
        }
        return rows.map(::mapSavedRoute)
    }

    override suspend fun getSavedRoute(id: String): SavedRouteRecord? =
        mainDb.mainDatabaseQueries.selectSavedRouteById(id).executeAsOneOrNull()?.let(::mapSavedRoute)

    override suspend fun setSavedRouteFavorite(id: String, isFavorite: Boolean): Boolean =
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectSavedRouteById(id).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.setSavedRouteFavorite(
                is_favorite = if (isFavorite) 1L else 0L,
                id = id,
            )
            true
        }

    override suspend fun touchSavedRouteUsed(id: String, usedAtMs: Long): Boolean {
        require(usedAtMs >= 0L) { "usedAtMs must be >= 0" }
        return mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectSavedRouteById(id).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.touchSavedRouteUsed(
                last_used_at_ms = usedAtMs,
                id = id,
            )
            true
        }
    }

    override suspend fun renameSavedRoute(id: String, title: String): Boolean {
        val trimmed = title.trim()
        require(trimmed.isNotEmpty()) { "Saved route title must not be blank" }
        return mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectSavedRouteById(id).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.renameSavedRoute(
                title = trimmed,
                id = id,
            )
            true
        }
    }

    override suspend fun deleteSavedRoute(id: String): Boolean =
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectSavedRouteById(id).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.deleteSavedRouteById(id)
            true
        }

    override suspend fun getMainRidesOnly(): List<Ride> =
        mainDb.mainDatabaseQueries.selectAllRides().executeAsList().map { mapMainRide(it) }

    override suspend fun getHealthKitRidesOnly(): List<Ride> =
        hkDb.healthKitDatabaseQueries.selectAllHkRides().executeAsList().map { mapHkRide(it) }

    override suspend fun deleteRide(rideId: UuidV7): Boolean {
        val rideIdStr = rideId.value
        val mainRow = mainDb.mainDatabaseQueries.selectRideById(rideIdStr).executeAsOneOrNull()
        val inMain = mainRow != null
        val inHk = hkDb.healthKitDatabaseQueries.selectHkRideById(rideIdStr).executeAsOneOrNull() != null
        if (!inMain && !inHk) return false

        val affectedHexes = LinkedHashSet<Long>()
        if (mainRow != null) {
            affectedHexes.addAll(mainDb.mainDatabaseQueries.selectHexIdsByRideId(rideIdStr).executeAsList())
            hkDb.healthKitDatabaseQueries.deleteHkSupersedesByMainRideId(rideIdStr)
            mainDb.transaction {
                deleteMainRideInCurrentTransaction(rideIdStr)
                adjustMainBikeDistanceInCurrentTransaction(
                    bikeId = mainRow.bike_id?.let { UuidV7(it) },
                    deltaMeters = -mainRow.distance_meters,
                )
            }
        }
        if (inHk) {
            affectedHexes.addAll(hkDb.healthKitDatabaseQueries.selectHkHexIdsByRideId(rideIdStr).executeAsList())
            hkDb.transaction {
                deleteHkRideInCurrentTransaction(rideIdStr)
            }
        }

        recomputeCacheForAffectedHexes(affectedHexes)
        return true
    }

    override suspend fun saveBike(bike: Bike) {
        // INVARIANT: Never use INSERT OR REPLACE on bikes — preserve iOS/Android extended garage columns on conflict.
        mainDb.transaction {
            mainDb.mainDatabaseQueries.insertBikeIfAbsent(
                id = bike.id.value,
                name = bike.name,
                brand = bike.brand,
                model = bike.model,
                is_primary = if (bike.isPrimary) 1L else 0L,
                cumulative_distance_meters = bike.cumulativeDistanceMeters,
                created_at_ms = bike.createdAtMs,
            )
            mainDb.mainDatabaseQueries.updateBike(
                name = bike.name,
                brand = bike.brand,
                model = bike.model,
                is_primary = if (bike.isPrimary) 1L else 0L,
                cumulative_distance_meters = bike.cumulativeDistanceMeters,
                created_at_ms = bike.createdAtMs,
                id = bike.id.value,
            )
        }
    }

    override suspend fun getBikeById(bikeId: UuidV7): Bike? =
        mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull()?.let { row ->
            Bike(
                id = UuidV7(row.id),
                name = row.name,
                brand = row.brand,
                model = row.model,
                isPrimary = row.is_primary != 0L,
                cumulativeDistanceMeters = row.cumulative_distance_meters,
                createdAtMs = row.created_at_ms,
            )
        }

    override suspend fun getAllBikes(): List<Bike> =
        mainDb.mainDatabaseQueries.selectAllBikes().executeAsList().map { row ->
            Bike(
                id = UuidV7(row.id),
                name = row.name,
                brand = row.brand,
                model = row.model,
                isPrimary = row.is_primary != 0L,
                cumulativeDistanceMeters = row.cumulative_distance_meters,
                createdAtMs = row.created_at_ms,
            )
        }

    override suspend fun deleteBike(bikeId: UuidV7): Boolean {
        val exists = mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull() != null
        if (!exists) return false
        mainDb.mainDatabaseQueries.deleteBikeById(bikeId.value)
        return true
    }

    override suspend fun saveMaintenanceSchedule(schedule: MaintenanceSchedule) {
        // INVARIANT: Never use INSERT OR REPLACE on maintenance_schedules — preserves FK child
        // maintenance_schedule_meta (ON DELETE CASCADE) and maintenance_history.schedule_id (ON DELETE SET NULL).
        mainDb.transaction {
            mainDb.mainDatabaseQueries.insertMaintenanceScheduleIfAbsent(
                id = schedule.id.value,
                bike_id = schedule.bikeId.value,
                component_name = schedule.componentName,
                interval_meters = schedule.intervalMeters,
                interval_days = schedule.intervalDays?.toLong(),
                last_serviced_at_ms = schedule.lastServicedAtMs,
                last_serviced_odometer_meters = schedule.lastServicedOdometerMeters,
            )
            mainDb.mainDatabaseQueries.updateMaintenanceSchedule(
                bike_id = schedule.bikeId.value,
                component_name = schedule.componentName,
                interval_meters = schedule.intervalMeters,
                interval_days = schedule.intervalDays?.toLong(),
                last_serviced_at_ms = schedule.lastServicedAtMs,
                last_serviced_odometer_meters = schedule.lastServicedOdometerMeters,
                id = schedule.id.value,
            )
        }
    }

    override suspend fun getAllMaintenanceSchedules(): List<MaintenanceSchedule> =
        mainDb.mainDatabaseQueries
            .selectAllMaintenanceSchedules()
            .executeAsList()
            .map(::mapMaintenanceSchedule)

    override suspend fun getMaintenanceSchedulesForBike(bikeId: UuidV7): List<MaintenanceSchedule> =
        mainDb.mainDatabaseQueries
            .selectMaintenanceSchedulesByBikeId(bikeId.value)
            .executeAsList()
            .map(::mapMaintenanceSchedule)

    override suspend fun deleteMaintenanceSchedule(scheduleId: UuidV7): Boolean {
        val exists = mainDb.mainDatabaseQueries
            .selectMaintenanceScheduleById(scheduleId.value)
            .executeAsOneOrNull() != null
        if (!exists) return false
        mainDb.mainDatabaseQueries.deleteMaintenanceScheduleById(scheduleId.value)
        return true
    }

    override suspend fun deleteMaintenanceSchedulesForBike(bikeId: UuidV7) {
        mainDb.mainDatabaseQueries.deleteMaintenanceSchedulesByBikeId(bikeId.value)
    }

    override suspend fun upsertMaintenanceScheduleMeta(record: MaintenanceScheduleMetaRecord) {
        mainDb.transaction {
            mainDb.mainDatabaseQueries.upsertMaintenanceScheduleMeta(
                schedule_id = record.scheduleId,
                preset_kind = record.presetKind,
                notes = record.notes,
                last_alerted_cycle_token = record.lastAlertedCycleToken,
                created_at_ms = record.createdAtMs,
            )
        }
    }

    override suspend fun getMaintenanceScheduleMeta(scheduleId: String): MaintenanceScheduleMetaRecord? =
        mainDb.mainDatabaseQueries
            .selectMaintenanceScheduleMetaByScheduleId(scheduleId)
            .executeAsOneOrNull()
            ?.let(::mapMaintenanceScheduleMeta)

    override suspend fun listAllMaintenanceScheduleMeta(): List<MaintenanceScheduleMetaRecord> =
        mainDb.mainDatabaseQueries
            .selectAllMaintenanceScheduleMeta()
            .executeAsList()
            .map(::mapMaintenanceScheduleMeta)

    override suspend fun listMaintenanceScheduleMetaForBike(bikeId: String): List<MaintenanceScheduleMetaRecord> =
        mainDb.mainDatabaseQueries
            .selectMaintenanceScheduleMetaForBike(bikeId)
            .executeAsList()
            .map(::mapMaintenanceScheduleMeta)

    override suspend fun deleteMaintenanceScheduleMeta(scheduleId: String): Boolean =
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectMaintenanceScheduleMetaByScheduleId(scheduleId).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.deleteMaintenanceScheduleMetaByScheduleId(scheduleId)
            true
        }

    override suspend fun stampMaintenanceAlertCycleTokens(tokensByScheduleId: Map<String, String>) {
        if (tokensByScheduleId.isEmpty()) return
        for ((scheduleId, token) in tokensByScheduleId) {
            require(scheduleId.isNotBlank()) { "scheduleId must not be blank" }
            require(token.isNotBlank()) { "cycle token must not be blank" }
        }
        mainDb.transaction {
            for ((scheduleId, token) in tokensByScheduleId) {
                if (mainDb.mainDatabaseQueries.selectMaintenanceScheduleById(scheduleId).executeAsOneOrNull() == null) {
                    continue
                }
                mainDb.mainDatabaseQueries.insertMaintenanceScheduleMetaIfAbsent(
                    schedule_id = scheduleId,
                    preset_kind = MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND,
                    notes = null,
                    last_alerted_cycle_token = token,
                    created_at_ms = 0L,
                )
                mainDb.mainDatabaseQueries.updateMaintenanceScheduleAlertToken(
                    last_alerted_cycle_token = token,
                    schedule_id = scheduleId,
                )
            }
        }
    }

    override suspend fun recordMaintenanceServiceAndHistory(
        historyEntryId: String,
        bikeId: String,
        scheduleId: String,
        componentName: String,
        presetKind: String,
        actionLabel: String,
        servicedAtMs: Long,
        backupEligibleOdometerMeters: Double,
        notes: String?,
        newAlertCycleToken: String?,
    ): MaintenanceHistoryRecord {
        // INVARIANT: Apple 5.1.3 — only backup-eligible (non-HealthKit) odometer enters main.sqlite.
        val historyRecord = MaintenanceHistoryRecord(
            id = historyEntryId,
            bikeId = bikeId,
            scheduleId = scheduleId,
            componentName = componentName,
            presetKind = presetKind,
            actionLabel = actionLabel,
            servicedAtMs = servicedAtMs,
            odometerMeters = backupEligibleOdometerMeters,
            notes = notes,
        )
        return mainDb.transactionWithResult {
            val scheduleRow = mainDb.mainDatabaseQueries
                .selectMaintenanceScheduleById(scheduleId)
                .executeAsOneOrNull()
                ?: throw IllegalArgumentException("MaintenanceSchedule '$scheduleId' does not exist")
            require(scheduleRow.bike_id == bikeId) {
                "MaintenanceSchedule '$scheduleId' does not belong to bike '$bikeId'"
            }
            mainDb.mainDatabaseQueries.updateMaintenanceScheduleServiceState(
                last_serviced_at_ms = servicedAtMs,
                last_serviced_odometer_meters = backupEligibleOdometerMeters,
                id = scheduleId,
            )
            mainDb.mainDatabaseQueries.insertMaintenanceHistoryEntry(
                id = historyRecord.id,
                bike_id = historyRecord.bikeId,
                schedule_id = historyRecord.scheduleId,
                component_name = historyRecord.componentName,
                preset_kind = historyRecord.presetKind,
                action_label = historyRecord.actionLabel,
                serviced_at_ms = historyRecord.servicedAtMs,
                odometer_meters = historyRecord.odometerMeters,
                notes = historyRecord.notes,
            )
            val existingMeta = mainDb.mainDatabaseQueries
                .selectMaintenanceScheduleMetaByScheduleId(scheduleId)
                .executeAsOneOrNull()
            if (existingMeta != null) {
                mainDb.mainDatabaseQueries.updateMaintenanceScheduleAlertToken(
                    last_alerted_cycle_token = newAlertCycleToken,
                    schedule_id = scheduleId,
                )
            } else if (newAlertCycleToken != null) {
                mainDb.mainDatabaseQueries.insertMaintenanceScheduleMetaIfAbsent(
                    schedule_id = scheduleId,
                    preset_kind = historyRecord.presetKind,
                    notes = null,
                    last_alerted_cycle_token = newAlertCycleToken,
                    created_at_ms = servicedAtMs,
                )
            }
            historyRecord
        }
    }

    override suspend fun undoMaintenanceService(
        historyEntryId: String,
        scheduleId: String,
        previousServicedAtMs: Long?,
        previousServicedOdometerMeters: Double,
        previousAlertCycleToken: String?,
    ): Boolean {
        require(previousServicedOdometerMeters.isFinite()) {
            "previousServicedOdometerMeters must be finite"
        }
        previousServicedAtMs?.let {
            require(it >= 0L) { "previousServicedAtMs must be >= 0" }
        }
        return mainDb.transactionWithResult {
            val historyRow = mainDb.mainDatabaseQueries
                .selectMaintenanceHistoryById(historyEntryId)
                .executeAsOneOrNull() ?: return@transactionWithResult false
            if (historyRow.schedule_id != scheduleId) {
                return@transactionWithResult false
            }
            val scheduleRow = mainDb.mainDatabaseQueries
                .selectMaintenanceScheduleById(scheduleId)
                .executeAsOneOrNull() ?: return@transactionWithResult false
            if (scheduleRow.last_serviced_at_ms != historyRow.serviced_at_ms ||
                scheduleRow.last_serviced_odometer_meters != historyRow.odometer_meters
            ) {
                return@transactionWithResult false
            }
            val latestHistoryId = mainDb.mainDatabaseQueries
                .selectLatestMaintenanceHistoryIdForSchedule(scheduleId)
                .executeAsOneOrNull()
            if (latestHistoryId != historyEntryId) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.deleteMaintenanceHistoryEntryById(historyEntryId)
            mainDb.mainDatabaseQueries.updateMaintenanceScheduleServiceState(
                last_serviced_at_ms = previousServicedAtMs,
                last_serviced_odometer_meters = previousServicedOdometerMeters,
                id = scheduleId,
            )
            val existingMeta = mainDb.mainDatabaseQueries
                .selectMaintenanceScheduleMetaByScheduleId(scheduleId)
                .executeAsOneOrNull()
            if (existingMeta != null) {
                mainDb.mainDatabaseQueries.updateMaintenanceScheduleAlertToken(
                    last_alerted_cycle_token = previousAlertCycleToken,
                    schedule_id = scheduleId,
                )
            } else if (previousAlertCycleToken != null) {
                mainDb.mainDatabaseQueries.insertMaintenanceScheduleMetaIfAbsent(
                    schedule_id = scheduleId,
                    preset_kind = MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND,
                    notes = null,
                    last_alerted_cycle_token = previousAlertCycleToken,
                    created_at_ms = 0L,
                )
            }
            true
        }
    }

    override suspend fun listMaintenanceHistoryForBike(bikeId: String): List<MaintenanceHistoryRecord> =
        mainDb.mainDatabaseQueries
            .selectMaintenanceHistoryForBike(bikeId)
            .executeAsList()
            .map(::mapMaintenanceHistory)

    override suspend fun listAllMaintenanceHistory(): List<MaintenanceHistoryRecord> =
        mainDb.mainDatabaseQueries
            .selectAllMaintenanceHistory()
            .executeAsList()
            .map(::mapMaintenanceHistory)

    override suspend fun insertMaintenanceHistoryEntry(record: MaintenanceHistoryRecord) {
        mainDb.transaction {
            mainDb.mainDatabaseQueries.insertMaintenanceHistoryEntry(
                id = record.id,
                bike_id = record.bikeId,
                schedule_id = record.scheduleId,
                component_name = record.componentName,
                preset_kind = record.presetKind,
                action_label = record.actionLabel,
                serviced_at_ms = record.servicedAtMs,
                odometer_meters = record.odometerMeters,
                notes = record.notes,
            )
        }
    }

    override suspend fun updateMaintenanceHistoryNotes(entryId: String, notes: String?): Boolean =
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectMaintenanceHistoryById(entryId).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.updateMaintenanceHistoryNotes(
                notes = notes,
                id = entryId,
            )
            true
        }

    override suspend fun deleteMaintenanceHistoryEntry(entryId: String): Boolean =
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectMaintenanceHistoryById(entryId).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.deleteMaintenanceHistoryEntryById(entryId)
            true
        }

    suspend fun getDatabaseSummary(mainDatabaseSizeBytes: Long = 0L): AtlasDatabaseSummary {
        val mainRides = getMainRidesOnly()
        val totalRides = getAllRides()
        val unlockedHexes = getLiveUnlockedHexes()
        val privacyZones = getAllPrivacyZones()
        val bikes = getAllBikes()
        return AtlasDatabaseSummary(
            mainRideCount = mainRides.size,
            totalRideCount = totalRides.size,
            unlockedHexCount = unlockedHexes.size,
            activePrivacyZoneCount = privacyZones.count { it.active },
            bikeCount = bikes.size,
            mainDatabaseSizeBytes = mainDatabaseSizeBytes.coerceAtLeast(0L),
        )
    }

    suspend fun assignUnownedMainRidesToBike(bikeId: UuidV7): Int = mainDb.transactionWithResult {
        if (mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull() == null) {
            return@transactionWithResult 0
        }
        val unowned = mainDb.mainDatabaseQueries.selectAllRides().executeAsList().filter { it.bike_id == null }
        if (unowned.isEmpty()) return@transactionWithResult 0
        val addedMeters = unowned.sumOf { it.distance_meters.coerceAtLeast(0.0) }
        mainDb.mainDatabaseQueries.assignUnownedRidesToBike(bike_id = bikeId.value)
        adjustMainBikeDistanceInCurrentTransaction(bikeId = bikeId, deltaMeters = addedMeters)
        unowned.size
    }

    private val policyGeneration = RouteRevision()
    val routePolicy = policyGeneration.changes
    val stableRoutePolicy: Long? get() = policyGeneration.stableValue
    fun bindRouteChanges(serialize: (() -> Unit) -> Unit) = policyGeneration.bind(serialize)

    override suspend fun savePrivacyZone(zone: PrivacyZone) = policyGeneration.duringWrite {
        mainDb.transaction {
            mainDb.mainDatabaseQueries.upsertPrivacyZone(
                id = zone.id.value,
                name = zone.name,
                kind = zone.kind.name,
                center_lat_deg = zone.centerLatDeg,
                center_lon_deg = zone.centerLonDeg,
                radius_meters = zone.radiusMeters,
                jitter_lat_deg = zone.jitterLatDeg,
                jitter_lon_deg = zone.jitterLonDeg,
                created_at_ms = zone.createdAtMs,
                active = if (zone.active) 1L else 0L,
            )
            advanceProgressPolicyVersionInCurrentTransaction()
        }
    }

    suspend fun setPrivacyZoneActive(zoneId: UuidV7, active: Boolean): Boolean = policyGeneration.duringWrite {
        mainDb.transactionWithResult {
            val row = mainDb.mainDatabaseQueries.selectPrivacyZoneById(zoneId.value).executeAsOneOrNull()
                ?: return@transactionWithResult false
            mainDb.mainDatabaseQueries.upsertPrivacyZone(
                id = row.id,
                name = row.name,
                kind = row.kind,
                center_lat_deg = row.center_lat_deg,
                center_lon_deg = row.center_lon_deg,
                radius_meters = row.radius_meters,
                jitter_lat_deg = row.jitter_lat_deg,
                jitter_lon_deg = row.jitter_lon_deg,
                created_at_ms = row.created_at_ms,
                active = if (active) 1L else 0L,
            )
            advanceProgressPolicyVersionInCurrentTransaction()
            true
        }
    }

    override suspend fun getAllPrivacyZones(): List<PrivacyZone> = readPrivacyZones()

    private fun readPrivacyZones(): List<PrivacyZone> =
        mainDb.mainDatabaseQueries.selectAllPrivacyZones().executeAsList().map { row ->
            PrivacyZone(
                id = UuidV7(row.id),
                name = row.name,
                kind = PrivacyZoneKind.valueOf(row.kind),
                centerLatDeg = row.center_lat_deg,
                centerLonDeg = row.center_lon_deg,
                radiusMeters = row.radius_meters,
                jitterLatDeg = row.jitter_lat_deg,
                jitterLonDeg = row.jitter_lon_deg,
                createdAtMs = row.created_at_ms,
                active = row.active != 0L,
            )
        }

    override suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean = policyGeneration.duringWrite {
        mainDb.transactionWithResult {
            if (mainDb.mainDatabaseQueries.selectPrivacyZoneById(zoneId.value).executeAsOneOrNull() == null) {
                return@transactionWithResult false
            }
            mainDb.mainDatabaseQueries.deletePrivacyZoneById(zoneId.value)
            advanceProgressPolicyVersionInCurrentTransaction()
            true
        }
    }

    override suspend fun saveRegionPack(pack: RegionPack) {
        mainDb.mainDatabaseQueries.upsertRegionPack(
            pack_id = pack.packId,
            name = pack.name,
            pack_version = pack.packVersion,
            graph_epoch_id = pack.graphEpochId,
            hex_denominator_version = pack.hexDenominatorVersion.toLong(),
            valhalla_tile_ids_json = json.encodeToString(pack.valhallaTileIds),
            total_rideable_hex_count = pack.totalRideableHexCount,
            size_bytes = pack.sizeBytes,
            is_downloaded = if (pack.isDownloaded) 1L else 0L,
            is_home_pack = if (pack.isHomePack) 1L else 0L,
            downloaded_at_ms = pack.downloadedAtMs,
        )
    }

    override suspend fun getAllRegionPacks(): List<RegionPack> =
        mainDb.mainDatabaseQueries.selectAllRegionPacks().executeAsList().map { row ->
            RegionPack(
                packId = row.pack_id,
                name = row.name,
                packVersion = row.pack_version,
                graphEpochId = row.graph_epoch_id,
                hexDenominatorVersion = row.hex_denominator_version.toInt(),
                valhallaTileIds = json.decodeFromString(row.valhalla_tile_ids_json),
                totalRideableHexCount = row.total_rideable_hex_count,
                sizeBytes = row.size_bytes,
                isDownloaded = row.is_downloaded != 0L,
                isHomePack = row.is_home_pack != 0L,
                downloadedAtMs = row.downloaded_at_ms,
            )
        }

    override suspend fun saveEntitlementState(state: PersistedEntitlementState) = policyGeneration.duringWrite {
        mainDb.mainDatabaseQueries.upsertEntitlementState(
            plan_type = state.planType.name,
            paid_through_epoch_ms = state.paidThroughEpochMs,
            last_verified_online_epoch_ms = state.lastVerifiedOnlineEpochMs,
            trial_ends_at_epoch_ms = state.trialEndsAtEpochMs,
            is_pending_purchase = if (state.isPendingPurchase) 1L else 0L,
            deferred_downgrade_pending = if (state.deferredDowngradePending) 1L else 0L,
            downgrade_applied_while_idle = if (state.downgradeAppliedWhileIdle) 1L else 0L,
            max_seen_wall_clock_ms = state.maxSeenWallClockMs,
            active_account_id = state.activeAccountId,
        )
    }

    override suspend fun getEntitlementState(): PersistedEntitlementState = readEntitlement()

    private fun readEntitlement(): PersistedEntitlementState {
        val row = mainDb.mainDatabaseQueries.selectEntitlementState().executeAsOneOrNull()
            ?: return PersistedEntitlementState()
        return PersistedEntitlementState(
            planType = PlanType.valueOf(row.plan_type),
            paidThroughEpochMs = row.paid_through_epoch_ms,
            lastVerifiedOnlineEpochMs = row.last_verified_online_epoch_ms,
            trialEndsAtEpochMs = row.trial_ends_at_epoch_ms,
            isPendingPurchase = row.is_pending_purchase != 0L,
            deferredDowngradePending = row.deferred_downgrade_pending != 0L,
            downgradeAppliedWhileIdle = row.downgrade_applied_while_idle != 0L,
            maxSeenWallClockMs = row.max_seen_wall_clock_ms,
            activeAccountId = row.active_account_id,
        )
    }

    override fun editQuota(
        transform: (QuotaState, PersistedEntitlementState) -> QuotaState,
    ): QuotaState = mainDb.transactionWithResult { applyQuotaEdit(transform) }

    // Only the outer COMMIT permits the route owner to settle its receipt.
    fun editRouteQuota(
        expectedZones: Set<PrivacyZone>,
        transform: (QuotaState, PersistedEntitlementState) -> QuotaState,
    ): QuotaState = mainDb.transactionWithResult(noEnclosing = true) {
        applyQuotaEdit { quota, entitlement ->
            if (readPrivacyZones().filter { it.active }.toSet() != expectedZones) quota
            else transform(quota, entitlement)
        }
    }

    private fun applyQuotaEdit(transform: (QuotaState, PersistedEntitlementState) -> QuotaState): QuotaState {
        mainDb.mainDatabaseQueries.lockQuotaForUpdate()
        val previous = readQuota()
        val updated = transform(previous, readEntitlement())
        if (updated != previous) writeQuota(updated)
        return updated
    }

    override suspend fun saveQuotaState(state: QuotaState) = writeQuota(state)

    private fun writeQuota(state: QuotaState) {
        mainDb.mainDatabaseQueries.upsertQuotaState(
            onboarding_first_quest_used = if (state.onboardingFirstQuestUsed) 1L else 0L,
            smart_quest_usage_json = json.encodeToString(state.smartQuestUsageEpochMs),
            home_region_pack_id = state.homeRegionPackId,
            last_home_pack_switch_epoch_ms = state.lastHomePackSwitchEpochMs,
            max_seen_wall_clock_ms = state.maxSeenWallClockMs,
        )
    }

    override suspend fun getQuotaState(): QuotaState = readQuota()

    private fun readQuota(): QuotaState {
        val row = mainDb.mainDatabaseQueries.selectQuotaState().executeAsOneOrNull()
            ?: return QuotaState()
        return QuotaState(
            onboardingFirstQuestUsed = row.onboarding_first_quest_used != 0L,
            smartQuestUsageEpochMs = json.decodeFromString(row.smart_quest_usage_json),
            homeRegionPackId = row.home_region_pack_id,
            lastHomePackSwitchEpochMs = row.last_home_pack_switch_epoch_ms,
            maxSeenWallClockMs = row.max_seen_wall_clock_ms,
        )
    }

    override suspend fun getLiveUnlockedHexes(): Set<Hex> =
        cacheDb.unlockedHexCacheDatabaseQueries
            .selectAllUnlockedHexes()
            .executeAsList()
            .mapTo(LinkedHashSet()) { row ->
                Hex(
                    id = HexId(row.h3_res10),
                    firstUnlockedAtMs = row.first_unlocked_at_ms,
                    provenanceBitmask = row.provenance_bitmask.toInt(),
                )
            }

    // INVARIANT: Apple 5.1.3 — read strictly from main.sqlite so graduated hexes never inherit an earlier hk.sqlite timestamp.
    override suspend fun getShareSafeUnlockedHexes(): Set<Hex> =
        shareSafeUnlockedHexesBlocking()

    internal fun shareSafeUnlockedHexesBlocking(): Set<Hex> =
        mainDb.mainDatabaseQueries
            .selectEarliestNonHkHexUnlocks()
            .executeAsList()
            .mapNotNullTo(LinkedHashSet()) { row ->
                val earliestMs = row.first_unlocked_at_ms ?: return@mapNotNullTo null
                val sampleBit = row.sample_provenance?.toInt() ?: Hex.PROVENANCE_NATIVE_GPS
                val safeBitmask = if ((sampleBit and Hex.NON_HEALTHKIT_MASK) != 0) {
                    sampleBit and Hex.NON_HEALTHKIT_MASK
                } else {
                    Hex.PROVENANCE_NATIVE_GPS
                }
                Hex(
                    id = HexId(row.h3_res10),
                    firstUnlockedAtMs = earliestMs,
                    provenanceBitmask = safeBitmask,
                )
            }

    /**
     * Pure read-only recomputation of unlocked Hexes directly from `main.sqlite` and `hk.sqlite`
     * witnesses without mutating the live cache — used to verify the ADR-003 §2.2 CI Integrity Invariant.
     */
    fun computeExpectedUnlockedHexesFromWitnesses(): Set<Hex> {
        val bitmasks = LinkedHashMap<Long, Int>()
        val earliestTs = LinkedHashMap<Long, Long>()

        mainDb.mainDatabaseQueries.selectAllWitnesses().executeAsList().forEach { row ->
            val h3 = row.h3_res10
            bitmasks[h3] = (bitmasks[h3] ?: 0) or row.provenance_bit.toInt()
            val prevTs = earliestTs[h3]
            earliestTs[h3] = if (prevTs == null) row.unlocked_at_ms else minOf(prevTs, row.unlocked_at_ms)
        }

        hkDb.healthKitDatabaseQueries.selectAllHkWitnesses().executeAsList().forEach { row ->
            val h3 = row.h3_res10
            bitmasks[h3] = (bitmasks[h3] ?: 0) or Hex.PROVENANCE_APPLE_HEALTHKIT
            val prevTs = earliestTs[h3]
            earliestTs[h3] = if (prevTs == null) row.unlocked_at_ms else minOf(prevTs, row.unlocked_at_ms)
        }

        return bitmasks.keys.sorted().mapTo(LinkedHashSet()) { h3 ->
            Hex(
                id = HexId(h3),
                firstUnlockedAtMs = earliestTs.getValue(h3),
                provenanceBitmask = bitmasks.getValue(h3),
            )
        }
    }

    override suspend fun rebuildUnlockedHexes(): Set<Hex> = rebuildUnlockedHexesBlocking()

    /** Synchronous deterministic cache rebuild used during cold-start recovery when cache DB was missing/evicted. */
    internal fun rebuildUnlockedHexesBlocking(): Set<Hex> {
        val rebuilt = computeExpectedUnlockedHexesFromWitnesses()
        cacheDb.transaction {
            cacheDb.unlockedHexCacheDatabaseQueries.deleteAllUnlockedHexes()
            rebuilt.forEach { hex ->
                cacheDb.unlockedHexCacheDatabaseQueries.upsertUnlockedHex(
                    h3_res10 = hex.id.raw,
                    provenance_bitmask = hex.provenanceBitmask.toLong(),
                    first_unlocked_at_ms = hex.firstUnlockedAtMs,
                )
            }
        }
        return rebuilt
    }

    override suspend fun deleteAllHealthKitData() {
        hkDb.transaction {
            hkDb.healthKitDatabaseQueries.deleteAllHkSupersedes()
            hkDb.healthKitDatabaseQueries.deleteAllHkHexWitnesses()
            hkDb.healthKitDatabaseQueries.deleteAllHkRes7()
            hkDb.healthKitDatabaseQueries.deleteAllHkRides()
        }
        rebuildUnlockedHexes()
    }

    private fun recomputeCacheForAffectedHexes(affectedHexes: Set<Long>) {
        if (affectedHexes.isEmpty()) return
        cacheDb.transaction {
            for (h3 in affectedHexes) {
                var bitmask = 0
                var earliest: Long? = null

                mainDb.mainDatabaseQueries.selectWitnessesByHexId(h3).executeAsList().forEach { w ->
                    bitmask = bitmask or w.provenance_bit.toInt()
                    earliest = if (earliest == null) w.unlocked_at_ms else minOf(earliest!!, w.unlocked_at_ms)
                }
                hkDb.healthKitDatabaseQueries.selectHkWitnessesByHexId(h3).executeAsList().forEach { unlockedAt ->
                    bitmask = bitmask or Hex.PROVENANCE_APPLE_HEALTHKIT
                    earliest = if (earliest == null) unlockedAt else minOf(earliest!!, unlockedAt)
                }

                if (bitmask == 0 || earliest == null) {
                    cacheDb.unlockedHexCacheDatabaseQueries.deleteUnlockedHexById(h3)
                } else {
                    cacheDb.unlockedHexCacheDatabaseQueries.upsertUnlockedHex(
                        h3_res10 = h3,
                        provenance_bitmask = bitmask.toLong(),
                        first_unlocked_at_ms = earliest!!,
                    )
                }
            }
        }
    }

    private fun writeMainRideInCurrentTransaction(ride: Ride, trackJson: String?) {
        val rideIdStr = ride.id.value
        mainDb.mainDatabaseQueries.deleteRideHexWitnessesByRideId(rideIdStr)
        mainDb.mainDatabaseQueries.deleteRideRes7ByRideId(rideIdStr)
        mainDb.mainDatabaseQueries.upsertRide(
            id = rideIdStr,
            rider_id = ride.riderId.value,
            bike_id = ride.bikeId?.value,
            quest_id = ride.questId?.value,
            title = ride.title,
            started_at_ms = ride.startedAtMs,
            ended_at_ms = ride.endedAtMs,
            distance_meters = ride.distanceMeters,
            start_h3_res8 = ride.startH3Res8.raw,
            h3_library_version = ride.h3LibraryVersion.toLong(),
            hex_set_format_version = ride.hexSetFormatVersion.toLong(),
            track_json = trackJson,
            source_provider = ride.provenance.sourceProvider.name,
            device_manufacturer = ride.provenance.deviceManufacturer,
            device_model = ride.provenance.deviceModel,
            external_source_id = ride.provenance.externalSourceId,
            external_source_bundle_id = ride.provenance.externalSourceBundleId,
            integrity_flag = ride.provenance.integrityFlag.name,
            social_visibility_eligible = if (ride.provenance.socialVisibilityEligible) 1L else 0L,
            imported_at_ms = ride.provenance.importedAtMs,
        )
        val bit = ride.provenance.sourceProvider.provenanceBit.toLong()
        ride.unlockedHexIds.forEach { hexId ->
            mainDb.mainDatabaseQueries.insertRideHexWitness(
                ride_id = rideIdStr,
                h3_res10 = hexId.raw,
                provenance_bit = bit,
                unlocked_at_ms = ride.startedAtMs,
            )
        }
        ride.res7FilterHexIds.forEach { res7 ->
            mainDb.mainDatabaseQueries.insertRideRes7Index(
                ride_id = rideIdStr,
                h3_res7 = res7.raw,
            )
        }
    }

    private fun commitMainRideInCurrentTransaction(
        ride: Ride,
        trackJson: String?,
        measureOpeningDelta: Boolean,
        existedInHkBefore: Boolean,
    ) {
        val queries = mainDb.mainDatabaseQueries
        val existingMainRow = queries.selectRideById(ride.id.value).executeAsOneOrNull()
        val existedInMainBefore = existingMainRow != null
        if (existingMainRow != null && !existedInHkBefore && mapMainRide(existingMainRow) == ride) {
            return
        }

        queries.ensureProgressRevisionState()
        val revisionState = queries.selectProgressRevisionState().executeAsOne()
        val activeZones = queries.countActiveProgressPrivacyZones().executeAsOne()
        val shouldRecordDelta = measureOpeningDelta &&
            !existedInMainBefore &&
            !existedInHkBefore &&
            activeZones == 0L &&
            ride.provenance.socialVisibilityEligible &&
            !ride.provenance.sourceProvider.isHealthKit

        if (shouldRecordDelta) {
            val alreadyOpen: Set<HexId> = if (ride.unlockedHexIds.isEmpty()) {
                emptySet()
            } else if (ride.unlockedHexIds.size > 900) {
                queries.selectConfirmedProgressHexIds(ride.riderId.value)
                    .executeAsList()
                    .mapTo(HashSet(), ::HexId)
            } else {
                queries.selectExistingEligibleHexIdsForRider(
                    rider_id = ride.riderId.value,
                    h3_res10 = ride.unlockedHexIds.map { it.raw },
                ).executeAsList().mapTo(HashSet(), ::HexId)
            }

            writeMainRideInCurrentTransaction(ride, trackJson)

            val persistedWitnesses = queries.selectHexIdsByRideId(ride.id.value)
                .executeAsList()
                .mapTo(HashSet(), ::HexId)
            check(persistedWitnesses == ride.unlockedHexIds) {
                "Persisted witness set diverged from ride.unlockedHexIds"
            }

            val credited = persistedWitnesses - alreadyOpen
            val nextHistoryVersion = revisionState.history_version + 1L
            queries.updateProgressHistoryVersion(nextHistoryVersion)
            queries.upsertRideOpeningDelta(
                ride_id = ride.id.value,
                rider_id = ride.riderId.value,
                history_version = nextHistoryVersion,
                policy_version = revisionState.policy_version,
                h3_resolution = 10L,
                credited_hex_count = credited.size.toLong(),
                credited_h3_blob = OpeningDeltaBlobCodec.encode(credited),
            )
        } else {
            writeMainRideInCurrentTransaction(ride, trackJson)
            if (existedInMainBefore) {
                queries.deleteRideOpeningDeltaByRideId(ride.id.value)
            }
            queries.updateProgressHistoryVersion(revisionState.history_version + 1L)
        }
    }

    private fun advanceProgressHistoryVersionInCurrentTransaction(): Long {
        val queries = mainDb.mainDatabaseQueries
        queries.ensureProgressRevisionState()
        val nextHistory = queries.selectProgressRevisionState().executeAsOne().history_version + 1L
        queries.updateProgressHistoryVersion(nextHistory)
        return nextHistory
    }

    private fun advanceProgressPolicyVersionInCurrentTransaction(): Long {
        val queries = mainDb.mainDatabaseQueries
        queries.ensureProgressRevisionState()
        val nextPolicy = queries.selectProgressRevisionState().executeAsOne().policy_version + 1L
        queries.updateProgressPolicyVersion(nextPolicy)
        queries.deleteRideOpeningDeltasNotMatchingPolicyVersion(nextPolicy)
        return nextPolicy
    }

    private fun deleteMainRideInCurrentTransaction(
        rideIdStr: String,
        advanceHistoryVersion: Boolean = true,
    ) {
        val queries = mainDb.mainDatabaseQueries
        if (queries.selectRideById(rideIdStr).executeAsOneOrNull() == null) return
        queries.deleteRideHexWitnessesByRideId(rideIdStr)
        queries.deleteRideRes7ByRideId(rideIdStr)
        queries.deleteRideById(rideIdStr)
        if (advanceHistoryVersion) {
            advanceProgressHistoryVersionInCurrentTransaction()
        }
    }

    private fun writeHkRideInCurrentTransaction(ride: Ride, trackJson: String?) {
        val rideIdStr = ride.id.value
        hkDb.healthKitDatabaseQueries.deleteHkHexWitnessesByRideId(rideIdStr)
        hkDb.healthKitDatabaseQueries.deleteHkRes7ByRideId(rideIdStr)
        hkDb.healthKitDatabaseQueries.upsertHkRide(
            id = rideIdStr,
            rider_id = ride.riderId.value,
            bike_id = ride.bikeId?.value,
            quest_id = ride.questId?.value,
            title = ride.title,
            started_at_ms = ride.startedAtMs,
            ended_at_ms = ride.endedAtMs,
            distance_meters = ride.distanceMeters,
            start_h3_res8 = ride.startH3Res8.raw,
            h3_library_version = ride.h3LibraryVersion.toLong(),
            hex_set_format_version = ride.hexSetFormatVersion.toLong(),
            track_json = trackJson,
            source_provider = ride.provenance.sourceProvider.name,
            device_manufacturer = ride.provenance.deviceManufacturer,
            device_model = ride.provenance.deviceModel,
            external_source_id = ride.provenance.externalSourceId,
            external_source_bundle_id = ride.provenance.externalSourceBundleId,
            integrity_flag = ride.provenance.integrityFlag.name,
            social_visibility_eligible = 0L,
            imported_at_ms = ride.provenance.importedAtMs,
        )
        ride.unlockedHexIds.forEach { hexId ->
            hkDb.healthKitDatabaseQueries.insertHkHexWitness(
                ride_id = rideIdStr,
                h3_res10 = hexId.raw,
                unlocked_at_ms = ride.startedAtMs,
            )
        }
        ride.res7FilterHexIds.forEach { res7 ->
            hkDb.healthKitDatabaseQueries.insertHkRes7Index(
                ride_id = rideIdStr,
                h3_res7 = res7.raw,
            )
        }
    }

    private fun deleteHkRideInCurrentTransaction(rideIdStr: String) {
        hkDb.healthKitDatabaseQueries.deleteHkSupersedesByHkRideId(rideIdStr)
        hkDb.healthKitDatabaseQueries.deleteHkHexWitnessesByRideId(rideIdStr)
        hkDb.healthKitDatabaseQueries.deleteHkRes7ByRideId(rideIdStr)
        hkDb.healthKitDatabaseQueries.deleteHkRideById(rideIdStr)
    }

    private fun adjustMainBikeDistanceInCurrentTransaction(bikeId: UuidV7?, deltaMeters: Double) {
        if (bikeId == null || deltaMeters == 0.0) return
        val row = mainDb.mainDatabaseQueries.selectBikeById(bikeId.value).executeAsOneOrNull() ?: return
        val updatedDistance = (row.cumulative_distance_meters + deltaMeters).coerceAtLeast(0.0)
        mainDb.mainDatabaseQueries.updateBikeCumulativeDistance(
            cumulative_distance_meters = updatedDistance,
            id = row.id,
        )
    }

    private fun mapMaintenanceSchedule(row: Maintenance_schedules): MaintenanceSchedule =
        MaintenanceSchedule(
            id = UuidV7(row.id),
            bikeId = UuidV7(row.bike_id),
            componentName = row.component_name,
            intervalMeters = row.interval_meters,
            intervalDays = row.interval_days?.toInt(),
            lastServicedAtMs = row.last_serviced_at_ms,
            lastServicedOdometerMeters = row.last_serviced_odometer_meters,
        )

    private fun mapMaintenanceScheduleMeta(row: Maintenance_schedule_meta): MaintenanceScheduleMetaRecord =
        MaintenanceScheduleMetaRecord(
            scheduleId = row.schedule_id,
            presetKind = row.preset_kind,
            notes = row.notes,
            lastAlertedCycleToken = row.last_alerted_cycle_token,
            createdAtMs = row.created_at_ms,
        )

    private fun mapMaintenanceHistory(row: Maintenance_history): MaintenanceHistoryRecord =
        MaintenanceHistoryRecord(
            id = row.id,
            bikeId = row.bike_id,
            scheduleId = row.schedule_id,
            componentName = row.component_name,
            presetKind = row.preset_kind,
            actionLabel = row.action_label,
            servicedAtMs = row.serviced_at_ms,
            odometerMeters = row.odometer_meters,
            notes = row.notes,
        )

    private fun mapSavedRoute(row: Saved_routes): SavedRouteRecord =
        SavedRouteRecord(
            id = row.id,
            title = row.title,
            regionPackId = row.region_pack_id,
            encodedPolyline6 = row.encoded_polyline6,
            waypointsJson = row.waypoints_json,
            distanceMeters = row.distance_meters,
            elevationGainMeters = row.elevation_gain_meters,
            estimatedMinutes = row.estimated_minutes.toInt(),
            bikeProfile = row.bike_profile,
            roadPreference = row.road_preference,
            routeOptimization = row.route_optimization,
            isLoop = row.is_loop != 0L,
            isFavorite = row.is_favorite != 0L,
            sourceKind = row.source_kind,
            createdAtMs = row.created_at_ms,
            lastUsedAtMs = row.last_used_at_ms,
        )

    private fun mapMainRideSummary(row: SelectAllRideSummaries): RideSummary = RideSummary(
        id = UuidV7(row.id),
        riderId = UuidV7(row.rider_id),
        bikeId = row.bike_id?.let { UuidV7(it) },
        questId = row.quest_id?.let { UuidV7(it) },
        title = row.title,
        startedAtMs = row.started_at_ms,
        endedAtMs = row.ended_at_ms,
        distanceMeters = row.distance_meters,
        unlockedHexCount = row.unlocked_hex_count.toInt(),
        provenance = RideProvenance(
            sourceProvider = SourceProvider.valueOf(row.source_provider),
            deviceManufacturer = row.device_manufacturer,
            deviceModel = row.device_model,
            externalSourceId = row.external_source_id,
            externalSourceBundleId = row.external_source_bundle_id,
            integrityFlag = IntegrityFlag.valueOf(row.integrity_flag),
            socialVisibilityEligible = row.social_visibility_eligible != 0L,
            importedAtMs = row.imported_at_ms,
        ),
    )

    private fun mapHkRideSummary(row: SelectAllHkRideSummaries): RideSummary = RideSummary(
        id = UuidV7(row.id),
        riderId = UuidV7(row.rider_id),
        bikeId = row.bike_id?.let { UuidV7(it) },
        questId = row.quest_id?.let { UuidV7(it) },
        title = row.title,
        startedAtMs = row.started_at_ms,
        endedAtMs = row.ended_at_ms,
        distanceMeters = row.distance_meters,
        unlockedHexCount = row.unlocked_hex_count.toInt(),
        provenance = RideProvenance(
            sourceProvider = SourceProvider.valueOf(row.source_provider),
            deviceManufacturer = row.device_manufacturer,
            deviceModel = row.device_model,
            externalSourceId = row.external_source_id,
            externalSourceBundleId = row.external_source_bundle_id,
            integrityFlag = IntegrityFlag.valueOf(row.integrity_flag),
            socialVisibilityEligible = false,
            importedAtMs = row.imported_at_ms,
        ),
    )

    private fun mapMainRide(row: Rides): Ride {
        val hexIds = mainDb.mainDatabaseQueries
            .selectHexIdsByRideId(row.id)
            .executeAsList()
            .mapTo(LinkedHashSet()) { HexId(it) }
        val res7Ids = mainDb.mainDatabaseQueries
            .selectRes7ByRideId(row.id)
            .executeAsList()
            .mapTo(LinkedHashSet()) { HexId(it) }
        val track = row.track_json?.let { json.decodeFromString<Track>(it) }

        return Ride(
            id = UuidV7(row.id),
            riderId = UuidV7(row.rider_id),
            bikeId = row.bike_id?.let { UuidV7(it) },
            questId = row.quest_id?.let { UuidV7(it) },
            title = row.title,
            startedAtMs = row.started_at_ms,
            endedAtMs = row.ended_at_ms,
            distanceMeters = row.distance_meters,
            startH3Res8 = HexId(row.start_h3_res8),
            unlockedHexIds = hexIds,
            res7FilterHexIds = res7Ids,
            h3LibraryVersion = row.h3_library_version.toInt(),
            hexSetFormatVersion = row.hex_set_format_version.toInt(),
            track = track,
            provenance = RideProvenance(
                sourceProvider = SourceProvider.valueOf(row.source_provider),
                deviceManufacturer = row.device_manufacturer,
                deviceModel = row.device_model,
                externalSourceId = row.external_source_id,
                externalSourceBundleId = row.external_source_bundle_id,
                integrityFlag = IntegrityFlag.valueOf(row.integrity_flag),
                socialVisibilityEligible = row.social_visibility_eligible != 0L,
                importedAtMs = row.imported_at_ms,
            ),
        )
    }

    private fun mapHkRide(row: Hk_rides): Ride {
        val hexIds = hkDb.healthKitDatabaseQueries
            .selectHkHexIdsByRideId(row.id)
            .executeAsList()
            .mapTo(LinkedHashSet()) { HexId(it) }
        val res7Ids = hkDb.healthKitDatabaseQueries
            .selectHkRes7ByRideId(row.id)
            .executeAsList()
            .mapTo(LinkedHashSet()) { HexId(it) }
        val track = row.track_json?.let { json.decodeFromString<Track>(it) }

        return Ride(
            id = UuidV7(row.id),
            riderId = UuidV7(row.rider_id),
            bikeId = row.bike_id?.let { UuidV7(it) },
            questId = row.quest_id?.let { UuidV7(it) },
            title = row.title,
            startedAtMs = row.started_at_ms,
            endedAtMs = row.ended_at_ms,
            distanceMeters = row.distance_meters,
            startH3Res8 = HexId(row.start_h3_res8),
            unlockedHexIds = hexIds,
            res7FilterHexIds = res7Ids,
            h3LibraryVersion = row.h3_library_version.toInt(),
            hexSetFormatVersion = row.hex_set_format_version.toInt(),
            track = track,
            provenance = RideProvenance(
                sourceProvider = SourceProvider.valueOf(row.source_provider),
                deviceManufacturer = row.device_manufacturer,
                deviceModel = row.device_model,
                externalSourceId = row.external_source_id,
                externalSourceBundleId = row.external_source_bundle_id,
                integrityFlag = IntegrityFlag.valueOf(row.integrity_flag),
                socialVisibilityEligible = false,
                importedAtMs = row.imported_at_ms,
            ),
        )
    }

    companion object {
        val DEFAULT_JSON: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = false
            prettyPrint = false
        }

        // INVARIANT: encodeDefaults=true ensures Swift Codable bridge receives default fields like PrivacyZone.active.
        val BRIDGE_JSON: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            prettyPrint = false
        }
    }
}
