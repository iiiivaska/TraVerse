package com.traverse.e2e

import com.traverse.adapters.nativebridge.FogFrameOutcome
import com.traverse.adapters.nativebridge.NativeCircleClipperAdapter
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogPrepAdapter
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.privacy.PrivacyZoneViewModel
import com.traverse.presentation.summary.PostRideSummaryEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class E2E3PrivacyZoneMidpointExportAndRedactorTest {

    @Test
    fun clipsMidpointCrossingTrackIdenticallyAcrossGpxFogAndH3WithZeroRedactorLeaks() = runTest {
        val bridge = JniTestBridge.instance
        val redactor = TraVerseRedactor()
        val clock = MutableClock(1_767_270_000_000L)
        val idGen = UuidV7Generator(clock, Random(303))
        val riderId = idGen.next()
        val rideId = idGen.next()
        val diagnostics = ArrayList<String>()

        val zoneCenterLat = 52.5150
        val zoneCenterLon = 13.3600
        val trackLon = 13.3600
        val rawPoints = (0..26).map { i ->
            val lat = 52.5020 + (i / 26.0) * (52.5280 - 52.5020)
            TrackPoint(
                latDeg = lat,
                lonDeg = trackLon,
                timestampMs = 1_767_270_000_000L + i * 5_000L,
                altitudeMeters = 35.0,
                horizontalAccuracyMeters = 4.0,
                speedMps = 6.0,
            )
        }
        val rawTrack = Track(
            id = idGen.next(),
            rideId = rideId,
            segments = listOf(TrackSegment(index = 0, points = rawPoints)),
        )

        val hexSouth1 = HexId(0x8a1f1d488007fffL)
        val hexSouth2 = HexId(0x8a1f1d48800ffffL)
        val hexCenterInside = HexId(0x8a1f1d488017fffL)
        val hexNorth1 = HexId(0x8a1f1d48801ffffL)
        val hexNorth2 = HexId(0x8a1f1d488027fffL)
        val hexCenters = mapOf(
            hexSouth1 to GeoCoordinate(52.5025, trackLon),
            hexSouth2 to GeoCoordinate(52.5050, trackLon),
            hexCenterInside to GeoCoordinate(zoneCenterLat, zoneCenterLon),
            hexNorth1 to GeoCoordinate(52.5250, trackLon),
            hexNorth2 to GeoCoordinate(52.5275, trackLon),
        )

        val tempRoot = Files.createTempDirectory("tv_e2e3_").toFile()
        try {
            JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${File(tempRoot, "main.sqlite").absolutePath}",
                hkUrl = "jdbc:sqlite:${File(tempRoot, "hk.sqlite").absolutePath}",
                cacheUrl = "jdbc:sqlite:${File(tempRoot, "unlocked_hexes.sqlite").absolutePath}",
            ).use { storageBundle ->
                val storage = storageBundle.repository
                val ride = Ride(
                    id = rideId,
                    riderId = riderId,
                    title = "Tiergarten Midpoint Crossing",
                    startedAtMs = rawPoints.first().timestampMs,
                    endedAtMs = rawPoints.last().timestampMs,
                    distanceMeters = GeoTestMath.trackDistanceMeters(rawTrack),
                    startH3Res8 = HexId(0x881f1d4881fffffL),
                    unlockedHexIds = hexCenters.keys,
                    track = rawTrack,
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                )
                storage.ingestRideWithDeduplication(ride)

                val clipperAdapter = NativeCircleClipperAdapter(
                    bridge = bridge.recording,
                    hexCenterResolver = { hexCenters[it] },
                )

                val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
                val personalFog = NativeFogPrepAdapter(bridge.fogPrep)
                val postcardFog = NativeFogPrepAdapter(bridge.fogPrep)
                try {
                    val privacyVm = PrivacyZoneViewModel(
                        storagePort = storage,
                        entitlementEngine = EntitlementEngine(clock),
                        clock = clock,
                        idGenerator = idGen,
                        redactor = redactor,
                        scope = scope,
                        random = Random(303),
                        diagnosticSink = { diagnostics += it },
                    )
                    val summaryVm = PostRideSummaryViewModel(
                        storagePort = storage,
                        circleClipper = clipperAdapter,
                        redactor = redactor,
                        scope = scope,
                    )

                    privacyVm.onIntent(
                        PrivacyZoneIntent.CreateZone(
                            name = "HomeTiergarten42",
                            kind = PrivacyZoneKind.HOME,
                            centerLatDeg = zoneCenterLat,
                            centerLonDeg = zoneCenterLon,
                            radiusMeters = 500.0,
                        ),
                    )
                    advanceUntilIdle()

                    assertNull(privacyVm.uiState.value.errorMessage)
                    val savedZone = privacyVm.uiState.value.zones.single()
                    assertEquals(500.0, savedZone.radiusMeters)

                    summaryVm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
                    advanceUntilIdle()
                    assertEquals(1, summaryVm.uiState.value.activePrivacyZoneCount)

                    summaryVm.onIntent(
                        PostRideSummaryIntent.PrepareExportPreview(seed = 424_242L, forSocialShare = true),
                    )
                    advanceUntilIdle()

                    val snapshot = summaryVm.uiState.value.exportPreview
                    assertNotNull(snapshot)
                    assertTrue(snapshot.appliedTrimMeters in 50.0..150.0)
                    assertEquals(2, snapshot.maskedTrackSegments.size)
                    assertEquals(2, snapshot.maskedFogCorridors.size)

                    val exportEffect = async { summaryVm.effects.first() }
                    summaryVm.onIntent(PostRideSummaryIntent.ConfirmExport)
                    advanceUntilIdle()
                    assertEquals(PostRideSummaryEffect.ExportReady(snapshot), exportEffect.await())

                    val gpxXml = GpxSnapshotSerializer.toGpxXml(snapshot)
                    val trksegCount = Regex("<trkseg>").findAll(gpxXml).count()
                    assertEquals(2, trksegCount)

                    val clearanceMeters = savedZone.radiusMeters + snapshot.appliedTrimMeters
                    for (seg in snapshot.maskedTrackSegments) {
                        assertTrue(seg.points.size >= 2)
                        for (pt in seg.points) {
                            val dist = GeoTestMath.haversineMeters(
                                pt.latDeg,
                                pt.lonDeg,
                                savedZone.effectiveCenterLatDeg,
                                savedZone.effectiveCenterLonDeg,
                            )
                            assertTrue(
                                dist >= clearanceMeters - 2.5,
                                "GPX point leaked inside Privacy Zone: dist=$dist < $clearanceMeters",
                            )
                        }
                    }

                    assertFalse(hexCenterInside in snapshot.maskedHexIds)
                    assertEquals(setOf(hexSouth1, hexSouth2, hexNorth1, hexNorth2), snapshot.maskedHexIds)

                    assertTrue(personalFog.open())
                    assertTrue(postcardFog.open())

                    val allFogCells = hexCenters.entries.map { (id, coord) ->
                        NativeFogCellInput(id.raw, 0x871f1d488ffffffL, coord.latDeg, coord.lonDeg, 76f)
                    }
                    val maskedFogCells = snapshot.maskedHexIds.map { id ->
                        val coord = hexCenters.getValue(id)
                        NativeFogCellInput(id.raw, 0x871f1d488ffffffL, coord.latDeg, coord.lonDeg, 76f)
                    }
                    val personalCorridor = rawPoints.mapIndexed { idx, pt ->
                        NativeFogCorridorPoint(pt.latDeg, pt.lonDeg, 50f, segmentBreak = idx == 0)
                    }
                    val maskedCorridor = snapshot.maskedFogCorridors.flatMap { corridor ->
                        corridor.points.mapIndexed { idx, pt ->
                            NativeFogCorridorPoint(pt.latDeg, pt.lonDeg, 50f, segmentBreak = idx == 0)
                        }
                    }

                    assertEquals(TvFogStatus.OK, personalFog.setExploredCells(allFogCells))
                    assertEquals(TvFogStatus.OK, personalFog.setCorridors(personalCorridor))
                    assertEquals(TvFogStatus.OK, postcardFog.setExploredCells(maskedFogCells))
                    assertEquals(TvFogStatus.OK, postcardFog.setCorridors(maskedCorridor))

                    val viewport = NativeFogViewport(52.500, 52.530, 13.340, 13.380, 14.0, 0f, 0.10f, 1L)
                    val personalOutcome = personalFog.withSyncFrame(viewport) { it }
                    val postcardOutcome = postcardFog.withSyncFrame(viewport) { it }

                    val personalGeom = assertIs<FogFrameOutcome.Ready<*>>(personalOutcome).value
                        as com.traverse.adapters.nativebridge.NativeFogGeometry
                    val postcardGeom = assertIs<FogFrameOutcome.Ready<*>>(postcardOutcome).value
                        as com.traverse.adapters.nativebridge.NativeFogGeometry

                    assertEquals(5, personalGeom.culledCellCount)
                    assertEquals(4, postcardGeom.culledCellCount)
                    assertTrue(postcardGeom.culledCapsuleCount >= 2)
                    assertTrue(postcardGeom.culledCapsuleCount < personalGeom.culledCapsuleCount)

                    for (i in 0 until postcardGeom.culledCapsuleCount) {
                        val base = i * 5
                        val lonA = GeoTestMath.mercatorXToLon(postcardGeom.anchorMercatorX + postcardGeom.capsuleVertices[base])
                        val latA = GeoTestMath.mercatorYToLat(postcardGeom.anchorMercatorY + postcardGeom.capsuleVertices[base + 1])
                        val lonB = GeoTestMath.mercatorXToLon(postcardGeom.anchorMercatorX + postcardGeom.capsuleVertices[base + 2])
                        val latB = GeoTestMath.mercatorYToLat(postcardGeom.anchorMercatorY + postcardGeom.capsuleVertices[base + 3])
                        val midLat = (latA + latB) * 0.5
                        val midLon = (lonA + lonB) * 0.5
                        for ((lat, lon) in listOf(latA to lonA, latB to lonB, midLat to midLon)) {
                            val dist = GeoTestMath.haversineMeters(
                                lat,
                                lon,
                                savedZone.effectiveCenterLatDeg,
                                savedZone.effectiveCenterLonDeg,
                            )
                            assertTrue(
                                dist >= clearanceMeters - 5.0,
                                "Fog postcard capsule leaked into Privacy Zone: dist=$dist < $clearanceMeters",
                            )
                        }
                    }

                    diagnostics += redactor.redactMessage(
                        "Exported ride=$rideId center=52.5150,13.3600 hex=8a1f1d488017fff " +
                            "zone=PrivacyZone(name=HomeTiergarten42) path=/Users/rider/Library/Application Support/TraVerseHealthKit/hk.sqlite " +
                            "HKWorkout heart_rate=154 bpm",
                    )
                    val scrubbedAttrs = redactor.redactAttributes(
                        mapOf(
                            "lat" to "52.5150",
                            "lon" to "13.3600",
                            "h3Cell" to "8a1f1d488017fff",
                            "privacy_zone_name" to "HomeTiergarten42",
                            "hk_workout_uuid" to "hk-991",
                            "heart_rate" to "154 bpm",
                            "ride_segments" to snapshot.maskedTrackSegments.size.toString(),
                        ),
                    )
                    val serializedAudit = diagnostics + scrubbedAttrs.values

                    for (entry in serializedAudit) {
                        assertFalse(entry.contains("52.5150"), "Raw latitude leaked: $entry")
                        assertFalse(entry.contains("13.3600"), "Raw longitude leaked: $entry")
                        assertFalse(entry.contains("8a1f1d488017fff"), "H3 hex leaked: $entry")
                        assertFalse(entry.contains("HomeTiergarten42"), "Privacy Zone name leaked: $entry")
                        assertFalse(entry.contains("HKWorkout", ignoreCase = true), "HealthKit token leaked: $entry")
                        assertFalse(entry.contains("hk.sqlite", ignoreCase = true), "hk.sqlite path leaked: $entry")
                        assertFalse(entry.contains("154 bpm", ignoreCase = true), "HealthKit heart rate PHI leaked: $entry")
                        assertFalse(entry.contains("hk-991"), "HealthKit workout UUID leaked: $entry")
                    }
                    assertEquals("2", scrubbedAttrs["ride_segments"])
                } finally {
                    personalFog.close()
                    postcardFog.close()
                    scope.cancel()
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
