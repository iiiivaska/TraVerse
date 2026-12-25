package com.traverse.app.ui

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeH3Resolver
import com.traverse.app.di.BikeWearOffsets
import com.traverse.app.ui.components.FogUnionGeometry
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.flows.GarageMaintenanceDialogFormatter
import com.traverse.app.ui.flows.resolveRideDetailFogHexIds
import com.traverse.app.ui.io.PostcardPalette
import com.traverse.app.ui.model.GarageDisplayProjection
import com.traverse.app.ui.model.PrivacyZoneStatusFormatter
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SparseFogUnionAndPrivacyRegressionTest {
    private val metersPerDegLat = 111_320.0
    private val hexRadiusMeters = 69.0
    private val sqrt3 = sqrt(3.0)

    private class AxialHexLattice(
        private val originLat: Double,
        private val originLon: Double,
        private val radiusMeters: Double = 69.0,
    ) {
        private val metersPerDegLat = 111_320.0
        private val cosLat = cos(Math.toRadians(originLat)).coerceAtLeast(1e-6)
        private val sqrt3 = sqrt(3.0)

        fun hexId(q: Int, r: Int): HexId {
            val bq = (q.toLong() + 10_000L) and 0xFFFFFL
            val br = (r.toLong() + 10_000L) and 0xFFFFFL
            return HexId((bq shl 20) or br)
        }

        private fun unpack(id: HexId): Pair<Int, Int> {
            val q = ((id.raw ushr 20) and 0xFFFFFL).toInt() - 10_000
            val r = (id.raw and 0xFFFFFL).toInt() - 10_000
            return q to r
        }

        fun center(id: HexId): GeoCoordinate {
            val (q, r) = unpack(id)
            val xMeters = radiusMeters * sqrt3 * (q.toDouble() + r.toDouble() * 0.5)
            val yMeters = radiusMeters * 1.5 * r.toDouble()
            val lat = originLat + yMeters / metersPerDegLat
            val lon = SparseFogUnionBuilder.normalizeLon(originLon + xMeters / (metersPerDegLat * cosLat))
            return GeoCoordinate(latDeg = lat, lonDeg = lon)
        }

        fun gridDiskK1(id: HexId): List<HexId> {
            val (q, r) = unpack(id)
            return listOf(
                id,
                hexId(q + 1, r),
                hexId(q + 1, r - 1),
                hexId(q, r - 1),
                hexId(q - 1, r),
                hexId(q - 1, r + 1),
                hexId(q, r + 1),
            )
        }
    }

    private fun testPrivacyZone(
        lat: Double,
        lon: Double,
        radiusMeters: Double = 500.0,
        active: Boolean = true,
        kind: PrivacyZoneKind = PrivacyZoneKind.HOME,
    ): PrivacyZone = PrivacyZone(
        id = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(7)).next(),
        name = "Дом",
        kind = kind,
        centerLatDeg = lat,
        centerLonDeg = lon,
        radiusMeters = radiusMeters,
        jitterLatDeg = 0.0,
        jitterLonDeg = 0.0,
        createdAtMs = 1_770_000_000_000L,
        active = active,
    )

    @Test
    fun buildMaskFeatureCollectionEmptyEmitsSolidWorldFogWithZeroHoles() {
        val maskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(FogUnionGeometry.EMPTY)
        val features = maskFc.features().orEmpty()
        assertEquals(1, features.size, "Empty fog geometry must emit exactly 1 solid worldOuter polygon")
        val poly = features.first().geometry() as Polygon
        assertEquals(1, poly.coordinates().size, "Solid world fog must have 1 outer ring and 0 cutout holes")
        assertEquals(5, poly.coordinates().first().size, "Closed worldOuter ring must have 5 points")
    }

    @Test
    fun buildHexUnionEdgeCasesZeroAndSingleHexPreserveExactSixVertices() {
        val lattice = AxialHexLattice(originLat = 55.7558, originLon = 37.6173)

        val empty = SparseFogUnionBuilder.buildHexUnion(
            hexIds = emptyList(),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )
        assertTrue(empty.isEmpty)
        assertTrue(empty.exploredOuterRings.isEmpty())
        assertTrue(empty.unexploredInnerRings.isEmpty())
        assertTrue(empty.frontierRings.isEmpty())
        assertTrue(empty.internalFacetSegments.isEmpty())

        val single = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(lattice.hexId(0, 0)),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )
        assertEquals(0, SparseFogUnionBuilder.CHAIKIN_ITERATIONS)
        assertEquals(1, single.exploredOuterRings.size)
        assertEquals(6, single.exploredOuterRings.first().size, "Single H3 hex must have exact 6 unique vertices")
        assertTrue(single.unexploredInnerRings.isEmpty())
        assertTrue(single.internalFacetSegments.isEmpty())
        assertEquals(1, single.frontierRings.size)

        val maskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(single)
        val maskPoly = maskFc.features()?.firstOrNull()?.geometry() as Polygon
        assertEquals(2, maskPoly.coordinates().size, "World outer ring + 1 hex cutout hole")
        assertEquals(7, maskPoly.coordinates()[1].size, "Closed GeoJSON ring must have 7 points (6 unique + closure)")

        val frontierFc = SparseFogUnionBuilder.buildFrontierFeatureCollection(single)
        val frontierLine = frontierFc.features()?.firstOrNull()?.geometry() as LineString
        assertEquals(7, frontierLine.coordinates().size)
    }

    @Test
    fun buildHexUnionMergesAdjacentHexesRemovesSharedOuterEdgePreservesFacetAnd120DegCorners() {
        val lattice = AxialHexLattice(originLat = 55.7558, originLon = 37.6173)
        val a = lattice.hexId(0, 0)
        val b = lattice.hexId(1, 0)

        val union = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(a, b),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )

        assertEquals(1, union.exploredOuterRings.size, "Two adjacent hexes must merge into 1 outer perimeter")
        val outer = union.exploredOuterRings.first()
        assertEquals(10, outer.size, "Two adjacent hexagons share 1 edge -> outer contour has exact 10 vertices")
        assertTrue(union.unexploredInnerRings.isEmpty())
        assertEquals(1, union.internalFacetSegments.size, "Shared interior edge must become 1 internal facet hairline")

        // Verify razor-sharp hex corners (120° convex or 240° reflex -> unsigned interior angle ~120°)
        val cosLat = cos(Math.toRadians(55.7558))
        for (i in outer.indices) {
            val prev = outer[(i - 1 + outer.size) % outer.size]
            val curr = outer[i]
            val next = outer[(i + 1) % outer.size]
            val v1x = (prev.lonDeg - curr.lonDeg) * metersPerDegLat * cosLat
            val v1y = (prev.latDeg - curr.latDeg) * metersPerDegLat
            val v2x = (next.lonDeg - curr.lonDeg) * metersPerDegLat * cosLat
            val v2y = (next.latDeg - curr.latDeg) * metersPerDegLat
            val dot = (v1x * v2x + v1y * v2y) / (hypot(v1x, v1y) * hypot(v2x, v2y))
            val angleDeg = Math.toDegrees(acos(dot.coerceIn(-1.0, 1.0)))
            assertTrue(
                abs(angleDeg - 120.0) < 2.0,
                "Expected sharp 120° hex corner at vertex $i, got $angleDeg°",
            )
        }

        val facetsFc = SparseFogUnionBuilder.buildHexFacetsFeatureCollection(union)
        assertEquals(1, facetsFc.features()?.size)
    }

    @Test
    fun buildHexUnionPreservesClosedCourtyardRingAndFiltersPrivacyZones() {
        val lattice = AxialHexLattice(originLat = 55.7558, originLon = 37.6173)
        val centerHex = lattice.hexId(0, 0)
        val ringSix = lattice.gridDiskK1(centerHex).filter { it != centerHex }
        assertEquals(6, ringSix.size)

        val ringUnion = SparseFogUnionBuilder.buildHexUnion(
            hexIds = ringSix,
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )

        assertEquals(1, ringUnion.exploredOuterRings.size, "6-hex ring must produce 1 outer contour")
        assertEquals(18, ringUnion.exploredOuterRings.first().size)
        assertEquals(1, ringUnion.unexploredInnerRings.size, "Empty center inside 6-hex ring must produce 1 courtyard")
        assertEquals(6, ringUnion.unexploredInnerRings.first().size)
        assertEquals(2, ringUnion.frontierRings.size)
        assertEquals(6, ringUnion.internalFacetSegments.size)

        val maskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(ringUnion)
        assertEquals(2, maskFc.features()?.size, "World fog mask with cutout + standalone unexplored courtyard polygon")

        // Adding center hex fills the courtyard; active Privacy Zone over center carves out inner hexes while leaving far hexes!
        val fullFlower = ringSix + centerHex
        val farHex = lattice.hexId(8, 0) // ~950 m away from center -> survives 500 m Privacy Zone
        val centerCoord = lattice.center(centerHex)
        val inactiveZone = testPrivacyZone(centerCoord.latDeg, centerCoord.lonDeg, radiusMeters = 500.0, active = false)
        val unmaskedFlower = SparseFogUnionBuilder.buildHexUnion(
            hexIds = fullFlower,
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
            maskedPrivacyZones = listOf(inactiveZone),
        )
        assertTrue(unmaskedFlower.unexploredInnerRings.isEmpty(), "Inactive privacy zone must not mask hexes")

        val homeZone500 = testPrivacyZone(centerCoord.latDeg, centerCoord.lonDeg, radiusMeters = 500.0, active = true)
        val partiallyMasked = SparseFogUnionBuilder.buildHexUnion(
            hexIds = fullFlower + farHex,
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
            maskedPrivacyZones = listOf(homeZone500),
        )
        assertEquals(1, partiallyMasked.exploredOuterRings.size, "Only the far hex outside 500 m Privacy Zone must survive")
        assertEquals(6, partiallyMasked.exploredOuterRings.first().size)

        val fullyMasked = SparseFogUnionBuilder.buildHexUnion(
            hexIds = fullFlower,
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
            maskedPrivacyZones = listOf(homeZone500),
        )
        assertTrue(fullyMasked.isEmpty, "500 m Privacy Zone covering all 7 hexes must mask entire union")
    }

    @Test
    fun buildHexUnionHandlesAntimeridianCrossingWithoutScatteringVerticesAndSplitsRfc7946() {
        // Mirrors real H3 cell 0x8a7eb57221a7fff centered at ~179.99981° near ±180°
        val lattice = AxialHexLattice(originLat = 0.0, originLon = 179.99981)
        val straddlingHex = lattice.hexId(0, 0)
        val eastNeighbor = lattice.hexId(1, 0)

        val single = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(straddlingHex),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )
        assertEquals(1, single.exploredOuterRings.size)
        val ring = single.exploredOuterRings.first()
        assertEquals(6, ring.size)
        for (v in ring) {
            assertTrue(
                abs(v.lonDeg) > 179.9,
                "Antimeridian vertex must remain near ±180°, not jump to ${v.lonDeg}°",
            )
        }

        val splitPieces = SparseFogUnionBuilder.splitRingAcrossAntimeridian(ring)
        assertEquals(2, splitPieces.size, "Antimeridian-straddling hex must split cleanly into 2 RFC 7946 polygons")
        assertTrue(splitPieces.any { piece -> piece.all { it.lonDeg in 179.9..179.99999 + 1e-9 } })
        assertTrue(splitPieces.any { piece -> piece.all { it.lonDeg in -179.99999 - 1e-9..-179.9 } })

        val pair = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(straddlingHex, eastNeighbor),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
        )
        assertEquals(1, pair.exploredOuterRings.size)
        assertEquals(10, pair.exploredOuterRings.first().size)
        assertEquals(1, pair.internalFacetSegments.size)

        val maskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(pair)
        val maskPoly = maskFc.features()?.firstOrNull()?.geometry() as Polygon
        // World outer + 2 split holes (one on +180° side, one on -180° side)
        assertTrue(maskPoly.coordinates().size >= 3)
        for (hole in maskPoly.coordinates().drop(1)) {
            for (i in 0 until hole.lastIndex) {
                val p1 = hole[i]
                val p2 = hole[i + 1]
                assertTrue(p1.longitude() in -180.0..180.0)
                assertTrue(
                    abs(p2.longitude() - p1.longitude()) < 1.0,
                    "GeoJSON hole edge must never jump across the planet: ${p1.longitude()} -> ${p2.longitude()}",
                )
            }
        }

        val frontierFc = SparseFogUnionBuilder.buildFrontierFeatureCollection(pair)
        for (f in frontierFc.features().orEmpty()) {
            val line = f.geometry() as LineString
            val pts = line.coordinates()
            for (i in 0 until pts.lastIndex) {
                assertTrue(abs(pts[i + 1].longitude() - pts[i].longitude()) < 1.0)
            }
        }

        val facetsFc = SparseFogUnionBuilder.buildHexFacetsFeatureCollection(pair)
        for (f in facetsFc.features().orEmpty()) {
            val line = f.geometry() as LineString
            val pts = line.coordinates()
            for (i in 0 until pts.lastIndex) {
                assertTrue(abs(pts[i + 1].longitude() - pts[i].longitude()) < 1.0)
            }
        }

        // Privacy Zone across the antimeridian (-179.9998° masking a hex at +179.9998°, ~44m away)
        val crossZone = testPrivacyZone(lat = 0.0, lon = -179.9998, radiusMeters = 500.0, active = true)
        val maskedAcrossDateline = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(straddlingHex, eastNeighbor),
            hexCenterResolver = lattice::center,
            neighborResolver = lattice::gridDiskK1,
            maskedPrivacyZones = listOf(crossZone),
        )
        assertTrue(maskedAcrossDateline.isEmpty, "Privacy Zone across ±180° must mask hexes on the opposite sign of 180°")
    }

    @Test
    fun buildHexUnionRealVendoredH3JniAntimeridianCell0x8a7eb57221a7fff() {
        val jniPath = checkNotNull(System.getProperty("traverse.jni.lib.path")) {
            "traverse.jni.lib.path system property must be configured for Android JVM tests"
        }
        val h3 = NativeH3Resolver(JvmJniNativeBridge.loadFromAbsolutePath(jniPath).recording)
        val cell = HexId(0x8a7eb57221a7fffL)

        val union = SparseFogUnionBuilder.buildHexUnion(
            hexIds = listOf(cell),
            hexCenterResolver = { id -> h3.center(id) },
            neighborResolver = { id -> runCatching { h3.gridDiskK1(id) }.getOrDefault(emptyList()) },
        )

        assertEquals(1, union.exploredOuterRings.size, "Real H3 antimeridian cell 0x8a7eb57221a7fff must emit 1 outer ring")
        val ring = union.exploredOuterRings.first()
        assertEquals(6, ring.size, "Real H3 hexagon must have exact 6 vertices")
        for (v in ring) {
            assertTrue(
                abs(v.lonDeg) > 179.9,
                "Real H3 cell 0x8a7eb57221a7fff vertex must stay near ±180°, not scatter to ${v.lonDeg}°",
            )
        }

        val maskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(union)
        val poly = maskFc.features()?.firstOrNull()?.geometry() as Polygon
        assertTrue(poly.coordinates().size >= 3, "Antimeridian cell must split into 2 GeoJSON holes across ±180°")
        for (hole in poly.coordinates().drop(1)) {
            for (i in 0 until hole.lastIndex) {
                val p1 = hole[i]
                val p2 = hole[i + 1]
                assertTrue(p1.longitude() in -180.0..180.0)
                assertTrue(
                    abs(p2.longitude() - p1.longitude()) < 1.0,
                    "Real H3 GeoJSON hole must never bridge across the planet: ${p1.longitude()} -> ${p2.longitude()}",
                )
            }
        }
    }

    @Test
    fun stitchVertexLoopsResolvesDegree2PinchVertexIntoTwoSimpleNonIntersectingRings() {
        // Hourglass pinch configuration: two CCW squares touching only at pinch vertex V=(0,0)
        // Loop 1 (SW): (-1,0) -> (-1,-1) -> (0,-1) -> (0,0) -> (-1,0)
        // Loop 2 (NE): (1,0) -> (1,1) -> (0,1) -> (0,0) -> (1,0)
        val coords = mapOf(
            "V" to (0.0 to 0.0),
            "W" to (-1.0 to 0.0),
            "SW" to (-1.0 to -1.0),
            "S" to (0.0 to -1.0),
            "E" to (1.0 to 0.0),
            "NE" to (1.0 to 1.0),
            "N" to (0.0 to 1.0),
        )

        // Test BOTH branch insertion orders at pinch vertex V to prove deterministic turn rule (never figure-8)
        for (vBranches in listOf(mutableListOf("W", "E"), mutableListOf("E", "W"))) {
            val outgoing = hashMapOf(
                "V" to ArrayList(vBranches),
                "W" to mutableListOf("SW"),
                "SW" to mutableListOf("S"),
                "S" to mutableListOf("V"),
                "E" to mutableListOf("NE"),
                "NE" to mutableListOf("N"),
                "N" to mutableListOf("V"),
            )
            val loops = SparseFogUnionBuilder.stitchVertexLoops(
                outgoing = outgoing,
                isGeographic = false,
            ) { key -> coords[key] }

            assertEquals(2, loops.size, "Pinch vertex must split into 2 simple loops (not 1 figure-8), got $loops")
            for (loop in loops) {
                assertEquals(4, loop.size, "Each simple loop must have 4 vertices, got $loop")
                assertEquals(loop.size, loop.toSet().size, "Loop must not revisit pinch vertex: $loop")
            }
        }
    }

    @Test
    fun resolveRideDetailFogHexIdsQuarantinesMotorizedSegmentsAndBlocksFallbackWhenDisabled() {
        val hexClean1 = HexId(101L)
        val hexClean2 = HexId(102L)
        val hexMotorized = HexId(999L)

        val cleanSegment = TrackSegment(
            index = 0,
            points = listOf(TrackPoint(55.7558, 37.6173, timestampMs = 1_000L)),
            suspectedMotorized = false,
        )
        val motorizedSegment = TrackSegment(
            index = 1,
            points = listOf(TrackPoint(55.7600, 37.6200, timestampMs = 2_000L)),
            suspectedMotorized = true,
        )
        val resolver: (GeoCoordinate) -> HexId? = { coord ->
            if (coord.latDeg > 55.758) hexMotorized else hexClean1
        }

        // 1. Confirmed unlockedHexIds take strict precedence
        val stored = resolveRideDetailFogHexIds(
            unlockedHexIds = setOf(hexClean2),
            displaySegments = listOf(cleanSegment, motorizedSegment),
            allowSegmentFallback = true,
            cellResolver = resolver,
        )
        assertEquals(setOf(hexClean2), stored)

        // 2. Legacy ride without stored hexes resolves ONLY non-motorized segments
        val legacyMixed = resolveRideDetailFogHexIds(
            unlockedHexIds = emptySet(),
            displaySegments = listOf(cleanSegment, motorizedSegment),
            allowSegmentFallback = true,
            cellResolver = resolver,
        )
        assertEquals(setOf(hexClean1), legacyMixed)
        assertFalse(hexMotorized in legacyMixed, "Motorized tail must never unlock Fog of War")

        // 3. 100% quarantined ride opens ZERO Fog of War
        val allQuarantined = resolveRideDetailFogHexIds(
            unlockedHexIds = emptySet(),
            displaySegments = listOf(motorizedSegment),
            allowSegmentFallback = true,
            cellResolver = resolver,
        )
        assertTrue(allQuarantined.isEmpty(), "100% motorized quarantined ride must yield 0 Fog of War hexes")

        // 4. Privacy-masked preview with allowSegmentFallback=false NEVER resurrects hexes from clipped track points
        val privacyMaskedEmpty = resolveRideDetailFogHexIds(
            unlockedHexIds = emptySet(),
            displaySegments = listOf(cleanSegment),
            allowSegmentFallback = false,
            cellResolver = resolver,
        )
        assertTrue(privacyMaskedEmpty.isEmpty(), "Privacy-masked preview must never re-derive hexes from track points")
    }

    @Test
    fun privacyZoneFormatterPostcardThemePaletteAndGarageDialogFormatterWorkDeterministically() {
        // Real radius formatting (no hardcoded 500 м)
        val zone750 = testPrivacyZone(55.7558, 37.6173, radiusMeters = 750.0, active = true)
        val status750 = PrivacyZoneStatusFormatter.format(listOf(zone750))
        assertEquals("750 м", status750.primaryRadiusLabelRu)
        assertTrue(status750.hasActiveZones)

        val zone1500 = testPrivacyZone(55.7558, 37.6173, radiusMeters = 1_500.0, active = true)
        val status1500 = PrivacyZoneStatusFormatter.format(listOf(zone1500))
        assertEquals("1,5 км", status1500.primaryRadiusLabelRu)

        // Hoisted postcardPreset drives distinct export palettes (Alabaster vs Obsidian vs Alpine)
        val alabasterPalette = PostcardPalette.fromTheme(
            TvTheme.resolve(TvVisualPreset.ALABASTER, TvVisualPreset.ALABASTER.defaultMode),
        )
        val obsidianPalette = PostcardPalette.fromTheme(
            TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvVisualPreset.OBSIDIAN.defaultMode),
        )
        assertTrue(
            alabasterPalette.backgroundArgb != obsidianPalette.backgroundArgb,
            "Postcard export palette must reflect selected preset (Alabaster vs Obsidian)",
        )

        // Smart Garage 3.0 dialog formatter & custom wear limit calculation
        val sampleGarage = GarageDisplayProjection(
            topBarTitle = "Умный гараж",
            bikeName = "Canyon Grail CF SL 7",
            bikeOdometerText = "1 420 КМ",
            rideCount = 18,
            chainLabel = "Цепь",
            chainPercentText = "60%",
            chainWearFraction = 0.4f,
            padsLabel = "Колодки",
            padsPercentText = "73%",
            padsWearFraction = 0.27f,
            chainRemainingText = "180 км",
            chainScrubberLabel = "120 КМ",
            isSaving = false,
            errorMessage = null,
            bikeOdometerHumanText = "1 420 км за всё время",
            chainLimitKm = 300,
            chainStatusSubtitleRu = "120 / 300 км · 60% ресурса",
            padsLimitKm = 1_500,
            padsStatusSubtitleRu = "400 / 1 500 км · 73% ресурса",
        )
        val historyLines = GarageMaintenanceDialogFormatter.buildServiceHistoryLines(sampleGarage)
        assertEquals(3, historyLines.size)
        assertTrue(historyLines[0].contains("Canyon Grail CF SL 7"))
        assertTrue(historyLines[1].contains("120 / 300 км"))
        assertTrue(historyLines[2].contains("400 / 1 500 км"))
        assertTrue(GarageMaintenanceDialogFormatter.CHAIN_LIMIT_PRESETS_KM.containsAll(listOf(300.0, 500.0, 800.0)))
        assertTrue(GarageMaintenanceDialogFormatter.PADS_LIMIT_PRESETS_KM.containsAll(listOf(1_000.0, 1_500.0, 2_500.0)))

        val updatedOffsets = BikeWearOffsets(chainKmOffset = 1_000.0, chainLimitKm = 800.0, padsKmOffset = 500.0, padsLimitKm = 2_500.0)
        assertEquals(0.5f, updatedOffsets.chainWearFraction(bikeTotalKm = 1_400.0), 0.001f)
        assertEquals(0.36f, updatedOffsets.padsWearFraction(bikeTotalKm = 1_400.0), 0.001f)
    }
}
