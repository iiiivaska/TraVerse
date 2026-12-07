package com.traverse.adapters.nativebridge

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface FogFrameOutcome<out T> {
    data class Ready<T>(val value: T) : FogFrameOutcome<T>

    data class Unavailable(val status: TvFogStatus) : FogFrameOutcome<Nothing>
}

class NativeFogPrepAdapter(
    private val bridge: NativeFogPrepBridge,
) {
    private val mutex = Mutex()
    private var handle: Long = 0L
    private var lastGenerationId: Long = 0L

    suspend fun open(): Boolean = mutex.withLock {
        if (bridge.abiVersion() != NativeLoaderConfig.EXPECTED_FOG_ABI_VERSION ||
            bridge.h3PinMajor() != NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR
        ) {
            return@withLock false
        }
        if (handle > 0L) return@withLock true
        val created = bridge.create()
        if (created <= 0L) return@withLock false
        handle = created
        lastGenerationId = 0L
        true
    }

    suspend fun close() = mutex.withLock {
        val current = handle
        if (current > 0L) {
            handle = 0L
            lastGenerationId = 0L
            bridge.destroy(current)
        }
    }

    suspend fun setExploredCells(cells: List<NativeFogCellInput>): TvFogStatus = mutex.withLock {
        val current = handle
        if (current <= 0L) return@withLock TvFogStatus.ERR_INVALID_ARG
        for (cell in cells) {
            if (!isValidLatLon(cell.centerLat, cell.centerLon) ||
                !cell.radiusMeters.isFinite() ||
                cell.radiusMeters <= 0f
            ) {
                return@withLock TvFogStatus.ERR_INVALID_ARG
            }
        }
        bridge.setExploredCells(current, cells)
    }

    suspend fun setCorridors(points: List<NativeFogCorridorPoint>): TvFogStatus = mutex.withLock {
        val current = handle
        if (current <= 0L) return@withLock TvFogStatus.ERR_INVALID_ARG
        for (point in points) {
            if (!isValidLatLon(point.lat, point.lon) ||
                !point.radiusMeters.isFinite() ||
                point.radiusMeters <= 0f
            ) {
                return@withLock TvFogStatus.ERR_INVALID_ARG
            }
        }
        bridge.setCorridors(current, points)
    }

    suspend fun submitViewport(viewport: NativeFogViewport): TvFogStatus = mutex.withLock {
        val current = handle
        if (current <= 0L) return@withLock TvFogStatus.ERR_INVALID_ARG
        val sanitized = sanitizeViewport(viewport) ?: return@withLock TvFogStatus.ERR_INVALID_ARG
        if (sanitized.generationId <= lastGenerationId) {
            return@withLock TvFogStatus.ERR_STALE_GENERATION
        }
        val status = bridge.submitViewport(current, sanitized)
        if (status == TvFogStatus.OK) {
            lastGenerationId = sanitized.generationId
        }
        status
    }

    suspend fun <T> withLatestFrame(consumer: (NativeFogGeometry) -> T): FogFrameOutcome<T> = mutex.withLock {
        val current = handle
        if (current <= 0L) return@withLock FogFrameOutcome.Unavailable(TvFogStatus.ERR_INVALID_ARG)
        val frame = bridge.acquireLatest(current)
        consumeAndRelease(current, frame, consumer)
    }

    suspend fun <T> withWaitLatestFrame(
        minGenerationId: Long,
        timeoutMs: Int,
        consumer: (NativeFogGeometry) -> T,
    ): FogFrameOutcome<T> = mutex.withLock {
        val current = handle
        if (current <= 0L || timeoutMs < 0) return@withLock FogFrameOutcome.Unavailable(TvFogStatus.ERR_INVALID_ARG)
        val frame = bridge.waitLatest(current, minGenerationId, timeoutMs)
        consumeAndRelease(current, frame, consumer)
    }

    suspend fun <T> withSyncFrame(
        viewport: NativeFogViewport,
        consumer: (NativeFogGeometry) -> T,
    ): FogFrameOutcome<T> = mutex.withLock {
        val current = handle
        if (current <= 0L) return@withLock FogFrameOutcome.Unavailable(TvFogStatus.ERR_INVALID_ARG)
        val sanitized = sanitizeViewport(viewport) ?: return@withLock FogFrameOutcome.Unavailable(TvFogStatus.ERR_INVALID_ARG)
        if (sanitized.generationId <= lastGenerationId) {
            return@withLock FogFrameOutcome.Unavailable(TvFogStatus.ERR_STALE_GENERATION)
        }
        val frame = bridge.prepareSync(current, sanitized)
        if (frame.status == TvFogStatus.OK) {
            lastGenerationId = sanitized.generationId
        }
        consumeAndRelease(current, frame, consumer)
    }

    private inline fun <T> consumeAndRelease(
        currentHandle: Long,
        frame: NativeFogGeometry,
        consumer: (NativeFogGeometry) -> T,
    ): FogFrameOutcome<T> {
        if (frame.status != TvFogStatus.OK) {
            return FogFrameOutcome.Unavailable(frame.status)
        }
        // INVARIANT: every TV_FOG_OK frame MUST release its buffer slot even when the GPU consumer throws.
        return try {
            FogFrameOutcome.Ready(consumer(frame))
        } finally {
            bridge.releaseBuffer(currentHandle, frame.slotIndex)
        }
    }

    private fun sanitizeViewport(vp: NativeFogViewport): NativeFogViewport? {
        if (!isValidLatLon(vp.minLat, vp.minLon) || !isValidLatLon(vp.maxLat, vp.maxLon)) return null
        if (vp.minLat > vp.maxLat || vp.minLon > vp.maxLon) return null
        if (!vp.zoom.isFinite() || vp.zoom !in 0.0..24.0) return null
        if (!vp.pitchDeg.isFinite() || !vp.padRatio.isFinite() || vp.padRatio < 0f) return null
        if (vp.generationId <= 0L) return null
        return vp.copy(pitchDeg = vp.pitchDeg.coerceIn(0f, MAX_PITCH_DEG))
    }

    private fun isValidLatLon(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    companion object {
        const val MAX_PITCH_DEG: Float = 60f
    }
}
