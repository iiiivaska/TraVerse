package com.traverse.app.ui.io

import com.traverse.app.di.TraVerseAppGraph
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.UuidV7
import java.io.File

object AndroidWalCrashRecovery {
    private const val WAL_PREFIX = "active_ride_"
    private const val WAL_SUFFIX = ".wal"

    fun walFileFor(walDirectory: File, rideId: UuidV7): File =
        File(walDirectory, "$WAL_PREFIX${rideId.value}$WAL_SUFFIX")

    fun deleteWalFile(walDirectory: File, rideId: UuidV7): Boolean {
        val file = walFileFor(walDirectory, rideId)
        if (!file.exists()) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    fun discoverPendingWalFiles(
        walDirectory: File,
        excludeRideId: UuidV7? = null,
    ): List<Pair<UuidV7, File>> {
        val entries = walDirectory.listFiles() ?: return emptyList()
        return entries
            .asSequence()
            .filter { it.isFile && it.name.startsWith(WAL_PREFIX) && it.name.endsWith(WAL_SUFFIX) }
            .sortedBy { it.name }
            .mapNotNull { file ->
                val rawId = file.name.removePrefix(WAL_PREFIX).removeSuffix(WAL_SUFFIX)
                if (!UuidV7.isValid(rawId)) return@mapNotNull null
                val rideId = UuidV7(rawId)
                if (rideId == excludeRideId) return@mapNotNull null
                rideId to file
            }
            .toList()
    }

    // INVARIANT: ADR-003 §2.3 — crash recovery is idempotent on Ride.id and removes WAL only after durable persistence.
    suspend fun recoverPendingRides(
        appGraph: TraVerseAppGraph,
        bikeId: UuidV7? = null,
        removeWalAfterPersist: Boolean = true,
    ): List<Ride> {
        val activeRideId = appGraph.activeRideHudViewModel.uiState.value.activeRideId
        val pending = discoverPendingWalFiles(appGraph.storagePaths.walDirectory, excludeRideId = activeRideId)
        if (pending.isEmpty()) return emptyList()

        val resolvedBikeId = bikeId ?: appGraph.storage.getAllBikes().firstOrNull { it.isPrimary }?.id
        val recovered = mutableListOf<Ride>()

        for ((rideId, walFile) in pending) {
            if (appGraph.storage.getRideById(rideId) != null) {
                if (removeWalAfterPersist) {
                    runCatching { walFile.delete() }
                }
                continue
            }

            val track = appGraph.recordingAdapter.recoverRideFromWal(rideId)
            // INVARIANT: ADR-003 §2.3 (T-1) — never delete WAL on transient recoverRideFromWal failure (track == null); keep on disk for next launch.
            if (track == null) {
                continue
            }
            val allPoints = track.allPoints
            if (allPoints.isEmpty()) {
                if (removeWalAfterPersist) {
                    runCatching { walFile.delete() }
                }
                continue
            }

            val firstPoint = allPoints.first()
            val lastPoint = allPoints.last()
            val startCell = appGraph.startCellResolver.resolveStartH3Res8(firstPoint) ?: continue
            val eligibleSegments = track.segments.filterNot { it.suspectedMotorized }
            val unlockedHexes = if (eligibleSegments.isNotEmpty()) {
                appGraph.h3.trackCells(eligibleSegments, appGraph.demElevationProvider)
            } else {
                emptySet()
            }
            val res7Hexes = unlockedHexes.mapTo(linkedSetOf()) { hex -> appGraph.h3.parent(hex, 7) }
            val hasMotorized = track.segments.any { it.suspectedMotorized }
            val distanceMeters = computeEligibleTrackDistanceMeters(track)
            val startedAtMs = firstPoint.timestampMs.coerceAtLeast(0L)
            val endedAtMs = maxOf(startedAtMs, lastPoint.timestampMs.coerceAtLeast(0L))

            val ride = Ride(
                id = rideId,
                riderId = appGraph.riderId,
                bikeId = resolvedBikeId,
                title = "Восстановленный заезд",
                startedAtMs = startedAtMs,
                endedAtMs = endedAtMs,
                distanceMeters = distanceMeters,
                startH3Res8 = startCell,
                unlockedHexIds = unlockedHexes,
                res7FilterHexIds = res7Hexes,
                track = track,
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.NATIVE_GPS,
                    integrityFlag = if (hasMotorized) IntegrityFlag.TRIMMED_MOTORIZED else IntegrityFlag.CLEAN,
                ),
            )
            appGraph.storage.ingestRideWithDeduplication(ride, appGraph.deduplicator)
            if (removeWalAfterPersist) {
                runCatching { walFile.delete() }
            }
            recovered += ride
        }

        return recovered
    }

    private fun computeEligibleTrackDistanceMeters(track: Track): Double {
        var total = 0.0
        for (segment in track.segments) {
            if (segment.suspectedMotorized || segment.points.size < 2) continue
            for (i in 1 until segment.points.size) {
                val prev = segment.points[i - 1]
                val curr = segment.points[i]
                total += AndroidStationaryDriftFilter.haversineMeters(
                    prev.latDeg, prev.lonDeg,
                    curr.latDeg, curr.lonDeg,
                )
            }
        }
        return total
    }
}
