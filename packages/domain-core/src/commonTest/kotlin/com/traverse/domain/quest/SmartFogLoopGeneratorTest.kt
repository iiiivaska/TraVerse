package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.territory.HexNeighborResolver
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartFogLoopGeneratorTest {
    private val moscowCenter = GeoCoordinate(55.7558, 37.6173)
    private val moscowCenterCompactBBox = RegionBBox(
        minLat = 55.7100,
        maxLat = 55.8000,
        minLon = 37.5400,
        maxLon = 37.7000,
    )
    private val moscowLargeBBox = RegionBBox(
        minLat = 55.4500,
        maxLat = 56.0500,
        minLon = 37.1000,
        maxLon = 38.1500,
    )

    private fun offsetFrom(origin: GeoCoordinate, bearingDeg: Double, distanceMeters: Double): GeoCoordinate {
        val rad = bearingDeg * PI / 180.0
        val dLat = (cos(rad) * distanceMeters) / 111_320.0
        val dLon = (sin(rad) * distanceMeters) / (111_320.0 * cos(origin.latDeg * PI / 180.0))
        return GeoCoordinate(origin.latDeg + dLat, origin.lonDeg + dLon)
    }

    private fun encodePolyline6(points: List<GeoCoordinate>): String {
        val out = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (pt in points) {
            val lat = round(pt.latDeg * 1_000_000.0).toLong()
            val lon = round(pt.lonDeg * 1_000_000.0).toLong()
            appendSigned(out, lat - prevLat)
            appendSigned(out, lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
        return out.toString()
    }

    private fun appendSigned(sb: StringBuilder, delta: Long) {
        var v = if (delta < 0L) (delta shl 1).inv() else (delta shl 1)
        while (v >= 0x20L) {
            sb.append((((0x20L or (v and 0x1FL)) + 63L).toInt()).toChar())
            v = v ushr 5
        }
        sb.append(((v + 63L).toInt()).toChar())
    }

    private fun buildSortedSnapshot(entries: List<Pair<Long, Short>>): RideableHexSnapshot {
        val sorted = entries.sortedBy { it.first.toULong() }
        val ids = LongArray(sorted.size) { sorted[it].first }
        val elevs = ShortArray(sorted.size) { sorted[it].second }
        return RideableHexSnapshot(ids, elevs)
    }

    @Test
    fun rideableHexSnapshotPerformsUnsignedBinarySearchAndFiltersSrtmVoid() {
        val lowId = 0x0a11aa688000001L
        val midId = 0x7ffffffffffffff0L
        val highUnsignedId = -0x75ee55977ff8001L // 0x8a11aa688007fffL (unsigned > Long.MAX_VALUE)
        val snapshot = buildSortedSnapshot(
            listOf(
                highUnsignedId to 154.toShort(),
                lowId to RideableHexSnapshot.SRTM_VOID_ELEVATION_M.toShort(),
                midId to (-1200).toShort(), // out of valid range [-500, 9000]
            ),
        )

        assertTrue(snapshot.containsCell(lowId))
        assertTrue(snapshot.containsCell(midId))
        assertTrue(snapshot.containsCell(highUnsignedId))
        assertFalse(snapshot.containsCell(0x8a11aa688007ffeL))

        assertNull(snapshot.elevationOrNull(lowId), "SRTM void -32768 must return null")
        assertNull(snapshot.elevationOrNull(midId), "Out-of-range elevation must return null")
        assertEquals(154, snapshot.elevationOrNull(highUnsignedId))
        assertEquals("RideableHexSnapshot(count=3)", snapshot.toString())
    }

    @Test
    fun twelveSectorScoringRewardsFrontierExpansionAndCapsStrideSamplesAt4096() {
        val coordsById = HashMap<HexId, GeoCoordinate>()
        val entries = ArrayList<Pair<Long, Short>>()

        // Sector 3 (East, 90°) has 8 unexplored hexes + 1 unlocked hex touching them (Frontier bonus +0.75)
        val eastUnlockedId = HexId(0x8a11aa688000100L)
        coordsById[eastUnlockedId] = offsetFrom(moscowCenter, 90.0, 2_500.0)
        entries.add(eastUnlockedId.raw to 140.toShort())

        val eastFrontierIds = ArrayList<HexId>()
        for (i in 1..8) {
            val id = HexId(0x8a11aa688000100L + i)
            coordsById[id] = offsetFrom(moscowCenter, 90.0, 2_600.0 + i * 120.0)
            entries.add(id.raw to 140.toShort())
            eastFrontierIds.add(id)
        }

        // Sector 9 (West, 270°) has the SAME 8 unexplored hexes, but far from any unlocked territory (no Frontier bonus)
        for (i in 1..8) {
            val id = HexId(0x8a11aa688000200L + i)
            coordsById[id] = offsetFrom(moscowCenter, 270.0, 2_600.0 + i * 120.0)
            entries.add(id.raw to 140.toShort())
        }

        val snapshot = buildSortedSnapshot(entries)
        val neighborResolver = HexNeighborResolver { cell ->
            if (cell in eastFrontierIds) listOf(eastUnlockedId) else emptyList()
        }

        val ranked = SmartFogLoopGenerator.rankSectors(
            origin = moscowCenter,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = snapshot,
            unlockedHexIds = setOf(eastUnlockedId),
            hexCenterResolver = { coordsById[it] },
            neighborResolver = neighborResolver,
        )

        assertEquals(12, ranked.size)
        assertEquals(3, ranked.first().sectorIndex, "East frontier sector must rank #1")
        assertTrue(ranked.first().frontierSampleCount == 8)
        assertTrue(ranked.first().score > ranked[1].score)
        assertEquals(9, ranked[1].sectorIndex, "West isolated sector must rank #2")

        // Stride sampling verification on a 20,000-cell snapshot
        var resolverCalls = 0
        val hugeIds = LongArray(20_000) { 0x8a11aa688100000L + it.toLong() }
        val hugeElevs = ShortArray(20_000) { 150.toShort() }
        val hugeSnapshot = RideableHexSnapshot(hugeIds, hugeElevs)
        SmartFogLoopGenerator.rankSectors(
            origin = moscowCenter,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = hugeSnapshot,
            unlockedHexIds = emptySet(),
            hexCenterResolver = {
                resolverCalls++
                offsetFrom(moscowCenter, 0.0, 3_000.0)
            },
        )
        assertTrue(
            resolverCalls <= SmartFogLoopGenerator.MAX_SCORING_SAMPLES,
            "Expected <= ${SmartFogLoopGenerator.MAX_SCORING_SAMPLES} sampled cells, got $resolverCalls",
        )
    }

    @Test
    fun fastReconPrefersFlatSectorOverSteepHillAndHandlesVoidDemSafely() {
        val coordsById = HashMap<HexId, GeoCoordinate>()
        val entries = ArrayList<Pair<Long, Short>>()

        // Origin cell at 140 m elevation
        val originHex = HexId(0x8a11aa688010000L)
        coordsById[originHex] = moscowCenter
        entries.add(originHex.raw to 140.toShort())

        // Sector 0 (North, 0°): steep +250 m hill (elevation 390 m)
        for (i in 1..6) {
            val id = HexId(0x8a11aa688010100L + i)
            coordsById[id] = offsetFrom(moscowCenter, 0.0, 2_800.0 + i * 150.0)
            entries.add(id.raw to 390.toShort())
        }
        // Sector 6 (South, 180°): flat embankment (elevation 142 m)
        for (i in 1..6) {
            val id = HexId(0x8a11aa688010200L + i)
            coordsById[id] = offsetFrom(moscowCenter, 180.0, 2_800.0 + i * 150.0)
            entries.add(id.raw to 142.toShort())
        }
        // Sector 3 (East, 90°): all SRTM void (-32768) — must score cleanly with zero NaN/penalty
        for (i in 1..4) {
            val id = HexId(0x8a11aa688010300L + i)
            coordsById[id] = offsetFrom(moscowCenter, 90.0, 2_800.0 + i * 150.0)
            entries.add(id.raw to RideableHexSnapshot.SRTM_VOID_ELEVATION_M.toShort())
        }

        val snapshot = buildSortedSnapshot(entries)
        val rankedFastRecon = SmartFogLoopGenerator.rankSectors(
            origin = moscowCenter,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.FAST_RECON,
            rideableSnapshot = snapshot,
            unlockedHexIds = emptySet(),
            hexCenterResolver = { coordsById[it] },
            cellResolver = { lat, lon ->
                if (abs(lat - moscowCenter.latDeg) < 1e-5 && abs(lon - moscowCenter.lonDeg) < 1e-5) {
                    originHex
                } else {
                    null
                }
            },
        )

        assertEquals(6, rankedFastRecon.first().sectorIndex, "Flat south sector must beat steep north hill in FAST_RECON")
        val steepScore = rankedFastRecon.first { it.sectorIndex == 0 }.score
        val flatScore = rankedFastRecon.first { it.sectorIndex == 6 }.score
        val voidScore = rankedFastRecon.first { it.sectorIndex == 3 }.score
        assertTrue(flatScore > steepScore)
        assertTrue(voidScore.isFinite() && abs(voidScore - 4.0) < 1e-6, "Void DEM cells must incur zero penalty")
    }

    @Test
    fun compactMoscowCenterPackPromotesToFourAnchorCloverInsideBBoxAndSnapsToTvhx() {
        val coordsById = HashMap<HexId, GeoCoordinate>()
        val entries = ArrayList<Pair<Long, Short>>()

        // Populate rideable TVHX grid across moscow-center bbox
        var nextRaw = 0x8a11aa688020000L
        for (latStep in 1..9) {
            for (lonStep in 1..9) {
                val lat = moscowCenterCompactBBox.minLat +
                    (moscowCenterCompactBBox.maxLat - moscowCenterCompactBBox.minLat) * (latStep / 10.0)
                val lon = moscowCenterCompactBBox.minLon +
                    (moscowCenterCompactBBox.maxLon - moscowCenterCompactBBox.minLon) * (lonStep / 10.0)
                val hexId = HexId(nextRaw++)
                coordsById[hexId] = GeoCoordinate(lat, lon)
                entries.add(hexId.raw to 145.toShort())
            }
        }
        val snapshot = buildSortedSnapshot(entries)

        val candidate = SmartFogLoopGenerator.planCandidate(
            riderOrigin = moscowCenter,
            activePackBBox = moscowCenterCompactBBox,
            preset = LoopDistancePreset.LONG_50_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = snapshot,
            unlockedHexIds = emptySet(),
            hexCenterResolver = { coordsById[it] },
        )

        assertNotNull(candidate)
        assertEquals(moscowCenter, candidate.waypoints.first())
        assertEquals(moscowCenter, candidate.waypoints.last(), "Loop must return to origin")
        // 4 clover anchors + origin start + origin end = 6 waypoints
        assertEquals(6, candidate.waypoints.size, "Compact pack 50 km loop must promote to 4-anchor clover")
        assertEquals(4, candidate.anchorHexIds.size, "All 4 clover anchors must snap to TVHX rideable hexes")
        for (wp in candidate.waypoints) {
            assertTrue(moscowCenterCompactBBox.contains(wp), "Waypoint must remain inside compact moscow-center bbox")
        }
        for (hexId in candidate.anchorHexIds) {
            assertTrue(snapshot.containsCell(hexId.raw), "Snapped anchor hex must belong to TVHX snapshot")
        }

        // Deterministic variantIndex shuffling cycles through distinct sectors
        val variant0 = SmartFogLoopGenerator.planCandidate(
            riderOrigin = moscowCenter,
            activePackBBox = moscowCenterCompactBBox,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = snapshot,
            unlockedHexIds = emptySet(),
            hexCenterResolver = { coordsById[it] },
            variantIndex = 0,
        )
        val variant1 = SmartFogLoopGenerator.planCandidate(
            riderOrigin = moscowCenter,
            activePackBBox = moscowCenterCompactBBox,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = snapshot,
            unlockedHexIds = emptySet(),
            hexCenterResolver = { coordsById[it] },
            variantIndex = 1,
        )
        assertNotNull(variant0)
        assertNotNull(variant1)
        assertNotEquals(variant0.sectorIndex, variant1.sectorIndex)
    }

    @Test
    fun snappingPrefersUnexploredWithin900mAndFallsBackToAnyRideableWithin1200m() {
        val coordsById = HashMap<HexId, GeoCoordinate>()
        val entries = ArrayList<Pair<Long, Short>>()

        // Use FAST_RECON 15 km (2 anchors at +/-24° from sector center 0°, radius ~ 4,126 m)
        val idealRadius = 15_000.0 / (1.28 * 2.84)
        val anchor1Ideal = offsetFrom(moscowCenter, 336.0, idealRadius)
        val anchor2Ideal = offsetFrom(moscowCenter, 24.0, idealRadius)

        // Anchor 1: an unlocked cell at 100 m, and an UNEXPLORED cell at 750 m (<= 900 m) -> must pick unexplored!
        val anchor1Unlocked = HexId(0x8a11aa688030001L)
        val anchor1Unexplored = HexId(0x8a11aa688030002L)
        coordsById[anchor1Unlocked] = offsetFrom(anchor1Ideal, 0.0, 100.0)
        coordsById[anchor1Unexplored] = offsetFrom(anchor1Ideal, 90.0, 750.0)
        entries.add(anchor1Unlocked.raw to 150.toShort())
        entries.add(anchor1Unexplored.raw to 150.toShort())

        // Anchor 2: NO unexplored cell within 900 m, but an unlocked rideable cell at 1,050 m (<= 1,200 m) -> fallback!
        val anchor2FallbackUnlocked = HexId(0x8a11aa688030003L)
        coordsById[anchor2FallbackUnlocked] = offsetFrom(anchor2Ideal, 180.0, 1_050.0)
        entries.add(anchor2FallbackUnlocked.raw to 150.toShort())

        val snapshot = buildSortedSnapshot(entries)
        val candidate = SmartFogLoopGenerator.planCandidate(
            riderOrigin = moscowCenter,
            activePackBBox = moscowLargeBBox,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.FAST_RECON,
            rideableSnapshot = snapshot,
            unlockedHexIds = setOf(anchor1Unlocked, anchor2FallbackUnlocked),
            hexCenterResolver = { coordsById[it] },
            variantIndex = 0,
        )

        assertNotNull(candidate)
        assertTrue(anchor1Unexplored in candidate.anchorHexIds, "Must prefer unexplored cell within 900 m over closer unlocked cell")
        assertTrue(anchor2FallbackUnlocked in candidate.anchorHexIds, "Must fall back to any rideable TVHX cell within 1,200 m")
    }

    @Test
    fun twoPassValhallaCalibrationRefinesDistanceAndRetriesFallbackSectorOnFailure() = runTest {
        val rng = Random(42)

        // Fake routing engine: multiplies Euclidean waypoint perimeter by 2.0 on Pass 1 (simulating circuitous streets -> ~22 km vs 15 km target)
        // so Pass 1 has > 18% error, triggering Pass 2 with scaled-down radius -> lands right near 15 km!
        var callCount = 0
        val calibratingRouter = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

            override suspend fun computeRouteForProfile(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
            ): Route {
                callCount++
                var euclid = 0.0
                for (i in 1 until waypoints.size) {
                    euclid += SmartFogLoopGenerator.haversineMeters(waypoints[i - 1], waypoints[i])
                }
                // Synthesize polyline whose road length is ~1.85x Euclidean perimeter
                val simulatedDist = euclid * 1.85
                val stepCount = 30
                val points = (0..stepCount).map { idx ->
                    val frac = idx.toDouble() / stepCount.toDouble()
                    offsetFrom(moscowCenter, 45.0, simulatedDist * frac)
                }
                return Route(
                    id = UuidV7.generate(1_765_000_000_000L + callCount, rng),
                    name = "Loop Pass $callCount",
                    encodedPolyline = encodePolyline6(points),
                    polylinePrecision = 6,
                    distanceMeters = simulatedDist,
                    createdAtMs = 1_765_000_000_000L,
                )
            }
        }

        val result = SmartFogLoopGenerator.generateLoop(
            riderOrigin = moscowCenter,
            activePackBBox = moscowLargeBBox,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
            regionName = "Москва",
            rideableSnapshot = RideableHexSnapshot.EMPTY,
            unlockedHexIds = emptySet(),
            routingEngine = calibratingRouter,
            hexCenterResolver = { null },
            cellResolver = { lat, lon ->
                val bucket = (abs(lat * 10_000).toLong() * 31 + abs(lon * 10_000).toLong())
                HexId(0x8a11aa688000001L + (bucket and 0xFFFFL))
            },
        )

        assertNotNull(result)
        assertEquals(2, callCount, "Should trigger exactly 2 Valhalla passes when Pass 1 exceeds 18% error")
        assertTrue(
            result.distanceErrorRatio < 0.10,
            "Pass 2 calibration should pull distance within 10% of 15 km, got error=${result.distanceErrorRatio}",
        )

        // Fallback sector retry when sector #1 routing fails
        var attempts = 0
        val sectorSeen = ArrayList<GeoCoordinate>()
        val fallbackRouter = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

            override suspend fun computeRouteForProfile(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
            ): Route? {
                attempts++
                sectorSeen.add(waypoints[1])
                if (attempts == 1) return null // Sector #1 failed (e.g., river/no edges)
                val points = listOf(moscowCenter, offsetFrom(moscowCenter, 30.0, 15_000.0))
                return Route(
                    id = UuidV7.generate(1_765_000_010_000L, rng),
                    name = "Fallback Sector Route",
                    encodedPolyline = encodePolyline6(points),
                    polylinePrecision = 6,
                    distanceMeters = 15_000.0,
                    createdAtMs = 1_765_000_010_000L,
                )
            }
        }

        val recovered = SmartFogLoopGenerator.generateLoop(
            riderOrigin = moscowCenter,
            activePackBBox = moscowLargeBBox,
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            bikeProfile = BikeValhallaProfile.CITY,
            regionName = "Москва",
            rideableSnapshot = RideableHexSnapshot.EMPTY,
            unlockedHexIds = emptySet(),
            routingEngine = fallbackRouter,
            hexCenterResolver = { null },
        )

        assertNotNull(recovered)
        assertEquals(2, attempts, "Should retry once on ranked sector #2 and stop when within 18%")
        assertNotEquals(sectorSeen[0], sectorSeen[1], "Retry must target a different sector")

        // When both primary and fallback sectors fail, returns null cleanly
        val alwaysFailingRouter = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null
        }
        assertNull(
            SmartFogLoopGenerator.generateLoop(
                riderOrigin = moscowCenter,
                activePackBBox = moscowLargeBBox,
                preset = LoopDistancePreset.SHORT_15_KM,
                strategy = FogLoopStrategy.FAST_RECON,
                bikeProfile = BikeValhallaProfile.ROAD,
                regionName = "Москва",
                rideableSnapshot = RideableHexSnapshot.EMPTY,
                unlockedHexIds = emptySet(),
                routingEngine = alwaysFailingRouter,
                hexCenterResolver = { null },
            ),
        )
    }

    @Test
    fun peripheralNorthernMoscowStartMedvedkovoBuildsFull15And30KmLoopsWithoutCollapsing() = runTest {
        // Full ru-mow-moscow bbox (~41 km N-S × ~38 km E-W); Medvedkovo (55.900, 37.600) lies in the
        // northern outer strip (~2.2 km from northern edge, which an uncapped 8% inset ~3.3 km used to exclude).
        val ruMowMoscowBBox = RegionBBox(
            minLat = 55.5500,
            maxLat = 55.9200,
            minLon = 37.3000,
            maxLon = 37.9000,
        )
        val medvedkovo = GeoCoordinate(55.9000, 37.6000)

        // Dense rideable TVHX grid covering the northern & central parts of Moscow inside ruMowMoscowBBox
        val coordsById = HashMap<HexId, GeoCoordinate>()
        val entries = ArrayList<Pair<Long, Short>>()
        var nextRaw = 0x8a11aa688050000L
        for (latIdx in 0..36) {
            val lat = 55.5600 + latIdx * 0.0098 // ~1.09 km spacing up to 55.9128
            for (lonIdx in 0..36) {
                val lon = 37.3100 + lonIdx * 0.0158 // ~0.99 km spacing up to 37.8788
                val id = HexId(nextRaw++)
                coordsById[id] = GeoCoordinate(lat, lon)
                entries.add(id.raw to 152.toShort())
            }
        }
        val snapshot = buildSortedSnapshot(entries)

        val rng = Random(99)
        val roadRouter = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

            override suspend fun computeRouteForProfile(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
            ): Route {
                var euclid = 0.0
                for (i in 1 until waypoints.size) {
                    euclid += SmartFogLoopGenerator.haversineMeters(waypoints[i - 1], waypoints[i])
                }
                val roadMeters = euclid * 1.35
                val pts = (0..30).map { step ->
                    offsetFrom(medvedkovo, 180.0, roadMeters * (step.toDouble() / 30.0))
                }
                return Route(
                    id = UuidV7.generate(1_765_000_050_000L + roadMeters.toLong(), rng),
                    name = "Medvedkovo Loop",
                    encodedPolyline = encodePolyline6(pts),
                    polylinePrecision = 6,
                    distanceMeters = roadMeters,
                    createdAtMs = 1_765_000_050_000L,
                )
            }
        }

        for (preset in listOf(LoopDistancePreset.SHORT_15_KM, LoopDistancePreset.MEDIUM_30_KM)) {
            val result = SmartFogLoopGenerator.generateLoop(
                riderOrigin = medvedkovo,
                activePackBBox = ruMowMoscowBBox,
                preset = preset,
                strategy = FogLoopStrategy.MAX_NEW_HEXES,
                bikeProfile = BikeValhallaProfile.CITY,
                regionName = "Москва",
                rideableSnapshot = snapshot,
                unlockedHexIds = emptySet(),
                routingEngine = roadRouter,
                hexCenterResolver = { coordsById[it] },
            )

            assertNotNull(result, "Loop generation for ${preset.chipLabelRu} from Medvedkovo must succeed")
            val candidate = result.candidate
            assertEquals(medvedkovo, candidate.waypoints.first())
            assertEquals(medvedkovo, candidate.waypoints.last())
            assertTrue(
                candidate.waypoints.size >= 5,
                "Expected >= 3 distinct anchors + start/end for ${preset.chipLabelRu}, got ${candidate.waypoints.size}",
            )
            assertTrue(
                candidate.anchorHexIds.size >= 3,
                "Anchors must snap to distinct rideable TVHX hexes, got ${candidate.anchorHexIds.size}",
            )
            for (wp in candidate.waypoints) {
                assertTrue(ruMowMoscowBBox.contains(wp), "All loop waypoints must stay inside ru-mow-moscow")
            }
            var euclidPerimeter = 0.0
            for (i in 1 until candidate.waypoints.size) {
                euclidPerimeter += SmartFogLoopGenerator.haversineMeters(candidate.waypoints[i - 1], candidate.waypoints[i])
            }
            assertTrue(
                euclidPerimeter >= preset.targetMeters * 0.55,
                "Loop for ${preset.chipLabelRu} must not collapse (< 2 km bug); got euclid=${euclidPerimeter} m",
            )
            assertTrue(
                result.distanceErrorRatio <= SmartFogLoopGenerator.CALIBRATION_ERROR_THRESHOLD,
                "Calibrated ${preset.chipLabelRu} loop should match target within 18%, got error=${result.distanceErrorRatio}",
            )
        }

        // Even when starting right on the northern edge (outside the 400 m safe inset) with an empty TVHX snapshot
        // and variantIndex = 0 (North, 0° directly into the northern boundary), anchors must deflect inward, never collapse to 0!
        val northernEdgeOrigin = GeoCoordinate(55.9195, 37.6000)
        val deflected = SmartFogLoopGenerator.planCandidate(
            riderOrigin = northernEdgeOrigin,
            activePackBBox = ruMowMoscowBBox,
            preset = LoopDistancePreset.MEDIUM_30_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
            rideableSnapshot = RideableHexSnapshot.EMPTY,
            unlockedHexIds = emptySet(),
            hexCenterResolver = { null },
            variantIndex = 0,
        )
        assertNotNull(deflected)
        assertEquals(northernEdgeOrigin, deflected.waypoints.first())
        assertEquals(northernEdgeOrigin, deflected.waypoints.last())
        assertTrue(deflected.waypoints.size >= 5, "Deflected boundary loop must keep >= 3 anchors")
        var deflectedPerimeter = 0.0
        for (i in 1 until deflected.waypoints.size) {
            deflectedPerimeter += SmartFogLoopGenerator.haversineMeters(deflected.waypoints[i - 1], deflected.waypoints[i])
        }
        assertTrue(
            deflectedPerimeter >= 18_000.0,
            "Boundary-deflected 30 km loop must not collapse; got euclid=${deflectedPerimeter} m",
        )
    }
}
