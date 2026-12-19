package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FakeNativeRecordingBridge : NativeRecordingBridge {
    var recAbiVersion: Int = NativeLoaderConfig.EXPECTED_REC_ABI_VERSION
    var h3Major: Int = NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR
    var failNextAppendWith: TvRecStatus? = null
    var failNextRecoverWith: TvRecStatus? = null
    var failNextOpen: Boolean = false
    var failClipWith: TvRecStatus? = null
    var closeCountByHandle: MutableMap<Long, Int> = LinkedHashMap()

    private var nextHandle: Long = 100L
    private val openPathsByHandle = LinkedHashMap<Long, String>()
    private val walStorageByPath = LinkedHashMap<String, MutableList<NativeGpsFix>>()

    override fun abiVersion(): Int = recAbiVersion

    override fun h3PinMajor(): Int = h3Major

    override fun openWal(path: String): Long {
        if (failNextOpen || path.isBlank()) return 0L
        val handle = nextHandle++
        openPathsByHandle[handle] = path
        walStorageByPath.getOrPut(path) { ArrayList() }
        return handle
    }

    override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus {
        failNextAppendWith?.let { err ->
            failNextAppendWith = null
            return err
        }
        val path = openPathsByHandle[walHandle] ?: return TvRecStatus.ERR_INVALID_ARG
        if (!fix.latDeg.isFinite() || !fix.lonDeg.isFinite()) return TvRecStatus.ERR_INVALID_ARG
        walStorageByPath.getOrPut(path) { ArrayList() }.add(fix)
        return TvRecStatus.OK
    }

    override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery {
        failNextRecoverWith?.let { err ->
            failNextRecoverWith = null
            return NativeWalRecovery(status = err)
        }
        val raw = walStorageByPath[path] ?: return NativeWalRecovery(status = TvRecStatus.ERR_IO)
        val effectiveGap = if (gapBreakMs <= 0L) 30_000L else gapBreakMs
        val out = ArrayList<NativeGpsFix>(raw.size)
        var segIdx = 0
        var gaps = 0
        var prevTs: Long? = null
        for (fix in raw) {
            if (prevTs != null && fix.timestampMs - prevTs > effectiveGap) {
                segIdx += 1
                gaps += 1
            }
            out.add(fix.copy(segmentIndex = segIdx))
            prevTs = fix.timestampMs
        }
        return NativeWalRecovery(
            status = TvRecStatus.OK,
            fixes = out,
            formatVersion = 1,
            segmentCount = if (out.isEmpty()) 0 else segIdx + 1,
            gapBreakCount = gaps,
        )
    }

    override fun closeWal(walHandle: Long): TvRecStatus {
        closeCountByHandle[walHandle] = (closeCountByHandle[walHandle] ?: 0) + 1
        return if (openPathsByHandle.remove(walHandle) != null) TvRecStatus.OK else TvRecStatus.ERR_INVALID_ARG
    }

    override fun clipCircles(
        points: List<NativeGpsFix>,
        circles: List<NativeClipCircle>,
        minTrimMeters: Double,
        maxTrimMeters: Double,
        seed: Long,
    ): NativeClipResult {
        failClipWith?.let { return NativeClipResult(status = it) }
        val trim = if (maxTrimMeters <= minTrimMeters) {
            minTrimMeters
        } else {
            val frac = ((seed.toULong() % 1000u).toDouble()) / 1000.0
            minTrimMeters + frac * (maxTrimMeters - minTrimMeters)
        }
        val surviving = ArrayList<NativeGpsFix>()
        var currentSeg = 0
        var inMasked = false
        for (pt in points) {
            val masked = circles.any { c ->
                haversineMeters(pt.latDeg, pt.lonDeg, c.centerLatDeg, c.centerLonDeg) <= c.radiusMeters + trim
            }
            if (masked) {
                if (!inMasked && surviving.isNotEmpty()) {
                    currentSeg += 1
                }
                inMasked = true
            } else {
                inMasked = false
                surviving.add(pt.copy(segmentIndex = currentSeg))
            }
        }
        val segCount = surviving.map { it.segmentIndex }.distinct().size
        return NativeClipResult(
            status = TvRecStatus.OK,
            points = surviving,
            segmentCount = segCount,
            appliedTrimMeters = trim,
        )
    }

    fun activeOpenHandleCount(): Int = openPathsByHandle.size

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) * sin(dLon / 2.0) * sin(dLon / 2.0)
        return 2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))
    }
}

class FakeNativeRoutingBridge : NativeRoutingBridge {
    var routeAbiVersion: Int = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION
    var stackSizeBytes: Long = NativeLoaderConfig.MIN_ROUTER_STACK_BYTES
    var openFails: Boolean = false
    var nextResponse: NativeRouteResponse = NativeRouteResponse(
        status = TvRouteStatus.OK,
        distanceMeters = 4200.0,
        durationSeconds = 900.0,
        maxSnapDistanceMeters = 12.0,
        tilesTraversed = 2,
        polyline6 = "_p~iF~ps|U_ulLnnqC",
    )
    var closeCount: Int = 0
    var lastSearchCutoff: Double? = null
    var lastStepsFactor: Double? = null
    var lastCosting: TvRouteCosting? = null

