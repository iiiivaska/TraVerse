package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.Ride
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.RideAchievementKind
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class IosConfirmedRideProgress internal constructor(
    val observationVersion: Long,
    val confirmedRideCount: Int,
    val longestStreakDays: Int,
    val ruleVersion: Long,
    val repeatThresholds: List<Int>,
    val streakThresholds: List<Int>,
    val rideId: String?,
    val rideRepeatLevel: Int?,
    val confirmedNewHexCount: Int?,
    val confirmedExportNewHexCount: Int?,
)

interface IosConfirmedRideProgressObserver {
    fun progressDidChange()
}

class IosAtlasStorage @Throws(Exception::class) constructor(mainPath: String, hkPath: String, cachePath: String) {
    private val drivers = mutableListOf<NativeSqliteDriver>()
    private val cacheDb: UnlockedHexCacheDatabase
    private val repository: StorageRepository
    private val progressScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var progressRider: UuidV7? = null
    private var progressSource: MainRideProgressSource? = null
    private var progressObserver: IosConfirmedRideProgressObserver? = null
    private var progressObservationJob: Job? = null

    init {
        try {
            val main = open(MainDatabase.Schema, mainPath).also(drivers::add)
            val hk = open(HealthKitDatabase.Schema, hkPath).also(drivers::add)
            val cache = open(UnlockedHexCacheDatabase.Schema, cachePath).also(drivers::add)
            cacheDb = UnlockedHexCacheDatabase(cache)
            repository = StorageRepository(MainDatabase(main), HealthKitDatabase(hk), cacheDb)
            repository.rebuildUnlockedHexesBlocking()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @Throws(Exception::class)
    fun unlockedCellIds(): List<Long> = cacheDb.unlockedHexCacheDatabaseQueries.selectUnlockedCellIds().executeAsList()

    @Throws(Exception::class)
    fun shareSafeUnlockedHexTimelineJson(): String = repository.shareSafeUnlockedHexTimelineJsonBlocking()

    @Throws(Exception::class)
    fun personalUnlockedHexTimelineJson(): String = repository.personalUnlockedHexTimelineJson()

    @Throws(Exception::class)
    fun hasRide(rideId: String): Boolean = repository.hasRideBlocking(rideId)

    @Throws(Exception::class)
    fun allRideSummariesJson(): String = repository.allRideSummariesJsonBlocking()

    @Throws(Exception::class)
    fun rideByIdJson(rideId: String): String? = repository.rideByIdJsonBlocking(rideId)

    @Throws(Exception::class)
    fun updateRideMetadata(rideId: String, title: String?, bikeId: String?): Boolean =
        repository.updateRideMetadataBlocking(rideId, title, bikeId)

    @Throws(Exception::class)
    fun updateRideTitle(rideId: String, title: String): Boolean =
        repository.updateRideTitleBlocking(rideId, title)

    @Throws(Exception::class)
    fun saveSavedRoute(json: String, originSource: String) {
        val record = StorageRepository.BRIDGE_JSON.decodeFromString<SavedRouteRecord>(json)
        repository.saveSavedRouteBlocking(record, originSource)
    }

    @Throws(Exception::class)
    fun saveSavedRouteRecord(record: SavedRouteRecord, originSource: String) {
        repository.saveSavedRouteBlocking(record, originSource)
    }

    @Throws(Exception::class)
    fun listSavedRoutes(regionPackId: String?): List<SavedRouteRecord> =
        repository.listSavedRoutesBlocking(regionPackId)

    @Throws(Exception::class)
    fun savedRoutesJson(regionPackId: String?): String =
        repository.savedRoutesJsonBlocking(regionPackId)

    @Throws(Exception::class)
    fun getSavedRoute(id: String): SavedRouteRecord? =
        repository.getSavedRouteBlocking(id)

    @Throws(Exception::class)
    fun savedRouteByIdJson(id: String): String? =
        repository.savedRouteByIdJsonBlocking(id)

    @Throws(Exception::class)
    fun setSavedRouteFavorite(id: String, isFavorite: Boolean): Boolean =
        repository.setSavedRouteFavoriteBlocking(id, isFavorite)

    @Throws(Exception::class)
    fun touchSavedRouteUsed(id: String, usedAtMs: Long): Boolean =
        repository.touchSavedRouteUsedBlocking(id, usedAtMs)

    @Throws(Exception::class)
    fun renameSavedRoute(id: String, title: String): Boolean =
        repository.renameSavedRouteBlocking(id, title)

    @Throws(Exception::class)
    fun deleteSavedRoute(id: String): Boolean =
        repository.deleteSavedRouteBlocking(id)

    @Throws(Exception::class)
    fun deleteRide(rideId: String): Boolean = repository.deleteRideBlocking(rideId)

    @Throws(Exception::class)
    fun saveMainRide(json: String) {
        saveMainRide(json, measureOpeningDelta = true)
    }

    @Throws(Exception::class)
    fun saveMainRide(json: String, measureOpeningDelta: Boolean) {
        val ride = StorageRepository.BRIDGE_JSON.decodeFromString<Ride>(json)
        require(!ride.provenance.sourceProvider.isHealthKit) {
            "APPLE_HEALTHKIT rides must be saved via importHealthKitRide"
        }
        repository.saveRideBlocking(ride, measureOpeningDelta = measureOpeningDelta)
    }

    @Throws(Exception::class)
    fun insertCheckedWalMainRide(json: String): Boolean =
        insertCheckedWalMainRide(json, measureOpeningDelta = true)

    @Throws(Exception::class)
    fun insertCheckedWalMainRide(json: String, measureOpeningDelta: Boolean): Boolean {
        val ride = StorageRepository.BRIDGE_JSON.decodeFromString<Ride>(json)
        return repository.insertCheckedWalMainRideBlocking(ride, measureOpeningDelta = measureOpeningDelta)
    }

    @Throws(Exception::class)
    fun matchesCommittedCheckedWalMainRide(json: String): Boolean {
        val ride = StorageRepository.BRIDGE_JSON.decodeFromString<Ride>(json)
        return repository.matchesCommittedCheckedWalMainRide(ride)
    }

    @Throws(Exception::class)
    fun refreshConfirmedRideProgress(riderId: String) {
        val rider = UuidV7.parse(riderId)
        if (progressRider != rider) {
            progressSource?.let { source -> runBlocking { source.closeAndJoin() } }
            progressSource = repository.observeMainRideProgress(rider, progressScope)
            progressRider = rider
            observeConfirmedRideProgress(progressObserver)
        } else {
            progressSource?.requestRefresh()
        }
    }

    @Throws(Exception::class)
    fun confirmedRideProgress(riderId: String): IosConfirmedRideProgress? =
        confirmedRideProgressForRide(riderId, null)

    @Throws(Exception::class)
    fun confirmedRideProgressForRide(riderId: String, rideId: String?): IosConfirmedRideProgress? {
        if (progressRider != UuidV7.parse(riderId)) return null
        val source = progressSource ?: return null
        val projection = source.currentProjection() ?: return null
        val revision = projection.revision ?: return null
        val ride = rideId?.let { UuidV7.parseOrNull(it) ?: return null }
        if (ride != null && projection.rideAvailability(ride) == ProgressAvailability.UNOBSERVABLE) return null
        val count = projection.confirmedRideCount ?: return null
        val streak = projection.longestStreakDays ?: return null
        val result = IosConfirmedRideProgress(
            revision.observationVersion, count, streak, revision.ruleVersion,
            projection.achievements.filter { it.kind == RideAchievementKind.REPEAT }.map { it.threshold },
            projection.achievements.filter { it.kind == RideAchievementKind.STREAK }.map { it.threshold },
            ride?.value, ride?.let(projection::repeatLevelForRide), ride?.let(projection::confirmedNewHexCount),
            ride?.let(projection::confirmedNewHexCountForExport),
        )
        return result.takeIf { source.currentProjection() === projection }
    }

    fun observeConfirmedRideProgress(observer: IosConfirmedRideProgressObserver?) {
        progressObservationJob?.cancel()
        progressObserver = observer
        progressObservationJob = progressSource?.let { source ->
            observer?.let { progressScope.launch { source.observeProjectionChanges(observer::progressDidChange) } }
        }
    }

    @Throws(Exception::class)
    fun ingestMainRide(json: String): String {
        val ride = StorageRepository.BRIDGE_JSON.decodeFromString<Ride>(json)
        require(!ride.provenance.sourceProvider.isHealthKit) {
            "APPLE_HEALTHKIT rides must be saved via importHealthKitRide"
        }
        return repository.ingestMainRideBlocking(ride)
    }

    @Throws(Exception::class)
    fun savePrivacyZone(json: String) {
        val zone = StorageRepository.BRIDGE_JSON.decodeFromString<PrivacyZone>(json)
        repository.savePrivacyZoneBlocking(zone)
    }

    @Throws(Exception::class)
    fun activePrivacyZonesJson(): String = repository.activePrivacyZonesJsonBlocking()

    @Throws(Exception::class)
    fun deletePrivacyZone(zoneId: String): Boolean =
        repository.deletePrivacyZoneBlocking(zoneId)

    @Throws(Exception::class)
    fun saveMaintenanceSchedule(json: String) {
        val schedule = StorageRepository.BRIDGE_JSON.decodeFromString<MaintenanceSchedule>(json)
        repository.saveMaintenanceScheduleBlocking(schedule)
    }

    @Throws(Exception::class)
    fun maintenanceSchedulesJson(): String = repository.maintenanceSchedulesJsonBlocking()

    @Throws(Exception::class)
    fun maintenanceSchedulesForBikeJson(bikeId: String): String =
        repository.maintenanceSchedulesForBikeJsonBlocking(bikeId)

    @Throws(Exception::class)
    fun deleteMaintenanceSchedule(scheduleId: String): Boolean =
        repository.deleteMaintenanceScheduleBlocking(scheduleId)

    @Throws(Exception::class)
    fun deleteMaintenanceSchedulesForBike(bikeId: String) {
        repository.deleteMaintenanceSchedulesForBikeBlocking(bikeId)
    }

    @Throws(Exception::class)
    fun upsertMaintenanceScheduleMeta(record: MaintenanceScheduleMetaRecord) {
        repository.upsertMaintenanceScheduleMetaBlocking(record)
    }

    @Throws(Exception::class)
    fun upsertMaintenanceScheduleMetaJson(json: String) {
        val record = StorageRepository.BRIDGE_JSON.decodeFromString<MaintenanceScheduleMetaRecord>(json)
        repository.upsertMaintenanceScheduleMetaBlocking(record)
    }

    @Throws(Exception::class)
    fun listMaintenanceScheduleMetaForBike(bikeId: String): List<MaintenanceScheduleMetaRecord> =
        repository.listMaintenanceScheduleMetaForBikeBlocking(bikeId)

    @Throws(Exception::class)
    fun maintenanceScheduleMetaForBikeJson(bikeId: String): String =
        repository.maintenanceScheduleMetaForBikeJsonBlocking(bikeId)

    @Throws(Exception::class)
    fun stampMaintenanceAlertCycleTokens(tokensByScheduleId: Map<String, String>) {
        repository.stampMaintenanceAlertCycleTokensBlocking(tokensByScheduleId)
    }

    @Throws(Exception::class)
    fun recordMaintenanceServiceAndHistory(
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
    ): MaintenanceHistoryRecord = repository.recordMaintenanceServiceAndHistoryBlocking(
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

    @Throws(Exception::class)
    fun undoMaintenanceService(
        historyEntryId: String,
        scheduleId: String,
        previousServicedAtMs: Long?,
        previousServicedOdometerMeters: Double,
        previousAlertCycleToken: String?,
    ): Boolean = repository.undoMaintenanceServiceBlocking(
        historyEntryId = historyEntryId,
        scheduleId = scheduleId,
        previousServicedAtMs = previousServicedAtMs,
        previousServicedOdometerMeters = previousServicedOdometerMeters,
        previousAlertCycleToken = previousAlertCycleToken,
    )

    @Throws(Exception::class)
    fun listMaintenanceHistoryForBike(bikeId: String): List<MaintenanceHistoryRecord> =
        repository.listMaintenanceHistoryForBikeBlocking(bikeId)

    @Throws(Exception::class)
    fun maintenanceHistoryForBikeJson(bikeId: String): String =
        repository.maintenanceHistoryForBikeJsonBlocking(bikeId)

    @Throws(Exception::class)
    fun updateMaintenanceHistoryNotes(entryId: String, notes: String?): Boolean =
        repository.updateMaintenanceHistoryNotesBlocking(entryId, notes)

    @Throws(Exception::class)
    fun deleteMaintenanceHistoryEntry(entryId: String): Boolean =
        repository.deleteMaintenanceHistoryEntryBlocking(entryId)

    @Throws(Exception::class)
    fun hasExternalWorkout(externalId: String): Boolean = repository.hasExternalWorkout(externalId)

    @Throws(Exception::class)
    fun importHealthKitRide(json: String): Int =
        repository.importHealthKitRide(StorageRepository.BRIDGE_JSON.decodeFromString<Ride>(json))?.size ?: -1

    @Throws(Exception::class)
    fun exportAtlasEntries(exportedAtMs: Long): Map<String, String> =
        repository.exportAtlasEntries(exportedAtMs).mapValues { it.value.decodeToString(throwOnInvalidSequence = true) }

    @Throws(Exception::class)
    fun restoreAtlasEntries(entries: Map<String, String>): Int =
        repository.restoreAtlasEntries(entries.mapValues { it.value.encodeToByteArray() })

    fun close() {
        observeConfirmedRideProgress(null)
        progressSource?.let { source -> runBlocking { source.closeAndJoin() } }
        progressSource = null
        progressRider = null
        progressScope.cancel()
        drivers.asReversed().forEach { it.close() }
        drivers.clear()
    }

    private fun open(schema: SqlSchema<QueryResult.Value<Unit>>, path: String): NativeSqliteDriver {
        require(path.startsWith('/') && path.substringAfterLast('/').isNotEmpty())
        return NativeSqliteDriver(schema, path.substringAfterLast('/'), onConfiguration = {
            it.copy(extendedConfig = it.extendedConfig.copy(basePath = path.substringBeforeLast('/'), foreignKeyConstraints = true))
        })
    }
}
