package com.traverse.presentation.garage

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.garage.GarageBikeAnchorKey
import com.traverse.domain.garage.GaragePinPresentation
import com.traverse.domain.garage.GarageWearHighlightPolicy
import com.traverse.domain.garage.GarageWearTier
import com.traverse.domain.garage.MaintenanceAlertCandidate
import com.traverse.domain.garage.MaintenanceAlertEvaluator
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.garage.MaintenanceRemainingCalculator
import com.traverse.domain.garage.MaintenanceRemainingStatus
import com.traverse.domain.garage.MaintenanceResourceStatus
import com.traverse.domain.garage.MaintenanceServiceUndoSnapshot
import com.traverse.domain.garage.PinVisibility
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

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
    val preset: MaintenanceComponentPreset = MaintenanceComponentPreset.inferFromComponentName(schedule.componentName),
    val remainingPercent: Int = ((1.0 - wearFraction) * 100.0).roundToInt().coerceIn(0, 100),
    val remainingStatus: MaintenanceRemainingStatus = MaintenanceRemainingCalculator.evaluate(
        schedule = schedule,
        effectiveDistanceSinceServiceMeters = distanceSinceServiceMeters,
        nowEpochMs = schedule.lastServicedAtMs ?: 0L,
    ),
    val actionVerbRu: String = preset.actionVerbRu,
    val notes: String? = null,
    val lastAlertedCycleToken: String? = null,
) {
    init {
        require(remainingPercent in 0..100) {
            "MaintenanceScheduleStatus.remainingPercent must be in 0..100, got $remainingPercent"
        }
    }

    public val wearTier: GarageWearTier
        get() = GarageWearHighlightPolicy.classifyTier(wearFraction)

    public val pinVisibility: PinVisibility
        get() = GarageWearHighlightPolicy.pinVisibility(wearFraction)

    // INVARIANT: ADR-006 §5.2 — redact component wear, notes, and cycle tokens from logs.
    override fun toString(): String = "MaintenanceScheduleStatus(dueStatus=$dueStatus, remainingPercent=$remainingPercent)"
}

public data class UndoBannerState(
    val snapshot: MaintenanceServiceUndoSnapshot,
    val bikeId: UuidV7,
    val componentName: String,
    val messageRu: String = DEFAULT_MESSAGE_RU,
) {
    public val historyEntryId: UuidV7
        get() = snapshot.historyEntryId

    public val scheduleId: UuidV7
        get() = snapshot.scheduleId

    public fun isAvailable(nowEpochMs: Long): Boolean = snapshot.isUndoAvailable(nowEpochMs)

    // INVARIANT: ADR-006 §5.2 — redact component names and odometer undo state from logs.
    override fun toString(): String = "UndoBannerState(<redacted>)"

    public companion object {
        public const val DEFAULT_MESSAGE_RU: String = "Записано в историю ТО · Заметка · Отменить"
    }
}

public data class ProactiveMaintenanceAlert(
    val bikeId: UuidV7,
    val bikeName: String,
    val overdueScheduleIds: List<UuidV7>,
    val bannerMessageRu: String,
) {
    // INVARIANT: ADR-006 §5.2 — expose only overdue count, never bike or component names.
    override fun toString(): String = "ProactiveMaintenanceAlert(count=${overdueScheduleIds.size})"
}

public data class BikeGarageItem(
    val bike: Bike,
    val rideCount: Int,
    val computedDistanceMeters: Double,
    val maintenanceStatuses: List<MaintenanceScheduleStatus>,
    val maintenanceHistory: List<MaintenanceHistoryEntry> = emptyList(),
) {
    public fun pinPresentationFor(
        anchor: GarageBikeAnchorKey,
        selectedAnchor: GarageBikeAnchorKey? = null,
    ): GaragePinPresentation {
        val worstWear = maintenanceStatuses
            .asSequence()
            .filter { GarageBikeAnchorKey.fromPreset(it.preset) == anchor }
            .map { it.wearFraction }
            .filter { !it.isNaN() }
            .maxOrNull()
            ?: 0.0
        return GarageWearHighlightPolicy.evaluatePin(
            wearRatio = worstWear,
            isSelected = selectedAnchor == anchor,
        )
    }

    public fun pinPresentations(
        selectedAnchor: GarageBikeAnchorKey? = null,
    ): Map<GarageBikeAnchorKey, GaragePinPresentation> = GarageBikeAnchorKey.entries.associateWith { anchor ->
        pinPresentationFor(anchor, selectedAnchor)
    }
}

