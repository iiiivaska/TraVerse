package com.traverse.domain.timelapse

import com.traverse.domain.model.GeoCoordinate
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh

@Serializable
data class ProjectedPixel(
    val x: Double,
    val y: Double,
) {
    init {
        require(x.isFinite() && y.isFinite()) { "ProjectedPixel coordinates must be finite" }
    }

    // INVARIANT: ADR-006 §5.2 — prevent accidental coordinate back-projection leaks in logs.
    override fun toString(): String = "ProjectedPixel(<redacted>)"
}

@Serializable
data class WebMercatorCameraFrame(
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val zoom: Double,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val widthPx: Int,
    val heightPx: Int,
) {
    init {
        require(centerLatDeg.isFinite() && centerLatDeg in -90.0..90.0) {
            "centerLatDeg must be finite in [-90, 90]"
        }
        require(centerLonDeg.isFinite() && centerLonDeg in -180.0..180.0) {
            "centerLonDeg must be finite in [-180, 180]"
        }
        require(zoom.isFinite() && zoom >= 0.0) { "zoom must be finite and non-negative" }
        require(minLat.isFinite() && maxLat.isFinite() && minLat in -90.0..90.0 && maxLat in -90.0..90.0) {
            "Latitude bounds must be finite in [-90, 90]"
        }
        require(minLat <= maxLat) { "minLat ($minLat) must be <= maxLat ($maxLat)" }
        require(minLon.isFinite() && maxLon.isFinite() && minLon in -180.0..180.0 && maxLon in -180.0..180.0) {
            "Longitude bounds must be finite in [-180, 180]"
        }
        require(widthPx > 0 && heightPx > 0) { "Viewport dimensions must be positive" }
    }

    val crossesAntimeridian: Boolean
        get() = minLon > maxLon

    fun project(latDeg: Double, lonDeg: Double): ProjectedPixel =
        WebMercatorFrameProjector.project(this, latDeg, lonDeg)

    fun project(coordinate: GeoCoordinate): ProjectedPixel =
        WebMercatorFrameProjector.project(this, coordinate.latDeg, coordinate.lonDeg)

    fun unproject(x: Double, y: Double): GeoCoordinate =
        WebMercatorFrameProjector.unproject(this, x, y)

    // INVARIANT: ADR-006 §5.2 — never leak camera center or bounding box coordinates in logs.
    override fun toString(): String = "WebMercatorCameraFrame(<redacted>)"
}

object WebMercatorFrameProjector {
    const val MAX_MERCATOR_LAT_DEG: Double = 85.05112877980659

    // INVARIANT: Matches GL/Metal vector camera zoom convention (worldSize = 512 * 2^zoom at pitch=0, bearing=0).
    const val MERCATOR_TILE_SIZE_PX: Double = 512.0
    const val METERS_PER_DEG_LAT: Double = 111_320.0
    const val MIN_ZOOM: Double = 0.0
    const val MAX_ZOOM: Double = 22.0
    const val DEFAULT_SAFE_TOP_PX: Int = 120
    const val DEFAULT_SAFE_BOTTOM_PX: Int = 140
    const val DEFAULT_SAFE_SIDE_PX: Int = 48
    const val DEFAULT_MIN_SPAN_METERS: Double = 2_500.0

