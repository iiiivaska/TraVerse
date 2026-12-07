package com.traverse.adapters.healthkit

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class HealthKitWorkoutRecord(
    val externalWorkoutId: String,
    val sourceBundleId: String?,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceMeters: Double,
    val startH3Res8: HexId,
    val unlockedHexIds: Set<HexId>,
    val res7FilterHexIds: Set<HexId> = emptySet(),
    val points: List<TrackPoint> = emptyList(),
    val deviceManufacturer: String? = null,
    val deviceModel: String? = null,
) {
    // INVARIANT: Apple 5.1.3(i) — never expose HealthKit workout counts, timestamps, distances, or coordinates via toString().
    override fun toString(): String = "HealthKitWorkoutRecord(<redacted>)"
}

sealed interface HealthKitFetchResult {
    data class Success(val workouts: List<HealthKitWorkoutRecord>) : HealthKitFetchResult

    data object DatabaseInaccessible : HealthKitFetchResult

    data object AuthorizationUnavailable : HealthKitFetchResult

    data class Failure(val safeErrorCode: String) : HealthKitFetchResult
}

interface HealthKitSourceClient {
    suspend fun fetchCyclingWorkouts(sinceEpochMs: Long? = null): HealthKitFetchResult
}

sealed interface HealthKitImportOutcome {
    data class Completed(
        val importedCount: Int,
        val mergedDuplicateCount: Int,
        val skippedSelfWriteCount: Int,
        val skippedInvalidCount: Int,
    ) : HealthKitImportOutcome

    data object DeferredDeviceLocked : HealthKitImportOutcome

    data object AuthorizationUnavailable : HealthKitImportOutcome

    data class Failed(val errorCode: String) : HealthKitImportOutcome
}