public data class BikeGarageUiState(
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val bikes: List<BikeGarageItem> = emptyList(),
    val activeBikeId: UuidV7? = null,
    val accessState: AccessState = AccessState.FREE,
    val canManageSecondaryBikes: Boolean = false,
    val availablePresets: List<MaintenanceComponentPreset> = MaintenanceComponentPreset.entries,
    val undoBanner: UndoBannerState? = null,
    val proactiveMaintenanceAlert: ProactiveMaintenanceAlert? = null,
    val proactiveAlertsByBikeId: Map<UuidV7, ProactiveMaintenanceAlert> = emptyMap(),
    val errorMessage: String? = null,
    val selectedWearPinAnchor: GarageBikeAnchorKey? = null,
) {
    public val activeBike: BikeGarageItem?
        get() = activeBikeId?.let { id -> bikes.firstOrNull { it.bike.id == id } } ?: bikes.firstOrNull()

    public fun pinPresentationFor(anchor: GarageBikeAnchorKey): GaragePinPresentation =
        activeBike?.pinPresentationFor(anchor, selectedWearPinAnchor)
            ?: GarageWearHighlightPolicy.evaluatePin(0.0, isSelected = false)
}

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

    public data class AddCustomMaintenanceComponent(
        val bikeId: UuidV7,
        val preset: MaintenanceComponentPreset = MaintenanceComponentPreset.CUSTOM,
        val title: String? = null,
        val intervalKm: Int? = preset.defaultIntervalKm,
        val intervalDays: Int? = preset.defaultIntervalDays,
        val alreadyUsedKm: Double = 0.0,
        val alreadyElapsedDays: Int = 0,
        val notes: String? = null,
    ) : BikeGarageIntent {
        // INVARIANT: ADR-006 §5.2 — redact user-authored title and notes from logs/breadcrumbs.
        override fun toString(): String = "BikeGarageIntent.AddCustomMaintenanceComponent(<redacted>)"
    }

    public data class MarkMaintenanceServiced(val scheduleId: UuidV7) : BikeGarageIntent

    public data class RecordComponentServiced(
        val scheduleId: UuidV7,
        val notes: String? = null,
    ) : BikeGarageIntent {
        override fun toString(): String = "BikeGarageIntent.RecordComponentServiced(<redacted>)"
    }

    public data object UndoLastMaintenanceService : BikeGarageIntent

    public data class DeleteMaintenanceSchedule(val scheduleId: UuidV7) : BikeGarageIntent

    public data class DeleteMaintenanceComponent(val scheduleId: UuidV7) : BikeGarageIntent

    public data class UpdateMaintenanceHistoryNote(
        val entryId: UuidV7,
        val notes: String?,
    ) : BikeGarageIntent {
        override fun toString(): String = "BikeGarageIntent.UpdateMaintenanceHistoryNote(<redacted>)"
    }

    public data class DeleteMaintenanceHistoryEntry(val entryId: UuidV7) : BikeGarageIntent

    public data class EvaluateProactiveMaintenanceAlerts(
        val isActiveRideInProgress: Boolean = false,
    ) : BikeGarageIntent

    public data object DismissUndoBanner : BikeGarageIntent

    public data object DismissProactiveMaintenanceAlert : BikeGarageIntent

    public data class SelectWearPin(
        val anchor: GarageBikeAnchorKey?,
        val toggleIfSelected: Boolean = true,
    ) : BikeGarageIntent

    public data object RecalculateMileage : BikeGarageIntent

    public data object DismissError : BikeGarageIntent
}

public sealed interface BikeGarageEffect {
    public data class BikeSaved(val bikeId: UuidV7) : BikeGarageEffect

    public data class BikeDeleted(val bikeId: UuidV7) : BikeGarageEffect

    public data class ActiveBikeChanged(val bikeId: UuidV7) : BikeGarageEffect

    public data class MaintenanceScheduleUpdated(val scheduleId: UuidV7) : BikeGarageEffect

