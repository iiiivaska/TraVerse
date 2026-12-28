package com.traverse.domain.model

import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.fog.FogViewportBounds
import com.traverse.domain.garage.MaintenanceAlertBatch
import com.traverse.domain.garage.MaintenanceAlertCandidate
import com.traverse.domain.garage.MaintenanceAlertEvaluator
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.garage.MaintenanceRemainingCalculator
import com.traverse.domain.garage.MaintenanceServiceUndoSnapshot
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.ElevationProfileScrubber
import com.traverse.domain.navigation.ElevationScrubSample
import com.traverse.domain.navigation.HeadingSource
import com.traverse.domain.navigation.LiveManeuverSymbol
import com.traverse.domain.navigation.LiveRidePhaseBadge
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OffRouteDecision
import com.traverse.domain.navigation.OfflineCoverageAssessment
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.navigation.PackCoverageCandidate
import com.traverse.domain.navigation.RideLiveTelemetrySnapshot
import com.traverse.domain.navigation.RouteManeuver as NavRouteManeuver
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.domain.packs.WorldRegionPackDescriptor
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
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.quest.SmartFogLoopCandidate
import com.traverse.domain.quest.SmartFogLoopResult
import com.traverse.domain.quest.WaypointEditOutcome
import com.traverse.domain.quest.WaypointUndoStack
import com.traverse.domain.routing.GpxGeometrySource
import com.traverse.domain.routing.GpxRouteImportResult
import com.traverse.domain.routing.ImportedGpxRouteDraft
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.GazetteerSearchResult
import com.traverse.domain.search.PackGazetteerSource
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryIslandStats
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.domain.territory.TimeLapseKeyframe
import com.traverse.domain.territory.TimedHexUnlock
import com.traverse.domain.timelapse.ProjectedPixel
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanResult
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanner
import com.traverse.domain.timelapse.WebMercatorFrameProjector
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
        val odinManeuver = RouteManeuver(
            type = OdinManeuverType.RIGHT,
            beginShapeIndex = 0,
            endShapeIndex = 3,
            roundaboutExitCount = 2,
            lengthMeters = 180.0,
            timeSeconds = 35.0,
            streetName = "SecretHomeStreet 42",
            verbalInstruction = "Turn right onto SecretHomeStreet 42",
            coordinate = coord,
        )
        val navManeuver = NavRouteManeuver(
            id = 1,
            type = RouteManeuverType.TURN_RIGHT,
            alongRouteMeters = 200.0,
            lat = coord.latDeg,
            lon = coord.lonDeg,
            turnAngleDeg = 90.0,
            odinType = OdinManeuverType.RIGHT,
            streetName = "SecretHomeStreet 42",
            verbalInstruction = "Turn right onto SecretHomeStreet 42",
        )
        val upcomingManeuver = UpcomingManeuver(
            id = 1,
            type = RouteManeuverType.TURN_RIGHT,
            odinType = OdinManeuverType.RIGHT,
            alongRouteMeters = 200.0,
            distanceMeters = 150.0,
            streetName = "SecretHomeStreet 42",
            roundaboutExitCount = 0,
            verbalInstruction = "Turn right onto SecretHomeStreet 42",
        )
        val routeProgress = RouteProgress(
            alongRouteMeters = 50.0,
            crossTrackMeters = 3.0,
            remainingRouteMeters = 950.0,
            totalRouteMeters = 1_000.0,
            nextManeuver = navManeuver,
            distanceToNextManeuverMeters = 150.0,
            nextUpcomingManeuver = upcomingManeuver,
            thenManeuver = upcomingManeuver,
        )
        val triggerReroute = OffRouteDecision.TriggerReroute(
            remainingWaypoints = listOf(coord),
            preferredOptimization = RouteOptimization.FASTEST,
        )
        val savedRoute = SavedRoute(
            id = id(),
            title = "SecretSavedRouteTitle",
            regionPackId = "de-berlin-brandenburg",
            encodedPolyline6 = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            waypoints = listOf(coord),
            distanceMeters = 12_345.0,
            elevationGainMeters = 140.0,
            estimatedMinutes = 40,
            source = SavedRouteSource.IMPORTED_GPX,
            createdAtMs = 1_000L,
        )
        val importedDraft = ImportedGpxRouteDraft(
            title = "SecretGpxDraftTitle",
            points = listOf(coord, coord),
            elevationsMeters = listOf(120.0, 130.0),
            encodedPolyline6 = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            waypoints = listOf(coord, coord),
            distanceMeters = 500.0,
            elevationGainMeters = 10.0,
            estimatedMinutes = 2,
            isLoop = false,
            sourceTag = GpxGeometrySource.ROUTE,
        )
        val importedSuccess = GpxRouteImportResult.Success(importedDraft)
        val gazetteerEntry = GazetteerEntry(
            kind = GazetteerKind.STREET,
            coordinate = coord,
            nameRu = "СекретнаяУлицаДома",
            nameAlt = "SecretHomeAlley",
            regionLabel = "SecretRegionLabel",
            packId = "ru-secret-pack",
        )
        val gazetteerResult = GazetteerSearchResult(
            entry = gazetteerEntry,
            score = 920.0,
            distanceFromCameraMeters = 45.0,
            isExplored = true,
        )
        val packGazetteerSource = PackGazetteerSource(
            packId = "ru-secret-pack",
            regionLabel = "SecretRegionLabel",
            bbox = RegionBBox(52.40, 52.65, 13.20, 13.55),
            entries = listOf(gazetteerEntry),
        )
        val installedRegionCtx = CameraRegionContext.InstalledRegion(
            packId = "ru-secret-pack",
            displayName = "SecretRegionLabel",
            unlockedHexCountInPack = 123,
            totalRideableHexCount = 45_678L,
            unlockedFraction = 0.0027,
        )
        val undownloadedRegionCtx = CameraRegionContext.UndownloadedCatalogRegion(
            packId = "ru-secret-offer",
            displayName = "SecretOfferRegion",
            sizeBytes = 156_000_000L,
            downloadProgressFraction = 0.5,
        )
        val worldPackDescriptor = WorldRegionPackDescriptor(
            packId = "ru-secret-pack",
            displayName = "SecretRegionLabel",
            bbox = RegionBBox(52.40, 52.65, 13.20, 13.55),
            sizeBytes = 92_000_000L,
            totalRideableHexCount = 80_000L,
            isDownloaded = true,
        )
        val scrubSample = ElevationScrubSample(
            fraction = 0.5,
            distanceKm = 2.5,
            elevationMeters = 155.0,
            gradePercent = 4.2,
            coordinate = coord,
        )
        val scrubber = ElevationProfileScrubber.build(listOf(coord, coord), listOf(100.0, 120.0))
        val maintenanceSchedule = MaintenanceSchedule(
            id = id(),
            bikeId = bike.id,
            componentName = "SecretChainWax",
            intervalMeters = 500_000.0,
            lastServicedAtMs = 1_000L,
            lastServicedOdometerMeters = 123_456.0,
        )
        val maintenanceRemaining = MaintenanceRemainingCalculator.evaluate(
            schedule = maintenanceSchedule,
            effectiveDistanceSinceServiceMeters = 620_000.0,
            nowEpochMs = 99_000L,
        )
        val maintenanceCandidate = MaintenanceAlertCandidate(
            schedule = maintenanceSchedule,
            preset = MaintenanceComponentPreset.CHAIN,
            lastAlertedCycleToken = null,
            effectiveDistanceSinceServiceMeters = 620_000.0,
        )
        val maintenanceBatch: MaintenanceAlertBatch = MaintenanceAlertEvaluator.evaluateBike(
            bikeId = bike.id,
            candidates = listOf(maintenanceCandidate),
            nowEpochMs = 99_000L,
            isActiveRideInProgress = false,
        )
        val maintenanceTrigger = maintenanceBatch.newlyOverdueSchedules.first()
        val maintenanceHistory = MaintenanceHistoryEntry(
            id = id(),
            bikeId = bike.id,
            scheduleId = maintenanceSchedule.id,
            componentName = "SecretChainWax",
            presetKind = MaintenanceComponentPreset.CHAIN,
            actionLabel = "Смазал",
            servicedAtMs = 99_000L,
            odometerMeters = 743_456.0,
            notes = "SecretMaintenanceShopNote-42",
        )
        val maintenanceUndo = MaintenanceServiceUndoSnapshot(
            historyEntryId = maintenanceHistory.id,
            scheduleId = maintenanceSchedule.id,
            previousLastServicedAtMs = 1_000L,
            previousLastServicedOdometerMeters = 123_456.0,
            previousLastAlertedCycleToken = "1000:1234560",
            createdAtMs = 99_000L,
        )
        val cameraFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat = 52.50,
            maxLat = 52.55,
            minLon = 13.35,
            maxLon = 13.42,
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
        )
        val projectedPixel: ProjectedPixel = cameraFrame.project(coord)
        val videoPlanResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = listOf(Hex(hexId, 5_000L, Hex.PROVENANCE_NATIVE_GPS)),
            rideSummaries = listOf(
                RideSummary(
                    id = id(),
                    riderId = ride.riderId,
                    startedAtMs = 4_000L,
                    endedAtMs = 5_000L,
                    distanceMeters = 12_345.0,
                    unlockedHexCount = 1,
                    provenance = RideProvenance(SourceProvider.NATIVE_GPS),
                ),
            ),
            activePrivacyZones = emptyList(),
            hexCenterResolver = { coord },
            privacyTrimSeed = 7L,
            cityNameRu = "SecretHomeCityName",
            periodLabelRu = "SecretPeriod2026",
        ) as TimeLapseVideoExportPlanResult.Ready
        val videoPlan = videoPlanResult.plan
        val videoFrameSpec = videoPlan.frames[24]
        val fogViewportBounds = FogViewportBounds(52.50, 52.55, 13.35, 13.42)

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
        assertEquals("RouteManeuver(<redacted>)", odinManeuver.toString())
        assertEquals("RouteManeuver(<redacted>)", navManeuver.toString())
        assertEquals("UpcomingManeuver(<redacted>)", upcomingManeuver.toString())
        assertEquals("RouteProgress(<redacted>)", routeProgress.toString())
        assertEquals("OffRouteDecision.TriggerReroute(waypoints=1, optimization=FASTEST)", triggerReroute.toString())
        assertEquals("SavedRoute(<redacted>)", savedRoute.toString())
        assertEquals("ImportedGpxRouteDraft(<redacted>)", importedDraft.toString())
        assertEquals("GpxRouteImportResult.Success(<redacted>)", importedSuccess.toString())
        assertEquals("GazetteerEntry(<redacted>)", gazetteerEntry.toString())
        assertEquals("GazetteerSearchResult(<redacted>)", gazetteerResult.toString())
        assertEquals("PackGazetteerSource(<redacted>)", packGazetteerSource.toString())
        assertEquals("CameraRegionContext.InstalledRegion(<redacted>)", installedRegionCtx.toString())
        assertEquals("CameraRegionContext.UndownloadedCatalogRegion(<redacted>)", undownloadedRegionCtx.toString())
        assertEquals("WorldRegionPackDescriptor(<redacted>)", worldPackDescriptor.toString())
        assertEquals("ElevationScrubSample(<redacted>)", scrubSample.toString())
        assertEquals("ElevationProfileScrubber(samples=2)", scrubber.toString())
        assertEquals("MaintenanceRemainingStatus(<redacted>)", maintenanceRemaining.toString())
        assertEquals("MaintenanceAlertCandidate(<redacted>)", maintenanceCandidate.toString())
        assertEquals("MaintenanceAlertTrigger(<redacted>)", maintenanceTrigger.toString())
        assertEquals("MaintenanceAlertBatch(count=1)", maintenanceBatch.toString())
        assertEquals("MaintenanceHistoryEntry(<redacted>)", maintenanceHistory.toString())
        assertEquals("MaintenanceServiceUndoSnapshot(<redacted>)", maintenanceUndo.toString())
        assertEquals("WebMercatorCameraFrame(<redacted>)", cameraFrame.toString())
        assertEquals("ProjectedPixel(<redacted>)", projectedPixel.toString())
        assertEquals("TimeLapseVideoFrameSpec(<redacted>)", videoFrameSpec.toString())
        assertEquals("TimeLapseVideoExportPlan(<redacted>)", videoPlan.toString())
        assertEquals("TimeLapseVideoExportPlanResult.Ready(<redacted>)", videoPlanResult.toString())
        assertEquals("FogViewportBounds(<redacted>)", fogViewportBounds.toString())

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
            odinManeuver, navManeuver, upcomingManeuver, routeProgress, triggerReroute,
            savedRoute, importedDraft, importedSuccess, gazetteerEntry, gazetteerResult,
            packGazetteerSource, installedRegionCtx, undownloadedRegionCtx, worldPackDescriptor,
            scrubSample, scrubber,
            maintenanceRemaining, maintenanceCandidate, maintenanceTrigger, maintenanceBatch,
            maintenanceHistory, maintenanceUndo,
            cameraFrame, projectedPixel, videoFrameSpec, videoPlan, videoPlanResult,
            fogViewportBounds,
        ).joinToString(" | ")

        val forbiddenTokens = listOf(
            "52.516", "13.377", "8a1f1d48a4b7fff", "622042599581679615",
            "HomeSweetHome", "de-berlin-brandenburg", "Berlin & Brandenburg",
            "HKWorkout", "WatchUltra2", "Secret Home Commute", "_p~iF",
            "MyCustomCarbonBike", "/Users/alice", "fit-secret-123",
            rideId.value, ride.riderId.value, "12345", "1000", "5000",
            "18.4 КМ", "26.5 КМ/Ч", "135.5", "Восточная петля", "12 ИЮН 2025",
            "SecretHomePin", "SecretHomeStreet", "SecretSavedRouteTitle",
            "SecretGpxDraftTitle", "СекретнаяУлицаДома", "SecretHomeAlley",
            "SecretChainWax", "SecretMaintenanceShopNote-42", "743456", "123456",
            "SecretHomeCityName", "SecretPeriod2026", "52.50", "13.35",
            "SecretRegionLabel", "SecretOfferRegion", "ru-secret-pack", "ru-secret-offer",
        )
        for (token in forbiddenTokens) {
            assertFalse(combined.contains(token), "Redacted toString() leaked '$token' in: $combined")
        }
    }
}
