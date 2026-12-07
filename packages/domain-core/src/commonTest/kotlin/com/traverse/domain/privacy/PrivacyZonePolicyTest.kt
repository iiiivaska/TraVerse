package com.traverse.domain.privacy

import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PrivacyZonePolicyTest {
    private val rng = Random(2026)

    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun createHomeZoneEnforces500mMinimumAndPersistsDeterministicJitter() {
        assertFailsWith<IllegalArgumentException> {
            PrivacyZonePolicy.createZone(
                id = id(),
                name = "Home",
                kind = PrivacyZoneKind.HOME,
                centerLatDeg = 52.5145,
                centerLonDeg = 13.3501,
                radiusMeters = 300.0,
                createdAtMs = 1_000L,
                random = Random(99),
            )
        }

        val zone = PrivacyZonePolicy.createZone(
            id = id(),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            createdAtMs = 1_000L,
            random = Random(99),
        )
        assertNotEquals(0.0, zone.jitterLatDeg)
        assertNotEquals(0.0, zone.jitterLonDeg)
        // Jittered center stays strictly within the 500m radius so home itself remains covered.
        val dLatM = zone.jitterLatDeg * 111_320.0
        val dLonM = zone.jitterLonDeg * 111_320.0 * cos(zone.centerLatDeg * PI / 180.0)
        val jitterDistM = hypot(dLatM, dLonM)
        assertTrue(jitterDistM in 70.0..180.0, "Expected jitter in 15..35% of 500m, got $jitterDistM m")
        assertFalse(PrivacyZonePolicy.shouldDisableOnSubscriptionDowngrade())
    }

    @Test
    fun unifiedExportSnapshotAppliesSingleSeedAcrossTrackFogCorridorsAndHexesIncludingMidRidePassThrough() {
        val homeZone = PrivacyZone(
            id = id(),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0005,
            jitterLonDeg = -0.0005,
            createdAtMs = 1_000L,
            active = true,
        )

        val rideId = id()
        val outsideStart = TrackPoint(52.5000, 13.3501, 1_000L)
        val insideMid = TrackPoint(52.5150, 13.3496, 2_000L)
        val outsideEnd = TrackPoint(52.5300, 13.3501, 3_000L)
        val track = Track(
            id = id(),
            rideId = rideId,
            segments = listOf(TrackSegment(index = 0, points = listOf(outsideStart, insideMid, outsideEnd))),
        )
        val hexStart = HexId(0x8a1f1d4a894ffffL)
        val hexInside = HexId(0x8a1f1d4a895ffffL)
        val hexEnd = HexId(0x8a1f1d4a896ffffL)
        val ride = Ride(
            id = rideId,
            riderId = id(),
            startedAtMs = 1_000L,
            endedAtMs = 3_000L,
            distanceMeters = 3_500.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(hexStart, hexInside, hexEnd),
            track = track,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )

        var invocationCount = 0
        var capturedSeed: Long? = null
        var capturedCircles: List<ClipCircle> = emptyList()
        val fakeClipper = object : CircleClipperPort {
            override fun clipTrackAndHexes(
                track: Track,
                rideHexIds: Set<HexId>,
                circles: List<ClipCircle>,
                extraTrimMinMeters: Double,
                extraTrimMaxMeters: Double,
                seed: Long,
            ): ClippedTrackResult {
                invocationCount += 1
                capturedSeed = seed
                capturedCircles = circles
                // Deterministic extra trim inside [50, 150] driven by seed
                val trim = extraTrimMinMeters + (Random(seed).nextDouble() * (extraTrimMaxMeters - extraTrimMinMeters))
                // Mid-ride pass-through splits into 2 separate TrackSegments excluding the interior point/hex.
                return ClippedTrackResult(
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(outsideStart)),
                        TrackSegment(index = 1, points = listOf(outsideEnd)),
                    ),
                    survivingHexIds = setOf(hexStart, hexEnd),
                    appliedTrimMeters = trim,
                )
            }
        }

        val orchestrator = UnifiedExportSnapshotOrchestrator(fakeClipper)
        val snapshot = orchestrator.buildSnapshot(
            ride = ride,
            track = track,
            privacyZones = listOf(homeZone),
            seed = 777L,
            forSocialShare = true,
        )

        // Single invocation invariant (ADR-005 §2.2)
        assertEquals(1, invocationCount)
        assertEquals(777L, capturedSeed)
        assertEquals(1, capturedCircles.size)
        assertEquals(homeZone.effectiveCenterLatDeg, capturedCircles.single().centerLatDeg, 1e-9)
        assertEquals(homeZone.effectiveCenterLonDeg, capturedCircles.single().centerLonDeg, 1e-9)

        // Unified consistency across GPX segments, Fog corridors, and Hex IDs
        assertEquals(2, snapshot.maskedTrackSegments.size)
        assertEquals(2, snapshot.maskedFogCorridors.size)
        assertEquals(snapshot.maskedTrackSegments[0].points, snapshot.maskedFogCorridors[0].points)
        assertEquals(snapshot.maskedTrackSegments[1].points, snapshot.maskedFogCorridors[1].points)
        assertEquals(setOf(hexStart, hexEnd), snapshot.maskedHexIds)
        assertFalse(hexInside in snapshot.maskedHexIds)
        assertTrue(snapshot.appliedTrimMeters in 50.0..150.0)
        assertEquals(listOf(homeZone.id), snapshot.appliedZoneIds)
    }

    @Test
    fun unifiedExportRejectsHealthKitRideForSocialShare() {
        val rideId = id()
        val track = Track(
            id = id(),
            rideId = rideId,
            segments = listOf(TrackSegment(0, listOf(TrackPoint(52.5145, 13.3501, 1_000L)))),
        )
        val hkRide = Ride(
            id = rideId,
            riderId = id(),
            startedAtMs = 1_000L,
            endedAtMs = 2_000L,
            distanceMeters = 500.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(HexId(0x8a1f1d4a894ffffL)),
            track = track,
            provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
        )
        val unusedClipper = object : CircleClipperPort {
            override fun clipTrackAndHexes(
                track: Track,
                rideHexIds: Set<HexId>,
                circles: List<ClipCircle>,
                extraTrimMinMeters: Double,
                extraTrimMaxMeters: Double,
                seed: Long,
            ): ClippedTrackResult = error("Must not be called for non-social-eligible HealthKit ride")
        }

        val orchestrator = UnifiedExportSnapshotOrchestrator(unusedClipper)
        assertFailsWith<IllegalArgumentException> {
            orchestrator.buildSnapshot(
                ride = hkRide,
                track = track,
                privacyZones = emptyList(),
                seed = 1L,
                forSocialShare = true,
            )
        }
    }
}