    fun normalizeLonDeg(lonDeg: Double): Double {
        require(lonDeg.isFinite()) { "lonDeg must be finite" }
        if (lonDeg in -180.0..180.0) return lonDeg
        val wrapped = ((lonDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (wrapped == -180.0 && lonDeg > 0.0) 180.0 else wrapped
    }

    fun normalizeDeltaLonDeg(deltaLonDeg: Double): Double {
        require(deltaLonDeg.isFinite()) { "deltaLonDeg must be finite" }
        val wrapped = ((deltaLonDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (wrapped == -180.0 && deltaLonDeg > 0.0) 180.0 else wrapped
    }

    fun lonDegToMercatorX(lonDeg: Double): Double =
        (normalizeLonDeg(lonDeg) + 180.0) / 360.0

    fun latDegToMercatorY(latDeg: Double): Double {
        require(latDeg.isFinite()) { "latDeg must be finite" }
        val clamped = latDeg.coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
        val sinLat = sin(clamped * PI / 180.0)
        val y = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
        return y.coerceIn(0.0, 1.0)
    }

    fun mercatorYToLatDeg(mercatorY: Double): Double {
        require(mercatorY.isFinite()) { "mercatorY must be finite" }
        val clampedY = mercatorY.coerceIn(0.0, 1.0)
        val n = PI * (1.0 - 2.0 * clampedY)
        return (atan(sinh(n)) * 180.0 / PI).coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
    }

    fun worldSizePx(zoom: Double): Double {
        require(zoom.isFinite() && zoom >= 0.0) { "zoom must be finite and non-negative" }
        return MERCATOR_TILE_SIZE_PX * 2.0.pow(zoom)
    }

    fun fitToGeoBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        safeTopPx: Int = DEFAULT_SAFE_TOP_PX,
        safeBottomPx: Int = DEFAULT_SAFE_BOTTOM_PX,
        safeSidePx: Int = DEFAULT_SAFE_SIDE_PX,
        minSpanMeters: Double = DEFAULT_MIN_SPAN_METERS,
    ): WebMercatorCameraFrame {
        require(minLat.isFinite() && maxLat.isFinite() && minLat in -90.0..90.0 && maxLat in -90.0..90.0) {
            "Latitude bounds must be finite in [-90, 90]"
        }
        require(minLat <= maxLat) { "minLat ($minLat) must be <= maxLat ($maxLat)" }
        require(minLon.isFinite() && maxLon.isFinite() && minLon in -180.0..180.0 && maxLon in -180.0..180.0) {
            "Longitude bounds must be finite in [-180, 180]"
        }
        require(viewportWidthPx > 0 && viewportHeightPx > 0) { "Viewport dimensions must be positive" }
        require(safeTopPx >= 0 && safeBottomPx >= 0 && safeSidePx >= 0) { "Safe margins must be non-negative" }
        require(viewportWidthPx > safeSidePx * 2) { "viewportWidthPx must exceed 2 * safeSidePx" }
        require(viewportHeightPx > safeTopPx + safeBottomPx) {
            "viewportHeightPx must exceed safeTopPx + safeBottomPx"
        }
        require(minSpanMeters.isFinite() && minSpanMeters >= 0.0) {
            "minSpanMeters must be finite and non-negative"
        }

        val clampedMinLat = minLat.coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
        val clampedMaxLat = maxLat.coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
        val rawCenterLat = (clampedMinLat + clampedMaxLat) * 0.5

        val rawLonSpanDeg = if (minLon <= maxLon) {
            maxLon - minLon
        } else {
            (180.0 - minLon) + (maxLon + 180.0)
        }
        val rawCenterLon = normalizeLonDeg(minLon + rawLonSpanDeg * 0.5)

        val minLatSpanDeg = minSpanMeters / METERS_PER_DEG_LAT
        val effectiveLatSpanDeg = maxOf(clampedMaxLat - clampedMinLat, minLatSpanDeg)
        val fitMinLat = (rawCenterLat - effectiveLatSpanDeg * 0.5)
            .coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)
        val fitMaxLat = (rawCenterLat + effectiveLatSpanDeg * 0.5)
            .coerceIn(-MAX_MERCATOR_LAT_DEG, MAX_MERCATOR_LAT_DEG)

        val cosLat = cos(rawCenterLat * PI / 180.0).coerceAtLeast(0.05)
        val minLonSpanDeg = (minSpanMeters / (METERS_PER_DEG_LAT * cosLat)).coerceAtMost(360.0)
        val effectiveLonSpanDeg = maxOf(rawLonSpanDeg, minLonSpanDeg).coerceAtMost(360.0)

        val usableWidthPx = (viewportWidthPx - safeSidePx * 2).toDouble()
        val usableHeightPx = (viewportHeightPx - safeTopPx - safeBottomPx).toDouble()

        val mercYTop = latDegToMercatorY(fitMaxLat)
        val mercYBottom = latDegToMercatorY(fitMinLat)
        val spanMercY = (mercYBottom - mercYTop).coerceAtLeast(1e-9)
        val spanMercX = (effectiveLonSpanDeg / 360.0).coerceAtLeast(1e-9)

        val worldSizeForWidth = usableWidthPx / spanMercX
        val worldSizeForHeight = usableHeightPx / spanMercY
        val targetWorldSize = minOf(worldSizeForWidth, worldSizeForHeight)
        val zoom = log2(targetWorldSize / MERCATOR_TILE_SIZE_PX).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val finalWorldSize = worldSizePx(zoom)

        // Shift Mercator center vertically so the fitted bounds center inside [safeTopPx, height - safeBottomPx].
        val boundsCenterMercY = (mercYTop + mercYBottom) * 0.5
        val usableCenterOffsetPx = (safeTopPx - safeBottomPx) * 0.5
        val centerMercY = (boundsCenterMercY - usableCenterOffsetPx / finalWorldSize).coerceIn(0.0, 1.0)
        val centerLatDeg = mercatorYToLatDeg(centerMercY)

        val halfViewportMercY = (viewportHeightPx * 0.5) / finalWorldSize
        val frameMinLat = mercatorYToLatDeg((centerMercY + halfViewportMercY).coerceIn(0.0, 1.0))
        val frameMaxLat = mercatorYToLatDeg((centerMercY - halfViewportMercY).coerceIn(0.0, 1.0))

        val halfViewportLonDeg = ((viewportWidthPx * 0.5) / finalWorldSize) * 360.0
        val (frameMinLon, frameMaxLon) = if (halfViewportLonDeg >= 180.0) {
            -180.0 to 180.0
        } else {
            normalizeLonDeg(rawCenterLon - halfViewportLonDeg) to
                normalizeLonDeg(rawCenterLon + halfViewportLonDeg)
        }

        return WebMercatorCameraFrame(
            centerLatDeg = centerLatDeg,
            centerLonDeg = rawCenterLon,
            zoom = zoom,
            minLat = minOf(frameMinLat, frameMaxLat),
            maxLat = maxOf(frameMinLat, frameMaxLat),
            minLon = frameMinLon,
            maxLon = frameMaxLon,
            widthPx = viewportWidthPx,
            heightPx = viewportHeightPx,
        )
    }

    fun project(
        frame: WebMercatorCameraFrame,
        latDeg: Double,
        lonDeg: Double,
    ): ProjectedPixel {
        val worldSize = worldSizePx(frame.zoom)
        val dxNorm = normalizeDeltaLonDeg(lonDeg - frame.centerLonDeg) / 360.0
        val dyNorm = latDegToMercatorY(latDeg) - latDegToMercatorY(frame.centerLatDeg)
        return ProjectedPixel(
            x = frame.widthPx * 0.5 + dxNorm * worldSize,
            y = frame.heightPx * 0.5 + dyNorm * worldSize,
        )
    }

    fun unproject(
        frame: WebMercatorCameraFrame,
        x: Double,
        y: Double,
    ): GeoCoordinate {
        require(x.isFinite() && y.isFinite()) { "Pixel coordinates must be finite" }
        val worldSize = worldSizePx(frame.zoom)
        val dxNorm = (x - frame.widthPx * 0.5) / worldSize
        val dyNorm = (y - frame.heightPx * 0.5) / worldSize
        val lonDeg = normalizeLonDeg(frame.centerLonDeg + dxNorm * 360.0)
        val mercY = (latDegToMercatorY(frame.centerLatDeg) + dyNorm).coerceIn(0.0, 1.0)
        val latDeg = mercatorYToLatDeg(mercY)
        return GeoCoordinate(latDeg = latDeg, lonDeg = lonDeg)
    }
}
