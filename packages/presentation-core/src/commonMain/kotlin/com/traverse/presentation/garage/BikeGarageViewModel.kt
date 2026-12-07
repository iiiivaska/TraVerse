package com.traverse.presentation.garage

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.Bike
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.Ride
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public interface MaintenanceScheduleStore {
    public suspend fun getAll(): List<MaintenanceSchedule>

    public suspend fun save(schedule: MaintenanceSchedule)

    public suspend fun delete(scheduleId: UuidV7): Boolean

    public suspend fun deleteForBike(bikeId: UuidV7)
}

public class InMemoryMaintenanceScheduleStore : MaintenanceScheduleStore {
    private val schedules = linkedMapOf<UuidV7, MaintenanceSchedule>()

    override suspend fun getAll(): List<MaintenanceSchedule> = schedules.values.toList()

    override suspend fun save(schedule: MaintenanceSchedule) {
        schedules[schedule.id] = schedule
    }

    override suspend fun delete(scheduleId: UuidV7): Boolean = schedules.remove(scheduleId) != null

    override suspend fun deleteForBike(bikeId: UuidV7) {
        val ids = schedules.values.filter { it.bikeId == bikeId }.map { it.id }
        ids.forEach { schedules.remove(it) }
    }
}

public enum class MaintenanceDueStatus {
    OK,
    DUE_SOON,
    OVERDUE,
}

public data class MaintenanceScheduleStatus(
    val schedule: MaintenanceSchedule,
    val distanceSinceServiceMeters: Double,
    val wearFraction: Double,
    val dueStatus: MaintenanceDueStatus,
)

public data class BikeGarageItem(
    val bike: Bike,
    val rideCount: Int,
    val computedDistanceMeters: Double,
    val maintenanceStatuses: List<MaintenanceScheduleStatus>,
)

public data class BikeGarageUiState(
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val bikes: List<BikeGarageItem> = emptyList(),
    val activeBikeId: UuidV7? = null,
    val accessState: AccessState = AccessState.FREE,
    val canManageSecondaryBikes: Boolean = false,
    val errorMessage: String? = null,
)

public sealed interface BikeGarageIntent {
    public data object Load : BikeGarageIntent

    public data class AddBike(
        val name: String,
        val brand: String? = null,
        val model: String? = null,
        val makePrimary: Boolean = false,
    ) : BikeGarageIntent

    public data class UpdateBike(
        val bikeId: UuidV7,
        val name: String,
        val brand: String? = null,
        val model: String? = null,
    ) : BikeGarageIntent

    public data class DeleteBike(val bikeId: UuidV7) : BikeGarageIntent

    public data class SelectActiveBike(val bikeId: UuidV7) : BikeGarageIntent

    public data class AddMaintenanceSchedule(
        val bikeId: UuidV7,
        val componentName: String,
        val intervalMeters: Double? = null,
        val intervalDays: Int? = null,
    ) : BikeGarageIntent

    public data class MarkMaintenanceServiced(val scheduleId: UuidV7) : BikeGarageIntent

    public data class DeleteMaintenanceSchedule(val scheduleId: UuidV7) : BikeGarageIntent

    public data object RecalculateMileage : BikeGarageIntent

    public data object DismissError : BikeGarageIntent
}

public sealed interface BikeGarageEffect {
    public data class BikeSaved(val bikeId: UuidV7) : BikeGarageEffect

    public data class BikeDeleted(val bikeId: UuidV7) : BikeGarageEffect

    public data class ActiveBikeChanged(val bikeId: UuidV7) : BikeGarageEffect

    public data class MaintenanceScheduleUpdated(val scheduleId: UuidV7) : BikeGarageEffect

    public data object PaywallRequired : BikeGarageEffect
}

