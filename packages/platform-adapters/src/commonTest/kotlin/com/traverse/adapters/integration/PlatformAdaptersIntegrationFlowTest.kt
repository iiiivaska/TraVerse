package com.traverse.adapters.integration

import com.traverse.adapters.billing.RevenueCatClient
import com.traverse.adapters.billing.RevenueCatCustomerSnapshot
import com.traverse.adapters.billing.RevenueCatEntitlementAdapter
import com.traverse.adapters.location.LocationAuthorizationState
import com.traverse.adapters.location.LocationFixDecision
import com.traverse.adapters.location.LocationSessionAdapter
import com.traverse.adapters.location.RawLocationFix
import com.traverse.adapters.nativebridge.FakeNativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeCircleClipperAdapter
import com.traverse.adapters.nativebridge.NativeRecordingAdapter
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.domain.privacy.UnifiedExportSnapshotOrchestrator
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformAdaptersIntegrationFlowTest {
    @Test
    fun endToEndLocationRecordingClipPrivacyZoneAndZeroCoordLogs() = runTest {
        val clock = Clock { 1_730_000_000_000L }
        val uuidGen = UuidV7Generator(clock)
        val redactor = TraVerseRedactor()
        val diagnostics = ArrayList<String>()
        val bridge = FakeNativeRecordingBridge()
        val recording = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/Users/rider/Library/Application Support/TraVerseMain/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
            onDiagnostic = { diagnostics.add(it) },
        )
        val location = LocationSessionAdapter(
            recordingPort = recording,
            redactor = redactor,
            onDiagnostic = { diagnostics.add(it) },
        )

        val rideId = uuidGen.next()
        location.onAuthorizationChanged(LocationAuthorizationState.DENIED)
        assertFalse(location.startSession(rideId))

        location.onAuthorizationChanged(LocationAuthorizationState.AUTHORIZED_ALWAYS)
        assertTrue(location.startSession(rideId))

        assertIs<LocationFixDecision.Rejected>(
            location.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, horizontalAccuracyMeters = 120.0)),
        )
        assertIs<LocationFixDecision.Accepted>(
            location.onRawFix(RawLocationFix(52.5000, 13.3501, 2_000L, altitudeMeters = 34.0, horizontalAccuracyMeters = 5.0, speedMps = 6.0)),
        )
        assertIs<LocationFixDecision.Accepted>(
            location.onRawFix(RawLocationFix(52.5145, 13.3501, 3_000L, altitudeMeters = 35.0, horizontalAccuracyMeters = 4.0, speedMps = 6.2)),
        )
        assertIs<LocationFixDecision.Accepted>(
            location.onRawFix(RawLocationFix(52.5300, 13.3501, 4_000L, altitudeMeters = 36.0, horizontalAccuracyMeters = 5.0, speedMps = 6.4)),
        )

        val track = location.stopAndFinalize()
        assertNotNull(track)
        assertEquals(3, track.allPoints.size)

        val hexHome = HexId(0x8a1f1d48a25ffffL)
        val hexFar = HexId(0x8a1f1d48a26ffffL)
        val clipper = NativeCircleClipperAdapter(
            bridge = bridge,
            hexCenterResolver = { id ->
                when (id) {
                    hexHome -> GeoCoordinate(52.5145, 13.3501)
                    hexFar -> GeoCoordinate(52.5300, 13.3501)
                    else -> null
                }
            },
        )
        val homeZone = PrivacyZonePolicy.createZone(
            id = uuidGen.next(),
            name = "HomeAddress42",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            createdAtMs = 1_000L,
            random = Random(99),
        )
        val ride = Ride(
            id = rideId,
            riderId = uuidGen.next(),
            startedAtMs = 2_000L,
            endedAtMs = 4_000L,
            distanceMeters = 3_300.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = setOf(hexHome, hexFar),
            track = track,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )
        val snapshot = UnifiedExportSnapshotOrchestrator(clipper).buildSnapshot(
            ride = ride,
            track = track,
            privacyZones = listOf(homeZone),
            seed = 1234L,
            forSocialShare = true,
        )

        assertEquals(2, snapshot.maskedTrackSegments.size)
        assertFalse(hexHome in snapshot.maskedHexIds)
        assertTrue(hexFar in snapshot.maskedHexIds)

        diagnostics.add(
            redactor.redactMessage(
                "Exported ride=$rideId segments=${snapshot.maskedTrackSegments.size} zone=PrivacyZone(name=HomeAddress42) center=52.5145,13.3501",
            ),
        )
        for (line in diagnostics) {
            assertFalse(line.contains("52.5145"), "Coordinate leaked in log: $line")
            assertFalse(line.contains("13.3501"), "Coordinate leaked in log: $line")
            assertFalse(line.contains("HomeAddress42"), "Privacy zone name leaked in log: $line")
            assertFalse(line.contains("/Users/rider"), "User path leaked in log: $line")
        }
    }

    @Test
    fun offlineBillingErrorPreserves14DayGraceWithoutBlockingRide() = runTest {
        val redactor = TraVerseRedactor()
        val adapter = RevenueCatEntitlementAdapter(
            client = object : RevenueCatClient {
                override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
                    throw IllegalStateException("Offline: DNS failed")
                }
            },
            redactor = redactor,
        )
        val remote = adapter.fetchRemoteSnapshot()
        assertNull(remote)

        val verifiedAt = 1_730_000_000_000L
        val nowDay12 = verifiedAt + 12L * EntitlementEngine.DAY_MS
        val engine = EntitlementEngine(Clock { nowDay12 })
        val persisted = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = verifiedAt + 7L * EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = verifiedAt,
            activeAccountId = "anon_rider_99",
        )
        val evaluation = engine.reconcile(persisted = persisted, remote = remote, isRideActive = true)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, evaluation.accessState)
        assertTrue(evaluation.accessState.hasProAccess)
    }
}
