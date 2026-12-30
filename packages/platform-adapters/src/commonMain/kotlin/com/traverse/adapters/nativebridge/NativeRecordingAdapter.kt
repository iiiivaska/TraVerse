package com.traverse.adapters.nativebridge

import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RecordingSessionStatusPort
import com.traverse.domain.ports.RedactorPort
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NativeRecordingAdapter(
    private val bridge: NativeRecordingBridge,
    private val walDirectory: String,
    private val uuidGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    private val gapBreakMs: Long = DEFAULT_GAP_BREAK_MS,
    private val elevationProvider: DemElevationProvider? = null,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : RecordingPort, RecordingSessionStatusPort {
    private val mutex = Mutex()
    private val activeSessions = LinkedHashMap<UuidV7, ActiveWalSession>()
    private val pendingFinalizationPaths = LinkedHashMap<UuidV7, String>()
    private val finalizedTracks = LinkedHashMap<UuidV7, Track>()

    private data class ActiveWalSession(
        val walHandle: Long,
        val walPath: String,
    )

    override suspend fun startRide(rideId: UuidV7): Boolean = mutex.withLock {
        if (bridge.abiVersion() != NativeLoaderConfig.EXPECTED_REC_ABI_VERSION ||
            bridge.h3PinMajor() != NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR
        ) {
            emitDiagnostic("WAL start rejected: native ABI or H3 pin mismatch")
            return@withLock false
        }
        if (walDirectory.isBlank()) {
            emitDiagnostic("WAL start rejected: blank directory")
            return@withLock false
        }
        if (rideId in finalizedTracks || rideId in pendingFinalizationPaths) {
            emitDiagnostic("WAL start rejected: ride $rideId already finalizing or finalized")
            return@withLock false
        }
        if (rideId in activeSessions) {
            return@withLock true
        }
        val path = walPathFor(rideId)
        val handle = bridge.openWal(path)
        if (handle <= 0L) {
            emitDiagnostic("WAL open failed for ride $rideId")
            return@withLock false
        }
        activeSessions[rideId] = ActiveWalSession(walHandle = handle, walPath = path)
        true
    }

    override suspend fun isSessionOpen(rideId: UuidV7): Boolean = mutex.withLock {
        rideId in activeSessions
    }

    override suspend fun appendFix(rideId: UuidV7, point: TrackPoint): Boolean = mutex.withLock {
        val session = activeSessions[rideId] ?: return@withLock false
        val nativeFix = point.toNativeGpsFix(0)
        val status = bridge.appendFix(session.walHandle, nativeFix)
        if (status != TvRecStatus.OK) {
            emitDiagnostic("WAL append failed for ride $rideId status=$status")
            return@withLock false
        }
        true
    }

    override suspend fun finalizeRide(rideId: UuidV7): Track? = mutex.withLock {
        finalizedTracks[rideId]?.let { return@withLock it }
        val active = activeSessions.remove(rideId)
        val walPath = if (active != null) {
            // A bridge can throw after closing the handle. Retry recovery by path without closing twice.
            pendingFinalizationPaths[rideId] = active.walPath
            val closeStatus = bridge.closeWal(active.walHandle)
            if (closeStatus != TvRecStatus.OK) {
                emitDiagnostic("WAL close warning for ride $rideId status=$closeStatus")
            }
            active.walPath
        } else {
            pendingFinalizationPaths[rideId] ?: return@withLock null
        }
        val track = recoverFromWalPath(rideId, walPath) ?: return@withLock null
        pendingFinalizationPaths.remove(rideId)
        finalizedTracks[rideId] = track
        track
    }

    fun parseImportTrackFd(fd: Int, format: NativeImportFormat): NativeParsedTrack =
        bridge.parseImportTrackFd(fd, format)

    fun streamImportZipFd(fd: Int): NativeZipImportResult = bridge.streamImportZipFd(fd)

    suspend fun recoverRideFromWal(rideId: UuidV7): Track? = mutex.withLock {
        finalizedTracks[rideId]?.let { return@withLock it }
        if (walDirectory.isBlank()) return@withLock null
        recoverFromWalPath(rideId, walPathFor(rideId))
    }

    suspend fun closeAllActiveSessions() = mutex.withLock {
        val snapshot = activeSessions.values.toList()
        activeSessions.clear()
        for (session in snapshot) {
            bridge.closeWal(session.walHandle)
        }
    }

    private fun recoverFromWalPath(rideId: UuidV7, path: String): Track? {
        val recovery = bridge.recoverWal(path, gapBreakMs)
        if (recovery.status != TvRecStatus.OK) {
            emitDiagnostic("WAL recover failed for ride $rideId status=${recovery.status}")
            return null
        }
        val classification = bridge.classifySegments(recovery.fixes, elevationProvider)
        val segments = TrackClassificationMapper.buildSegments(
            fixes = recovery.fixes,
            classification = classification,
            dropDiscardedFixes = true,
        )
        return Track(
            id = uuidGenerator.next(),
            rideId = rideId,
            formatVersion = recovery.formatVersion.coerceAtLeast(Track.CURRENT_FORMAT_VERSION),
            segments = segments,
        )
    }

    private fun walPathFor(rideId: UuidV7): String {
        val cleanDir = walDirectory.trimEnd('/')
        return "$cleanDir/active_ride_${rideId.value}.wal"
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val DEFAULT_GAP_BREAK_MS: Long = 30_000L
    }
}

internal fun TrackPoint.toNativeGpsFix(segmentIndex: Int) = NativeGpsFix(
    timestampMs, latDeg, lonDeg, altitudeMeters?.toFloat() ?: Float.NaN,
    horizontalAccuracyMeters?.toFloat() ?: 0f, speedMps?.toFloat() ?: Float.NaN, segmentIndex,
)
