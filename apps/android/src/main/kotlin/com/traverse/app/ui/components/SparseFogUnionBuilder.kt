package com.traverse.app.ui.components

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.PrivacyZone
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Result of O(K) Sparse Marching-Squares Vector Union Fog computation.
 *
 * - [exploredOuterRings]: outer perimeters of merged explored territory (CCW in lon/lat).
 * - [unexploredInnerRings]: genuine unexplored courtyard islands enclosed inside large loops (CW in lon/lat).
 * - [frontierRings]: all closed boundary contours rendered as a single crisp 2dp outer border.
 */
internal data class FogUnionGeometry(
    val exploredOuterRings: List<List<GeoCoordinate>>,
    val unexploredInnerRings: List<List<GeoCoordinate>>,
    val frontierRings: List<List<GeoCoordinate>>,
    val cellsRevision: Long,
    val privacyZonesSignature: Long,
) {
    val isEmpty: Boolean
        get() = exploredOuterRings.isEmpty()

    companion object {
        val EMPTY: FogUnionGeometry = FogUnionGeometry(
            exploredOuterRings = emptyList(),
            unexploredInnerRings = emptyList(),
            frontierRings = emptyList(),
            cellsRevision = 0L,
            privacyZonesSignature = 0L,
        )
    }
}

internal data class FogUnionCacheKey(
    val cellsRevision: Long,
    val privacyZonesSignature: Long,
)

/**
 * Thread-safe bounded cache of [FogUnionGeometry] keyed by `(cellsRevision, maskedPrivacyZonesSignature)`
 * so theme switches and camera idle ticks never recompute Marching Squares.
 */
internal class FogUnionGeometryCache(
    private val maxEntries: Int = 8,
) {
    private val lock = Any()
    private val entries = object : LinkedHashMap<FogUnionCacheKey, FogUnionGeometry>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FogUnionCacheKey, FogUnionGeometry>?): Boolean =
            size > maxEntries
    }

    fun getOrCompute(
        cellsRevision: Long,
        privacyZonesSignature: Long,
        compute: () -> FogUnionGeometry,
    ): FogUnionGeometry {
        val key = FogUnionCacheKey(cellsRevision, privacyZonesSignature)
        synchronized(lock) {
            entries[key]?.let { return it }
        }
        val built = compute()
        synchronized(lock) {
            entries[key] = built
        }
        return built
    }

    fun size(): Int = synchronized(lock) { entries.size }
}

/**
 * O(K) Sparse Marching-Squares Vector Union Fog engine (Android parity with audited iOS implementation).
 *
 * Invariants:
 * - Physical grid step `STEP_METERS = 42.0` m (`< 0.5 * CELL_RADIUS_METERS = 92.0` m) prevents corridor pinches.
 * - Bijective `Long` coordinate packing with `COORD_BIAS` guarantees zero key collisions on negative `(ix, iy)`.
 * - Per-cluster local tangent projection `(meanLat, meanLon, cosLat)` preserves metric geometry across wide areas.
 * - Iterative Douglas–Peucker (`SIMPLIFY_TOLERANCE_METERS = 2.5` m) keeps contours smooth without stack overflow.
 * - `HEX_INTERIOR_OPACITY = 0.0f` and `FRONTIER_STROKE_WIDTH_DP = 2.0f`: zero internal honeycomb webbing.
 */
internal object SparseFogUnionBuilder {
    const val STEP_METERS: Double = 42.0
    const val CELL_RADIUS_METERS: Double = 92.0
    const val SIMPLIFY_TOLERANCE_METERS: Double = 2.5
    const val HEX_INTERIOR_OPACITY: Float = 0.0f
    const val FRONTIER_STROKE_WIDTH_MIN_DP: Float = 1.4f
    const val FRONTIER_STROKE_WIDTH_MAX_DP: Float = 2.2f
    const val FRONTIER_STROKE_WIDTH_DP: Float = 2.2f
    const val FRONTIER_HALO_WIDTH_MIN_DP: Float = 4.0f
    const val FRONTIER_HALO_WIDTH_MAX_DP: Float = 7.0f
    const val FRONTIER_HALO_WIDTH_DP: Float = 7.0f
    const val FRONTIER_HALO_BLUR_DP: Float = 4.0f

