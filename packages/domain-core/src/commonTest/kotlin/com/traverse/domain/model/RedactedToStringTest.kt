package com.traverse.domain.model

import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.HeadingSource
import com.traverse.domain.navigation.LiveManeuverSymbol
import com.traverse.domain.navigation.LiveRidePhaseBadge
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OfflineCoverageAssessment
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.navigation.PackCoverageCandidate
import com.traverse.domain.navigation.RideLiveTelemetrySnapshot
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.privacy.MaskedFogCorridor
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.quest.ExactWaypointRouteEvaluation
import com.traverse.domain.quest.FogCorridorViaDetour
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.HexTapOutcome
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.PlannedWaypoint
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RideableHexSnapshot
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.quest.SmartFogLoopCandidate
import com.traverse.domain.quest.SmartFogLoopResult
import com.traverse.domain.quest.WaypointEditOutcome
import com.traverse.domain.quest.WaypointUndoStack
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryIslandStats
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.domain.territory.TimeLapseKeyframe
import com.traverse.domain.territory.TimedHexUnlock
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
        val plannedWaypoint = PlannedWaypoint(id(), coord, label = "SecretHomePin")
        val waypointUpdated = WaypointEditOutcome.Updated(listOf(plannedWaypoint))
        val waypointUndo = WaypointUndoStack(listOf(listOf(plannedWaypoint)))
        val fogDetour = FogCorridorViaDetour(0, coord, hexId, clusterUnexploredCount = 4)
        val exactEvaluation = ExactWaypointRouteEvaluation(
            route = route,
            metrics = QuestRouteMetrics.empty(),
            predictedNewHexIds = setOf(hexId),
            preferences = RoutingPreferences.DEFAULT,
            usedFogDetourVia = true,
        )
        val routeCandidates = ComputedRouteCandidates(primary = route, alternates = listOf(route))
        val rideableSnapshot = RideableHexSnapshot(longArrayOf(hexId.raw), shortArrayOf(155.toShort()))
        val smartLoopCandidate = SmartFogLoopCandidate(
            waypoints = listOf(coord, coord),
            anchorHexIds = listOf(hexId),
            sectorIndex = 3,
            sectorTitleRu = "Восточная петля",
            preset = LoopDistancePreset.SHORT_15_KM,
            strategy = FogLoopStrategy.MAX_NEW_HEXES,
        )
        val smartLoopResult = SmartFogLoopResult(
            route = route,
            metrics = QuestRouteMetrics.empty(),
            candidate = smartLoopCandidate,
            distanceErrorRatio = 0.04,
        )
        val liveTelemetry = RideLiveTelemetrySnapshot(
            phase = LiveRidePhaseBadge.RECORDING,
            elapsedActiveMs = 1_234_000L,
            chronometerBaseEpochMs = 1_765_094_400_000L,
            elapsedStaticText = "20:34",
            distanceKmText = "18.4 КМ",
            speedKmhText = "26.5 КМ/Ч",
            newHexCount = 24,
            maneuverSymbol = LiveManeuverSymbol.TURN_RIGHT,
            maneuverDistanceText = "140 М",
            maneuverInstructionRu = "НАПРАВО",
            bikeProfileTagRu = "ГОРОД",
        )
        val cameraSnapshot = CameraTrackingSnapshot(
            mode = MapCameraTrackingMode.FOLLOW_HEADING_UP,
            resumeModeAfterAutoRecenter = MapCameraTrackingMode.FOLLOW_HEADING_UP,
            cameraBearingDeg = 135.5,
            cameraPitchDeg = 28.0,
            smoothedHeadingDeg = 135.5,
            headingSource = HeadingSource.GPS_COURSE,
            freePanStartedAtMs = 5_000L,
            autoRecenterRemainingSeconds = null,
            shouldShowCompassRose = true,
            animateCamera = true,
        )
        val packCoverageCandidate = PackCoverageCandidate(
            packId = "de-berlin-brandenburg",
            name = "Berlin & Brandenburg",
            bbox = RegionBBox(52.40, 52.65, 13.20, 13.55),
            isDownloaded = true,
        )
        val coverageAssessment = OfflineCoverageAssessment(
            status = OfflineCoverageStatus.ACTIVE_PACK_COVERED,
            activePackName = "Berlin & Brandenburg",
            badgeTextRu = "BERLIN & BRANDENBURG · ОФЛАЙН ✓",
        )
        val timedHexUnlock = TimedHexUnlock(hexId = hexId, unlockedAtMs = 5_000L)
        val timeLapseKeyframe = TimeLapseKeyframe(
            index = 0,
            epochMs = 5_000L,
            endExclusiveCellIndex = 1,
            cumulativeHexCount = 1,
            deltaHexCount = 1,
            cumulativeRideCount = 1,
            cumulativeDistanceMeters = 12_345.0,
            cumulativeDistanceKm = 12.345,
            dateLabelRu = "12 ИЮН 2025",
        )
        val timeLapseTimeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = listOf(hex),
            rideSummaries = listOf(rideSummary),
        )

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
        assertEquals("PlannedWaypoint(<redacted>)", plannedWaypoint.toString())
        assertEquals("WaypointEditOutcome.Updated(count=1)", waypointUpdated.toString())
        assertEquals("WaypointUndoStack(depth=1)", waypointUndo.toString())
        assertEquals("FogCorridorViaDetour(<redacted>)", fogDetour.toString())
        assertEquals("ExactWaypointRouteEvaluation(<redacted>)", exactEvaluation.toString())
        assertEquals("ComputedRouteCandidates(count=2)", routeCandidates.toString())
        assertEquals("RideableHexSnapshot(count=1)", rideableSnapshot.toString())
        assertEquals("SmartFogLoopCandidate(<redacted>)", smartLoopCandidate.toString())
        assertEquals("SmartFogLoopResult(<redacted>)", smartLoopResult.toString())
        assertEquals("RideLiveTelemetrySnapshot(<redacted>)", liveTelemetry.toString())
        assertEquals("CameraTrackingSnapshot(<redacted>)", cameraSnapshot.toString())
        assertEquals("PackCoverageCandidate(<redacted>)", packCoverageCandidate.toString())
        assertEquals("OfflineCoverageAssessment(<redacted>)", coverageAssessment.toString())
        assertEquals("TimedHexUnlock(<redacted>)", timedHexUnlock.toString())
        assertEquals("TimeLapseKeyframe(<redacted>)", timeLapseKeyframe.toString())
        assertEquals("AtlasTimeLapseTimeline(<redacted>)", timeLapseTimeline.toString())

        val combined = listOf(
            hexId, hex, coord, point, segment, track, provenance, ride, rideSummary, route,
            zone, pack, quest, bike, importRec, territory, quota,
            clipCircle, clipResult, corridor, snapshot,
            islandStats, packProgress, milestoneEval,
            selectedRouteHex, hexTapUpdated,
            plannedWaypoint, waypointUpdated, waypointUndo, fogDetour, exactEvaluation, routeCandidates,
            rideableSnapshot, smartLoopCandidate, smartLoopResult,
            liveTelemetry, cameraSnapshot, packCoverageCandidate, coverageAssessment,
            timedHexUnlock, timeLapseKeyframe, timeLapseTimeline,
        ).joinToString(" | ")

        val forbiddenTokens = listOf(
            "52.516", "13.377", "8a1f1d48a4b7fff", "622042599581679615",
            "HomeSweetHome", "de-berlin-brandenburg", "Berlin & Brandenburg",
            "HKWorkout", "WatchUltra2", "Secret Home Commute", "_p~iF",
            "MyCustomCarbonBike", "/Users/alice", "fit-secret-123",
            rideId.value, ride.riderId.value, "12345", "1000", "5000",
            "18.4 КМ", "26.5 КМ/Ч", "135.5", "Восточная петля", "12 ИЮН 2025",
            "SecretHomePin",
        )
        for (token in forbiddenTokens) {
            assertFalse(combined.contains(token), "Redacted toString() leaked '$token' in: $combined")
        }
    }
}
