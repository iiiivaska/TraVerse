package com.traverse.app.ui.components

import com.traverse.adapters.nativebridge.NativeBatchFogCellsResolved
import com.traverse.adapters.nativebridge.NativeFogPrivacyCircle
import com.traverse.adapters.nativebridge.NativeFogUnionBridge
import com.traverse.adapters.nativebridge.NativeFogUnionEngine
import com.traverse.adapters.nativebridge.NativeFogUnionResult
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvFogUnionLod
import com.traverse.adapters.nativebridge.TvFogUnionStyle
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import kotlin.math.abs

internal data class FogGeoJsonPayload(
    val maskGeoJson: String,
    val collarMaskGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val macroMaskGeoJson: String = FULL_WORLD_MASK_GEOJSON,
    val upperMaskGeoJson: String = FULL_WORLD_MASK_GEOJSON,
    val facetsGeoJson: String,
    val frontierGeoJson: String,
    val resolvedLod: TvFogUnionLod = TvFogUnionLod.RES10,
    val ringCount: Int = 0,
    val facetSegmentCount: Int = 0,
) {
    // INVARIANT: ADR-006 §5.2 — never dump GeoJSON coordinates into logs.
    override fun toString(): String =
        "FogGeoJsonPayload(lod=$resolvedLod, rings=$ringCount, facets=$facetSegmentCount)"

    companion object {
        val FULL_WORLD_MASK_GEOJSON: String =
            """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-180,-85],[180,-85],[180,85],[-180,85],[-180,-85]]]}}]}"""
        val EMPTY_FOG: FogGeoJsonPayload = FogGeoJsonPayload(
            maskGeoJson = FULL_WORLD_MASK_GEOJSON,
            collarMaskGeoJson = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
            macroMaskGeoJson = FULL_WORLD_MASK_GEOJSON,
            upperMaskGeoJson = FULL_WORLD_MASK_GEOJSON,
            facetsGeoJson = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
            frontierGeoJson = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
        )
    }
}

internal data class FogViewportBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val zoom: Double,
) {
    // INVARIANT: ADR-006 §5.2 — redact geographic camera bounds in logs.
    override fun toString(): String = "FogViewportBounds(zoom=${"%.2f".format(zoom)})"

    companion object {
        val DEFAULT_WORLD: FogViewportBounds = FogViewportBounds(
            minLat = -85.0,
            maxLat = 85.0,
            minLon = -180.0,
            maxLon = 180.0,
            zoom = 13.5,
        )
    }
}

/**
 * Zero-GC C++20 Sharp-Hex Amphitheater Fog Union session for Android MapLibre (`TV_FOG_UNION_STYLE_SHARP_HEX`, `CHAIKIN = 0`).
 *
 * - Delta-caches resolved H3 cells via [batchCellResolver] (1 JNI call on cold load + delta-only on live unlocks; 0 per-frame JNI calls).
 * - Builds stepped 3D amphitheater masks (`M_0`, `M_collar = M_0 \ M_1`, `M_1`, `M_2`) in a single C++20 pass.
 * - Feeds C++20 pre-formatted GeoJSON strings straight to `GeoJsonSource.setGeoJson(String)`, bypassing
 *   `org.maplibre.geojson.Point` and Gson completely (`0` JVM GC churn at 25k–50k+ hexes).
 */