    const val SOURCE_FOG_MASK_ID: String = "fog-union-mask"
    const val LAYER_FOG_MASK_ID: String = "fog-union-mask"
    const val SOURCE_FOG_FRONTIER_ID: String = "fog-union-frontier"
    const val LAYER_FOG_FRONTIER_HALO_ID: String = "fog-union-frontier-halo"
    const val LAYER_FOG_FRONTIER_ID: String = "fog-union-frontier"

    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    // Constant angular coarse buckets (~445m lat, ~500m lon at 55°N, >225m up to 75°N) prevent
    // cos(lat)-dependent longitude bucket drift from splitting long north-south corridors.
    private const val CLUSTER_BUCKET_DEG_LAT: Double = 0.004
    private const val CLUSTER_BUCKET_DEG_LON: Double = 0.008
    private const val MIN_RING_AREA_SQ_METERS: Double = 400.0
    private const val COORD_BIAS: Long = 1L shl 29
    private const val COORD_MASK: Long = (1L shl 30) - 1L

    private data class Point2D(val x: Double, val y: Double)

    private data class DirectedEdge(
        val startEdgeKey: Long,
        val endEdgeKey: Long,
        val startPoint: Point2D,
        val endPoint: Point2D,
    )

    internal fun packGridKey(ix: Int, iy: Int): Long {
        val bx = (ix.toLong() + COORD_BIAS) and COORD_MASK
        val by = (iy.toLong() + COORD_BIAS) and COORD_MASK
        return (bx shl 30) or by
    }

    // Edge keys: horizontal edge on row iy between (ix, iy) and (ix+1, iy) has dir=0;
    // vertical edge on column ix between (ix, iy) and (ix, iy+1) has dir=1.
    private fun packEdgeKey(ix: Int, iy: Int, vertical: Boolean): Long {
        val base = packGridKey(ix, iy)
        return (base shl 1) or (if (vertical) 1L else 0L)
    }

    fun computePrivacyZonesSignature(zones: List<PrivacyZone>): Long {
        var h = 1125899906842597L
        for (z in zones) {
            if (!z.active) continue
            h = h * 31L + z.id.value.hashCode().toLong()
            h = h * 31L + java.lang.Double.doubleToLongBits(z.effectiveCenterLatDeg)
            h = h * 31L + java.lang.Double.doubleToLongBits(z.effectiveCenterLonDeg)
            h = h * 31L + java.lang.Double.doubleToLongBits(z.radiusMeters)
        }
        return h
    }

    fun computeCentersRevision(centers: List<GeoCoordinate>): Long {
        var h = 1469598103934665603L
        for (c in centers) {
            h = (h xor java.lang.Double.doubleToLongBits(c.latDeg)) * 1099511628211L
            h = (h xor java.lang.Double.doubleToLongBits(c.lonDeg)) * 1099511628211L
        }
        return h xor centers.size.toLong()
    }

    fun build(
        centers: List<GeoCoordinate>,
        maskedPrivacyZones: List<PrivacyZone> = emptyList(),
        cellsRevision: Long = computeCentersRevision(centers),
        privacyZonesSignature: Long = computePrivacyZonesSignature(maskedPrivacyZones),
    ): FogUnionGeometry {
        val activeZones = maskedPrivacyZones.filter { it.active }
        val filtered = if (activeZones.isEmpty()) {
            centers.filter { it.latDeg.isFinite() && it.lonDeg.isFinite() }
        } else {
            centers.filter { coord ->
                coord.latDeg.isFinite() &&
                    coord.lonDeg.isFinite() &&
                    activeZones.none { zone -> isInsidePrivacyZone(coord, zone) }
            }
        }
        if (filtered.isEmpty()) {
            return FogUnionGeometry(
                exploredOuterRings = emptyList(),
                unexploredInnerRings = emptyList(),
                frontierRings = emptyList(),
                cellsRevision = cellsRevision,
                privacyZonesSignature = privacyZonesSignature,
            )
        }

        val clusters = clusterCenters(filtered)
        val outerRings = ArrayList<List<GeoCoordinate>>(clusters.size)
        val innerRings = ArrayList<List<GeoCoordinate>>()
        val allFrontierRings = ArrayList<List<GeoCoordinate>>(clusters.size)

        for (cluster in clusters) {
            processCluster(
                cluster = cluster,
                outOuterRings = outerRings,
                outInnerRings = innerRings,
                outFrontierRings = allFrontierRings,
            )
        }

        return FogUnionGeometry(
            exploredOuterRings = outerRings,
            unexploredInnerRings = innerRings,
            frontierRings = allFrontierRings,
            cellsRevision = cellsRevision,
            privacyZonesSignature = privacyZonesSignature,
        )
    }

