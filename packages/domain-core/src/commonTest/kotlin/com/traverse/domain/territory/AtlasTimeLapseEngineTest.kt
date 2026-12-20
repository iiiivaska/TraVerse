package com.traverse.domain.territory

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class AtlasTimeLapseEngineTest {
    private val rng = Random(123)
    private val riderId = UuidV7.generate(1_749_600_000_000L, rng)
    private val june12_2025UtcMs = 1_749_686_400_000L // 2025-06-12T00:00:00Z
    private val dayMs = 86_400_000L

    private fun rideSummary(
        startedAtMs: Long,
        durationMs: Long = 3_600_000L,
        distanceMeters: Double = 15_000.0,
        hexCount: Int = 10,
        provider: SourceProvider = SourceProvider.NATIVE_GPS,
    ): RideSummary = RideSummary(
        id = UuidV7.generate(startedAtMs, rng),
        riderId = riderId,
        startedAtMs = startedAtMs,
        endedAtMs = startedAtMs + durationMs,
        distanceMeters = distanceMeters,
        unlockedHexCount = hexCount,
        provenance = RideProvenance(sourceProvider = provider),
    )

    @Test
    fun formatsUtcDatesInRussianAndBuildsChronologicalPrefixSlicesAnd48PointGrowthCurve() {
        assertEquals("12 ИЮН 2025", AtlasTimeLapseEngine.formatUtcDateRu(june12_2025UtcMs))
        assertEquals("1 ЯНВ 1970", AtlasTimeLapseEngine.formatUtcDateRu(0L))
        assertEquals("29 ФЕВ 2024", AtlasTimeLapseEngine.formatUtcDateRu(1_709_164_800_000L))

        val r1 = rideSummary(june12_2025UtcMs, distanceMeters = 12_000.0)
        val r2 = rideSummary(june12_2025UtcMs + dayMs, distanceMeters = 20_000.0)
        val r3 = rideSummary(june12_2025UtcMs + 2 * dayMs, distanceMeters = 18_000.0)

        // Intentionally shuffled unlock order
        val hexes = listOf(
            Hex(HexId(0x8a11aa688000005L), r3.endedAtMs - 1_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(HexId(0x8a11aa688000001L), r1.endedAtMs - 5_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(HexId(0x8a11aa688000003L), r2.endedAtMs - 2_000L, Hex.PROVENANCE_FILE_IMPORT_FIT),
            Hex(HexId(0x8a11aa688000002L), r1.endedAtMs - 1_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(HexId(0x8a11aa688000004L), r2.endedAtMs - 1_000L, Hex.PROVENANCE_NATIVE_GPS),
        )

        val timeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = hexes,
            rideSummaries = listOf(r3, r1, r2),
            scope = TimeLapseScope.PERSONAL_ALL_SOURCES,
        )

        assertEquals(3, timeline.keyframes.size)
        assertEquals(5, timeline.totalHexCount)
        assertEquals(3, timeline.totalRideCount)
        assertEquals(50.0, timeline.totalDistanceKm, 1e-6)
        assertEquals(48, timeline.growthCurveNormalized.size)
        assertEquals(1.0, timeline.growthCurveNormalized.last(), 1e-6)
        assertTrue(timeline.growthCurveNormalized.all { it in 0.0..1.0 })

        // Verify exact O(1) prefix slices per keyframe
        assertEquals(2, timeline.hexesAtKeyframe(0).size)
        assertEquals(4, timeline.hexesAtKeyframe(1).size)
        assertEquals(5, timeline.hexesAtKeyframe(2).size)
        assertEquals(2, timeline.keyframes[0].deltaHexCount)
        assertEquals(2, timeline.keyframes[1].deltaHexCount)
        assertEquals(1, timeline.keyframes[2].deltaHexCount)
        assertEquals("12 ИЮН 2025", timeline.keyframes[0].dateLabelRu)

        // Reduce Motion contract
        assertEquals(0, timeline.initialKeyframeIndex(reduceMotion = false))
        assertEquals(2, timeline.initialKeyframeIndex(reduceMotion = true))
        assertTrue(timeline.shouldAutoPlayOnOpen(reduceMotion = false))
        assertFalse(timeline.shouldAutoPlayOnOpen(reduceMotion = true))
        assertEquals(15, timeline.playbackFps(reduceMotion = false))
        assertEquals(2, timeline.playbackFps(reduceMotion = true))
        assertEquals(500L, AtlasTimeLapseEngine.frameDelayMs(3, TimeLapsePlaybackSpeed.NORMAL_1X, reduceMotion = true))
    }

    @Test
    fun enforcesApple513ShareSafeIsolationAndPrivacyZoneClipping() {
        val rNative = rideSummary(june12_2025UtcMs, distanceMeters = 10_000.0, provider = SourceProvider.NATIVE_GPS)
        val rHealthKit = rideSummary(june12_2025UtcMs + dayMs, distanceMeters = 40_000.0, provider = SourceProvider.APPLE_HEALTHKIT)

        val homeCenter = GeoCoordinate(55.7558, 37.6173)
        val homeZone = PrivacyZone(
            id = UuidV7.generate(june12_2025UtcMs, rng),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = homeCenter.latDeg,
            centerLonDeg = homeCenter.lonDeg,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0005,
            jitterLonDeg = 0.0005,
            createdAtMs = june12_2025UtcMs,
            active = true,
        )

        val hexInsideHome = Hex(HexId(0x8a11aa688001001L), rNative.endedAtMs, Hex.PROVENANCE_NATIVE_GPS)
        val hexOutsideNative = Hex(HexId(0x8a11aa688001002L), rNative.endedAtMs, Hex.PROVENANCE_NATIVE_GPS)
        val hexGraduated = Hex(
            HexId(0x8a11aa688001003L),
            rNative.endedAtMs,
            Hex.PROVENANCE_NATIVE_GPS or Hex.PROVENANCE_APPLE_HEALTHKIT,
        )
        val hexHealthKitOnly = Hex(HexId(0x8a11aa688001004L), rHealthKit.endedAtMs, Hex.PROVENANCE_APPLE_HEALTHKIT)

        val farOutside = GeoCoordinate(
            homeCenter.latDeg + (2_500.0 / 111_320.0),
            homeCenter.lonDeg + (2_500.0 / (111_320.0 * cos(homeCenter.latDeg * PI / 180.0))),
        )
        val centers = mapOf(
            hexInsideHome.id to homeCenter,
            hexOutsideNative.id to farOutside,
            hexGraduated.id to farOutside,
            hexHealthKitOnly.id to farOutside,
        )

        // Personal scope includes HealthKit hexes & rides when not masking
        val personal = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = listOf(hexInsideHome, hexOutsideNative, hexGraduated, hexHealthKitOnly),
            rideSummaries = listOf(rNative, rHealthKit),
            scope = TimeLapseScope.PERSONAL_ALL_SOURCES,
        )
        assertEquals(4, personal.totalHexCount)
        assertEquals(2, personal.totalRideCount)
        assertEquals(50.0, personal.totalDistanceKm, 1e-6)

        // External share forces SHARE_SAFE_NON_HEALTHKIT + PrivacyZone masking even if caller passes PERSONAL_ALL_SOURCES!
        val shareSafe = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = listOf(hexInsideHome, hexOutsideNative, hexGraduated, hexHealthKitOnly),
            rideSummaries = listOf(rNative, rHealthKit),
            scope = TimeLapseScope.PERSONAL_ALL_SOURCES,
            activePrivacyZones = listOf(homeZone),
            maskPrivacyZones = false,
            hexCenterResolver = { centers[it] },
            privacyTrimSeed = 99L,
            forExternalShare = true,
        )

        assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, shareSafe.scope)
        assertTrue(shareSafe.privacyZonesMasked)
        assertEquals(1, shareSafe.excludedHealthKitHexCount)
        assertEquals(1, shareSafe.excludedHealthKitRideCount)
        assertEquals(1, shareSafe.maskedPrivacyZoneHexCount)
        assertEquals(2, shareSafe.totalHexCount)
        assertEquals(1, shareSafe.totalRideCount)
        assertEquals(10.0, shareSafe.totalDistanceKm, 1e-6)
        val survivingIds = shareSafe.sortedHexes.map { it.hexId }.toSet()
        assertFalse(hexHealthKitOnly.id in survivingIds, "HealthKit-only hex MUST be excluded")
        assertFalse(hexInsideHome.id in survivingIds, "Hex inside PrivacyZone MUST be clipped")
        assertTrue(hexOutsideNative.id in survivingIds)
        assertTrue(hexGraduated.id in survivingIds, "Graduated hex with native witness remains eligible")

        // Fail-closed privacy: masking with active PrivacyZone without hexCenterResolver must throw
        assertFailsWith<IllegalArgumentException> {
            AtlasTimeLapseEngine.buildTimeline(
                unlockedHexes = listOf(hexInsideHome),
                rideSummaries = listOf(rNative),
                activePrivacyZones = listOf(homeZone),
                maskPrivacyZones = true,
                hexCenterResolver = null,
            )
        }

        // Unconditionally fail-closed when center == null whenever privacyMasks is active (even when forExternalShare = false)
        val hexUnresolvable = Hex(HexId(0x8a11aa688001099L), rNative.endedAtMs, Hex.PROVENANCE_NATIVE_GPS)
        val personalMasked = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = listOf(hexInsideHome, hexOutsideNative, hexUnresolvable),
            rideSummaries = listOf(rNative),
            scope = TimeLapseScope.PERSONAL_ALL_SOURCES,
            activePrivacyZones = listOf(homeZone),
            maskPrivacyZones = true,
            hexCenterResolver = { centers[it] }, // returns null for hexUnresolvable
            forExternalShare = false,
        )
        assertEquals(2, personalMasked.maskedPrivacyZoneHexCount, "Both home hex and unresolvable-center hex must be masked")
        assertEquals(listOf(hexOutsideNative.id), personalMasked.sortedHexes.map { it.hexId })
    }

    @Test
    fun capsKeyframesAt180AndPrecomputes25000HexesWithZeroCopyPrefixSlice() {
        val hexCount = 25_000
        val rideCount = 240
        val baseTs = june12_2025UtcMs

        val rides = List(rideCount) { idx ->
            rideSummary(
                startedAtMs = baseTs + idx.toLong() * dayMs,
                distanceMeters = 18_500.0,
                hexCount = 100,
            )
        }
        val hexes = ArrayList<Hex>(hexCount)
        val shuffleRng = Random(7)
        for (i in 0 until hexCount) {
            val rideIdx = shuffleRng.nextInt(rideCount)
            val ts = rides[rideIdx].endedAtMs - shuffleRng.nextLong(1_000L, 1_800_000L)
            hexes.add(Hex(HexId(0x8a11aa688000001L + i.toLong()), ts, Hex.PROVENANCE_NATIVE_GPS))
        }

        // Short JIT warmup before measuring latency on shared CI runners
        val warmup = AtlasTimeLapseEngine.buildTimeline(hexes, rides)
        assertEquals(hexCount, warmup.totalHexCount)
        assertEquals(warmup.keyframes.first().endExclusiveCellIndex, warmup.hexesAtKeyframe(0).size)

        val clock = TimeSource.Monotonic
        val precomputeStart = clock.markNow()
        val timeline = AtlasTimeLapseEngine.buildTimeline(hexes, rides)
        val precomputeElapsedMs = precomputeStart.elapsedNow().inWholeMilliseconds

        assertTrue(
            timeline.keyframes.size <= AtlasTimeLapseEngine.MAX_KEYFRAMES,
            "Keyframes (${timeline.keyframes.size}) must be capped at ${AtlasTimeLapseEngine.MAX_KEYFRAMES}",
        )
        assertEquals(hexCount, timeline.totalHexCount)
        assertEquals(hexCount, timeline.keyframes.last().cumulativeHexCount)
        assertEquals(48, timeline.growthCurveNormalized.size)
        for (i in 1 until timeline.sortedHexes.size) {
            assertTrue(
                timeline.sortedHexes[i - 1] <= timeline.sortedHexes[i],
                "sortedHexes must be strictly sorted chronologically without re-sorting on slice",
            )
        }
        assertTrue(
            precomputeElapsedMs <= 500L,
            "25,000-hex precompute took ${precomputeElapsedMs} ms (CI budget <= 500 ms)",
        )

        val sliceStart = clock.markNow()
        var checksum = 0
        for (k in timeline.keyframes.indices) {
            val slice = timeline.hexesAtKeyframe(k)
            val expectedCount = timeline.keyframes[k].endExclusiveCellIndex
            assertEquals(expectedCount, slice.size)
            if (expectedCount > 0) {
                assertTrue(
                    slice.first() === timeline.sortedHexes.first() &&
                        slice.last() === timeline.sortedHexes[expectedCount - 1],
                    "hexesAtKeyframe($k) must return an O(1) prefix view over sortedHexes without copying",
                )
            }
            checksum += slice.size
        }
        val sliceElapsedMs = sliceStart.elapsedNow().inWholeMilliseconds
        assertTrue(checksum > 0)
        assertTrue(
            sliceElapsedMs <= 20L,
            "All ${timeline.keyframes.size} O(1) prefix slices took ${sliceElapsedMs} ms (CI budget <= 20 ms)",
        )
    }
}