internal class NativeSharpHexFogSession(
    bridge: NativeFogUnionBridge,
    private val batchCellResolver: (Collection<HexId>) -> NativeBatchFogCellsResolved,
    maxFacets: Int = NativeFogUnionEngine.DEFAULT_MAX_FACETS,
) : AutoCloseable {
    private val lock = Any()
    // INVARIANT: Cartography 3.5++ — strictly sharp 120-deg geometric H3 hexagons (CHAIKIN = 0).
    private val engine = NativeFogUnionEngine(
        bridge = bridge,
        defaultStyle = TvFogUnionStyle.SHARP_HEX,
        maxFacets = maxFacets,
    )

    private var lastCellsRevision: Long = Long.MIN_VALUE
    private var lastPrivacySignature: Long = Long.MIN_VALUE
    private var lastInsetMacroM: Double = Double.NaN
    private var lastInsetUpperM: Double = Double.NaN
    private var lastBuiltOverscanBounds: FogViewportBounds? = null
    private var lastBuiltLod: TvFogUnionLod? = null
    private var lastPayload: FogGeoJsonPayload = FogGeoJsonPayload.EMPTY_FOG
    private var lastCellCount: Int = 0
    private var cellUploadCount: Int = 0
    private var buildCallCount: Int = 0

    val activeStyle: TvFogUnionStyle
        get() = engine.activeStyle

    val isClosed: Boolean
        get() = engine.isClosed

    internal fun statsForTest(): Pair<Int, Int> = synchronized(lock) {
        cellUploadCount to buildCallCount
    }

    fun buildForViewport(
        hexIds: Collection<HexId>,
        maskedPrivacyZones: List<PrivacyZone>,
        viewport: FogViewportBounds,
        lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
        insetMacroM: Double = NativeFogUnionEngine.DEFAULT_AMPHITHEATER_INSET_MACRO_M,
        insetUpperM: Double = NativeFogUnionEngine.DEFAULT_AMPHITHEATER_INSET_UPPER_M,
    ): FogGeoJsonPayload = synchronized(lock) {
        if (engine.isClosed) return@synchronized FogGeoJsonPayload.EMPTY_FOG

        val safeMacroInset = insetMacroM.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val safeUpperInset = insetUpperM.takeIf { it.isFinite() && it >= safeMacroInset } ?: safeMacroInset
        val cellsRevision = SparseFogUnionBuilder.computeHexIdsRevision(hexIds)
        val privacySignature = SparseFogUnionBuilder.computePrivacyZonesSignature(maskedPrivacyZones)

        var dataChanged = (safeMacroInset != lastInsetMacroM || safeUpperInset != lastInsetUpperM)
        if (cellsRevision != lastCellsRevision) {
            if (hexIds.isEmpty()) {
                val st = engine.setCells(
                    cellIds = LongArray(0),
                    res7Parents = LongArray(0),
                    res8Parents = LongArray(0),
                    latDeg = DoubleArray(0),
                    lonDeg = DoubleArray(0),
                )
                if (st == TvFogStatus.OK) {
                    lastCellsRevision = cellsRevision
                    lastCellCount = 0
                    cellUploadCount++
                    dataChanged = true
                }
            } else {
                val resolved = batchCellResolver(hexIds)
                if (resolved.status == TvRecStatus.OK) {
                    val st = engine.setCells(resolved)
                    if (st == TvFogStatus.OK) {
                        lastCellsRevision = cellsRevision
                        lastCellCount = resolved.count
                        cellUploadCount++
                        dataChanged = true
                    }
                }
            }
        }

        if (privacySignature != lastPrivacySignature) {
            val activeCircles = maskedPrivacyZones
                .filter { it.active && it.radiusMeters.isFinite() && it.radiusMeters > 0.0 }
                .take(NativeFogUnionEngine.MAX_PRIVACY_CIRCLES)
                .map { zone ->
                    NativeFogPrivacyCircle(
                        effectiveLatDeg = zone.effectiveCenterLatDeg,
                        effectiveLonDeg = zone.effectiveCenterLonDeg,
                        effectiveRadiusMeters = zone.radiusMeters,
                    )
                }
            if (engine.setPrivacyCircles(activeCircles) == TvFogStatus.OK) {
                lastPrivacySignature = privacySignature
                dataChanged = true
            }
        }

        if (lastCellCount == 0) {
            lastInsetMacroM = safeMacroInset
            lastInsetUpperM = safeUpperInset
            lastPayload = FogGeoJsonPayload.EMPTY_FOG
            lastBuiltOverscanBounds = null
            lastBuiltLod = null
            return@synchronized lastPayload
        }

        if (!dataChanged && isCoveredByLastBuild(viewport, lodOverride)) {
            return@synchronized lastPayload
        }

        val expanded = expandViewportWithOverscan(viewport)
        val result = engine.fogUnionBuildAmphitheater(
            minLat = expanded.minLat,
            maxLat = expanded.maxLat,
            minLon = expanded.minLon,
            maxLon = expanded.maxLon,
            zoom = viewport.zoom.coerceIn(0.0, 24.0),
            lodOverride = lodOverride,
            insetMacroM = safeMacroInset,
            insetUpperM = safeUpperInset,
        )
        if (result.status != TvFogStatus.OK) {
            return@synchronized lastPayload
        }
        buildCallCount++
        lastInsetMacroM = safeMacroInset
        lastInsetUpperM = safeUpperInset
        lastBuiltOverscanBounds = expanded
        lastBuiltLod = result.resolvedLod
        val maskJson = result.maskGeoJson.ifBlank { FogGeoJsonPayload.FULL_WORLD_MASK_GEOJSON }
        val frontierJson = result.frontierGeoJson.ifBlank { NativeFogUnionResult.EMPTY_FEATURE_COLLECTION }
        val facetsJson = result.facetsGeoJson.ifBlank { NativeFogUnionResult.EMPTY_FEATURE_COLLECTION }
        val collarJson = result.collarGeoJson.ifBlank { NativeFogUnionResult.EMPTY_FEATURE_COLLECTION }
        val macroJson = result.macroGeoJson.ifBlank { maskJson }
        val upperJson = result.upperGeoJson.ifBlank { macroJson }
        lastPayload = FogGeoJsonPayload(
            maskGeoJson = maskJson,
            collarMaskGeoJson = collarJson,
            macroMaskGeoJson = macroJson,
            upperMaskGeoJson = upperJson,
            facetsGeoJson = facetsJson,
            frontierGeoJson = frontierJson,
            resolvedLod = result.resolvedLod,
            ringCount = countGeoJsonToken(frontierJson, "\"LineString\""),
            facetSegmentCount = countGeoJsonToken(facetsJson, "\"LineString\""),
        )
        lastPayload
    }

    private fun countGeoJsonToken(json: String, token: String): Int {
        var count = 0
        var idx = json.indexOf(token, 0)
        while (idx >= 0) {
            count++
            idx = json.indexOf(token, idx + token.length)
        }
        return count
    }

    private fun isCoveredByLastBuild(
        viewport: FogViewportBounds,
        lodOverride: TvFogUnionLod,
    ): Boolean {
        val built = lastBuiltOverscanBounds ?: return false
        val expectedLod = if (lodOverride != TvFogUnionLod.AUTO) {
            lodOverride
        } else {
            resolveExpectedLod(viewport.zoom, lastBuiltLod)
        }
        if (lastBuiltLod != expectedLod) return false
        if (abs(viewport.zoom - built.zoom) >= ZOOM_REBUILD_DELTA) return false
        val latSpan = (viewport.maxLat - viewport.minLat).coerceAtLeast(1e-4)
        val lonSpan = (viewport.maxLon - viewport.minLon).coerceAtLeast(1e-4)
        val guardLat = latSpan * GUARD_MARGIN_FRACTION
        val guardLon = lonSpan * GUARD_MARGIN_FRACTION
        return viewport.minLat >= built.minLat + guardLat &&
            viewport.maxLat <= built.maxLat - guardLat &&
            viewport.minLon >= built.minLon + guardLon &&
            viewport.maxLon <= built.maxLon - guardLon
    }

    private fun resolveExpectedLod(zoom: Double, previous: TvFogUnionLod?): TvFogUnionLod = when (previous) {
        TvFogUnionLod.RES7 -> if (zoom >= 8.65) {
            if (zoom >= 11.15) TvFogUnionLod.RES10 else TvFogUnionLod.RES8
        } else {
            TvFogUnionLod.RES7
        }
        TvFogUnionLod.RES8 -> when {
            zoom < 8.35 -> TvFogUnionLod.RES7
            zoom >= 11.15 -> TvFogUnionLod.RES10
            else -> TvFogUnionLod.RES8
        }
        TvFogUnionLod.RES10 -> when {
            zoom < 8.35 -> TvFogUnionLod.RES7
            zoom < 10.85 -> TvFogUnionLod.RES8
            else -> TvFogUnionLod.RES10
        }
        else -> when {
            zoom < 8.5 -> TvFogUnionLod.RES7
            zoom < 11.0 -> TvFogUnionLod.RES8
            else -> TvFogUnionLod.RES10
        }
    }

    private fun expandViewportWithOverscan(viewport: FogViewportBounds): FogViewportBounds {
        val latSpan = (viewport.maxLat - viewport.minLat).coerceAtLeast(0.01)
        val lonSpan = (viewport.maxLon - viewport.minLon).coerceAtLeast(0.01)
        val padLat = maxOf(latSpan * OVERSCAN_PAD_RATIO, MIN_GUARD_BAND_LAT_DEG)
        val padLon = maxOf(lonSpan * OVERSCAN_PAD_RATIO, MIN_GUARD_BAND_LON_DEG)
        return FogViewportBounds(
            minLat = (viewport.minLat - padLat).coerceIn(-85.0, 85.0),
            maxLat = (viewport.maxLat + padLat).coerceIn(-85.0, 85.0),
            minLon = (viewport.minLon - padLon).coerceIn(-180.0, 180.0),
            maxLon = (viewport.maxLon + padLon).coerceIn(-180.0, 180.0),
            zoom = viewport.zoom,
        )
    }

    override fun close() {
        synchronized(lock) {
            engine.close()
        }
    }

    companion object {
        private const val OVERSCAN_PAD_RATIO: Double = 0.65
        private const val GUARD_MARGIN_FRACTION: Double = 0.15
        private const val MIN_GUARD_BAND_LAT_DEG: Double = 0.0045 // ~500 m off-screen guard band
        private const val MIN_GUARD_BAND_LON_DEG: Double = 0.0080
        private const val ZOOM_REBUILD_DELTA: Double = 1.25
    }
}
