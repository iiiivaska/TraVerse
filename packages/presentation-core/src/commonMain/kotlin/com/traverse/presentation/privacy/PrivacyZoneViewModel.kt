package com.traverse.presentation.privacy

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.traverse.domain.ports.RouteRevision
import kotlinx.coroutines.flow.StateFlow
import kotlin.random.Random

public data class PrivacyZoneUiState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val isSaving: Boolean = false,
    val zones: List<PrivacyZone> = emptyList(),
    val accessState: AccessState = AccessState.FREE,
    val canCreateMore: Boolean = true,
    val errorMessage: String? = null,
)

public sealed interface PrivacyZoneIntent {
    public data object Load : PrivacyZoneIntent

    public data class CreateZone(
        val name: String,
        val kind: PrivacyZoneKind,
        val centerLatDeg: Double,
        val centerLonDeg: Double,
        val radiusMeters: Double,
    ) : PrivacyZoneIntent

    public data class UpdateZone(
        val zoneId: UuidV7,
        val name: String,
        val radiusMeters: Double,
        val active: Boolean,
    ) : PrivacyZoneIntent

    public data class DeleteZone(val zoneId: UuidV7) : PrivacyZoneIntent

    public data object DismissError : PrivacyZoneIntent
}

public sealed interface PrivacyZoneEffect {
    public data class ZoneSaved(val zoneId: UuidV7) : PrivacyZoneEffect

    public data class ZoneDeleted(val zoneId: UuidV7) : PrivacyZoneEffect

    public data object PaywallRequired : PrivacyZoneEffect
}

