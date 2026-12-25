package com.traverse.domain.fog

import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.timelapse.WebMercatorFrameProjector
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

@Serializable
enum class FogZoomLodTier(
    val h3Resolution: Int,
    val radiusMeters: Double,
    val gridStepMeters: Double,
    val simplifyToleranceMeters: Double,
    val overscanEdgePadMultiplier: Double,
    val nativeLodCode: Int,
) {
    MACRO_RES7(
        h3Resolution = 7,
        radiusMeters = 1_450.0,
        gridStepMeters = 620.0,
        simplifyToleranceMeters = 40.0,
        overscanEdgePadMultiplier = 1.0,
        nativeLodCode = 1,
    ),
    CITY_RES8(
        h3Resolution = 8,
        radiusMeters = 540.0,
        gridStepMeters = 240.0,
        simplifyToleranceMeters = 14.0,
        overscanEdgePadMultiplier = 0.75,
        nativeLodCode = 2,
    ),
    STREET_RES10(
        h3Resolution = 10,
        radiusMeters = 92.0,
        gridStepMeters = 42.0,
        simplifyToleranceMeters = 2.5,
        overscanEdgePadMultiplier = 0.5,
        nativeLodCode = 3,
    ),
}

@Serializable
data class FogViewportBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    init {
        require(minLat.isFinite() && maxLat.isFinite() && minLat in -90.0..90.0 && maxLat in -90.0..90.0) {
            "Latitude bounds must be finite in [-90, 90]"
        }
        require(minLat <= maxLat) { "minLat ($minLat) must be <= maxLat ($maxLat)" }
        require(minLon.isFinite() && maxLon.isFinite() && minLon in -180.0..180.0 && maxLon in -180.0..180.0) {
            "Longitude bounds must be finite in [-180, 180]"
        }
    }

    val crossesAntimeridian: Boolean
        get() = minLon > maxLon

    val latSpanDeg: Double
        get() = maxLat - minLat

    val lonSpanDeg: Double
        get() = if (minLon <= maxLon) {
            maxLon - minLon
        } else {
            (180.0 - minLon) + (maxLon + 180.0)
        }

    fun contains(other: FogViewportBounds): Boolean {
        if (other.minLat < minLat || other.maxLat > maxLat) return false
        if (lonSpanDeg >= 360.0 - 1e-9) return true
        val startOffset = ((other.minLon - minLon) % 360.0 + 360.0) % 360.0
        return startOffset + other.lonSpanDeg <= lonSpanDeg + 1e-9
    }

    fun containsLongitude(lonDeg: Double): Boolean {
        val norm = WebMercatorFrameProjector.normalizeLonDeg(lonDeg)
        return if (!crossesAntimeridian) {
            norm in minLon..maxLon
        } else {
            norm >= minLon || norm <= maxLon
        }
    }

    fun toRegionBBoxOrNull(): RegionBBox? =
        if (crossesAntimeridian) null else RegionBBox(minLat, maxLat, minLon, maxLon)

    // INVARIANT: ADR-006 §5.2 — never leak viewport coordinates in logs or crash breadcrumbs.
    override fun toString(): String = "FogViewportBounds(<redacted>)"

    companion object {
        fun fromRegionBBox(bbox: RegionBBox): FogViewportBounds =
            FogViewportBounds(
                minLat = bbox.minLat,
                maxLat = bbox.maxLat,
                minLon = bbox.minLon,
                maxLon = bbox.maxLon,
            )
    }
}

object FogZoomLodSelector {
    // INVARIANT: Matches C++20 tv_fog_union_* 3-tier Zoom LOD hysteresis boundaries 1:1.
    const val MACRO_NOMINAL_ZOOM: Double = 8.5
    const val STREET_NOMINAL_ZOOM: Double = 11.0
    const val MACRO_ENTER_ZOOM: Double = 8.35
    const val MACRO_EXIT_ZOOM: Double = 8.65
    const val STREET_EXIT_ZOOM: Double = 10.85
    const val STREET_ENTER_ZOOM: Double = 11.15
    const val DEFAULT_EXTRA_GUARD_METERS: Double = 450.0
    const val ZOOM_REFRESH_DELTA: Double = 1.25

    private const val MIN_SPAN_DEG: Double = 0.002
    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val MAX_MERCATOR_LAT_DEG: Double = 85.05112877980659