    public data class ProactiveMaintenanceAlertTriggered(val alert: ProactiveMaintenanceAlert) : BikeGarageEffect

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
    private val smartGaragePort: SmartGaragePort = resolveDefaultSmartGaragePort(storagePort),
) : StateViewModel<BikeGarageUiState, BikeGarageEffect>(
    initialState = BikeGarageUiState(),
    scope = scope,
) {
    public constructor(
        storagePort: StoragePort,
        scheduleStore: MaintenanceScheduleStore,
        entitlementEngine: EntitlementEngine,
        clock: Clock,
        idGenerator: UuidV7Generator,
        redactor: RedactorPort,
        scope: CoroutineScope,
    ) : this(
        storagePort = storagePort,
        scheduleStore = scheduleStore,
        entitlementEngine = entitlementEngine,
        clock = clock,
        idGenerator = idGenerator,
        redactor = redactor,
        scope = scope,
        smartGaragePort = resolveDefaultSmartGaragePort(storagePort),
    )

    private val mutationGate = InFlightGate()
    private val alertEvalMutex = Mutex()
    private var loadJob: Job? = null
    private var undoExpiryJob: Job? = null
    private var undoPreviousMeta: Pair<UuidV7, MaintenanceScheduleMeta?>? = null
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
            is BikeGarageIntent.AddCustomMaintenanceComponent -> addCustomMaintenanceComponent(intent)
            is BikeGarageIntent.MarkMaintenanceServiced -> markMaintenanceServiced(intent.scheduleId)
            is BikeGarageIntent.RecordComponentServiced -> recordComponentServiced(intent.scheduleId, intent.notes)
            BikeGarageIntent.UndoLastMaintenanceService -> undoLastMaintenanceService()
            is BikeGarageIntent.DeleteMaintenanceSchedule -> deleteMaintenanceComponent(intent.scheduleId)
            is BikeGarageIntent.DeleteMaintenanceComponent -> deleteMaintenanceComponent(intent.scheduleId)
            is BikeGarageIntent.UpdateMaintenanceHistoryNote -> updateMaintenanceHistoryNote(intent.entryId, intent.notes)
            is BikeGarageIntent.DeleteMaintenanceHistoryEntry -> deleteMaintenanceHistoryEntry(intent.entryId)
            is BikeGarageIntent.EvaluateProactiveMaintenanceAlerts ->
                evaluateProactiveMaintenanceAlerts(intent.isActiveRideInProgress)
            BikeGarageIntent.DismissUndoBanner -> dismissUndoBanner()
            BikeGarageIntent.DismissProactiveMaintenanceAlert -> updateState {
                it.copy(proactiveMaintenanceAlert = null, proactiveAlertsByBikeId = emptyMap())
            }
            is BikeGarageIntent.SelectWearPin -> selectWearPin(intent.anchor, intent.toggleIfSelected)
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
                    val bikeSchedules = scheduleStore.getAll().filter { it.bikeId == bikeId }.map { it.id }
                    storagePort.deleteBike(bikeId)
                    scheduleStore.deleteForBike(bikeId)
                    smartGaragePort.onBikeDeleted(bikeId, bikeSchedules)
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
                        if (currentState.undoBanner?.bikeId == bikeId) {
                            clearUndoBannerInternal()
                        }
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
        if ((intent.intervalMeters != null && (!intent.intervalMeters.isFinite() || intent.intervalMeters <= 0.0)) ||
            (intent.intervalDays != null && intent.intervalDays <= 0)
        ) {
            updateState { it.copy(errorMessage = "Maintenance Schedule interval must be positive") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val allBikes = storagePort.getAllBikes()
                    val bike = allBikes.firstOrNull { it.id == intent.bikeId }
                        ?: storagePort.getBikeById(intent.bikeId)
                        ?: error("Bike not found")
                    val access = resolveAccessState()
                    val isFirstOrPrimaryBike = bike.isPrimary || allBikes.firstOrNull()?.id == bike.id
                    if (!isFirstOrPrimaryBike && !entitlementEngine.canManageSecondaryBikes(access)) {
                        return@runCancellableCatching ScheduleOutcome.PaywallRequired(
                            buildSnapshot(persistRecomputedDistance = false),
                        )
                    }
                    val allRides = storagePort.getAllRides()
                    val mainRides = storagePort.getMainRidesOnly()
                    val distances = computeBikeDistances(
                        bike = bike,
                        bikeAllRides = allRides.filter { it.bikeId == bike.id },
                        bikeMainRides = mainRides.filter { it.bikeId == bike.id },
                    )
                    val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                    val trimmedName = intent.componentName.trim()
                    val preset = MaintenanceComponentPreset.inferFromComponentName(trimmedName)
                    // INVARIANT: Apple 5.1.3 — persist strictly backupEligibleDistanceMeters (0 HealthKit!).
                    val schedule = MaintenanceSchedule(
                        id = idGenerator.next(),
                        bikeId = bike.id,
                        componentName = trimmedName,
                        intervalMeters = intent.intervalMeters,
                        intervalDays = intent.intervalDays,
                        lastServicedAtMs = nowMs,
                        lastServicedOdometerMeters = distances.backupEligibleDistanceMeters,
                    )
                    scheduleStore.save(schedule)
                    smartGaragePort.upsertScheduleMeta(
                        MaintenanceScheduleMeta(
                            scheduleId = schedule.id,
                            presetKind = preset,
                            notes = null,
                            lastAlertedCycleToken = null,
                            createdAtMs = nowMs.coerceAtLeast(1L),
                        ),
                    )
                    ScheduleOutcome.Saved(schedule.id, buildSnapshot(persistRecomputedDistance = false))
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is ScheduleOutcome.PaywallRequired -> {
                                applySnapshot(outcome.snapshot)
                                updateState {
                                    it.copy(errorMessage = "Upgrade to TraVerse Pro for secondary Bike schedules")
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

    private fun addCustomMaintenanceComponent(intent: BikeGarageIntent.AddCustomMaintenanceComponent) {
        val resolvedTitle = intent.title?.trim()?.takeIf { it.isNotEmpty() } ?: intent.preset.defaultTitleRu
        if (resolvedTitle.isBlank()) {
            updateState { it.copy(errorMessage = "Component title must not be blank") }
            return
        }
        val intervalMeters = intent.intervalKm?.let { km ->
            if (km <= 0) {
                updateState { it.copy(errorMessage = "Interval in km must be positive") }
                return
            }
            km.toDouble() * 1_000.0
        }
        val intervalDays = intent.intervalDays?.also { days ->
            if (days <= 0) {
                updateState { it.copy(errorMessage = "Interval in days must be positive") }
                return
            }
        }
        if (intervalMeters == null && intervalDays == null) {
            updateState { it.copy(errorMessage = "Component requires an interval in km or days") }
            return
        }
        if (!intent.alreadyUsedKm.isFinite() || intent.alreadyUsedKm < 0.0 || intent.alreadyElapsedDays < 0) {
            updateState { it.copy(errorMessage = "Initial component wear must be non-negative") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val allBikes = storagePort.getAllBikes()
                    val bike = allBikes.firstOrNull { it.id == intent.bikeId }
                        ?: storagePort.getBikeById(intent.bikeId)
                        ?: error("Bike not found")
                    val access = resolveAccessState()
                    // INVARIANT: Free tier riders can add any of the 7 component presets on their 1st primary Bike.
                    val isFirstOrPrimaryBike = bike.isPrimary || allBikes.firstOrNull()?.id == bike.id
                    if (!isFirstOrPrimaryBike && !entitlementEngine.canManageSecondaryBikes(access)) {
                        return@runCancellableCatching ScheduleOutcome.PaywallRequired(
                            buildSnapshot(persistRecomputedDistance = false),
                        )
                    }
                    val allRides = storagePort.getAllRides()
                    val mainRides = storagePort.getMainRidesOnly()
                    val distances = computeBikeDistances(
                        bike = bike,
                        bikeAllRides = allRides.filter { it.bikeId == bike.id },
                        bikeMainRides = mainRides.filter { it.bikeId == bike.id },
                    )
                    val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                    val servicedAtMs = (
                        nowMs - intent.alreadyElapsedDays.toLong() * MaintenanceRemainingCalculator.MILLIS_PER_DAY
                        ).coerceAtLeast(0L)
                    val alreadyUsedMeters = intent.alreadyUsedKm * 1_000.0
                    // INVARIANT: Apple 5.1.3 — persist strictly backupEligibleDistanceMeters (0 HealthKit!) in main.sqlite.
                    val lastServicedBackupOdometer = distances.backupEligibleDistanceMeters - alreadyUsedMeters

                    val schedule = MaintenanceSchedule(
                        id = idGenerator.next(),
                        bikeId = bike.id,
                        componentName = resolvedTitle,
                        intervalMeters = intervalMeters,
                        intervalDays = intervalDays,
                        lastServicedAtMs = servicedAtMs,
                        lastServicedOdometerMeters = lastServicedBackupOdometer,
                    )
                    scheduleStore.save(schedule)
                    smartGaragePort.upsertScheduleMeta(
                        MaintenanceScheduleMeta(
                            scheduleId = schedule.id,
                            presetKind = intent.preset,
                            notes = intent.notes?.trim()?.takeIf { it.isNotEmpty() },
                            lastAlertedCycleToken = null,
                            createdAtMs = nowMs.coerceAtLeast(1L),
                        ),
                    )
                    ScheduleOutcome.Saved(schedule.id, buildSnapshot(persistRecomputedDistance = false))
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is ScheduleOutcome.PaywallRequired -> {
                                applySnapshot(outcome.snapshot)
                                updateState {
                                    it.copy(errorMessage = "Upgrade to TraVerse Pro for secondary Bike components")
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
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to add maintenance component"))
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
        recordComponentServiced(scheduleId = scheduleId, notes = null)
    }

    private fun recordComponentServiced(scheduleId: UuidV7, notes: String?) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existing = scheduleStore.getAll().firstOrNull { it.id == scheduleId }
                        ?: error("Maintenance Schedule not found")
                    val bike = storagePort.getBikeById(existing.bikeId) ?: error("Bike not found")
                    val existingMeta = smartGaragePort.getScheduleMeta(existing.id)
                    val preset = existingMeta?.presetKind
                        ?: MaintenanceComponentPreset.inferFromComponentName(existing.componentName)
                    val allRides = storagePort.getAllRides()
                    val mainRides = storagePort.getMainRidesOnly()
                    val distances = computeBikeDistances(
                        bike = bike,
                        bikeAllRides = allRides.filter { it.bikeId == existing.bikeId },
                        bikeMainRides = mainRides.filter { it.bikeId == existing.bikeId },
                    )
                    val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                    val historyId = idGenerator.next()
                    val undoSnapshot = MaintenanceServiceUndoSnapshot(
                        historyEntryId = historyId,
                        scheduleId = existing.id,
                        previousLastServicedAtMs = existing.lastServicedAtMs,
                        previousLastServicedOdometerMeters = existing.lastServicedOdometerMeters,
                        previousLastAlertedCycleToken = existingMeta?.lastAlertedCycleToken,
                        createdAtMs = nowMs,
                    )
                    // INVARIANT: Apple 5.1.3 — persist strictly backupEligibleDistanceMeters (0 HealthKit!) in schedule & history.
                    val historyEntry = MaintenanceHistoryEntry(
                        id = historyId,
                        bikeId = bike.id,
                        scheduleId = existing.id,
                        componentName = existing.componentName,
                        presetKind = preset,
                        actionLabel = preset.actionVerbRu,
                        servicedAtMs = nowMs,
                        odometerMeters = distances.backupEligibleDistanceMeters,
                        notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                    )
                    smartGaragePort.recordServiceAndHistory(
                        entry = historyEntry,
                        newAlertCycleToken = null,
                        scheduleStore = scheduleStore,
                    )
                    if (existingMeta == null || existingMeta.createdAtMs == 0L) {
                        smartGaragePort.upsertScheduleMeta(
                            MaintenanceScheduleMeta(
                                scheduleId = existing.id,
                                presetKind = preset,
                                notes = existingMeta?.notes,
                                lastAlertedCycleToken = null,
                                createdAtMs = nowMs.coerceAtLeast(1L),
                            ),
                        )
                    }
                    val undoBanner = UndoBannerState(
                        snapshot = undoSnapshot,
                        bikeId = bike.id,
                        componentName = existing.componentName,
                    )
                    ServiceOutcome(
                        scheduleId = existing.id,
                        previousMeta = existingMeta,
                        undoBanner = undoBanner,
                        snapshot = buildSnapshot(persistRecomputedDistance = false),
                    )
                }
                result.fold(
                    onSuccess = { outcome ->
                        undoPreviousMeta = outcome.scheduleId to outcome.previousMeta
                        applySnapshot(outcome.snapshot)
                        installUndoBanner(outcome.undoBanner)
                        emitEffect(BikeGarageEffect.MaintenanceScheduleUpdated(outcome.scheduleId))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to record maintenance service"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun undoLastMaintenanceService() {
        val activeUndo = currentState.undoBanner ?: return
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
        if (!activeUndo.isAvailable(nowMs)) {
            clearUndoBannerInternal()
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    if (!activeUndo.isAvailable(clock.nowEpochMs().coerceAtLeast(0L))) {
                        return@runCancellableCatching false to buildSnapshot(persistRecomputedDistance = false)
                    }
                    val rolledBack = smartGaragePort.undoService(
                        snapshot = activeUndo.snapshot,
                        scheduleStore = scheduleStore,
                    )
                    if (rolledBack) {
                        val savedPrev = undoPreviousMeta
                        if (savedPrev != null && savedPrev.first == activeUndo.scheduleId) {
                            val prevMeta = savedPrev.second
                            if (prevMeta == null) {
                                smartGaragePort.deleteScheduleMeta(activeUndo.scheduleId)
                            } else if (prevMeta.createdAtMs == 0L) {
                                smartGaragePort.upsertScheduleMeta(prevMeta)
                            }
                        }
                    }
                    rolledBack to buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { (rolledBack, snapshot) ->
                        undoPreviousMeta = null
                        clearUndoBannerInternal()
                        applySnapshot(snapshot)
                        if (rolledBack) {
                            emitEffect(BikeGarageEffect.MaintenanceScheduleUpdated(activeUndo.scheduleId))
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to undo maintenance service"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun deleteMaintenanceComponent(scheduleId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    scheduleStore.delete(scheduleId)
                    smartGaragePort.onScheduleDeleted(scheduleId)
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot ->
                        if (currentState.undoBanner?.scheduleId == scheduleId) {
                            clearUndoBannerInternal()
                        }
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

    private fun updateMaintenanceHistoryNote(entryId: UuidV7, notes: String?) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val cleaned = notes?.trim()?.takeIf { it.isNotEmpty() }
                    smartGaragePort.updateHistoryNotes(entryId, cleaned)
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot -> applySnapshot(snapshot) },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to update service note"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun deleteMaintenanceHistoryEntry(entryId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    smartGaragePort.deleteHistoryEntry(entryId)
                    buildSnapshot(persistRecomputedDistance = false)
                }
                result.fold(
                    onSuccess = { snapshot ->
                        if (currentState.undoBanner?.historyEntryId == entryId) {
                            clearUndoBannerInternal()
                        }
                        applySnapshot(snapshot)
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to delete service history entry"))
                        }
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun evaluateProactiveMaintenanceAlerts(isActiveRideInProgress: Boolean) {
        if (isActiveRideInProgress) return

        viewModelScope.launch {
            alertEvalMutex.withLock {
                val result = runCancellableCatching {
                    val initialSnapshot = buildSnapshot(persistRecomputedDistance = false)
                    val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                    val alertsByBike = LinkedHashMap<UuidV7, ProactiveMaintenanceAlert>()
                    val allTokensToStamp = LinkedHashMap<UuidV7, String>()

                    for (item in initialSnapshot.items) {
                        val candidates = item.maintenanceStatuses.map { status ->
                            MaintenanceAlertCandidate(
                                schedule = status.schedule,
                                preset = status.preset,
                                lastAlertedCycleToken = status.lastAlertedCycleToken,
                                effectiveDistanceSinceServiceMeters = status.distanceSinceServiceMeters,
                            )
                        }
                        val batch = MaintenanceAlertEvaluator.evaluateBike(
                            bikeId = item.bike.id,
                            candidates = candidates,
                            nowEpochMs = nowMs,
                            isActiveRideInProgress = isActiveRideInProgress,
                        )
                        if (batch.hasAlerts) {
                            allTokensToStamp.putAll(batch.cycleTokensToStamp)
                            val banner = MaintenanceAlertEvaluator.formatCoalescedBannerRu(
                                bikeName = item.bike.name,
                                triggers = batch.newlyOverdueSchedules,
                            )
                            if (banner != null) {
                                alertsByBike[item.bike.id] = ProactiveMaintenanceAlert(
                                    bikeId = item.bike.id,
                                    bikeName = item.bike.name,
                                    overdueScheduleIds = batch.newlyOverdueSchedules.map { it.schedule.id },
                                    bannerMessageRu = banner,
                                )
                            }
                        }
                    }

                    if (allTokensToStamp.isNotEmpty()) {
                        smartGaragePort.stampAlertCycleTokens(allTokensToStamp)
                    }
                    val refreshed = if (allTokensToStamp.isNotEmpty()) {
                        buildSnapshot(persistRecomputedDistance = false)
                    } else {
                        initialSnapshot
                    }
                    refreshed to alertsByBike
                }
                result.fold(
                    onSuccess = { (snapshot, alertsByBike) ->
                        applySnapshot(snapshot)
                        if (alertsByBike.isNotEmpty()) {
                            val primaryAlert = snapshot.activeBikeId?.let { alertsByBike[it] }
                                ?: alertsByBike.values.first()
                            updateState {
                                it.copy(
                                    proactiveMaintenanceAlert = primaryAlert,
                                    proactiveAlertsByBikeId = alertsByBike,
                                )
                            }
                            tryEmitEffect(BikeGarageEffect.ProactiveMaintenanceAlertTriggered(primaryAlert))
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to evaluate maintenance alerts"))
                        }
                    },
                )
            }
        }
    }

    private fun installUndoBanner(banner: UndoBannerState) {
        undoExpiryJob?.cancel()
        updateState { it.copy(undoBanner = banner) }
        undoExpiryJob = viewModelScope.launch {
            val remainingMs = (banner.snapshot.createdAtMs + banner.snapshot.undoWindowMs) - clock.nowEpochMs()
            if (remainingMs > 0L) {
                delay(remainingMs)
            }
            if (!banner.isAvailable(clock.nowEpochMs())) {
                updateState { state ->
                    if (state.undoBanner?.historyEntryId == banner.historyEntryId) {
                        state.copy(undoBanner = null)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun dismissUndoBanner() {
        clearUndoBannerInternal()
    }

    private fun clearUndoBannerInternal() {
        undoExpiryJob?.cancel()
        undoExpiryJob = null
        if (currentState.undoBanner != null) {
            updateState { it.copy(undoBanner = null) }
        }
    }

    private fun selectWearPin(anchor: GarageBikeAnchorKey?, toggleIfSelected: Boolean) {
        updateState { state ->
            val nextSelected = when {
                anchor == null -> null
                toggleIfSelected && state.selectedWearPinAnchor == anchor -> null
                else -> {
                    val active = state.activeBike
                    val pin = active?.pinPresentationFor(anchor, selectedAnchor = null)
                    if (pin != null && pin.visibility != PinVisibility.HIDDEN) anchor else null
                }
            }
            state.copy(selectedWearPinAnchor = nextSelected)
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
        val explicitHkRides = storagePort.getHealthKitRidesOnly()
        val schedules = scheduleStore.getAll()
        val allMetaByScheduleId = smartGaragePort.listAllScheduleMeta().associateBy { it.scheduleId }
        val allHistoryByBikeId = smartGaragePort.listAllHistory().groupBy { it.bikeId }
        val access = resolveAccessState()
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)

        val allRidesByBike: Map<UuidV7, List<Ride>> = allRides
            .filter { it.bikeId != null }
            .groupBy { it.bikeId!! }
        val mainRidesByBike: Map<UuidV7, List<Ride>> = mainRides
            .filter { it.bikeId != null }
            .groupBy { it.bikeId!! }
        val explicitHkByBike: Map<UuidV7, List<Ride>> = explicitHkRides
            .filter { it.bikeId != null }
            .groupBy { it.bikeId!! }
        val schedulesByBike = schedules.groupBy { it.bikeId }

        val items = bikes.map { bike ->
            val bikeAllRides = allRidesByBike[bike.id].orEmpty()
            val bikeMainRides = mainRidesByBike[bike.id].orEmpty()
            val hkContext = SmartGarageHealthKitMileageDeduplicator.buildBikeContext(
                bikeAllRides = bikeAllRides,
                bikeMainRides = bikeMainRides,
                explicitHkRides = explicitHkByBike[bike.id].orEmpty(),
            )
            val distances = computeBikeDistances(bike, bikeAllRides, bikeMainRides)
            val syncedBike = if (persistRecomputedDistance && bike.cumulativeDistanceMeters != distances.backupEligibleDistanceMeters) {
                val updated = bike.copy(cumulativeDistanceMeters = distances.backupEligibleDistanceMeters)
                storagePort.saveBike(updated)
                updated
            } else {
                bike.copy(cumulativeDistanceMeters = distances.backupEligibleDistanceMeters)
            }
            val statuses = schedulesByBike[bike.id].orEmpty().map { schedule ->
                evaluateSchedule(
                    schedule = schedule,
                    meta = allMetaByScheduleId[schedule.id],
                    backupEligibleBikeOdometerMeters = distances.backupEligibleDistanceMeters,
                    bikeHkRides = hkContext.bikeHkRides,
                    supersededMainRides = hkContext.supersededMainRides,
                    nowMs = nowMs,
                )
            }
            val history = allHistoryByBikeId[bike.id]
                .orEmpty()
                .sortedWith(compareByDescending<MaintenanceHistoryEntry> { it.servicedAtMs }.thenByDescending { it.id })
            BikeGarageItem(
                bike = syncedBike,
                rideCount = bikeAllRides.size,
                computedDistanceMeters = distances.displayedDistanceMeters,
                maintenanceStatuses = statuses,
                maintenanceHistory = history,
            )
        }
        val activeBikeId = items.firstOrNull { it.bike.isPrimary }?.bike?.id ?: items.firstOrNull()?.bike?.id
        return GarageSnapshot(
            items = items,
            activeBikeId = activeBikeId,
            accessState = access,
            nowEpochMs = nowMs,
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
        meta: MaintenanceScheduleMeta?,
        backupEligibleBikeOdometerMeters: Double,
        bikeHkRides: List<Ride>,
        supersededMainRides: List<Ride>,
        nowMs: Long,
    ): MaintenanceScheduleStatus {
        val effectiveDistanceSinceService = SmartGarageHealthKitMileageDeduplicator.computeEffectiveDistanceSinceServiceMeters(
            schedule = schedule,
            meta = meta,
            backupEligibleBikeOdometerMeters = backupEligibleBikeOdometerMeters,
            bikeHkRides = bikeHkRides,
            supersededMainRides = supersededMainRides,
        )
        val remainingStatus = MaintenanceRemainingCalculator.evaluate(
            schedule = schedule,
            effectiveDistanceSinceServiceMeters = effectiveDistanceSinceService,
            nowEpochMs = nowMs,
        )
        val wear = remainingStatus.bindingWearFraction
        val dueStatus = when (remainingStatus.status) {
            MaintenanceResourceStatus.OK -> MaintenanceDueStatus.OK
            MaintenanceResourceStatus.DUE_SOON -> MaintenanceDueStatus.DUE_SOON
            MaintenanceResourceStatus.OVERDUE -> MaintenanceDueStatus.OVERDUE
        }
        val preset = meta?.presetKind ?: MaintenanceComponentPreset.inferFromComponentName(schedule.componentName)
        return MaintenanceScheduleStatus(
            schedule = schedule,
            distanceSinceServiceMeters = effectiveDistanceSinceService,
            wearFraction = wear,
            dueStatus = dueStatus,
            preset = preset,
            remainingPercent = remainingStatus.remainingPercent,
            remainingStatus = remainingStatus,
            actionVerbRu = preset.actionVerbRu,
            notes = meta?.notes,
            lastAlertedCycleToken = meta?.lastAlertedCycleToken,
        )
    }

    private fun applySnapshot(snapshot: GarageSnapshot, invalidateLoads: Boolean = true) {
        if (invalidateLoads) {
            loadGeneration++
            loadJob?.cancel()
            loadJob = null
        }
        updateState { state ->
            val validUndo = state.undoBanner?.takeIf { it.isAvailable(snapshot.nowEpochMs) }
            val nextActiveBike = snapshot.activeBikeId?.let { id -> snapshot.items.firstOrNull { it.bike.id == id } }
                ?: snapshot.items.firstOrNull()
            val retainedPin = state.selectedWearPinAnchor
                ?.takeIf { state.activeBikeId == snapshot.activeBikeId }
                ?.takeIf { anchor ->
                    val pin = nextActiveBike?.pinPresentationFor(anchor, selectedAnchor = null)
                    pin != null && pin.visibility != PinVisibility.HIDDEN
                }
            state.copy(
                isLoading = if (invalidateLoads) false else state.isLoading,
                bikes = snapshot.items,
                activeBikeId = snapshot.activeBikeId,
                accessState = snapshot.accessState,
                canManageSecondaryBikes = entitlementEngine.canManageSecondaryBikes(snapshot.accessState),
                undoBanner = validUndo,
                errorMessage = null,
                selectedWearPinAnchor = retainedPin,
            )
        }
    }

    override fun onCleared() {
        undoExpiryJob?.cancel()
        loadJob?.cancel()
        super.onCleared()
    }

    private data class GarageSnapshot(
        val items: List<BikeGarageItem>,
        val activeBikeId: UuidV7?,
        val accessState: AccessState,
        val nowEpochMs: Long,
    )

    private data class ServiceOutcome(
        val scheduleId: UuidV7,
        val previousMeta: MaintenanceScheduleMeta?,
        val undoBanner: UndoBannerState,
        val snapshot: GarageSnapshot,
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

    public companion object {
        public const val WARNING_WEAR_RATIO: Double = GarageWearHighlightPolicy.WARNING_WEAR_RATIO
        public const val CRITICAL_WEAR_RATIO: Double = GarageWearHighlightPolicy.CRITICAL_WEAR_RATIO
    }
}