public class PrivacyZoneViewModel(
    private val storagePort: StoragePort,
    private val entitlementEngine: EntitlementEngine,
    private val clock: Clock,
    private val idGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val random: Random = Random.Default,
    private val diagnosticSink: ((String) -> Unit)? = null,
) : StateViewModel<PrivacyZoneUiState, PrivacyZoneEffect>(
    initialState = PrivacyZoneUiState(),
    scope = scope,
) {
    private val generation = RouteRevision()
    public val policyGeneration: StateFlow<Long> = generation.changes
    public fun bindRouteChanges(serialize: (() -> Unit) -> Unit): Unit = generation.bind(serialize)
    private val mutationGate = InFlightGate()
    private var loadJob: Job? = null
    private var loadGeneration: Long = 0L

    public fun onIntent(intent: PrivacyZoneIntent) {
        if (intent != PrivacyZoneIntent.DismissError) generation.advance()
        when (intent) {
            PrivacyZoneIntent.Load -> loadZones()
            is PrivacyZoneIntent.CreateZone -> createZone(intent)
            is PrivacyZoneIntent.UpdateZone -> updateZone(intent)
            is PrivacyZoneIntent.DeleteZone -> deleteZone(intent.zoneId)
            PrivacyZoneIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun loadZones() {
        loadJob?.cancel()
        val generation = ++loadGeneration
        loadJob = viewModelScope.launch {
            updateState { it.copy(isLoading = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val zones = storagePort.getAllPrivacyZones()
                    val access = resolveAccessState()
                    zones to access
                }
                if (generation != loadGeneration) return@launch
                result.fold(
                    onSuccess = { (zones, access) ->
                        updateState {
                            it.copy(
                                hasLoaded = true,
                                zones = zones,
                                accessState = access,
                                canCreateMore = entitlementEngine.canCreatePrivacyZone(access, zones.size),
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        reportRedactedError(error, "Failed to load Privacy Zones")
                    },
                )
            } finally {
                if (generation == loadGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun invalidateInFlightLoad() {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        updateState { it.copy(isLoading = false) }
    }

    private fun createZone(intent: PrivacyZoneIntent.CreateZone) {
        val validationError = validateInputs(
            name = intent.name,
            kind = intent.kind,
            centerLatDeg = intent.centerLatDeg,
            centerLonDeg = intent.centerLonDeg,
            radiusMeters = intent.radiusMeters,
        )
        if (validationError != null) {
            updateState { it.copy(errorMessage = validationError) }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existingZones = storagePort.getAllPrivacyZones()
                    val access = resolveAccessState()
                    if (!entitlementEngine.canCreatePrivacyZone(access, existingZones.size)) {
                        return@runCancellableCatching CreateOutcome.PaywallLimitReached(existingZones, access)
                    }
                    val zone = PrivacyZonePolicy.createZone(
                        id = idGenerator.next(),
                        name = intent.name.trim(),
                        kind = intent.kind,
                        centerLatDeg = intent.centerLatDeg,
                        centerLonDeg = intent.centerLonDeg,
                        radiusMeters = intent.radiusMeters,
                        createdAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                        random = random,
                    )
                    storagePort.savePrivacyZone(zone)
                    invalidateInFlightLoad()
                    val refreshed = storagePort.getAllPrivacyZones()
                    CreateOutcome.Created(zone.id, refreshed, access)
                }
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is CreateOutcome.PaywallLimitReached -> {
                                updateState {
                                    it.copy(
                                        zones = outcome.zones,
                                        accessState = outcome.access,
                                        canCreateMore = false,
                                        errorMessage = "Upgrade to TraVerse Pro for up to 3 Privacy Zones",
                                    )
                                }
                                emitEffect(PrivacyZoneEffect.PaywallRequired)
                            }

                            is CreateOutcome.Created -> {
                                updateState {
                                    it.copy(
                                        zones = outcome.zones,
                                        accessState = outcome.access,
                                        canCreateMore = entitlementEngine.canCreatePrivacyZone(
                                            outcome.access,
                                            outcome.zones.size,
                                        ),
                                        errorMessage = null,
                                    )
                                }
                                emitEffect(PrivacyZoneEffect.ZoneSaved(outcome.zoneId))
                            }
                        }
                    },
                    onFailure = { error ->
                        reportRedactedError(error, "Failed to save Privacy Zone")
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun updateZone(intent: PrivacyZoneIntent.UpdateZone) {
        if (intent.name.isBlank()) {
            updateState { it.copy(errorMessage = "Privacy Zone name must not be blank") }
            return
        }
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val existingZones = storagePort.getAllPrivacyZones()
                    val existing = existingZones.firstOrNull { it.id == intent.zoneId }
                        ?: error("Privacy Zone not found")
                    require(entitlementEngine.canEditOrDeletePrivacyZone(existing)) {
                        "Privacy Zone edit not permitted"
                    }
                    val minRadius = minRadiusFor(existing.kind)
                    val jitterOffsetMeters = GeoMath.haversineMeters(
                        fromLatDeg = existing.centerLatDeg,
                        fromLonDeg = existing.centerLonDeg,
                        toLatDeg = existing.effectiveCenterLatDeg,
                        toLonDeg = existing.effectiveCenterLonDeg,
                    )
                    // INVARIANT: shrinking radius must keep true zone center protected inside the persisted jittered circle with >= 65% of minRadius clearance (ADR-003 §2.5).
                    val minSafeRadius = maxOf(minRadius, jitterOffsetMeters + minRadius * SAFE_CENTER_MARGIN_RATIO)
                    if (!intent.radiusMeters.isFinite() || intent.radiusMeters < minSafeRadius) {
                        throw IllegalArgumentException(
                            "Privacy Zone radius must be at least ${minSafeRadius.toInt()} m to keep the protected center masked",
                        )
                    }
                    // INVARIANT: preserve persisted center & jitter on edit so repeated exports cannot average out center (ADR-003 §2.5).
                    val updated = existing.copy(
                        name = intent.name.trim(),
                        radiusMeters = intent.radiusMeters,
                        active = intent.active,
                    )
                    storagePort.savePrivacyZone(updated)
                    invalidateInFlightLoad()
                    val refreshed = storagePort.getAllPrivacyZones()
                    val access = resolveAccessState()
                    Triple(updated.id, refreshed, access)
                }
                result.fold(
                    onSuccess = { (zoneId, refreshed, access) ->
                        updateState {
                            it.copy(
                                zones = refreshed,
                                accessState = access,
                                canCreateMore = entitlementEngine.canCreatePrivacyZone(access, refreshed.size),
                                errorMessage = null,
                            )
                        }
                        emitEffect(PrivacyZoneEffect.ZoneSaved(zoneId))
                    },
                    onFailure = { error ->
                        reportRedactedError(error, "Failed to update Privacy Zone")
                    },
                )
            } finally {
                updateState { it.copy(isSaving = false) }
                mutationGate.release()
            }
        }
    }

    private fun deleteZone(zoneId: UuidV7) {
        if (!mutationGate.tryAcquire()) return

        viewModelScope.launch {
            updateState { it.copy(isSaving = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    storagePort.deletePrivacyZone(zoneId)
                    invalidateInFlightLoad()
                    val refreshed = storagePort.getAllPrivacyZones()
                    val access = resolveAccessState()
                    refreshed to access
                }
                result.fold(
                    onSuccess = { (refreshed, access) ->
                        updateState {
                            it.copy(
                                zones = refreshed,
                                accessState = access,
                                canCreateMore = entitlementEngine.canCreatePrivacyZone(access, refreshed.size),
                                errorMessage = null,
                            )
                        }
                        emitEffect(PrivacyZoneEffect.ZoneDeleted(zoneId))
                    },
                    onFailure = { error ->
                        reportRedactedError(error, "Failed to delete Privacy Zone")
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

    private fun validateInputs(
        name: String,
        kind: PrivacyZoneKind,
        centerLatDeg: Double,
        centerLonDeg: Double,
        radiusMeters: Double,
    ): String? {
        if (name.isBlank()) return "Privacy Zone name must not be blank"
        // INVARIANT: never interpolate raw coordinates into validation or log strings (ADR-003 §2.5).
        if (!centerLatDeg.isFinite() || centerLatDeg !in -90.0..90.0) {
            return "Invalid latitude: must be within [-90, 90]"
        }
        if (!centerLonDeg.isFinite() || centerLonDeg !in -180.0..180.0) {
            return "Invalid longitude: must be within [-180, 180]"
        }
        val minRadius = minRadiusFor(kind)
        if (!radiusMeters.isFinite() || radiusMeters < minRadius) {
            return "Privacy Zone radius must be at least ${minRadius.toInt()} m"
        }
        return null
    }

    private fun minRadiusFor(kind: PrivacyZoneKind): Double = when (kind) {
        PrivacyZoneKind.HOME -> PrivacyZone.HOME_MIN_RADIUS_METERS
        PrivacyZoneKind.CUSTOM -> PrivacyZone.CUSTOM_MIN_RADIUS_METERS
    }

    private fun reportRedactedError(error: Throwable, fallback: String) {
        val scrubbed = scrubError(redactor, error, fallback)
        diagnosticSink?.invoke(scrubbed)
        updateState { it.copy(errorMessage = scrubbed) }
    }

    private sealed interface CreateOutcome {
        data class PaywallLimitReached(val zones: List<PrivacyZone>, val access: AccessState) : CreateOutcome

        data class Created(val zoneId: UuidV7, val zones: List<PrivacyZone>, val access: AccessState) : CreateOutcome
    }

    private companion object {
        const val SAFE_CENTER_MARGIN_RATIO: Double = 0.65
    }
}