public class BikeGarageViewModel(
    private val storagePort: StoragePort,
    private val scheduleStore: MaintenanceScheduleStore,
    private val entitlementEngine: EntitlementEngine,
    private val clock: Clock,
    private val idGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
) : StateViewModel<BikeGarageUiState, BikeGarageEffect>(
    initialState = BikeGarageUiState(),
    scope = scope,
) {
    private val mutationGate = InFlightGate()
    private var loadJob: Job? = null
    private var loadGeneration: Long = 0L
    private val baseOdometerByBikeId: MutableMap<UuidV7, Double> = linkedMapOf()

    public fun onIntent(intent: BikeGarageIntent) {
        when (intent) {
            BikeGarageIntent.Load -> loadGarage()
            is BikeGarageIntent.AddBike -> addBike(intent)
            is BikeGarageIntent.UpdateBike -> updateBike(intent)
            is BikeGarageIntent.DeleteBike -> deleteBike(intent.bikeId)
            is BikeGarageIntent.SelectActiveBike -> selectActiveBike(intent.bikeId)
            is BikeGarageIntent.AddMaintenanceSchedule -> addMaintenanceSchedule(intent)
            is BikeGarageIntent.MarkMaintenanceServiced -> markMaintenanceServiced(intent.scheduleId)
            is BikeGarageIntent.DeleteMaintenanceSchedule -> deleteMaintenanceSchedule(intent.scheduleId)
            BikeGarageIntent.RecalculateMileage -> recalculateMileage()
            BikeGarageIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun loadGarage() {
        loadJob?.cancel()
        val generation = ++loadGeneration
        loadJob = viewModelScope.launch {
            updateState { it.copy(isLoading = true, errorMessage = null) }
            try {
                val result = runCancellableCatching { buildSnapshot(persistRecomputedDistance = false) }
                if (generation != loadGeneration) return@launch
                result.fold(
                    onSuccess = { snapshot -> applySnapshot(snapshot, invalidateLoads = false) },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to load Bike garage"))
                        }
                    },
                )
            } finally {
                if (generation == loadGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun addBike(intent: BikeGarageIntent.AddBike) {
        val trimmedName = intent.name.trim()
        if (trimmedName.isBlank()) {
            updateState { it.copy(errorMessage = "Bike name must not be blank") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existing = storagePort.getAllBikes()
                    val access = resolveAccessState()
                    if (existing.isNotEmpty() && !entitlementEngine.canManageSecondaryBikes(access)) {
                        return@runCancellableCatching AddBikeOutcome.PaywallRequired(
                            buildSnapshot(persistRecomputedDistance = false),
                        )
                    }
                    val shouldBePrimary = existing.isEmpty() || intent.makePrimary
                    if (shouldBePrimary) {
                        for (bike in existing.filter { it.isPrimary }) {
                            storagePort.saveBike(bike.copy(isPrimary = false))
                        }
                    }
                    val newBike = Bike(
                        id = idGenerator.next(),
                        name = trimmedName,
                        brand = intent.brand?.trim()?.takeIf { it.isNotEmpty() },
                        model = intent.model?.trim()?.takeIf { it.isNotEmpty() },
                        isPrimary = shouldBePrimary,
                        cumulativeDistanceMeters = 0.0,
                        createdAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                    )
                    storagePort.saveBike(newBike)
                    AddBikeOutcome.Saved(newBike.id, buildSnapshot(persistRecomputedDistance = false))
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is AddBikeOutcome.PaywallRequired -> {
                                applySnapshot(outcome.snapshot)
                                updateState {
                                    it.copy(errorMessage = "Upgrade to TraVerse Pro to add multiple Bikes")
                                }
                                emitEffect(BikeGarageEffect.PaywallRequired)
                            }

                            is AddBikeOutcome.Saved -> {
                                applySnapshot(outcome.snapshot)
                                emitEffect(BikeGarageEffect.BikeSaved(outcome.bikeId))
                            }
                        }
                    },
                    onFailure = { error ->
                        updateState { it.copy(errorMessage = scrubError(redactor, error, "Failed to save Bike")) }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun updateBike(intent: BikeGarageIntent.UpdateBike) {
        val trimmedName = intent.name.trim()
        if (trimmedName.isBlank()) {
            updateState { it.copy(errorMessage = "Bike name must not be blank") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existing = storagePort.getBikeById(intent.bikeId) ?: error("Bike not found")
                    val access = resolveAccessState()
                    if (!existing.isPrimary && !entitlementEngine.canManageSecondaryBikes(access)) {
                        return@runCancellableCatching UpdateBikeOutcome.PaywallRequired(
                            buildSnapshot(persistRecomputedDistance = false),
                        )
                    }
                    val updated = existing.copy(
                        name = trimmedName,
                        brand = intent.brand?.trim()?.takeIf { it.isNotEmpty() },
                        model = intent.model?.trim()?.takeIf { it.isNotEmpty() },
                    )
                    storagePort.saveBike(updated)
                    UpdateBikeOutcome.Saved(updated.id, buildSnapshot(persistRecomputedDistance = false))
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is UpdateBikeOutcome.PaywallRequired -> {
                                applySnapshot(outcome.snapshot)
                                updateState {
                                    it.copy(errorMessage = "Upgrade to TraVerse Pro to edit secondary Bikes")
                                }
                                emitEffect(BikeGarageEffect.PaywallRequired)
                            }

                            is UpdateBikeOutcome.Saved -> {
                                applySnapshot(outcome.snapshot)
                                emitEffect(BikeGarageEffect.BikeSaved(outcome.bikeId))
                            }
                        }
                    },
                    onFailure = { error ->
                        updateState { it.copy(errorMessage = scrubError(redactor, error, "Failed to update Bike")) }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun deleteBike(bikeId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existing = storagePort.getBikeById(bikeId)
                    storagePort.deleteBike(bikeId)
                    scheduleStore.deleteForBike(bikeId)
                    baseOdometerByBikeId.remove(bikeId)
                    if (existing?.isPrimary == true) {
                        val remaining = storagePort.getAllBikes()
                        val nextPrimary = remaining.firstOrNull()
                        if (nextPrimary != null && !nextPrimary.isPrimary) {
                            storagePort.saveBike(nextPrimary.copy(isPrimary = true))
                        }
                    }
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot ->
                        applySnapshot(snapshot)
                        emitEffect(BikeGarageEffect.BikeDeleted(bikeId))
                    },
                    onFailure = { error ->
                        updateState { it.copy(errorMessage = scrubError(redactor, error, "Failed to delete Bike")) }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun selectActiveBike(bikeId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val bikes = storagePort.getAllBikes()
                    if (bikes.none { it.id == bikeId }) error("Bike not found")
                    for (bike in bikes) {
                        val shouldBePrimary = bike.id == bikeId
                        if (bike.isPrimary != shouldBePrimary) {
                            storagePort.saveBike(bike.copy(isPrimary = shouldBePrimary))
                        }
                    }
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot ->
                        applySnapshot(snapshot)
                        emitEffect(BikeGarageEffect.ActiveBikeChanged(bikeId))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to select active Bike"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun addMaintenanceSchedule(intent: BikeGarageIntent.AddMaintenanceSchedule) {
        if (intent.componentName.isBlank()) {
            updateState { it.copy(errorMessage = "Maintenance Schedule component name must not be blank") }
            return
        }
        if (intent.intervalMeters == null && intent.intervalDays == null) {
            updateState { it.copy(errorMessage = "Maintenance Schedule requires a distance or day interval") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val access = resolveAccessState()
                    if (!entitlementEngine.canManageSecondaryBikes(access)) {
                        return@runCancellableCatching ScheduleOutcome.PaywallRequired(
                            buildSnapshot(persistRecomputedDistance = false),
                        )
                    }
                    val bike = storagePort.getBikeById(intent.bikeId) ?: error("Bike not found")
                    val allRides = storagePort.getAllRides()
                    val mainRides = storagePort.getMainRidesOnly()
                    val distances = computeBikeDistances(
                        bike = bike,
                        bikeAllRides = allRides.filter { it.bikeId == bike.id },
                        bikeMainRides = mainRides.filter { it.bikeId == bike.id },
                    )
                    val schedule = MaintenanceSchedule(
                        id = idGenerator.next(),
                        bikeId = bike.id,
                        componentName = intent.componentName.trim(),
                        intervalMeters = intent.intervalMeters,
                        intervalDays = intent.intervalDays,
                        lastServicedAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                        lastServicedOdometerMeters = distances.displayedDistanceMeters,
                    )
                    scheduleStore.save(schedule)
                    ScheduleOutcome.Saved(schedule.id, buildSnapshot(persistRecomputedDistance = false))
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is ScheduleOutcome.PaywallRequired -> {
                                applySnapshot(outcome.snapshot)
                                updateState {
                                    it.copy(errorMessage = "Upgrade to TraVerse Pro for Maintenance Schedules")
                                }
                                emitEffect(BikeGarageEffect.PaywallRequired)
                            }

                            is ScheduleOutcome.Saved -> {
                                applySnapshot(outcome.snapshot)
                                emitEffect(BikeGarageEffect.MaintenanceScheduleUpdated(outcome.scheduleId))
                            }
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to add Maintenance Schedule"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun markMaintenanceServiced(scheduleId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existing = scheduleStore.getAll().firstOrNull { it.id == scheduleId }
                        ?: error("Maintenance Schedule not found")
                    val bike = storagePort.getBikeById(existing.bikeId) ?: error("Bike not found")
                    val allRides = storagePort.getAllRides()
                    val mainRides = storagePort.getMainRidesOnly()
                    val distances = computeBikeDistances(
                        bike = bike,
                        bikeAllRides = allRides.filter { it.bikeId == existing.bikeId },
                        bikeMainRides = mainRides.filter { it.bikeId == existing.bikeId },
                    )
                    val updated = existing.copy(
                        lastServicedAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                        lastServicedOdometerMeters = distances.displayedDistanceMeters,
                    )
                    scheduleStore.save(updated)
                    updated.id to buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { (id, snapshot) ->
                        applySnapshot(snapshot)
                        emitEffect(BikeGarageEffect.MaintenanceScheduleUpdated(id))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to update Maintenance Schedule"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun deleteMaintenanceSchedule(scheduleId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    scheduleStore.delete(scheduleId)
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot ->
                        applySnapshot(snapshot)
                        emitEffect(BikeGarageEffect.MaintenanceScheduleUpdated(scheduleId))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to delete Maintenance Schedule"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun recalculateMileage() {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching { buildSnapshot(persistRecomputedDistance = true) }
                result.fold(
                    onSuccess = { snapshot -> applySnapshot(snapshot) },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to recalculate Bike mileage"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private suspend fun resolveAccessState(): AccessState {
        val persisted = storagePort.getEntitlementState()
        return entitlementEngine.reconcile(persisted = persisted, remote = null, isRideActive = false).accessState
    }

    private suspend fun buildSnapshot(persistRecomputedDistance: Boolean): GarageSnapshot {
        val bikes = storagePort.getAllBikes()
        val allRides = storagePort.getAllRides()
        val mainRides = storagePort.getMainRidesOnly()
        val schedules = scheduleStore.getAll()
        val access = resolveAccessState()
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)

        val allRidesByBike: Map<UuidV7, List<Ride>> = allRides
            .filter { it.bikeId != null }
            .groupBy { it.bikeId!! }
        val mainRidesByBike: Map<UuidV7, List<Ride>> = mainRides
            .filter { it.bikeId != null }
            .groupBy { it.bikeId!! }
        val schedulesByBike = schedules.groupBy { it.bikeId }

        val items = bikes.map { bike ->
            val bikeAllRides = allRidesByBike[bike.id].orEmpty()
            val bikeMainRides = mainRidesByBike[bike.id].orEmpty()
            val distances = computeBikeDistances(bike, bikeAllRides, bikeMainRides)
            val syncedBike = if (persistRecomputedDistance && bike.cumulativeDistanceMeters != distances.backupEligibleDistanceMeters) {
                val updated = bike.copy(cumulativeDistanceMeters = distances.backupEligibleDistanceMeters)
                storagePort.saveBike(updated)
                updated
            } else {
                bike.copy(cumulativeDistanceMeters = distances.backupEligibleDistanceMeters)
            }
            val statuses = schedulesByBike[bike.id].orEmpty().map { schedule ->
                evaluateSchedule(schedule, distances.displayedDistanceMeters, nowMs)
            }
            BikeGarageItem(
                bike = syncedBike,
                rideCount = bikeAllRides.size,
                computedDistanceMeters = distances.displayedDistanceMeters,
                maintenanceStatuses = statuses,
            )
        }
        val activeBikeId = items.firstOrNull { it.bike.isPrimary }?.bike?.id ?: items.firstOrNull()?.bike?.id
        return GarageSnapshot(
            items = items,
            activeBikeId = activeBikeId,
            accessState = access,
        )
    }

    private fun computeBikeDistances(
        bike: Bike,
        bikeAllRides: List<Ride>,
        bikeMainRides: List<Ride>,
    ): BikeDistances {
        val mainRidesDistance = bikeMainRides.sumOf { it.distanceMeters }
        val deduplicatedAllRidesDistance = bikeAllRides.sumOf { it.distanceMeters }
        // INVARIANT: preserve pre-existing or backup-restored base odometer (AtlasBackupService), keep HealthKit out of main.sqlite (ADR-003 §2.1), and rely on deduplicated getAllRides() so HK-superseded main rides are never double-counted.
        val observedBase = (bike.cumulativeDistanceMeters - mainRidesDistance).coerceAtLeast(0.0)
        val baseOdometer = maxOf(baseOdometerByBikeId[bike.id] ?: 0.0, observedBase)
        baseOdometerByBikeId[bike.id] = baseOdometer
        return BikeDistances(
            backupEligibleDistanceMeters = baseOdometer + mainRidesDistance,
            displayedDistanceMeters = baseOdometer + deduplicatedAllRidesDistance,
        )
    }

    private data class BikeDistances(
        val backupEligibleDistanceMeters: Double,
        val displayedDistanceMeters: Double,
    )

    private fun evaluateSchedule(
        schedule: MaintenanceSchedule,
        bikeDistanceMeters: Double,
        nowMs: Long,
    ): MaintenanceScheduleStatus {
        val distanceSinceService = (bikeDistanceMeters - schedule.lastServicedOdometerMeters).coerceAtLeast(0.0)
        val distanceFraction = schedule.intervalMeters?.let { interval ->
            (distanceSinceService / interval).coerceAtLeast(0.0)
        }
        val timeFraction = if (schedule.intervalDays != null && schedule.lastServicedAtMs != null) {
            val elapsedMs = (nowMs - schedule.lastServicedAtMs!!).coerceAtLeast(0L)
            (elapsedMs.toDouble() / (schedule.intervalDays!! * EntitlementEngine.DAY_MS).toDouble()).coerceAtLeast(0.0)
        } else {
            null
        }
        val wear = listOfNotNull(distanceFraction, timeFraction).maxOrNull() ?: 0.0
        val dueStatus = when {
            wear >= OVERDUE_THRESHOLD -> MaintenanceDueStatus.OVERDUE
            wear >= DUE_SOON_THRESHOLD -> MaintenanceDueStatus.DUE_SOON
            else -> MaintenanceDueStatus.OK
        }
        return MaintenanceScheduleStatus(
            schedule = schedule,
            distanceSinceServiceMeters = distanceSinceService,
            wearFraction = wear,
            dueStatus = dueStatus,
        )
    }

    private fun applySnapshot(snapshot: GarageSnapshot, invalidateLoads: Boolean = true) {
        if (invalidateLoads) {
            loadGeneration++
            loadJob?.cancel()
            loadJob = null
        }
        updateState {
            it.copy(
                isLoading = if (invalidateLoads) false else it.isLoading,
                bikes = snapshot.items,
                activeBikeId = snapshot.activeBikeId,
                accessState = snapshot.accessState,
                canManageSecondaryBikes = entitlementEngine.canManageSecondaryBikes(snapshot.accessState),
                errorMessage = null,
            )
        }
    }

    private data class GarageSnapshot(
        val items: List<BikeGarageItem>,
        val activeBikeId: UuidV7?,
        val accessState: AccessState,
    )

    private sealed interface AddBikeOutcome {
        data class PaywallRequired(val snapshot: GarageSnapshot) : AddBikeOutcome

        data class Saved(val bikeId: UuidV7, val snapshot: GarageSnapshot) : AddBikeOutcome
    }

    private sealed interface UpdateBikeOutcome {
        data class PaywallRequired(val snapshot: GarageSnapshot) : UpdateBikeOutcome

        data class Saved(val bikeId: UuidV7, val snapshot: GarageSnapshot) : UpdateBikeOutcome
    }

    private sealed interface ScheduleOutcome {
        data class PaywallRequired(val snapshot: GarageSnapshot) : ScheduleOutcome

        data class Saved(val scheduleId: UuidV7, val snapshot: GarageSnapshot) : ScheduleOutcome
    }

    private companion object {
        const val DUE_SOON_THRESHOLD: Double = 0.80
        const val OVERDUE_THRESHOLD: Double = 1.0
    }
}