    private var nextHandle: Long = 200L
    private val openHandles = LinkedHashSet<Long>()

    override fun abiVersion(): Int = routeAbiVersion

    override fun openActor(tilesTarPath: String): Long {
        if (openFails || tilesTarPath.isBlank()) return 0L
        val h = nextHandle++
        openHandles.add(h)
        return h
    }

    override fun closeActor(actorHandle: Long) {
        closeCount += 1
        openHandles.remove(actorHandle)
    }

    override fun workerStackSize(actorHandle: Long): Long =
        if (actorHandle in openHandles) stackSizeBytes else 0L

    override fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
    ): NativeRouteResponse = route(
        actorHandle = actorHandle,
        waypoints = waypoints,
        searchCutoffMeters = searchCutoffMeters,
        stepsFactor = stepsFactor,
        costing = TvRouteCosting.BICYCLE,
    )

    override fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
        costing: TvRouteCosting,
    ): NativeRouteResponse {
        if (actorHandle !in openHandles) return NativeRouteResponse(status = TvRouteStatus.ERR_INVALID_ARG)
        lastSearchCutoff = searchCutoffMeters
        lastStepsFactor = stepsFactor
        lastCosting = costing
        return nextResponse
    }
}

class FakeNativeFogPrepBridge : NativeFogPrepBridge {
    var fogAbiVersion: Int = NativeLoaderConfig.EXPECTED_FOG_ABI_VERSION
    var h3Major: Int = NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR
    var nextSlotIndex: Int = 0
    var destroyCount: Int = 0
    val acquiredSlots: MutableList<Int> = ArrayList()
    val releasedSlots: MutableList<Int> = ArrayList()
    var lastSubmittedViewport: NativeFogViewport? = null
    var forceAcquireStatus: TvFogStatus? = null

    private var nextHandle: Long = 300L
    private val liveHandles = LinkedHashSet<Long>()
    private var latestGeneration: Long = 0L
    private var cellCount: Int = 0
    private var corridorCount: Int = 0
    private var dataVersion: Long = 0L

    override fun abiVersion(): Int = fogAbiVersion

    override fun h3PinMajor(): Int = h3Major

    override fun create(): Long {
        val h = nextHandle++
        liveHandles.add(h)
        return h
    }

    override fun destroy(handle: Long) {
        destroyCount += 1
        liveHandles.remove(handle)
    }

    override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus {
        if (handle !in liveHandles) return TvFogStatus.ERR_INVALID_ARG
        cellCount = cells.size
        dataVersion += 1L
        return TvFogStatus.OK
    }

    override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus {
        if (handle !in liveHandles) return TvFogStatus.ERR_INVALID_ARG
        corridorCount = points.size
        dataVersion += 1L
        return TvFogStatus.OK
    }

    override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus {
        if (handle !in liveHandles) return TvFogStatus.ERR_INVALID_ARG
        if (viewport.generationId <= latestGeneration) return TvFogStatus.ERR_STALE_GENERATION
        latestGeneration = viewport.generationId
        lastSubmittedViewport = viewport
        return TvFogStatus.OK
    }

    override fun acquireLatest(handle: Long): NativeFogGeometry {
        if (handle !in liveHandles) return NativeFogGeometry(status = TvFogStatus.ERR_INVALID_ARG)
        forceAcquireStatus?.let { return NativeFogGeometry(status = it) }
        if (latestGeneration == 0L) return NativeFogGeometry(status = TvFogStatus.ERR_NO_BUFFER_READY)
        val slot = nextSlotIndex++
        acquiredSlots.add(slot)
        return NativeFogGeometry(
            status = TvFogStatus.OK,
            generationId = latestGeneration,
            zoom = lastSubmittedViewport?.zoom ?: 12.0,
            cellVerticesXyr = FloatArray(cellCount * 3),
            capsuleVertices = FloatArray(corridorCount * 5),
            culledCellCount = cellCount,
            culledCapsuleCount = corridorCount,
            lodMode = if ((lastSubmittedViewport?.zoom ?: 0.0) >= 10.0) TvFogLodMode.DETAIL else TvFogLodMode.CLUSTERS,
            dirty = true,
            slotIndex = slot,
            dataVersion = dataVersion,
        )
    }

    override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry {
        val geom = acquireLatest(handle)
        if (geom.status == TvFogStatus.OK && geom.generationId < minGenerationId) {
            releaseBuffer(handle, geom.slotIndex)
            return NativeFogGeometry(status = TvFogStatus.ERR_STALE_GENERATION)
        }
        return geom
    }

    override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry {
        val status = submitViewport(handle, viewport)
        if (status != TvFogStatus.OK) return NativeFogGeometry(status = status)
        return acquireLatest(handle)
    }

    override fun releaseBuffer(handle: Long, slotIndex: Int) {
        if (slotIndex >= 0) {
            releasedSlots.add(slotIndex)
        }
    }
}
