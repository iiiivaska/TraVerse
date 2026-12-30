package com.traverse.adapters.nativebridge

import com.traverse.adapters.observability.createPlatformLock
import com.traverse.adapters.observability.withLock

class NativeFogUnionEngine(
    private val bridge: NativeFogUnionBridge,
    defaultStyle: TvFogUnionStyle = TvFogUnionStyle.SHARP_HEX,
    maxFacets: Int = DEFAULT_MAX_FACETS,
) : AutoCloseable {
    private val lock = createPlatformLock()
    private var handle: Long
    private var revision = 0L
    private var cellsReady = true
    private var exactReady = true
    private var maskReady = true
    private var maskConfigured = false
    private var currentStyle: TvFogUnionStyle = defaultStyle

    init {
        require(maxFacets in 0..MAX_FACETS_CAP) { "maxFacets ($maxFacets) out of bounds" }
        // INVARIANT: Explored H3 hexes default strictly to sharp 6-sided 120-deg polygons (CHAIKIN = 0).
        val created = bridge.create(defaultStyle)
        check(created > 0L) { "Failed to create native fog union handle" }
        if (maxFacets != DEFAULT_MAX_FACETS) {
            val st = bridge.setMaxFacets(created, maxFacets)
            if (st != TvFogStatus.OK) {
                bridge.destroy(created)
                error("Failed to configure native fog union maxFacets (status=$st)")
            }
        }
        handle = created
    }

    val isClosed: Boolean
        get() = lock.withLock { handle <= 0L }

    val activeStyle: TvFogUnionStyle
        get() = lock.withLock { currentStyle }

    internal fun <R> withSdfSource(action: (Long, Long) -> R): R? = lock.withLock {
        if (handle <= 0L || !cellsReady || !exactReady || !maskReady || !maskConfigured) null else action(handle, revision)
    }

    fun setStyle(style: TvFogUnionStyle = TvFogUnionStyle.SHARP_HEX): TvFogStatus = lock.withLock {
        val h = handle
        if (h <= 0L) return@withLock TvFogStatus.ERR_INVALID_ARG
        val st = bridge.setStyle(h, style)
        if (st == TvFogStatus.OK) {
            currentStyle = style
        }
        st
    }

    fun setMaxFacets(maxFacets: Int): TvFogStatus = lock.withLock {
        val h = handle
        if (h <= 0L || maxFacets !in 0..MAX_FACETS_CAP) return@withLock TvFogStatus.ERR_INVALID_ARG
        bridge.setMaxFacets(h, maxFacets)
    }

    fun setCells(resolved: NativeBatchFogCellsResolved): TvFogStatus {
        if (resolved.status != TvRecStatus.OK) return lock.withLock {
            revision++
            cellsReady = false
            TvFogStatus.ERR_INVALID_ARG
        }
        return setCells(
            cellIds = resolved.cellIds,
            res7Parents = resolved.res7Parents,
            res8Parents = resolved.res8Parents,
            latDeg = resolved.latDeg,
            lonDeg = resolved.lonDeg,
        )
    }

    fun setCells(
        cellIds: LongArray,
        res7Parents: LongArray,
        res8Parents: LongArray,
        latDeg: DoubleArray,
        lonDeg: DoubleArray,
    ): TvFogStatus = lock.withLock {
        val h = handle
        if (h <= 0L) return@withLock TvFogStatus.ERR_INVALID_ARG
        revision++
        cellsReady = false
        val n = cellIds.size
        if (n > MAX_FOG_CELLS ||
            res7Parents.size != n ||
            res8Parents.size != n ||
            latDeg.size != n ||
            lonDeg.size != n
        ) {
            return@withLock TvFogStatus.ERR_INVALID_ARG
        }
        for (i in 0 until n) {
            if (!isValidLatLon(latDeg[i], lonDeg[i])) {
                return@withLock TvFogStatus.ERR_INVALID_ARG
            }
        }
        bridge.setCells(h, cellIds, res7Parents, res8Parents, latDeg, lonDeg).also { cellsReady = it == TvFogStatus.OK }
    }

    fun setPrivacyCircles(circles: List<NativeFogPrivacyCircle>): TvFogStatus = lock.withLock {
        revision++
        maskReady = false
        maskConfigured = false
        if (circles.size > MAX_PRIVACY_CIRCLES) return@withLock TvFogStatus.ERR_INVALID_ARG
        val lats = DoubleArray(circles.size)
        val lons = DoubleArray(circles.size)
        val radii = DoubleArray(circles.size)
        for (i in lats.indices) {
            val c = circles[i]
            lats[i] = c.effectiveLatDeg
            lons[i] = c.effectiveLonDeg
            radii[i] = c.effectiveRadiusMeters
        }
        applyMask(lats, lons, radii)
    }

    fun setPrivacyCircles(
        effectiveLatDeg: DoubleArray,
        effectiveLonDeg: DoubleArray,
        effectiveRadiusMeters: DoubleArray,
    ): TvFogStatus = lock.withLock {
        revision++
        maskReady = false
        maskConfigured = false
        applyMask(effectiveLatDeg, effectiveLonDeg, effectiveRadiusMeters)
    }

    private fun applyMask(lats: DoubleArray, lons: DoubleArray, radii: DoubleArray): TvFogStatus {
        if (handle <= 0L || lats.size > MAX_PRIVACY_CIRCLES || lons.size != lats.size || radii.size != lats.size) {
            return TvFogStatus.ERR_INVALID_ARG
        }
        for (i in lats.indices) {
            if (!isValidLatLon(lats[i], lons[i]) || !radii[i].isFinite() || radii[i] <= 0.0) {
                return TvFogStatus.ERR_INVALID_ARG
            }
        }
        return bridge.setPrivacyCircles(handle, lats, lons, radii).also {
            maskReady = it == TvFogStatus.OK
            maskConfigured = maskReady
        }
    }

    fun buildGeoJson(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
        includeRings: Boolean = false,
    ): NativeFogUnionResult = buildGeoJson(
        NativeFogUnionQuery(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            zoom = zoom,
            lodOverride = lodOverride,
            includeRings = includeRings,
        ),
    )

    fun buildGeoJson(query: NativeFogUnionQuery): NativeFogUnionResult = lock.withLock {
        val h = handle
        if (h <= 0L || !cellsReady || !maskReady) return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
        if (!isValidLatLon(query.minLat, query.minLon) ||
            !isValidLatLon(query.maxLat, query.maxLon) ||
            query.minLat > query.maxLat ||
            !query.zoom.isFinite() ||
            query.zoom !in 0.0..24.0
        ) {
            return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
        }
        bridge.build(h, query)
    }

    fun fogUnionBuildAmphitheater(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
        insetMacroM: Double = DEFAULT_AMPHITHEATER_INSET_MACRO_M,
        insetUpperM: Double = DEFAULT_AMPHITHEATER_INSET_UPPER_M,
    ): NativeAmphitheaterGeoJsonPayload = lock.withLock {
        val h = handle
        if (h <= 0L || !cellsReady || !maskReady) return@withLock NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
        if (!isValidLatLon(minLat, minLon) ||
            !isValidLatLon(maxLat, maxLon) ||
            minLat > maxLat ||
            !zoom.isFinite() ||
            zoom !in 0.0..24.0 ||
            !insetMacroM.isFinite() ||
            !insetUpperM.isFinite() ||
            insetMacroM < 0.0 ||
            insetUpperM < insetMacroM ||
            insetUpperM > MAX_AMPHITHEATER_INSET_M
        ) {
            return@withLock NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
        }
        bridge.fogUnionBuildAmphitheater(
            handle = h,
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            zoom = zoom,
            lodOverride = lodOverride,
            insetMacroM = insetMacroM,
            insetUpperM = insetUpperM,
        )
    }

    fun setExactH3Cells(cellIds: LongArray): TvFogStatus = lock.withLock {
        revision++
        exactReady = false
        if (handle <= 0L || cellIds.size > MAX_FOG_CELLS) return@withLock TvFogStatus.ERR_INVALID_ARG
        bridge.setExactH3Cells(handle, cellIds).also { exactReady = it == TvFogStatus.OK }
    }

    fun buildExactPolygons(
        vertexLatsDeg: DoubleArray,
        vertexLonsDeg: DoubleArray,
        cellVertexOffsets: IntArray,
        cellCount: Int,
        viewport: NativeFogUnionViewportBBox? = null,
        includeRings: Boolean = false,
    ): NativeFogUnionResult = lock.withLock {
        val h = handle
        if (h <= 0L) return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
        revision++
        exactReady = false
        if (!maskReady || cellCount < 0 ||
            cellCount > MAX_FOG_CELLS ||
            vertexLatsDeg.size != vertexLonsDeg.size
        ) {
            return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
        }
        val normalizedOffsets: IntArray
        if (cellCount == 0) {
            if (vertexLatsDeg.isNotEmpty() || cellVertexOffsets.size > 1 || cellVertexOffsets.firstOrNull()?.let { it != 0 } == true) {
                return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            normalizedOffsets = if (cellVertexOffsets.isEmpty()) intArrayOf(0) else cellVertexOffsets
        } else {
            if (cellVertexOffsets.size != cellCount + 1 || cellVertexOffsets[0] != 0 ||
                cellVertexOffsets.last() != vertexLatsDeg.size) {
                return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            normalizedOffsets = cellVertexOffsets
        }
        if (viewport != null && (
                !isValidLatLon(viewport.minLat, viewport.minLon) ||
                    !isValidLatLon(viewport.maxLat, viewport.maxLon) ||
                    viewport.minLat > viewport.maxLat
                )
        ) {
            return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
        }
        val totalVerts = vertexLatsDeg.size
        for (c in 0 until cellCount) {
            val off0 = normalizedOffsets[c]
            val off1 = normalizedOffsets[c + 1]
            if (off0 < 0 || off1 < off0 || off1 > totalVerts) {
                return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val vcnt = off1 - off0
            if (vcnt !in 3..16) {
                return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            for (v in off0 until off1) {
                val lat = vertexLatsDeg[v]
                val lon = vertexLonsDeg[v]
                if (!lat.isFinite() || lat !in -90.0..90.0 || !lon.isFinite() || lon !in -360.0..360.0) {
                    return@withLock NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
            }
        }
        bridge.buildExactPolygons(
            handle = h,
            vertexLatsDeg = vertexLatsDeg,
            vertexLonsDeg = vertexLonsDeg,
            cellVertexOffsets = normalizedOffsets,
            cellCount = cellCount,
            viewport = viewport,
            includeRings = includeRings,
        ).also { exactReady = it.status == TvFogStatus.OK }
    }

    override fun close() {
        val toDestroy = lock.withLock {
            val current = handle
            handle = 0L
            current
        }
        if (toDestroy > 0L) {
            bridge.destroy(toDestroy)
        }
    }

    override fun toString(): String = "NativeFogUnionEngine(closed=$isClosed, style=$activeStyle)"

    private fun isValidLatLon(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    companion object {
        const val DEFAULT_MAX_FACETS: Int = 4_096
        const val MAX_FACETS_CAP: Int = 200_000
        const val MAX_FOG_CELLS: Int = 200_000
        const val MAX_PRIVACY_CIRCLES: Int = 32
        const val DEFAULT_AMPHITHEATER_INSET_MACRO_M: Double = 68.0
        const val DEFAULT_AMPHITHEATER_INSET_UPPER_M: Double = 96.0
        const val MAX_AMPHITHEATER_INSET_M: Double = 2_000.0
    }
}
