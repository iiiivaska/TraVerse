package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.domain.privacy.UnifiedExportSnapshotOrchestrator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NativeCircleClipperAdapterTest {
    @Test
    fun clipsTrackMidpointPassAndFiltersHexesInsideCirclePlusTrim() {
        val bridge = FakeNativeRecordingBridge()
        val hexInside = HexId(0x8a1f1d48a25ffffL)
        val hexOutside = HexId(0x8a1f1d48a26ffffL)
        val centers = mapOf(
            hexInside to GeoCoordinate(52.5145, 13.3501),
            hexOutside to GeoCoordinate(52.5300, 13.3800),
        )
        val clipper = NativeCircleClipperAdapter(
            bridge = bridge,
            hexCenterResolver = { centers[it] },
        )

        val rideId = UuidV7.generate(1_730_000_000_000L)
        val track = Track(
            id = UuidV7.generate(1_730_000_000_001L),
            rideId = rideId,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(52.5000, 13.3501, 1_000L),
                        TrackPoint(52.5145, 13.3501, 2_000L),
                        TrackPoint(52.5300, 13.3501, 3_000L),
                    ),
                ),
            ),
        )
        val zone = PrivacyZonePolicy.createZone(
            id = UuidV7.generate(1_730_000_000_002L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            createdAtMs = 1_000L,
            random = Random(42),
        )
        val ride = Ride(
            id = rideId,
            riderId = UuidV7.generate(1_730_000_000_003L),
            startedAtMs = 1_000L,
            endedAtMs = 3_000L,
            distanceMeters = 3300.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = setOf(hexInside, hexOutside),
            track = track,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )

        val snapshot = UnifiedExportSnapshotOrchestrator(clipper).buildSnapshot(
            ride = ride,
            track = track,
            privacyZones = listOf(zone),
            seed = 777L,
            forSocialShare = true,
        )

        assertTrue(snapshot.appliedTrimMeters in 50.0..150.0)
        assertEquals(2, snapshot.maskedTrackSegments.size)
        assertFalse(hexInside in snapshot.maskedHexIds)
        assertTrue(hexOutside in snapshot.maskedHexIds)
    }

    @Test
    fun rejectsNonFiniteOrInvertedTrimBoundsBeforeCallingNative() {
        val bridge = FakeNativeRecordingBridge()
        val clipper = NativeCircleClipperAdapter(bridge = bridge)
        val rideId = UuidV7.generate(1_730_000_000_000L)
        val track = Track(
            id = UuidV7.generate(1_730_000_000_001L),
            rideId = rideId,
            segments = listOf(TrackSegment(0, listOf(TrackPoint(52.5145, 13.3501, 1_000L)))),
        )
        val circle = ClipCircle(52.5145, 13.3501, 500.0)

        assertFailsWith<IllegalArgumentException> {
            clipper.clipTrackAndHexes(track, emptySet(), listOf(circle), Double.NaN, 150.0, 1L)
        }
        assertFailsWith<IllegalArgumentException> {
            clipper.clipTrackAndHexes(track, emptySet(), listOf(circle), 200.0, 100.0, 1L)
        }
        assertFailsWith<IllegalArgumentException> {
            clipper.clipTrackAndHexes(track, emptySet(), listOf(circle), -10.0, 150.0, 1L)
        }
    }

    @Test
    fun dropsAllHexesWhenEntireTrackFallsInsidePrivacyZone() {
        val bridge = FakeNativeRecordingBridge()
        val clipper = NativeCircleClipperAdapter(bridge = bridge)
        val rideId = UuidV7.generate(1_730_000_000_000L)
        val track = Track(
            id = UuidV7.generate(1_730_000_000_001L),
            rideId = rideId,
            segments = listOf(TrackSegment(0, listOf(TrackPoint(52.5145, 13.3501, 1_000L)))),
        )
        val result = clipper.clipTrackAndHexes(
            track = track,
            rideHexIds = setOf(HexId(0x8a1f1d48a25ffffL)),
            circles = listOf(ClipCircle(52.5145, 13.3501, 500.0)),
            extraTrimMinMeters = 50.0,
            extraTrimMaxMeters = 150.0,
            seed = 1L,
        )

        assertTrue(result.segments.isEmpty())
        assertTrue(result.survivingHexIds.isEmpty())
    }

    @Test
    fun failsClosedOnHexesWhenResolverIsMissingAndTrackSurvives() {
        val bridge = FakeNativeRecordingBridge()
        val clipper = NativeCircleClipperAdapter(bridge = bridge, hexCenterResolver = null)
        val rideId = UuidV7.generate(1_730_000_000_000L)
        val track = Track(
            id = UuidV7.generate(1_730_000_000_001L),
            rideId = rideId,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(52.5000, 13.3501, 1_000L),
                        TrackPoint(52.5145, 13.3501, 2_000L),
                        TrackPoint(52.5300, 13.3501, 3_000L),
                    ),
                ),
            ),
        )
        val result = clipper.clipTrackAndHexes(
            track = track,
            rideHexIds = setOf(HexId(0x8a1f1d48a25ffffL), HexId(0x8a1f1d48a26ffffL)),
            circles = listOf(ClipCircle(52.5145, 13.3501, 500.0)),
            extraTrimMinMeters = 50.0,
            extraTrimMaxMeters = 150.0,
            seed = 7L,
        )

        assertEquals(2, result.segments.size)
        assertTrue(result.survivingHexIds.isEmpty(), "Must fail closed when Privacy Zones are active without hexCenterResolver")
    }
}