    fun buildMaskFeatureCollection(geometry: FogUnionGeometry): FeatureCollection {
        // World polygon outer ring (CCW in lon/lat)
        val worldOuter = listOf(
            Point.fromLngLat(-180.0, -85.0),
            Point.fromLngLat(180.0, -85.0),
            Point.fromLngLat(180.0, 85.0),
            Point.fromLngLat(-180.0, 85.0),
            Point.fromLngLat(-180.0, -85.0),
        )
        val rings = ArrayList<List<Point>>(1 + geometry.exploredOuterRings.size)
        rings.add(worldOuter)
        for (ring in geometry.exploredOuterRings) {
            if (ring.size < 3) continue
            // GeoJSON Polygon holes must be clockwise (opposite of CCW outer ring).
            val cwPoints = ensureWinding(ring, wantCcw = false).toClosedGeoJsonPoints()
            if (cwPoints.size >= 4) {
                rings.add(cwPoints)
            }
        }

        val features = ArrayList<Feature>(1 + geometry.unexploredInnerRings.size)
        features.add(Feature.fromGeometry(Polygon.fromLngLats(rings)))

        // Any genuine unexplored courtyard enclosed inside a large loop stays fogged as a standalone filled polygon.
        for (courtyard in geometry.unexploredInnerRings) {
            if (courtyard.size < 3) continue
            val ccwPoints = ensureWinding(courtyard, wantCcw = true).toClosedGeoJsonPoints()
            if (ccwPoints.size >= 4) {
                features.add(Feature.fromGeometry(Polygon.fromLngLats(listOf(ccwPoints))))
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun buildFrontierFeatureCollection(geometry: FogUnionGeometry): FeatureCollection {
        if (geometry.frontierRings.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>(geometry.frontierRings.size)
        for (ring in geometry.frontierRings) {
            val closed = ring.toClosedGeoJsonPoints()
            if (closed.size >= 4) {
                features.add(Feature.fromGeometry(LineString.fromLngLats(closed)))
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    private fun isInsidePrivacyZone(coord: GeoCoordinate, zone: PrivacyZone): Boolean {
        val dLat = (coord.latDeg - zone.effectiveCenterLatDeg) * METERS_PER_DEG_LAT
        val cosLat = cos(Math.toRadians(zone.effectiveCenterLatDeg)).coerceAtLeast(1e-6)
        val dLon = (coord.lonDeg - zone.effectiveCenterLonDeg) * METERS_PER_DEG_LAT * cosLat
        return hypot(dLat, dLon) <= zone.radiusMeters
    }

    private fun clusterCenters(centers: List<GeoCoordinate>): List<List<GeoCoordinate>> {
        if (centers.size <= 1) return listOf(centers)
        val buckets = HashMap<Long, MutableList<Int>>(centers.size)
        val bxArr = IntArray(centers.size)
        val byArr = IntArray(centers.size)

        for (i in centers.indices) {
            val c = centers[i]
            val bx = floor(c.lonDeg / CLUSTER_BUCKET_DEG_LON).toInt()
            val by = floor(c.latDeg / CLUSTER_BUCKET_DEG_LAT).toInt()
            bxArr[i] = bx
            byArr[i] = by
            val key = packGridKey(bx, by)
            buckets.getOrPut(key) { ArrayList(4) }.add(i)
        }

        val visited = BooleanArray(centers.size)
        val queue = IntArray(centers.size)
        val clusters = ArrayList<List<GeoCoordinate>>()

        for (startIdx in centers.indices) {
            if (visited[startIdx]) continue
            var head = 0
            var tail = 0
            queue[tail++] = startIdx
            visited[startIdx] = true
            val cluster = ArrayList<GeoCoordinate>()

            while (head < tail) {
                val idx = queue[head++]
                cluster.add(centers[idx])
                val bx = bxArr[idx]
                val by = byArr[idx]
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val neighbors = buckets[packGridKey(bx + dx, by + dy)] ?: continue
                        for (nIdx in neighbors) {
                            if (!visited[nIdx]) {
                                visited[nIdx] = true
                                queue[tail++] = nIdx
                            }
                        }
                    }
                }
            }
            clusters.add(cluster)
        }
        return clusters
    }

    private fun processCluster(
        cluster: List<GeoCoordinate>,
        outOuterRings: MutableList<List<GeoCoordinate>>,
        outInnerRings: MutableList<List<GeoCoordinate>>,
        outFrontierRings: MutableList<List<GeoCoordinate>>,
    ) {
        var sumLat = 0.0
        var sumLon = 0.0
        for (c in cluster) {
            sumLat += c.latDeg
            sumLon += c.lonDeg
        }
        val meanLat = sumLat / cluster.size.toDouble()
        val meanLon = sumLon / cluster.size.toDouble()
        val cosLat = cos(Math.toRadians(meanLat)).coerceAtLeast(1e-6)
        val metersPerDegLon = METERS_PER_DEG_LAT * cosLat

        // O(K) sparse signed-distance field: f(p) = max_i (CELL_RADIUS_METERS - dist(p, c_i))
        val reach = ceil(CELL_RADIUS_METERS / STEP_METERS).toInt() + 1
        val field = HashMap<Long, Float>(cluster.size * 24)
        val activeCells = HashSet<Long>(cluster.size * 16)

        for (c in cluster) {
            val cx = (c.lonDeg - meanLon) * metersPerDegLon
            val cy = (c.latDeg - meanLat) * METERS_PER_DEG_LAT
            val ix0 = floor(cx / STEP_METERS).toInt()
            val iy0 = floor(cy / STEP_METERS).toInt()

            for (dy in -reach..reach) {
                val iy = iy0 + dy
                val py = iy * STEP_METERS
                val dym = py - cy
                for (dx in -reach..reach) {
                    val ix = ix0 + dx
                    val px = ix * STEP_METERS
                    val dxm = px - cx
                    val dist = sqrt(dxm * dxm + dym * dym)
                    val value = (CELL_RADIUS_METERS - dist).toFloat()
                    val vKey = packGridKey(ix, iy)
                    val prev = field[vKey]
                    if (prev == null || value > prev) {
                        field[vKey] = value
                    }
                    if (value >= 0f) {
                        activeCells.add(packGridKey(ix, iy))
                        activeCells.add(packGridKey(ix - 1, iy))
                        activeCells.add(packGridKey(ix, iy - 1))
                        activeCells.add(packGridKey(ix - 1, iy - 1))
                    }
                }
            }
        }

        // Marching Squares on active boundary cells with explored interior strictly on LEFT of directed segments.
        val outgoing = HashMap<Long, MutableList<DirectedEdge>>(activeCells.size)
        val defaultOutside = (-STEP_METERS).toFloat()

        for (cellKey in activeCells) {
            val ix = (((cellKey ushr 30) and COORD_MASK) - COORD_BIAS).toInt()
            val iy = ((cellKey and COORD_MASK) - COORD_BIAS).toInt()

            val v0 = field[packGridKey(ix, iy)] ?: defaultOutside
            val v1 = field[packGridKey(ix + 1, iy)] ?: defaultOutside
            val v2 = field[packGridKey(ix + 1, iy + 1)] ?: defaultOutside
            val v3 = field[packGridKey(ix, iy + 1)] ?: defaultOutside

            var mask = 0
            if (v0 >= 0f) mask = mask or 1
            if (v1 >= 0f) mask = mask or 2
            if (v2 >= 0f) mask = mask or 4
            if (v3 >= 0f) mask = mask or 8
            if (mask == 0 || mask == 15) continue

            val x0 = ix * STEP_METERS
            val y0 = iy * STEP_METERS

            fun edgePoint(edgeIdx: Int): Pair<Long, Point2D> = when (edgeIdx) {
                0 -> {
                    val t = interp(v0, v1)
                    packEdgeKey(ix, iy, vertical = false) to Point2D(x0 + t * STEP_METERS, y0)
                }
                1 -> {
                    val t = interp(v1, v2)
                    packEdgeKey(ix + 1, iy, vertical = true) to Point2D(x0 + STEP_METERS, y0 + t * STEP_METERS)
                }
                2 -> {
                    val t = interp(v3, v2)
                    packEdgeKey(ix, iy + 1, vertical = false) to Point2D(x0 + t * STEP_METERS, y0 + STEP_METERS)
                }
                else -> {
                    val t = interp(v0, v3)
                    packEdgeKey(ix, iy, vertical = true) to Point2D(x0, y0 + t * STEP_METERS)
                }
            }

            fun emit(fromEdge: Int, toEdge: Int) {
                val (sk, sp) = edgePoint(fromEdge)
                val (ek, ep) = edgePoint(toEdge)
                outgoing.getOrPut(sk) { ArrayList(2) }.add(DirectedEdge(sk, ek, sp, ep))
            }

            when (mask) {
                1 -> emit(0, 3)
                2 -> emit(1, 0)
                3 -> emit(1, 3)
                4 -> emit(2, 1)
                5 -> {
                    val center = 0.25f * (v0 + v1 + v2 + v3)
                    if (center >= 0f) {
                        emit(0, 1)
                        emit(2, 3)
                    } else {
                        emit(0, 3)
                        emit(2, 1)
                    }
                }
                6 -> emit(2, 0)
                7 -> emit(2, 3)
                8 -> emit(3, 2)
                9 -> emit(0, 2)
                10 -> {
                    val center = 0.25f * (v0 + v1 + v2 + v3)
                    if (center >= 0f) {
                        emit(1, 2)
                        emit(3, 0)
                    } else {
                        emit(1, 0)
                        emit(3, 2)
                    }
                }
                11 -> emit(1, 2)
                12 -> emit(3, 1)
                13 -> emit(0, 1)
                14 -> emit(3, 0)
            }
        }

        // Stitch directed edges into closed rings in O(E), simplify collinear steps, then apply 1-pass Chaikin corner smoothing.
        val rawLoops = stitchClosedLoops(outgoing)
        for (loop in rawLoops) {
            val simplified = simplifyClosedRingIterative(loop, SIMPLIFY_TOLERANCE_METERS)
            val smoothed = chaikinSmoothClosed(simplified)
            if (smoothed.size < 3) continue
            val signedArea = signedAreaMeters(smoothed)
            if (abs(signedArea) < MIN_RING_AREA_SQ_METERS) continue

            val geoRing = smoothed.map { pt ->
                GeoCoordinate(
                    latDeg = meanLat + pt.y / METERS_PER_DEG_LAT,
                    lonDeg = meanLon + pt.x / metersPerDegLon,
                )
            }
            if (signedArea > 0.0) {
                outOuterRings.add(geoRing)
            } else {
                outInnerRings.add(geoRing)
            }
            outFrontierRings.add(geoRing)
        }
    }

    private fun chaikinSmoothClosed(ring: List<Point2D>): List<Point2D> {
        val n = ring.size
        if (n < 3) return ring
        val out = ArrayList<Point2D>(n * 2)
        for (i in 0 until n) {
            val p0 = ring[i]
            val p1 = ring[(i + 1) % n]
            out.add(Point2D(0.75 * p0.x + 0.25 * p1.x, 0.75 * p0.y + 0.25 * p1.y))
            out.add(Point2D(0.25 * p0.x + 0.75 * p1.x, 0.25 * p0.y + 0.75 * p1.y))
        }
        return out
    }

    private fun interp(a: Float, b: Float): Double {
        val denom = (a - b).toDouble()
        if (abs(denom) < 1e-6) return 0.5
        return (a.toDouble() / denom).coerceIn(0.01, 0.99)
    }

    private fun stitchClosedLoops(
        outgoing: HashMap<Long, MutableList<DirectedEdge>>,
    ): List<List<Point2D>> {
        val loops = ArrayList<List<Point2D>>()
        val keys = outgoing.keys.toLongArray()
        for (startKey in keys) {
            while (true) {
                val bucket = outgoing[startKey]
                if (bucket.isNullOrEmpty()) break
                val firstEdge = bucket.removeAt(bucket.lastIndex)
                val ring = ArrayList<Point2D>(32)
                ring.add(firstEdge.startPoint)
                var currentKey = firstEdge.endEdgeKey
                var guard = 0
                val maxSteps = 200_000

                while (currentKey != startKey && guard < maxSteps) {
                    val nextBucket = outgoing[currentKey]
                    if (nextBucket.isNullOrEmpty()) break
                    val nextEdge = nextBucket.removeAt(nextBucket.lastIndex)
                    ring.add(nextEdge.startPoint)
                    currentKey = nextEdge.endEdgeKey
                    guard++
                }
                if (currentKey == startKey && ring.size >= 3) {
                    loops.add(ring)
                }
            }
        }
        return loops
    }

    /**
     * Iterative Douglas–Peucker simplification on a closed ring (zero recursion -> stack-safe on any loop length).
     */
    private fun simplifyClosedRingIterative(
        ring: List<Point2D>,
        toleranceMeters: Double,
    ): List<Point2D> {
        val n = ring.size
        if (n <= 4) return ring

        // Split closed ring at two maximally distant points (0 and farthest index) so start/end pinch never distorts.
        var splitIdx = 1
        var maxDistSq = -1.0
        val p0 = ring[0]
        for (i in 1 until n) {
            val dx = ring[i].x - p0.x
            val dy = ring[i].y - p0.y
            val dSq = dx * dx + dy * dy
            if (dSq > maxDistSq) {
                maxDistSq = dSq
                splitIdx = i
            }
        }

        val halfA = ring.subList(0, splitIdx + 1)
        val halfB = ArrayList<Point2D>(n - splitIdx + 1).apply {
            for (i in splitIdx until n) add(ring[i])
            add(ring[0])
        }

        val simpA = simplifyOpenPolylineIterative(halfA, toleranceMeters)
        val simpB = simplifyOpenPolylineIterative(halfB, toleranceMeters)

        val merged = ArrayList<Point2D>(simpA.size + simpB.size)
        for (i in 0 until simpA.size) merged.add(simpA[i])
        for (i in 1 until simpB.size - 1) merged.add(simpB[i])
        return merged
    }

    private fun simplifyOpenPolylineIterative(
        pts: List<Point2D>,
        toleranceMeters: Double,
    ): List<Point2D> {
        val n = pts.size
        if (n <= 2) return pts
        val tolSq = toleranceMeters * toleranceMeters
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true

        val stackStart = IntArray(n)
        val stackEnd = IntArray(n)
        var top = 0
        stackStart[top] = 0
        stackEnd[top] = n - 1
        top++

        while (top > 0) {
            top--
            val start = stackStart[top]
            val end = stackEnd[top]
            if (end <= start + 1) continue

            val a = pts[start]
            val b = pts[end]
            var bestIdx = -1
            var bestDistSq = -1.0

            for (i in (start + 1) until end) {
                val dSq = pointToSegmentDistSq(pts[i], a, b)
                if (dSq > bestDistSq) {
                    bestDistSq = dSq
                    bestIdx = i
                }
            }

            if (bestIdx != -1 && bestDistSq > tolSq) {
                keep[bestIdx] = true
                stackStart[top] = start
                stackEnd[top] = bestIdx
                top++
                stackStart[top] = bestIdx
                stackEnd[top] = end
                top++
            }
        }

        val result = ArrayList<Point2D>(n)
        for (i in 0 until n) {
            if (keep[i]) result.add(pts[i])
        }
        return result
    }

    private fun pointToSegmentDistSq(p: Point2D, a: Point2D, b: Point2D): Double {
        val vx = b.x - a.x
        val vy = b.y - a.y
        val lenSq = vx * vx + vy * vy
        if (lenSq < 1e-12) {
            val dx = p.x - a.x
            val dy = p.y - a.y
            return dx * dx + dy * dy
        }
        val t = (((p.x - a.x) * vx + (p.y - a.y) * vy) / lenSq).coerceIn(0.0, 1.0)
        val projX = a.x + t * vx
        val projY = a.y + t * vy
        val dx = p.x - projX
        val dy = p.y - projY
        return dx * dx + dy * dy
    }

    private fun signedAreaMeters(ring: List<Point2D>): Double {
        var area = 0.0
        val n = ring.size
        for (i in 0 until n) {
            val a = ring[i]
            val b = ring[(i + 1) % n]
            area += a.x * b.y - b.x * a.y
        }
        return 0.5 * area
    }

    private fun signedAreaGeo(ring: List<GeoCoordinate>): Double {
        var area = 0.0
        val n = ring.size
        for (i in 0 until n) {
            val a = ring[i]
            val b = ring[(i + 1) % n]
            area += a.lonDeg * b.latDeg - b.lonDeg * a.latDeg
        }
        return 0.5 * area
    }

    private fun ensureWinding(ring: List<GeoCoordinate>, wantCcw: Boolean): List<GeoCoordinate> {
        val isCcw = signedAreaGeo(ring) > 0.0
        return if (isCcw == wantCcw) ring else ring.asReversed()
    }

    private fun List<GeoCoordinate>.toClosedGeoJsonPoints(): List<Point> {
        if (size < 3) return emptyList()
        val pts = ArrayList<Point>(size + 1)
        for (c in this) {
            pts.add(Point.fromLngLat(c.lonDeg, c.latDeg))
        }
        val first = first()
        val last = last()
        if (first.latDeg != last.latDeg || first.lonDeg != last.lonDeg) {
            pts.add(Point.fromLngLat(first.lonDeg, first.latDeg))
        }
        return pts
    }
}
