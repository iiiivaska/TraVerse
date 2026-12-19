package com.traverse.domain.model

import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import com.traverse.domain.privacy.MaskedFogCorridor
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.quest.HexTapOutcome
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryIslandStats
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RedactedToStringTest {
    private val rng = Random(77)
    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun allGeoHealthPrivacyAndPackModelsRedactToString() {
        val hexId = HexId.fromHexString("8a1f1d48a4b7fff")
        val hex = Hex(hexId, 1_000L, Hex.PROVENANCE_APPLE_HEALTHKIT)
        val coord = GeoCoordinate(52.516275, 13.377704)
        val point = TrackPoint(52.516275, 13.377704, 2_000L, 41.2, 4.5, 7.1)
        val segment = TrackSegment(0, listOf(point))
        val rideId = id()
        val track = Track(id(), rideId, segments = listOf(segment))
        val provenance = RideProvenance(
            sourceProvider = SourceProvider.APPLE_HEALTHKIT,
            deviceManufacturer = "Apple",
            deviceModel = "WatchUltra2",
            externalSourceId = "HKWorkout-secret-uuid-999",
            externalSourceBundleId = "com.apple.workout",
        )
        val ride = Ride(
            id = rideId,
            riderId = id(),
            title = "Secret Home Commute",
            startedAtMs = 1_000L,
            endedAtMs = 5_000L,
            distanceMeters = 12_345.0,
            startH3Res8 = HexId.fromHexString("881f1d48a3fffff"),
            unlockedHexIds = setOf(hexId),
            track = track,
            provenance = provenance,
        )
        val rideSummary = RideSummary.fromRide(ride)
        val route = Route(
            id = id(),
            name = "Home Loop",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            distanceMeters = 18_400.0,
            createdAtMs = 2_000L,
        )
        val zone = PrivacyZone(
            id = id(),
            name = "HomeSweetHome",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.516275,
            centerLonDeg = 13.377704,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0012,
            jitterLonDeg = -0.0014,
            createdAtMs = 1_000L,
        )
        val pack = RegionPack(
            packId = "de-berlin-brandenburg",
            name = "Berlin & Brandenburg",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123"),
            totalRideableHexCount = 42_000L,
            sizeBytes = 84_000_000L,
            isHomePack = true,
        )
        val quest = Quest(
            id = id(),
            regionPackId = "de-berlin-brandenburg",
            title = "Secret East Quest",
            targetHexIds = setOf(hexId),
            suggestedRoute = route,
            createdAtMs = 2_000L,
        )
        val bike = Bike(
            id = id(),
            name = "MyCustomCarbonBike",
            brand = "Canyon",
            model = "Grizl",
            createdAtMs = 1_000L,
        )
        val importRec = ActivityImport(
            id = id(),
            sourceProvider = SourceProvider.FILE_IMPORT_FIT,
            externalSourceId = "fit-secret-123",
            entryPath = "/Users/alice/rides/home.fit",
            status = ActivityImportStatus.IMPORTED,
            importedAtMs = 2_000L,
        )
        val territory = Territory(id(), setOf(hex), 25_000.0)
        val quota = QuotaState(homeRegionPackId = "de-berlin-brandenburg")
        val clipCircle = ClipCircle(52.516275, 13.377704, 500.0)
        val clipResult = ClippedTrackResult(listOf(segment), setOf(hexId), 80.0)
        val corridor = MaskedFogCorridor(0, listOf(point))
        val snapshot = UnifiedExportSnapshot(rideId, 1L, 80.0, listOf(segment), listOf(corridor), setOf(hexId), listOf(zone.id))
        val islandStats = TerritoryIslandStats(setOf(hexId), 1, 1, 0)
        val packProgress = RegionPackExplorationProgress("de-berlin-brandenburg", 42_000L, 100L, isActivePack = true)
        val milestoneEval = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = setOf(hex),
            neighborResolver = { emptyList() },
            regionPacks = listOf(packProgress),
        )
        val selectedRouteHex = SelectedRouteHex(hexId, coord, isUnexplored = true)
        val hexTapUpdated = HexTapOutcome.Updated(listOf(selectedRouteHex))

        assertEquals("HexId(<redacted>)", hexId.toString())
        assertEquals("8a1f1d48a4b7fff", hexId.toHexString())
        assertEquals("Hex(<redacted>)", hex.toString())
        assertEquals("GeoCoordinate(<redacted>)", coord.toString())
        assertEquals("TrackPoint(<redacted>)", point.toString())
        assertEquals("TrackSegment(<redacted>)", segment.toString())
        assertEquals("Track(<redacted>)", track.toString())
        assertEquals("RideProvenance(<redacted>)", provenance.toString())
        assertEquals("Ride(<redacted>)", ride.toString())
        assertEquals("RideSummary(<redacted>)", rideSummary.toString())
        assertEquals("Route(<redacted>)", route.toString())
        assertEquals("PrivacyZone(<redacted>)", zone.toString())
        assertEquals("RegionPack(<redacted>)", pack.toString())
        assertEquals("Quest(<redacted>)", quest.toString())
        assertEquals("Bike(<redacted>)", bike.toString())
        assertEquals("ActivityImport(<redacted>)", importRec.toString())
        assertEquals("Territory(<redacted>)", territory.toString())
        assertEquals("QuotaState(<redacted>)", quota.toString())
        assertEquals("ClipCircle(<redacted>)", clipCircle.toString())
        assertEquals("ClippedTrackResult(<redacted>)", clipResult.toString())
        assertEquals("MaskedFogCorridor(<redacted>)", corridor.toString())
        assertEquals("UnifiedExportSnapshot(<redacted>)", snapshot.toString())
        assertEquals("TerritoryIslandStats(<redacted>)", islandStats.toString())
        assertEquals("RegionPackExplorationProgress(<redacted>)", packProgress.toString())
        assertEquals("TerritoryMilestoneEvaluation(<redacted>)", milestoneEval.toString())
        assertEquals("SelectedRouteHex(<redacted>)", selectedRouteHex.toString())
        assertEquals("HexTapOutcome.Updated(<redacted>)", hexTapUpdated.toString())

        val combined = listOf(
            hexId, hex, coord, point, segment, track, provenance, ride, rideSummary, route,
            zone, pack, quest, bike, importRec, territory, quota,
            clipCircle, clipResult, corridor, snapshot,
            islandStats, packProgress, milestoneEval,
            selectedRouteHex, hexTapUpdated,
        ).joinToString(" | ")

        val forbiddenTokens = listOf(
            "52.516", "13.377", "8a1f1d48a4b7fff", "622042599581679615",
            "HomeSweetHome", "de-berlin-brandenburg", "Berlin & Brandenburg",
            "HKWorkout", "WatchUltra2", "Secret Home Commute", "_p~iF",
            "MyCustomCarbonBike", "/Users/alice", "fit-secret-123",
            rideId.value, ride.riderId.value, "12345", "1000", "5000",
        )
        for (token in forbiddenTokens) {
            assertFalse(combined.contains(token), "Redacted toString() leaked '$token' in: $combined")
        }
    }
}