class HealthKitAdapter(
    private val client: HealthKitSourceClient,
    private val storagePort: StoragePort,
    private val clock: Clock,
    private val uuidGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    private val deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
    private val onDiagnostic: ((String) -> Unit)? = null,
) {
    private val ingestMutex = Mutex()
    private var purgeGeneration: Long = 0L

    suspend fun importCyclingWorkouts(
        riderId: UuidV7,
        sinceEpochMs: Long? = null,
    ): HealthKitImportOutcome {
        val startPurgeGen = ingestMutex.withLock { purgeGeneration }
        val fetched = try {
            client.fetchCyclingWorkouts(sinceEpochMs)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Exception) {
            // INVARIANT: Apple 5.1.3(i) — NEVER include raw HealthKit exception text or PHI in error codes or logs.
            val scrubbedClass = redactor.redactMessage(err::class.simpleName ?: "Exception")
            emitDiagnostic("Health import failed with code=$ERROR_CODE_READ_FAILED type=$scrubbedClass")
            return HealthKitImportOutcome.Failed(ERROR_CODE_READ_FAILED)
        }

        return when (fetched) {
            HealthKitFetchResult.DatabaseInaccessible -> {
                emitDiagnostic("Health import deferred: protected storage locked")
                HealthKitImportOutcome.DeferredDeviceLocked
            }

            HealthKitFetchResult.AuthorizationUnavailable -> {
                emitDiagnostic("Health import skipped: authorization unavailable")
                HealthKitImportOutcome.AuthorizationUnavailable
            }

            is HealthKitFetchResult.Failure -> {
                val safeCode = sanitizeErrorCode(fetched.safeErrorCode)
                emitDiagnostic("Health import failed code=$safeCode")
                HealthKitImportOutcome.Failed(safeCode)
            }

            is HealthKitFetchResult.Success -> ingestWorkouts(riderId, fetched.workouts, startPurgeGen)
        }
    }

    suspend fun purgeLocalHealthKitData() = ingestMutex.withLock {
        purgeGeneration += 1L
        storagePort.deleteAllHealthKitData()
        emitDiagnostic("Local health store purged and cache rebuilt")
    }

    private suspend fun ingestWorkouts(
        riderId: UuidV7,
        workouts: List<HealthKitWorkoutRecord>,
        startPurgeGen: Long,
    ): HealthKitImportOutcome.Completed = ingestMutex.withLock {
        // INVARIANT: ADR-003 §2.4 — discard in-flight HealthKit fetches superseded by an explicit purge.
        if (purgeGeneration != startPurgeGen) {
            emitDiagnostic("Health import discarded: superseded by local health store purge")
            return@withLock HealthKitImportOutcome.Completed(0, 0, 0, 0)
        }
        var imported = 0
        var merged = 0
        var skippedSelf = 0
        var skippedInvalid = 0

        // INVARIANT: serialize externalWorkoutId lookup + ingest so concurrent imports cannot duplicate or wipe user metadata.
        val existingRidesByExternalId = LinkedHashMap<String, Ride>()
        for (existing in storagePort.getHealthKitRidesOnly()) {
            val extId = existing.provenance.externalSourceId
            if (existing.riderId == riderId &&
                existing.provenance.sourceProvider == SourceProvider.APPLE_HEALTHKIT &&
                !extId.isNullOrBlank()
            ) {
                existingRidesByExternalId[extId] = existing
            }
        }

        for (workout in workouts) {
            val existingRide = existingRidesByExternalId[workout.externalWorkoutId]
            val ride = toHealthKitRide(riderId, workout, existingRide)
            if (ride == null) {
                skippedInvalid += 1
                continue
            }
            when (storagePort.ingestRideWithDeduplication(ride, deduplicator)) {
                is DeduplicationDecision.KeepAsDistinct -> {
                    existingRidesByExternalId[workout.externalWorkoutId] = ride
                    imported += 1
                }

                is DeduplicationDecision.IdempotentUpdate -> {
                    existingRidesByExternalId[workout.externalWorkoutId] = ride
                    merged += 1
                }

                is DeduplicationDecision.MergeDuplicate -> merged += 1
                is DeduplicationDecision.SkipSelfWrite -> skippedSelf += 1
            }
        }
        HealthKitImportOutcome.Completed(
            importedCount = imported,
            mergedDuplicateCount = merged,
            skippedSelfWriteCount = skippedSelf,
            skippedInvalidCount = skippedInvalid,
        )
    }

    private fun toHealthKitRide(
        riderId: UuidV7,
        workout: HealthKitWorkoutRecord,
        existingRide: Ride?,
    ): Ride? {
        if (workout.externalWorkoutId.isBlank() ||
            workout.startedAtMs < 0L ||
            workout.endedAtMs < workout.startedAtMs ||
            !workout.distanceMeters.isFinite() ||
            workout.distanceMeters < 0.0
        ) {
            return null
        }

        val rideId = existingRide?.id ?: uuidGenerator.next()
        val track = if (workout.points.isNotEmpty()) {
            Track(
                id = existingRide?.track?.id ?: uuidGenerator.next(),
                rideId = rideId,
                segments = listOf(TrackSegment(index = 0, points = workout.points)),
            )
        } else {
            existingRide?.track
        }

        // INVARIANT: Apple 5.1.3(i)-(ii) — strictly stamp APPLE_HEALTHKIT with socialVisibilityEligible = false.
        val provenance = RideProvenance(
            sourceProvider = SourceProvider.APPLE_HEALTHKIT,
            deviceManufacturer = workout.deviceManufacturer ?: existingRide?.provenance?.deviceManufacturer,
            deviceModel = workout.deviceModel ?: existingRide?.provenance?.deviceModel,
            externalSourceId = workout.externalWorkoutId,
            externalSourceBundleId = workout.sourceBundleId ?: existingRide?.provenance?.externalSourceBundleId,
            integrityFlag = existingRide?.provenance?.integrityFlag ?: IntegrityFlag.CLEAN,
            socialVisibilityEligible = false,
            importedAtMs = existingRide?.provenance?.importedAtMs ?: clock.nowEpochMs().coerceAtLeast(0L),
        )

        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = existingRide?.bikeId,
            questId = existingRide?.questId,
            title = existingRide?.title,
            startedAtMs = workout.startedAtMs,
            endedAtMs = workout.endedAtMs,
            distanceMeters = workout.distanceMeters,
            startH3Res8 = workout.startH3Res8,
            unlockedHexIds = workout.unlockedHexIds,
            res7FilterHexIds = workout.res7FilterHexIds,
            track = track,
            provenance = provenance,
        )
    }

    private fun sanitizeErrorCode(rawCode: String): String {
        val scrubbed = redactor.redactMessage(rawCode)
        val asciiSafe = scrubbed.filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' }
        return asciiSafe.ifBlank { ERROR_CODE_READ_FAILED }
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val ERROR_CODE_READ_FAILED: String = "HEALTH_READ_FAILED"
    }
}
