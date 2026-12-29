package com.traverse.app.ui.components

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Result of O(K) Exact Geometric H3 Hexagon Union Fog computation.
 *
 * - [exploredOuterRings]: outer perimeters of merged explored hex territory (CCW in lon/lat, crisp 120° vertices).
 * - [unexploredInnerRings]: genuine unexplored courtyard islands enclosed inside large loops (CW in lon/lat).
 * - [frontierRings]: all closed boundary contours rendered with miter joins so 120° hex corners stay razor-sharp.
 * - [internalFacetSegments]: shared interior hex edges rendered as delicate 0.55dp / 13% facet hairlines.
 */
internal data class FogUnionGeometry(
    val exploredOuterRings: List<List<GeoCoordinate>>,
    val unexploredInnerRings: List<List<GeoCoordinate>>,
    val frontierRings: List<List<GeoCoordinate>>,
    val internalFacetSegments: List<Pair<GeoCoordinate, GeoCoordinate>> = emptyList(),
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
            internalFacetSegments = emptyList(),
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
 * so theme switches and camera idle ticks never recompute hex union topology.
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
 * O(K) Exact Geometric H3 Hexagon Union Fog engine (TraVerse 3.0 sharp-hex invariant).
 *
 * Invariants:
 * - ZERO Chaikin smoothing (`CHAIKIN_ITERATIONS = 0`) and ZERO circular blob fallbacks: every explored
 *   zone cutout is an exact 6-sided geometric H3 hexagon union with crisp 120° vertices.
 * - Opposite directed edges shared by two adjacent explored hexes cancel out of the outer frontier and
 *   become delicate internal hex facet hairlines (`0.55dp`, `13%` opacity).
 * - Bijective `Long` coordinate packing with `COORD_BIAS` guarantees zero key collisions on negative `(ix, iy)`.
 */
internal object SparseFogUnionBuilder {
    const val CHAIKIN_ITERATIONS: Int = 0
    const val HEX_CIRCUMRADIUS_METERS: Double = 69.0
    const val STEP_METERS: Double = 42.0
    const val CELL_RADIUS_METERS: Double = 92.0
    const val HEX_INTERIOR_OPACITY: Float = 0.0f
    const val HEX_FACET_STROKE_WIDTH_DP: Float = 0.38f
    const val HEX_FACET_STROKE_WIDTH_MAX_DP: Float = 0.50f
    const val HEX_FACET_OPACITY: Float = 0.075f
    const val FRONTIER_STROKE_WIDTH_MIN_DP: Float = 0.70f
    const val FRONTIER_STROKE_WIDTH_MAX_DP: Float = 1.40f
    const val FRONTIER_STROKE_WIDTH_DP: Float = 1.40f
    const val FRONTIER_HALO_WIDTH_MIN_DP: Float = 2.0f
    const val FRONTIER_HALO_WIDTH_MAX_DP: Float = 5.2f
    const val FRONTIER_HALO_WIDTH_DP: Float = 5.2f
    const val FRONTIER_HALO_BLUR_DP: Float = 3.5f

    const val SOURCE_FOG_MASK_ID: String = "fog-union-mask"
    const val SOURCE_FOG_COLLAR_ID: String = "fog-union-collar"
    const val SOURCE_FOG_MACRO_ID: String = "fog-union-macro"
    const val SOURCE_FOG_UPPER_ID: String = "fog-union-upper"
    const val LAYER_FOG_MASK_ID: String = "fog-union-mask"
    const val LAYER_FOG_CLOUD_COLLAR_ID: String = Cartography35Assets.LAYER_FOG_CLOUD_COLLAR_ID
    const val LAYER_FOG_CLOUD_MACRO_ID: String = Cartography35Assets.LAYER_FOG_CLOUD_MACRO_ID
    const val LAYER_FOG_CLOUD_CROWN_ID: String = Cartography35Assets.LAYER_FOG_CLOUD_CROWN_ID
    const val LAYER_FOG_CLOUD_MICRO_ID: String = Cartography35Assets.LAYER_FOG_CLOUD_MICRO_ID
    const val LAYER_FOG_FRONTIER_MIST_OUTER_ID: String = Cartography35Assets.LAYER_FOG_FRONTIER_MIST_OUTER_ID
    const val SOURCE_FOG_HEX_FACETS_ID: String = "fog-union-hex-facets"
    const val LAYER_FOG_HEX_FACETS_ID: String = "fog-union-hex-facets"
    const val SOURCE_FOG_FRONTIER_ID: String = "fog-union-frontier"
    const val LAYER_FOG_FRONTIER_HALO_ID: String = "fog-union-frontier-halo"
    const val LAYER_FOG_FRONTIER_ID: String = "fog-union-frontier"

    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val CLUSTER_BUCKET_DEG_LAT: Double = 0.004
    private const val CLUSTER_BUCKET_DEG_LON: Double = 0.008
    private const val MIN_RING_AREA_SQ_METERS: Double = 400.0
    private const val ANTIMERIDIAN_HOLE_INSET_DEG: Double = 1e-5
    private const val COORD_BIAS: Long = 1L shl 29
    private const val COORD_MASK: Long = (1L shl 30) - 1L
    private val SQRT3: Double = sqrt(3.0)

    private data class Point2D(val x: Double, val y: Double)

    private data class UnwrappedGeo(val latDeg: Double, val lonDeg: Double)

    private data class UnwrappedNeighbor(
        val rawId: Long,
        val latDeg: Double,
        val unwrappedLonDeg: Double,
        val angleRad: Double,
    )

    private data class CanonicalVertexTriple(
        val a: Long,
        val b: Long,
        val c: Long,
    ) {
        companion object {
            fun of(id1: Long, id2: Long, id3: Long): CanonicalVertexTriple {
                var x = id1
                var y = id2
                var z = id3
                if (x > y) { val t = x; x = y; y = t }
                if (y > z) { val t = y; y = z; z = t }
                if (x > y) { val t = x; x = y; y = t }
                return CanonicalVertexTriple(x, y, z)
            }
        }
    }

    internal fun packGridKey(ix: Int, iy: Int): Long {
        val bx = (ix.toLong() + COORD_BIAS) and COORD_MASK
        val by = (iy.toLong() + COORD_BIAS) and COORD_MASK
        return (bx shl 30) or by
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

    fun computeHexIdsRevision(hexIds: Collection<HexId>): Long {
        var h = 1469598103934665603L
        for (id in hexIds) {
            h = (h xor id.raw) * 1099511628211L
        }
        return h xor hexIds.size.toLong()
    }

    /**
     * Exact H3 topological hexagon union directly from [HexId]s and their 1-ring H3 neighbors.
     * Every vertex is the exact meeting point of 3 mutually adjacent H3 cells (zero circles, zero Chaikin).
     */
    fun buildHexUnion(
        hexIds: Collection<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        neighborResolver: (HexId) -> List<HexId>,
        maskedPrivacyZones: List<PrivacyZone> = emptyList(),
        cellsRevision: Long = computeHexIdsRevision(hexIds),
        privacyZonesSignature: Long = computePrivacyZonesSignature(maskedPrivacyZones),
    ): FogUnionGeometry {
        val activeZones = maskedPrivacyZones.filter { it.active }
        val exploredCenters = LinkedHashMap<Long, GeoCoordinate>(hexIds.size)
        for (hexId in hexIds) {
            val center = hexCenterResolver(hexId) ?: continue
            if (!center.latDeg.isFinite() || !center.lonDeg.isFinite()) continue
            if (activeZones.isNotEmpty() && activeZones.any { isInsidePrivacyZone(center, it) }) continue
            exploredCenters[hexId.raw] = center
        }
        if (exploredCenters.isEmpty()) {
            return FogUnionGeometry(
                exploredOuterRings = emptyList(),
                unexploredInnerRings = emptyList(),
                frontierRings = emptyList(),
                internalFacetSegments = emptyList(),
                cellsRevision = cellsRevision,
                privacyZonesSignature = privacyZonesSignature,
            )
        }

        val vertexCoords = HashMap<CanonicalVertexTriple, GeoCoordinate>(exploredCenters.size * 3)
        val boundaryEdges = HashMap<Pair<CanonicalVertexTriple, CanonicalVertexTriple>, Int>(exploredCenters.size * 6)
        val facetPairs = ArrayList<Pair<GeoCoordinate, GeoCoordinate>>()
        val fallbackCenters = ArrayList<GeoCoordinate>()

        for ((rawId, center) in exploredCenters) {
            val hexId = HexId(rawId)
            val disk = neighborResolver(hexId)
            val cosLat = cos(Math.toRadians(center.latDeg)).coerceAtLeast(1e-6)
            val neighborEntries = ArrayList<UnwrappedNeighbor>(6)
            for (n in disk) {
                if (n.raw == rawId) continue
                val nCoord = exploredCenters[n.raw] ?: hexCenterResolver(n) ?: continue
                if (!nCoord.latDeg.isFinite() || !nCoord.lonDeg.isFinite()) continue
                val dLon = normalizeDeltaLon(nCoord.lonDeg - center.lonDeg)
                val unwrappedLon = center.lonDeg + dLon
                val dx = dLon * cosLat
                val dy = nCoord.latDeg - center.latDeg
                neighborEntries.add(UnwrappedNeighbor(n.raw, nCoord.latDeg, unwrappedLon, atan2(dy, dx)))
            }
            if (neighborEntries.size < 5) {
                fallbackCenters.add(center)
                continue
            }
            neighborEntries.sortBy { it.angleRad }
            val kCount = neighborEntries.size
            val ringVertices = ArrayList<CanonicalVertexTriple>(kCount)
            for (k in 0 until kCount) {
                val nA = neighborEntries[k]
                val nB = neighborEntries[(k + 1) % kCount]
                val key = CanonicalVertexTriple.of(rawId, nA.rawId, nB.rawId)
                if (!vertexCoords.containsKey(key)) {
                    val avgLon = (center.lonDeg + nA.unwrappedLonDeg + nB.unwrappedLonDeg) / 3.0
                    vertexCoords[key] = GeoCoordinate(
                        latDeg = (center.latDeg + nA.latDeg + nB.latDeg) / 3.0,
                        lonDeg = normalizeLon(avgLon),
                    )
                }
                ringVertices.add(key)
            }
            for (k in 0 until kCount) {
                val u = ringVertices[k]
                val v = ringVertices[(k + 1) % kCount]
                val reverse = v to u
                val revCount = boundaryEdges[reverse]
                if (revCount != null && revCount > 0) {
                    if (revCount == 1) boundaryEdges.remove(reverse) else boundaryEdges[reverse] = revCount - 1
                    val cu = vertexCoords[u]
                    val cv = vertexCoords[v]
                    if (cu != null && cv != null) {
                        facetPairs.add(cu to cv)
                    }
                } else {
                    val forward = u to v
                    boundaryEdges[forward] = (boundaryEdges[forward] ?: 0) + 1
                }
            }
        }

        val outerRings = ArrayList<List<GeoCoordinate>>()
        val innerRings = ArrayList<List<GeoCoordinate>>()
        val frontierRings = ArrayList<List<GeoCoordinate>>()

        if (boundaryEdges.isNotEmpty()) {
            val outgoing = HashMap<CanonicalVertexTriple, MutableList<CanonicalVertexTriple>>(boundaryEdges.size)
            for ((edge, count) in boundaryEdges) {
                repeat(count) {
                    outgoing.getOrPut(edge.first) { ArrayList(2) }.add(edge.second)
                }
            }
            val stitched = stitchVertexLoops(
                outgoing = outgoing,
                isGeographic = true,
            ) { key ->
                val c = vertexCoords[key]
                if (c != null) c.lonDeg to c.latDeg else null
            }
            for (loop in stitched) {
                val geoRing = loop.mapNotNull { vertexCoords[it] }
                if (geoRing.size < 3) continue
                val areaSqM = signedAreaGeoSqMeters(geoRing)
                if (abs(areaSqM) < MIN_RING_AREA_SQ_METERS) continue
                if (areaSqM > 0.0) {
                    outerRings.add(geoRing)
                } else {
                    innerRings.add(geoRing)
                }
                frontierRings.add(geoRing)
            }
        }

        if (fallbackCenters.isNotEmpty()) {
            val fallback = build(
                centers = fallbackCenters,
                maskedPrivacyZones = emptyList(),
                cellsRevision = cellsRevision,
                privacyZonesSignature = privacyZonesSignature,
            )
            outerRings.addAll(fallback.exploredOuterRings)
            innerRings.addAll(fallback.unexploredInnerRings)
            frontierRings.addAll(fallback.frontierRings)
            facetPairs.addAll(fallback.internalFacetSegments)
        }

        return FogUnionGeometry(
            exploredOuterRings = outerRings,
            unexploredInnerRings = innerRings,
            frontierRings = frontierRings,
            internalFacetSegments = facetPairs,
            cellsRevision = cellsRevision,
            privacyZonesSignature = privacyZonesSignature,
        )
    }

    /**
     * Exact geometric sharp-hexagon union from center coordinates on a pointy-top metric hex lattice.
     * ZERO Chaikin smoothing, ZERO circular blobs: every cell is an exact 6-sided regular hexagon.
     */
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
                internalFacetSegments = emptyList(),
                cellsRevision = cellsRevision,
                privacyZonesSignature = privacyZonesSignature,
            )
        }

        val clusters = clusterCenters(filtered)
        val outerRings = ArrayList<List<GeoCoordinate>>(clusters.size)
        val innerRings = ArrayList<List<GeoCoordinate>>()
        val allFrontierRings = ArrayList<List<GeoCoordinate>>(clusters.size)
        val allFacets = ArrayList<Pair<GeoCoordinate, GeoCoordinate>>()

        for (cluster in clusters) {
            processClusterHexLattice(
                cluster = cluster,
                outOuterRings = outerRings,
                outInnerRings = innerRings,
                outFrontierRings = allFrontierRings,
                outFacets = allFacets,
            )
        }

        return FogUnionGeometry(
            exploredOuterRings = outerRings,
            unexploredInnerRings = innerRings,
            frontierRings = allFrontierRings,
            internalFacetSegments = allFacets,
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
            for (piece in splitRingAcrossAntimeridian(ring)) {
                // GeoJSON Polygon holes must be clockwise (opposite of CCW outer ring).
                val cwPoints = ensureWinding(piece, wantCcw = false).toClosedGeoJsonPoints()
                if (cwPoints.size >= 4) {
                    rings.add(cwPoints)
                }
            }
        }

        val features = ArrayList<Feature>(1 + geometry.unexploredInnerRings.size)
        features.add(Feature.fromGeometry(Polygon.fromLngLats(rings)))

        // Any genuine unexplored courtyard enclosed inside a large loop stays fogged as a standalone filled polygon.
        for (courtyard in geometry.unexploredInnerRings) {
            if (courtyard.size < 3) continue
            for (piece in splitRingAcrossAntimeridian(courtyard)) {
                val ccwPoints = ensureWinding(piece, wantCcw = true).toClosedGeoJsonPoints()
                if (ccwPoints.size >= 4) {
                    features.add(Feature.fromGeometry(Polygon.fromLngLats(listOf(ccwPoints))))
                }
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun buildFrontierFeatureCollection(geometry: FogUnionGeometry): FeatureCollection {
        if (geometry.frontierRings.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>(geometry.frontierRings.size)
        for (ring in geometry.frontierRings) {
            for (piece in splitRingAcrossAntimeridian(ring)) {
                val closed = piece.toClosedGeoJsonPoints()
                if (closed.size >= 4) {
                    features.add(Feature.fromGeometry(LineString.fromLngLats(closed)))
                }
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun buildHexFacetsFeatureCollection(geometry: FogUnionGeometry): FeatureCollection {
        if (geometry.internalFacetSegments.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>(geometry.internalFacetSegments.size)
        for ((a, b) in geometry.internalFacetSegments) {
            for ((sa, sb) in splitSegmentAcrossAntimeridian(a, b)) {
                features.add(
                    Feature.fromGeometry(
                        LineString.fromLngLats(
                            listOf(
                                Point.fromLngLat(sa.lonDeg, sa.latDeg),
                                Point.fromLngLat(sb.lonDeg, sb.latDeg),
                            ),
                        ),
                    ),
                )
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    private fun isInsidePrivacyZone(coord: GeoCoordinate, zone: PrivacyZone): Boolean {
        val dLat = (coord.latDeg - zone.effectiveCenterLatDeg) * METERS_PER_DEG_LAT
        val cosLat = cos(Math.toRadians(zone.effectiveCenterLatDeg)).coerceAtLeast(1e-6)
        val dLon = normalizeDeltaLon(coord.lonDeg - zone.effectiveCenterLonDeg) * METERS_PER_DEG_LAT * cosLat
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

    /**
     * Snaps metric cluster coordinates onto an exact pointy-top regular hexagon lattice `(q, r)`,
     * computes exact shared-edge cancellation (zero Chaikin rounding), and stitches crisp 120° hex contours.
     */
    private fun processClusterHexLattice(
        cluster: List<GeoCoordinate>,
        outOuterRings: MutableList<List<GeoCoordinate>>,
        outInnerRings: MutableList<List<GeoCoordinate>>,
        outFrontierRings: MutableList<List<GeoCoordinate>>,
        outFacets: MutableList<Pair<GeoCoordinate, GeoCoordinate>>,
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
        val radius = HEX_CIRCUMRADIUS_METERS

        // Snap every coordinate to its enclosing pointy-top axial hex (q, r)
        val occupiedHexes = LinkedHashSet<Long>(cluster.size * 2)
        val hexPoints = HashMap<Long, MutableList<Point2D>>(cluster.size * 2)
        for (c in cluster) {
            val x = (c.lonDeg - meanLon) * metersPerDegLon
            val y = (c.latDeg - meanLat) * METERS_PER_DEG_LAT
            val fq = ((SQRT3 / 3.0) * x - (1.0 / 3.0) * y) / radius
            val fr = ((2.0 / 3.0) * y) / radius
            val (q, r) = axialRound(fq, fr)
            val key = packGridKey(q, r)
            occupiedHexes.add(key)
            hexPoints.getOrPut(key) { ArrayList(2) }.add(Point2D(x, y))
        }

        // Bridge quantization-skipped diagonal hexes when two consecutive H3-scale samples (<= 130 m)
        // cross a 69 m vertical/diagonal hex edge between two distance-2 cells (keeps union 100% sharp & connected).
        val diagOffsets = arrayOf(
            intArrayOf(-1, 2, 0, 1, -1, 1),
            intArrayOf(2, -1, 1, 0, 1, -1),
            intArrayOf(1, 1, 1, 0, 0, 1),
        )
        val bridgeHexes = ArrayList<Long>()
        val maxBridgeDistSq = 130.0 * 130.0
        for (hexKey in occupiedHexes) {
            val q = (((hexKey ushr 30) and COORD_MASK) - COORD_BIAS).toInt()
            val r = ((hexKey and COORD_MASK) - COORD_BIAS).toInt()
            val ptsA = hexPoints[hexKey] ?: continue
            for (d in diagOffsets) {
                val otherKey = packGridKey(q + d[0], r + d[1])
                val ptsB = hexPoints[otherKey] ?: continue
                val n1Key = packGridKey(q + d[2], r + d[3])
                val n2Key = packGridKey(q + d[4], r + d[5])
                if (n1Key in occupiedHexes || n2Key in occupiedHexes) continue
                var bestMidX = 0.0
                var bestMidY = 0.0
                var connected = false
                outerLoop@ for (a in ptsA) {
                    for (b in ptsB) {
                        val dx = a.x - b.x
                        val dy = a.y - b.y
                        if (dx * dx + dy * dy <= maxBridgeDistSq) {
                            bestMidX = (a.x + b.x) * 0.5
                            bestMidY = (a.y + b.y) * 0.5
                            connected = true
                            break@outerLoop
                        }
                    }
                }
                if (connected) {
                    val n1q = q + d[2]
                    val n1r = r + d[3]
                    val n2q = q + d[4]
                    val n2r = r + d[5]
                    val n1x = radius * SQRT3 * (n1q + n1r * 0.5)
                    val n1y = radius * 1.5 * n1r
                    val n2x = radius * SQRT3 * (n2q + n2r * 0.5)
                    val n2y = radius * 1.5 * n2r
                    val d1Sq = (bestMidX - n1x) * (bestMidX - n1x) + (bestMidY - n1y) * (bestMidY - n1y)
                    val d2Sq = (bestMidX - n2x) * (bestMidX - n2x) + (bestMidY - n2y) * (bestMidY - n2y)
                    bridgeHexes.add(if (d1Sq <= d2Sq) n1Key else n2Key)
                }
            }
        }
        occupiedHexes.addAll(bridgeHexes)

        // Exact integer vertex lattice for pointy-top hexes:
        // Center (q, r) -> (x, y) = (R * sqrt(3) * (q + r/2), R * 1.5 * r)
        // Integer lattice units: u = 2*q + r (in units of R * sqrt(3) / 2), v = 3*r (in units of R / 2)
        // The 6 CCW vertices of hex (q, r) in exact integer (u, v) coordinates:
        val vertexOffsetsU = intArrayOf(1, 1, 0, -1, -1, 0)
        val vertexOffsetsV = intArrayOf(-1, 1, 2, 1, -1, -2)

        fun vertexToPoint2D(vk: Long): Point2D {
            val u = (((vk ushr 30) and COORD_MASK) - COORD_BIAS).toInt()
            val v = ((vk and COORD_MASK) - COORD_BIAS).toInt()
            return Point2D(
                x = u * (radius * SQRT3 * 0.5),
                y = v * (radius * 0.5),
            )
        }

        fun point2DToGeo(pt: Point2D): GeoCoordinate = GeoCoordinate(
            latDeg = meanLat + pt.y / METERS_PER_DEG_LAT,
            lonDeg = meanLon + pt.x / metersPerDegLon,
        )

        val boundaryEdges = HashMap<Pair<Long, Long>, Int>(occupiedHexes.size * 6)
        for (hexKey in occupiedHexes) {
            val q = (((hexKey ushr 30) and COORD_MASK) - COORD_BIAS).toInt()
            val r = ((hexKey and COORD_MASK) - COORD_BIAS).toInt()
            val cu = 2 * q + r
            val cv = 3 * r
            val verts = LongArray(6) { idx ->
                packGridKey(cu + vertexOffsetsU[idx], cv + vertexOffsetsV[idx])
            }
            for (i in 0 until 6) {
                val uKey = verts[i]
                val vKey = verts[(i + 1) % 6]
                val reverse = vKey to uKey
                val revCount = boundaryEdges[reverse]
                if (revCount != null && revCount > 0) {
                    if (revCount == 1) boundaryEdges.remove(reverse) else boundaryEdges[reverse] = revCount - 1
                    outFacets.add(point2DToGeo(vertexToPoint2D(uKey)) to point2DToGeo(vertexToPoint2D(vKey)))
                } else {
                    val forward = uKey to vKey
                    boundaryEdges[forward] = (boundaryEdges[forward] ?: 0) + 1
                }
            }
        }

        val outgoing = HashMap<Long, MutableList<Long>>(boundaryEdges.size)
        for ((edge, count) in boundaryEdges) {
            repeat(count) {
                outgoing.getOrPut(edge.first) { ArrayList(2) }.add(edge.second)
            }
        }

        val stitched = stitchVertexLoops(
            outgoing = outgoing,
            isGeographic = false,
        ) { vk ->
            val p = vertexToPoint2D(vk)
            p.x to p.y
        }
        for (loop in stitched) {
            val pts = loop.map(::vertexToPoint2D)
            if (pts.size < 3) continue
            val area = signedAreaMeters(pts)
            if (abs(area) < MIN_RING_AREA_SQ_METERS) continue
            val geoRing = pts.map(::point2DToGeo)
            if (area > 0.0) {
                outOuterRings.add(geoRing)
            } else {
                outInnerRings.add(geoRing)
            }
            outFrontierRings.add(geoRing)
        }
    }

    private fun axialRound(fq: Double, fr: Double): Pair<Int, Int> {
        val fs = -fq - fr
        var rq = round(fq)
        var rr = round(fr)
        val rs = round(fs)
        val qDiff = abs(rq - fq)
        val rDiff = abs(rr - fr)
        val sDiff = abs(rs - fs)
        if (qDiff > rDiff && qDiff > sDiff) {
            rq = -rr - rs
        } else if (rDiff > sDiff) {
            rr = -rq - rs
        }
        return rq.toInt() to rr.toInt()
    }

    internal fun <K> stitchVertexLoops(
        outgoing: HashMap<K, MutableList<K>>,
        isGeographic: Boolean = false,
        coordLookup: (K) -> Pair<Double, Double>? = { null },
    ): List<List<K>> {
        val loops = ArrayList<List<K>>()
        val keys = outgoing.keys.toList()
        val twoPi = 2.0 * PI
        for (startKey in keys) {
            while (true) {
                val bucket = outgoing[startKey]
                if (bucket.isNullOrEmpty()) break
                val nextStart = bucket.removeAt(bucket.lastIndex)
                val ring = ArrayList<K>(32)
                ring.add(startKey)
                var prevKey = startKey
                var currentKey = nextStart
                var guard = 0
                val maxSteps = 200_000
                while (currentKey != startKey && guard < maxSteps) {
                    ring.add(currentKey)
                    val nextBucket = outgoing[currentKey]
                    if (nextBucket.isNullOrEmpty()) break
                    val chosenIdx = if (nextBucket.size == 1) {
                        0
                    } else {
                        selectNextPinchBranchIndex(
                            prevKey = prevKey,
                            currentKey = currentKey,
                            candidates = nextBucket,
                            isGeographic = isGeographic,
                            coordLookup = coordLookup,
                            twoPi = twoPi,
                        )
                    }
                    prevKey = currentKey
                    currentKey = nextBucket.removeAt(chosenIdx)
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
     * At degree >= 2 pinch vertices (e.g., hourglass hexes touching at one vertex), selects the branch
     * with the smallest positive clockwise sweep from the reverse incoming vector so explored interior
     * stays strictly on the left and produces simple non-self-intersecting contours.
     */
    private fun <K> selectNextPinchBranchIndex(
        prevKey: K,
        currentKey: K,
        candidates: List<K>,
        isGeographic: Boolean,
        coordLookup: (K) -> Pair<Double, Double>?,
        twoPi: Double,
    ): Int {
        val curr = coordLookup(currentKey) ?: return candidates.lastIndex
        val prev = coordLookup(prevKey) ?: return candidates.lastIndex
        val rawDxBack = prev.first - curr.first
        val dxBack = if (isGeographic) normalizeDeltaLon(rawDxBack) else rawDxBack
        val dyBack = prev.second - curr.second
        val backAngle = atan2(dyBack, dxBack)
        var bestIdx = 0
        var bestCwAngle = Double.POSITIVE_INFINITY
        for (i in candidates.indices) {
            val cand = coordLookup(candidates[i]) ?: continue
            val rawDxOut = cand.first - curr.first
            val dxOut = if (isGeographic) normalizeDeltaLon(rawDxOut) else rawDxOut
            val dyOut = cand.second - curr.second
            val outAngle = atan2(dyOut, dxOut)
            var cwSweep = ((backAngle - outAngle) % twoPi + twoPi) % twoPi
            if (cwSweep <= 1e-9) cwSweep = twoPi
            if (cwSweep < bestCwAngle) {
                bestCwAngle = cwSweep
                bestIdx = i
            }
        }
        return bestIdx
    }

    internal fun normalizeDeltaLon(deltaDeg: Double): Double {
        var d = ((deltaDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (d == -180.0 && deltaDeg > 0.0) d = 180.0
        return d
    }

    internal fun normalizeLon(lonDeg: Double): Double {
        var n = ((lonDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (n == -180.0 && lonDeg > 0.0) n = 180.0
        return n
    }

    private fun unwrapRingLongitudes(ring: List<GeoCoordinate>): List<UnwrappedGeo> {
        if (ring.isEmpty()) return emptyList()
        val unwrapped = ArrayList<UnwrappedGeo>(ring.size)
        var runningLon = ring[0].lonDeg
        unwrapped.add(UnwrappedGeo(ring[0].latDeg, runningLon))
        for (i in 1 until ring.size) {
            runningLon += normalizeDeltaLon(ring[i].lonDeg - unwrapped[i - 1].lonDeg)
            unwrapped.add(UnwrappedGeo(ring[i].latDeg, runningLon))
        }
        return unwrapped
    }

    /**
     * RFC 7946 §3.1.9 antimeridian split: clips any unwrapped ring crossing ±180° into valid sub-rings
     * strictly within [-180.0, 180.0] using Sutherland-Hodgman half-plane clipping.
     */
    internal fun splitRingAcrossAntimeridian(ring: List<GeoCoordinate>): List<List<GeoCoordinate>> {
        if (ring.size < 3) return emptyList()
        val maxAbsLon = 180.0 - ANTIMERIDIAN_HOLE_INSET_DEG
        val unwrapped = unwrapRingLongitudes(ring)
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (c in unwrapped) {
            if (c.lonDeg < minLon) minLon = c.lonDeg
            if (c.lonDeg > maxLon) maxLon = c.lonDeg
        }
        if (minLon >= -180.0 && maxLon <= 180.0) {
            return if (minLon >= -maxAbsLon && maxLon <= maxAbsLon) {
                listOf(ring)
            } else {
                listOf(ring.map { GeoCoordinate(it.latDeg, it.lonDeg.coerceIn(-maxAbsLon, maxAbsLon)) })
            }
        }
        // INVARIANT (earcut): inset split seam by 1e-5° into [-179.99999, 179.99999] so hole edges lie strictly inside worldOuter.
        val pieces = ArrayList<List<GeoCoordinate>>(2)
        if (maxLon > 180.0) {
            val westSide = clipPolygonHalfPlane(unwrapped, boundaryLon = 180.0, keepLessOrEqual = true)
                .map { GeoCoordinate(it.latDeg, it.lonDeg.coerceIn(-maxAbsLon, maxAbsLon)) }
            if (westSide.size >= 3 && abs(signedAreaGeoSqMeters(westSide)) >= 1.0) {
                pieces.add(westSide)
            }
            val eastOverflow = clipPolygonHalfPlane(unwrapped, boundaryLon = 180.0, keepLessOrEqual = false)
                .map { GeoCoordinate(it.latDeg, (it.lonDeg - 360.0).coerceIn(-maxAbsLon, maxAbsLon)) }
            if (eastOverflow.size >= 3 && abs(signedAreaGeoSqMeters(eastOverflow)) >= 1.0) {
                pieces.add(eastOverflow)
            }
        } else if (minLon < -180.0) {
            val eastSide = clipPolygonHalfPlane(unwrapped, boundaryLon = -180.0, keepLessOrEqual = false)
                .map { GeoCoordinate(it.latDeg, it.lonDeg.coerceIn(-maxAbsLon, maxAbsLon)) }
            if (eastSide.size >= 3 && abs(signedAreaGeoSqMeters(eastSide)) >= 1.0) {
                pieces.add(eastSide)
            }
            val westOverflow = clipPolygonHalfPlane(unwrapped, boundaryLon = -180.0, keepLessOrEqual = true)
                .map { GeoCoordinate(it.latDeg, (it.lonDeg + 360.0).coerceIn(-maxAbsLon, maxAbsLon)) }
            if (westOverflow.size >= 3 && abs(signedAreaGeoSqMeters(westOverflow)) >= 1.0) {
                pieces.add(westOverflow)
            }
        }
        return pieces
    }

    private fun clipPolygonHalfPlane(
        ring: List<UnwrappedGeo>,
        boundaryLon: Double,
        keepLessOrEqual: Boolean,
    ): List<UnwrappedGeo> {
        fun isInside(c: UnwrappedGeo): Boolean =
            if (keepLessOrEqual) c.lonDeg <= boundaryLon else c.lonDeg >= boundaryLon

        fun intersect(a: UnwrappedGeo, b: UnwrappedGeo): UnwrappedGeo {
            val denom = b.lonDeg - a.lonDeg
            val t = if (abs(denom) < 1e-12) 0.5 else ((boundaryLon - a.lonDeg) / denom).coerceIn(0.0, 1.0)
            return UnwrappedGeo(
                latDeg = a.latDeg + (b.latDeg - a.latDeg) * t,
                lonDeg = boundaryLon,
            )
        }

        val out = ArrayList<UnwrappedGeo>(ring.size + 2)
        fun appendUnique(pt: UnwrappedGeo) {
            val last = out.lastOrNull()
            if (last == null || abs(last.latDeg - pt.latDeg) > 1e-11 || abs(last.lonDeg - pt.lonDeg) > 1e-11) {
                out.add(pt)
            }
        }
        val n = ring.size
        for (i in 0 until n) {
            val a = ring[i]
            val b = ring[(i + 1) % n]
            val aIn = isInside(a)
            val bIn = isInside(b)
            when {
                aIn && bIn -> appendUnique(b)
                aIn && !bIn -> appendUnique(intersect(a, b))
                !aIn && bIn -> {
                    appendUnique(intersect(a, b))
                    appendUnique(b)
                }
            }
        }
        if (out.size >= 2) {
            val first = out.first()
            val last = out.last()
            if (abs(first.latDeg - last.latDeg) <= 1e-11 && abs(first.lonDeg - last.lonDeg) <= 1e-11) {
                out.removeAt(out.lastIndex)
            }
        }
        return out
    }

    private fun splitSegmentAcrossAntimeridian(
        a: GeoCoordinate,
        b: GeoCoordinate,
    ): List<Pair<GeoCoordinate, GeoCoordinate>> {
        val dLon = normalizeDeltaLon(b.lonDeg - a.lonDeg)
        val bUnwrappedLon = a.lonDeg + dLon
        if (bUnwrappedLon in -180.0..180.0) {
            return listOf(a to b)
        }
        val boundary = if (bUnwrappedLon > 180.0) 180.0 else -180.0
        val denom = bUnwrappedLon - a.lonDeg
        val t = if (abs(denom) < 1e-12) 0.5 else ((boundary - a.lonDeg) / denom).coerceIn(0.0, 1.0)
        val crossLat = a.latDeg + (b.latDeg - a.latDeg) * t
        val crossA = GeoCoordinate(crossLat, boundary)
        val crossB = GeoCoordinate(crossLat, -boundary)
        return listOf(a to crossA, crossB to b)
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
        if (ring.size < 3) return 0.0
        val unwrapped = unwrapRingLongitudes(ring)
        val originLon = unwrapped[0].lonDeg
        val originLat = unwrapped[0].latDeg
        var area = 0.0
        val n = unwrapped.size
        for (i in 0 until n) {
            val ax = unwrapped[i].lonDeg - originLon
            val ay = unwrapped[i].latDeg - originLat
            val next = unwrapped[(i + 1) % n]
            val bx = next.lonDeg - originLon
            val by = next.latDeg - originLat
            area += ax * by - bx * ay
        }
        return 0.5 * area
    }

    private fun signedAreaGeoSqMeters(ring: List<GeoCoordinate>): Double {
        if (ring.size < 3) return 0.0
        val meanLat = ring.sumOf { it.latDeg } / ring.size.toDouble()
        val cosLat = cos(Math.toRadians(meanLat)).coerceAtLeast(1e-6)
        val metersPerDegLon = METERS_PER_DEG_LAT * cosLat
        return signedAreaGeo(ring) * METERS_PER_DEG_LAT * metersPerDegLon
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