    fun selectTier(
        zoom: Double,
        currentTier: FogZoomLodTier? = null,
    ): FogZoomLodTier {
        if (zoom.isNaN()) return currentTier ?: FogZoomLodTier.CITY_RES8
        if (zoom == Double.POSITIVE_INFINITY) return FogZoomLodTier.STREET_RES10
        if (zoom == Double.NEGATIVE_INFINITY) return FogZoomLodTier.MACRO_RES7

        return when (currentTier) {
            null -> when {
                zoom < MACRO_NOMINAL_ZOOM -> FogZoomLodTier.MACRO_RES7
                zoom >= STREET_NOMINAL_ZOOM -> FogZoomLodTier.STREET_RES10
                else -> FogZoomLodTier.CITY_RES8
            }

            FogZoomLodTier.MACRO_RES7 -> when {
                zoom >= STREET_ENTER_ZOOM -> FogZoomLodTier.STREET_RES10
                zoom >= MACRO_EXIT_ZOOM -> FogZoomLodTier.CITY_RES8
                else -> FogZoomLodTier.MACRO_RES7
            }

            FogZoomLodTier.CITY_RES8 -> when {
                zoom < MACRO_ENTER_ZOOM -> FogZoomLodTier.MACRO_RES7
                zoom >= STREET_ENTER_ZOOM -> FogZoomLodTier.STREET_RES10
                else -> FogZoomLodTier.CITY_RES8
            }

            FogZoomLodTier.STREET_RES10 -> when {
                zoom < MACRO_ENTER_ZOOM -> FogZoomLodTier.MACRO_RES7
                zoom < STREET_EXIT_ZOOM -> FogZoomLodTier.CITY_RES8
                else -> FogZoomLodTier.STREET_RES10
            }
        }
    }

    fun computeOverscannedQueryBounds(
        viewportBounds: FogViewportBounds,
        lodTier: FogZoomLodTier,
        extraGuardMeters: Double = DEFAULT_EXTRA_GUARD_METERS,
    ): FogViewportBounds {
        require(extraGuardMeters.isFinite() && extraGuardMeters >= 0.0) {
            "extraGuardMeters must be finite and non-negative"
        }

        val latSpan = maxOf(viewportBounds.latSpanDeg, MIN_SPAN_DEG)
        val lonSpan = maxOf(viewportBounds.lonSpanDeg, MIN_SPAN_DEG)
        val padMultiplier = lodTier.overscanEdgePadMultiplier

        val guardLatDeg = extraGuardMeters / METERS_PER_DEG_LAT
        val totalLatPad = latSpan * padMultiplier + guardLatDeg
        val outMinLat = (viewportBounds.minLat - totalLatPad)
            .coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
        val outMaxLat = (viewportBounds.maxLat + totalLatPad)
            .coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)

        val polewardAbsLat = maxOf(abs(outMinLat), abs(outMaxLat)).coerceAtMost(MAX_MERCATOR_LAT_DEG)
        val cosLat = cos(polewardAbsLat * PI / 180.0).coerceAtLeast(0.05)
        val guardLonDeg = extraGuardMeters / (METERS_PER_DEG_LAT * cosLat)
        val totalLonPad = lonSpan * padMultiplier + guardLonDeg

        val expandedLonSpan = viewportBounds.lonSpanDeg + totalLonPad * 2.0
        val (outMinLon, outMaxLon) = if (expandedLonSpan >= 360.0) {
            -180.0 to 180.0
        } else {
            WebMercatorFrameProjector.normalizeLonDeg(viewportBounds.minLon - totalLonPad) to
                WebMercatorFrameProjector.normalizeLonDeg(viewportBounds.maxLon + totalLonPad)
        }

        return FogViewportBounds(
            minLat = minOf(outMinLat, outMaxLat),
            maxLat = maxOf(outMinLat, outMaxLat),
            minLon = outMinLon,
            maxLon = outMaxLon,
        )
    }

    fun shouldRefreshForGesture(
        visibleBounds: FogViewportBounds,
        zoom: Double,
        coveredBounds: FogViewportBounds?,
        lastZoom: Double?,
        currentTier: FogZoomLodTier?,
    ): Boolean {
        if (coveredBounds == null || lastZoom == null || currentTier == null) return true
        if (selectTier(zoom = zoom, currentTier = currentTier) != currentTier) return true
        if (zoom.isFinite() && lastZoom.isFinite() && abs(zoom - lastZoom) >= ZOOM_REFRESH_DELTA) return true
        return !coveredBounds.contains(visibleBounds)
    }
}
