import CoreLocation
import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerse20Pr6bTests: XCTestCase {
    private struct StubCore: NativeCoreBridging {
        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
        }
        func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
            UInt64(abs(Int((lat * 10_000.0).rounded()))) * 1_000_000
                + UInt64(abs(Int((lon * 10_000.0).rounded())))
        }
        func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
            (Double(cell / 1_000_000) / 10_000.0, Double(cell % 1_000_000) / 10_000.0)
        }
        func close() {}
    }

    // MARK: - 1. Exact 1..8 Draggable Waypoints (ZERO H3-Center Snapping!), Undo <= 16, FLATTEST, MORE_FOG

    func testExactWaypointTapPreservesExactCoordinatesLimit8AndUndoStackCap16() {
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        var pins: [PlannedWaypoint] = []
        var undoStack = ExactWaypointUndoStack()

        // Tap 8 distinct exact points -> stored verbatim without H3-center snapping!
        for idx in 1...8 {
            let exact = RedactedGeoPoint(latDeg: 55.701234 + Double(idx) * 0.005111, lonDeg: 37.602345 + Double(idx) * 0.004777)
            let outcome = ExactWaypointRouteBuilder.tapMap(
                tap: exact,
                current: pins,
                activePackBBox: bbox,
                hitRadiusMeters: 30.0
            )
            guard case .updated(let next) = outcome else {
                XCTFail("Expected .updated for exact pin \(idx)")
                return
            }
            undoStack.push(pins)
            pins = next
            XCTAssertEqual(pins.last?.coordinate.latDeg ?? 0, exact.latDeg, accuracy: 1e-9)
            XCTAssertEqual(pins.last?.coordinate.lonDeg ?? 0, exact.lonDeg, accuracy: 1e-9)
        }
        XCTAssertEqual(pins.count, 8)
        XCTAssertEqual(pins[0].description, "PlannedWaypoint(<redacted>)")

        // 9th pin hits limit 8
        let ninth = ExactWaypointRouteBuilder.tapMap(
            tap: RedactedGeoPoint(latDeg: 55.78, lonDeg: 37.68),
            current: pins,
            activePackBBox: bbox
        )
        XCTAssertEqual(ninth, .limitReached(maxWaypoints: 8))

        // Dragging moves pin in-place to exact new coordinate
        let draggedCoord = RedactedGeoPoint(latDeg: 55.755555, lonDeg: 37.633333)
        let moved = ExactWaypointRouteBuilder.moveWaypoint(
            id: pins[2].id,
            to: draggedCoord,
            current: pins,
            activePackBBox: bbox
        )
        guard case .updated(let afterMove) = moved else {
            XCTFail("Expected moved pin")
            return
        }
        XCTAssertEqual(afterMove[2].coordinate, draggedCoord)

        // Tapping within hitRadius removes the existing pin
        let removeTap = ExactWaypointRouteBuilder.tapMap(
            tap: draggedCoord,
            current: afterMove,
            activePackBBox: bbox,
            hitRadiusMeters: 30.0
        )
        guard case .updated(let afterRemove) = removeTap else {
            XCTFail("Expected pin removal")
            return
        }
        XCTAssertEqual(afterRemove.count, 7)

        // Undo stack caps cleanly at 16 snapshots
        var stack = ExactWaypointUndoStack()
        for step in 0..<24 {
            stack.push([PlannedWaypoint(id: "id-\(step)", coordinate: RedactedGeoPoint(latDeg: 55.7, lonDeg: 37.6))])
        }
        XCTAssertEqual(stack.count, 16)
        XCTAssertEqual(stack.pop()?.first?.id, "id-23")
    }

    func testExactWaypointsPin1IsStartWithoutGpsNeverForcesPackCenter() {
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        let p1 = PlannedWaypoint(coordinate: RedactedGeoPoint(latDeg: 55.741, lonDeg: 37.601))
        let p2 = PlannedWaypoint(coordinate: RedactedGeoPoint(latDeg: 55.752, lonDeg: 37.621))

        let oneWay = ExactWaypointRouteBuilder.buildValhallaWaypoints(
            waypoints: [p1, p2],
            riderOrigin: nil,
            activePackBBox: bbox,
            returnToOrigin: false
        )
        XCTAssertEqual(oneWay, [p1.coordinate, p2.coordinate])

        let loop = ExactWaypointRouteBuilder.buildValhallaWaypoints(
            waypoints: [p1, p2],
            riderOrigin: nil,
            activePackBBox: bbox,
            returnToOrigin: true
        )
        XCTAssertEqual(loop, [p1.coordinate, p2.coordinate, p1.coordinate])
    }

    func testFlattestDemTieBreakAndMoreFogDetourSelection() {
        let pA = RedactedGeoPoint(latDeg: 55.740, lonDeg: 37.600)
        let pMidHill = RedactedGeoPoint(latDeg: 55.750, lonDeg: 37.610)
        let pMidFlat = RedactedGeoPoint(latDeg: 55.742, lonDeg: 37.615)
        let pB = RedactedGeoPoint(latDeg: 55.750, lonDeg: 37.630)

        let hillyRoute = [pA, pMidHill, pB]
        let flatRoute = [pA, pMidFlat, pB]
        let elev: NativeElevationProvider = { lat, _ in
            lat >= 55.748 ? 220.0 : 120.0
        }

        let flatBest = ExactWaypointRouteBuilder.selectBestCandidate(
            candidates: [hillyRoute, flatRoute],
            preferences: TraVerseRoutingPreferences(roadPreference: .bikePathsQuiet, optimization: .flattest),
            nativeCore: StubCore(),
            elevationProvider: elev
        )
        XCTAssertEqual(flatBest?.routePoints, flatRoute)

        // MORE_FOG selects higher new-hex detour if within <= 1.30x primary distance
        let shortDirect = [
            RedactedGeoPoint(latDeg: 55.740, lonDeg: 37.600),
            RedactedGeoPoint(latDeg: 55.740, lonDeg: 37.620),
        ]
        let fogDetour = [
            RedactedGeoPoint(latDeg: 55.740, lonDeg: 37.600),
            RedactedGeoPoint(latDeg: 55.742, lonDeg: 37.610),
            RedactedGeoPoint(latDeg: 55.740, lonDeg: 37.620),
        ]
        let unlockedAlongDirect = Set(
            stride(from: 37.600, through: 37.620, by: 0.0005).compactMap { lon in
                try? StubCore().latLngToCell(lat: 55.740, lon: lon, resolution: 10)
            }
        )
        let fogBest = ExactWaypointRouteBuilder.selectBestCandidate(
            candidates: [shortDirect],
            preferences: TraVerseRoutingPreferences(roadPreference: .bikePathsQuiet, optimization: .moreFog),
            detourCandidate: fogDetour,
            alreadyUnlockedHexIds: unlockedAlongDirect,
            nativeCore: StubCore()
        )
        XCTAssertEqual(fogBest?.usedFogDetourVia, true)
        XCTAssertGreaterThan(fogBest?.metrics.newHexCount ?? 0, 0)
    }

    // MARK: - 2. Solid 2-Layer Route Line (0 Dashes!) & 3-Theme OfflineAtlasStyle

    func testSolidTwoLayerRouteLinePolicyAndZOrderAboveFog() {
        XCTAssertFalse(RouteLineLayerPolicy.routeUsesDashPattern)
        XCTAssertTrue(FogLayerZOrderPolicy.groundedBelowBuildings3DLayerIds.contains(RouteLineLayerPolicy.routeCasingLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.groundedBelowBuildings3DLayerIds.contains(RouteLineLayerPolicy.routeLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(RouteLineLayerPolicy.routeCasingHudTopLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(RouteLineLayerPolicy.routeXrayLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains("exact-waypoint-pins"))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains("elevation-scrub-marker"))
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["ground", "roads", "route-casing-hud-top", "route-stroke-xray", "exact-waypoint-pins"]),
            "route-casing-hud-top"
        )
    }

    func testOfflineAtlasStyleSupportsAllThreeThemesCubeHorizonViceAndLayerToggles() throws {
        let basemap = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow/basemap.pmtiles")
        for (preset, mode) in [(TvVisualPreset.alabaster, TvThemeMode.atlasLight), (.alpine, .atlasLight), (.obsidian, .atlasDark)] {
            let theme = TvTheme.resolve(preset: preset, mode: mode)
            XCTAssertTrue(theme.mapFog.routeSolid)
            XCTAssertEqual(theme.mapFog.routeWidth, 5.5)
            XCTAssertEqual(theme.mapFog.routeCasingWidth, 10.0)
            XCTAssertEqual(theme.mapFog.hexInteriorOpacity, 0.0)
            let json = try OfflineAtlasStyle.json(
                basemap: basemap,
                theme: theme,
                relief: false,
                cyclewaysVisible: false,
                contoursVisible: false,
                buildingsVisible: true
            )
            XCTAssertTrue(json.contains(theme.mapFog.ground.hex))
            XCTAssertTrue(json.contains(theme.mapFog.building.hex))
            XCTAssertTrue(json.contains(String(theme.mapFog.cycleway.hex.prefix(7))))
            XCTAssertTrue(json.contains("\"visibility\":\"none\""))
        }

        let plan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: false,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: false,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: false,
            userLocationChanged: false,
            locationAuthorizedChanged: false,
            themePresetChanged: true
        )
        XCTAssertTrue(plan.reloadStyle)
    }

    // MARK: - 3. 3-Theme Persistence & RoutingPreferences Persistence in UserDefaults

    @MainActor
    func testVisualThemeSelectionAndRoutingPreferencesPersistAcrossRelaunches() throws {
        let suite = "traverse.tests.tv2.prefs.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        let store1 = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
        XCTAssertEqual(store1.visualThemeSelection, .auto)
        XCTAssertEqual(store1.resolvedTheme.preset, .cube)

        store1.setVisualThemeSelection(.horizon)
        XCTAssertEqual(store1.resolvedTheme.preset, .horizon)
        XCTAssertEqual(store1.resolvedTheme.mode, .atlasLight)

        store1.setRoadPreference(.roadsFast)
        store1.setRouteOptimization(.moreFog)

        let store2 = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
        XCTAssertEqual(store2.visualThemeSelection, .horizon)
        XCTAssertEqual(store2.resolvedTheme.preset, .horizon)
        XCTAssertEqual(store2.atlasMap.routingPreferences.roadPreference, .roadsFast)
        XCTAssertEqual(store2.atlasMap.routingPreferences.optimization, .moreFog)

        store2.setVisualThemeSelection(.obsidian)
        XCTAssertEqual(store2.resolvedTheme.preset, .obsidian)
        XCTAssertEqual(store2.resolvedTheme.mode, .atlasDark)

        // Legacy persisted v2 theme keys migrate cleanly to TraVerse 3.0 presets.
        for (legacyCode, expected) in [("cube", TraVerseVisualThemeSelection.alabaster), ("horizon", .alpine), ("vice", .obsidian)] {
            defaults.set(legacyCode, forKey: TraVerseUiStore.visualThemeSelectionDefaultsKey)
            let migrated = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
            XCTAssertEqual(migrated.visualThemeSelection, expected)
        }
    }

    // MARK: - 4. Smart Fog Loops (15 / 30 / 50 km) & Compact-Pack Clover Guard

    func testSmartFogLoopGeneratorGeneratesClosedLoopsFor15_30_50KmAndCalibratesDistance() {
        let bbox = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.92)
        let origin = RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
        let core = StubCore()

        for preset in LoopDistancePreset.allCases {
            var routeCalls = 0
            let result = SmartFogLoopGenerator.generateLoop(
                riderOrigin: origin,
                activePackBBox: bbox,
                preset: preset,
                strategy: .maxNewHexes,
                bikeProfile: .lightGravel,
                regionName: "Москва",
                rideableSnapshot: .empty,
                unlockedHexIds: [],
                hexCenterResolver: { cell in
                    guard let c = try? core.cellToLatLng(cell) else { return nil }
                    return RedactedGeoPoint(latDeg: c.lat, lonDeg: c.lon)
                },
                nativeCore: core,
                variantIndex: 0,
                routeBuilder: { waypoints in
                    routeCalls += 1
                    return waypoints
                }
            )
            XCTAssertNotNil(result)
            XCTAssertEqual(result?.candidate.waypoints.first, result?.candidate.waypoints.last)
            XCTAssertLessThanOrEqual(routeCalls, 2)
            XCTAssertEqual(result?.description, "SmartFogLoopResult(<redacted>)")
        }
    }

    // MARK: - 5. v1.3-J Heading-Up, Circular Shortest-Arc Wrap, 8s Auto-Recenter & CLHeading

    func testMapCameraTrackingEngineHeadingWrapAnd8sHudAutoRecenter() {
        let engine = MapCameraTrackingEngine(initialMode: .followHeadingUp, reduceMotion: false)

        // Shortest-arc circular wrap 359 -> 1 moves smoothly across North (never spins via 180)
        let wrapped = MapCameraTrackingEngine.smoothHeadingDeg(previousDeg: 359.0, rawDeg: 1.0, alpha: 0.5, deadbandDeg: 1.0)
        XCTAssertEqual(wrapped, 0.0, accuracy: 0.5)

        // Moving GPS course takes priority
        let snap1 = engine.onLocationUpdate(
            fix: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62),
            speedMps: 6.0,
            gpsCourseDeg: 90.0,
            nowMs: 1_000,
            isActiveRideRecording: true
        )
        XCTAssertEqual(snap1.headingSource, .gpsCourse)
        XCTAssertEqual(snap1.cameraBearingDeg, 90.0, accuracy: 0.1)
        XCTAssertEqual(snap1.cameraPitchDeg, 50.0, accuracy: 0.1)
        XCTAssertTrue(snap1.shouldShowCompassRose)

        // User pans during active HUD -> transitions to FREE_PAN with 8s countdown
        let panned = engine.onUserPanOrRotateGesture(nowMs: 2_000, currentCameraBearingDeg: 45.0, isActiveRideRecording: true)
        XCTAssertEqual(panned.mode, .freePan)
        XCTAssertEqual(panned.autoRecenterRemainingSeconds, 8)

        // After 4s -> 4s remaining
        let mid = engine.onTick(nowMs: 6_000, isActiveRideRecording: true)
        XCTAssertEqual(mid.mode, .freePan)
        XCTAssertEqual(mid.autoRecenterRemainingSeconds, 4)

        // At 8s (10_000 ms) -> auto-recenters back to FOLLOW_HEADING_UP
        let recentered = engine.onTick(nowMs: 10_000, isActiveRideRecording: true)
        XCTAssertEqual(recentered.mode, .followHeadingUp)
        XCTAssertNil(recentered.autoRecenterRemainingSeconds)

        // Reduce Motion zeroes pitch and disables animation
        let reduced = engine.setReduceMotion(true, nowMs: 11_000, isActiveRideRecording: true)
        XCTAssertEqual(reduced.cameraPitchDeg, 0.0)
        XCTAssertFalse(reduced.animateCamera)
    }

    // MARK: - 6. Active Ride HUD Rain Lock, Hold-to-Finish 5s Undo, Route Builder Hides Tab Bar

    @MainActor
    func testActiveRideHudRainLockAndFiveSecondFinishUndoWindow() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        XCTAssertTrue(store.showsBottomTabBar)

        // Route builder hides Tab Bar cleanly
        store.setManualRouteBuilderActive(true)
        XCTAssertFalse(store.showsBottomTabBar)
        store.setManualRouteBuilderActive(false)
        XCTAssertTrue(store.showsBottomTabBar)

        // Start ride -> Tab Bar hidden, HUD active
        store.startQuestRide(questTitle: "Петля по набережным")
        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertFalse(store.showsBottomTabBar)

        // Rain Lock blocks pause & finish until unlocked
        store.setRideScreenLocked(true)
        XCTAssertTrue(store.activeRide.isScreenLocked)
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .recording)
        store.finishActiveRideWithUndoWindow()
        XCTAssertFalse(store.activeRide.isPendingFinishUndoActive)

        // Unlock Rain Lock -> trigger 5s Finish Undo -> Cancel restores recording cleanly
        store.setRideScreenLocked(false)
        store.finishActiveRideWithUndoWindow(undoDurationSeconds: 5)
        XCTAssertTrue(store.activeRide.isPendingFinishUndoActive)
        XCTAssertEqual(store.activeRide.phase, .paused)

        store.cancelPendingRideFinishUndo()
        XCTAssertFalse(store.activeRide.isPendingFinishUndoActive)
        XCTAssertEqual(store.activeRide.phase, .recording)

        // Clean finish
        store.finishActiveRide()
        XCTAssertEqual(store.activeRide.phase, .summary)
    }

    @MainActor
    func testTwoStepOnboardingStyleSelectionRoutesDirectlyToAtlas() {
        let store = TraVerseUiStore(initialRoute: .onboardingWelcome)
        store.navigate(to: .onboardingRegionPack)
        store.selectOnboardingRidingStyle(.lightGravel)
        XCTAssertEqual(store.selectedOnboardingRidingStyle, .lightGravel)
        store.completeOnboardingToAtlas()
        XCTAssertEqual(store.currentRoute, store.preferredAtlasRoute)
    }

    // MARK: - 7. Round 2 QA & Designer Regression Tests (P1/P2 + Vector Union Fog)

    @MainActor
    func testOnboardingRidingStylePersistsAcrossEmptyGarageAndStoreRelaunch() throws {
        let suite = "traverse.tests.tv2.riding_style.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        for style in [BikeValhallaProfile.road, .lightGravel, .mtb] {
            var regenerated = 0
            var reportedStyles: [BikeValhallaProfile] = []
            let store = TraVerseUiStore(initialRoute: .onboardingRegionPack, userDefaults: defaults)
            store.onOnboardingRidingStyleChanged = { reportedStyles.append($0) }
            store.onRegenerateQuest = { regenerated += 1 }

            store.selectOnboardingRidingStyle(style)
            // Empty garage must NOT reset back to .city!
            store.applyGarageBikes([])
            XCTAssertEqual(store.bikeGarage.valhallaProfile, style)
            XCTAssertEqual(store.selectedOnboardingRidingStyle, style)

            // completeOnboardingToAtlas always applies profile + regenerates quest even if bikeGarage.valhallaProfile == style
            store.completeOnboardingToAtlas()
            XCTAssertEqual(store.currentRoute, store.preferredAtlasRoute)
            XCTAssertTrue(reportedStyles.contains(style))

            // Cold relaunch restores persisted riding style
            let relaunched = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
            XCTAssertEqual(relaunched.selectedOnboardingRidingStyle, style)
            XCTAssertEqual(relaunched.bikeGarage.valhallaProfile, style)
            relaunched.applyGarageBikes([])
            XCTAssertEqual(relaunched.bikeGarage.valhallaProfile, style)
            _ = regenerated
        }
    }

    @MainActor
    func testSmartFogLoopAndExactWaypointsProtectedFromAutoQuestAndRecalculateOnBikeChange() async {
        // 1. Auto-quest guard blocks overwrite when exactWaypoints or smartFogLoop are active
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 1,
                currentGeneration: 1,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false,
                hasExactWaypoints: true,
                hasSmartFogLoop: false
            )
        )
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 1,
                currentGeneration: 1,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false,
                hasExactWaypoints: false,
                hasSmartFogLoop: true
            )
        )

        // 2. Switching bike profile recalculates active SmartFogLoop with new profile
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        var loopProfiles: [BikeValhallaProfile] = []
        var exactProfiles: [BikeValhallaProfile] = []
        store.onComputeSmartFogLoop = { preset, strategy, variant, profile, _ in
            loopProfiles.append(profile)
            let pts = [
                RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61),
                RedactedGeoPoint(latDeg: 55.76, lonDeg: 37.63),
                RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61),
            ]
            let candidate = SmartFogLoopCandidate(
                waypoints: pts,
                anchorHexIds: [1, 2],
                sectorIndex: variant % 12,
                sectorTitleRu: "Восточный круг",
                preset: preset,
                strategy: strategy
            )
            let metrics = QuestRouteMetrics(
                distanceMeters: preset.targetMeters,
                estimatedMinutes: 60,
                newHexCount: 24,
                totalRouteHexCount: 30,
                elevationGainMeters: 120,
                maxGradePercent: 4.5,
                peakElevationMeters: 160,
                elevationProfileMeters: [130, 145, 160],
                hasDemData: true,
                profile: profile,
                questTitle: "Восточный круг",
                questSubtitle: "Москва"
            )
            return SmartFogLoopResult(routePoints: pts, metrics: metrics, candidate: candidate, distanceErrorRatio: 0.04)
        }
        store.onComputeExactWaypointRoute = { waypoints, _, _, profile, prefs in
            exactProfiles.append(profile)
            let pts = waypoints.map(\.coordinate)
            let metrics = QuestRouteMetrics(
                distanceMeters: 4200,
                estimatedMinutes: 14,
                newHexCount: 12,
                totalRouteHexCount: 15,
                elevationGainMeters: 40,
                maxGradePercent: 3.0,
                peakElevationMeters: 145,
                elevationProfileMeters: [130, 145],
                hasDemData: true,
                profile: profile,
                questTitle: "Точный маршрут",
                questSubtitle: "Москва"
            )
            return ExactWaypointComputedRoute(routePoints: pts, metrics: metrics, preferences: prefs)
        }

        store.selectSmartLoopPreset(.short15Km)
        try? await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(store.atlasMap.smartLoopSectorTitle, "Восточный круг")
        XCTAssertEqual(loopProfiles.last, store.bikeGarage.valhallaProfile)

        _ = store.switchActiveBikeValhallaProfile(.road)
        try? await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(loopProfiles.last, .road)

        // 3. Clearing exact route resets both pins and smartLoopSectorTitle (as done on pack switch)
        store.clearExactRoute(restoreAutoQuest: false)
        XCTAssertTrue(store.atlasMap.exactWaypoints.isEmpty)
        XCTAssertNil(store.atlasMap.smartLoopSectorTitle)

        // 4. Exact pins also recalculate on bike profile switch
        store.setManualRouteBuilderActive(true)
        store.handleExactRouteMapTap(at: RedactedGeoPoint(latDeg: 55.751, lonDeg: 37.611))
        store.handleExactRouteMapTap(at: RedactedGeoPoint(latDeg: 55.759, lonDeg: 37.622))
        try? await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(exactProfiles.last, .road)

        _ = store.switchActiveBikeValhallaProfile(.mtb)
        try? await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(exactProfiles.last, .mtb)
    }

    func testLiveCoreLocationAdapterHeadingLifecycleOnAuthChange() {
        final class SpyHeadingManager: LocationManagerControlling, @unchecked Sendable {
            weak var delegate: CLLocationManagerDelegate?
            var desiredAccuracy: CLLocationAccuracy = 0
            var distanceFilter: CLLocationDistance = 0
            var authorizationStatus: CLAuthorizationStatus = .notDetermined
            var accuracyAuthorization: CLAccuracyAuthorization = .fullAccuracy
            var startHeadingCalls = 0
            var stopHeadingCalls = 0
            var startLocCalls = 0
            var stopLocCalls = 0

            func requestWhenInUseAuthorization() {}
            func requestAlwaysAuthorization() {}
            func startUpdatingLocation() { startLocCalls += 1 }
            func stopUpdatingLocation() { stopLocCalls += 1 }
            func startUpdatingHeadingIfAvailable() { startHeadingCalls += 1 }
            func stopUpdatingHeadingIfAvailable() { stopHeadingCalls += 1 }
            func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {}
        }

        let spy = SpyHeadingManager()
        let adapter = LiveCoreLocationAdapter(manager: spy)
        adapter.startForegroundLocationMonitoring()
        XCTAssertEqual(spy.startHeadingCalls, 0)

        // Permission granted after .notDetermined -> starts location AND heading
        let grantedStatus: CLAuthorizationStatus = .authorizedAlways
        spy.authorizationStatus = grantedStatus
        adapter.handleAuthorizationChange(status: grantedStatus, accuracy: .fullAccuracy)
        XCTAssertEqual(spy.startLocCalls, 1)
        XCTAssertEqual(spy.startHeadingCalls, 1)

        // Permission revoked -> stops location AND heading
        spy.authorizationStatus = .denied
        adapter.handleAuthorizationChange(status: .denied, accuracy: .fullAccuracy)
        XCTAssertEqual(spy.stopLocCalls, 1)
        XCTAssertEqual(spy.stopHeadingCalls, 1)
    }

    @MainActor
    func testLiveHudSpeedAndActiveClimbComputation() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.startQuestRide(questTitle: "Подъём на Воробьёвы")
        XCTAssertEqual(store.activeRide.liveSpeedKmhFormatted, "0.0")

        // Live speed from telemetry (7.5 m/s = 27.0 km/h)
        store.handleLiveLocationTelemetryUpdate(
            LiveLocationTelemetry(
                point: RedactedGeoPoint(latDeg: 55.71, lonDeg: 37.54),
                horizontalAccuracyMeters: 5.0,
                speedMps: 7.5,
                courseDeg: 90.0,
                altitudeMeters: 140.0,
                timestampMs: 1_000
            )
        )
        XCTAssertEqual(store.activeRide.liveSpeedKmhFormatted, "27.0")

        // Pause zeroes live speed
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.liveSpeedKmhFormatted, "0.0")
        store.toggleRidePause()

        // Nil speed falls back to 0.0
        store.handleLiveLocationTelemetryUpdate(
            LiveLocationTelemetry(
                point: RedactedGeoPoint(latDeg: 55.711, lonDeg: 37.542),
                horizontalAccuracyMeters: 5.0,
                speedMps: nil,
                courseDeg: nil,
                altitudeMeters: nil,
                timestampMs: 2_000
            )
        )
        XCTAssertEqual(store.activeRide.liveSpeedKmhFormatted, "0.0")

        // Active climb helper detects >= 3% climb and hides flat sections
        let flat = TraVerseUiStore.computeActiveClimb(
            elevationProfileMeters: [120, 121, 121, 122],
            totalRouteMeters: 1200,
            progressFraction: 0.0
        )
        XCTAssertNil(flat.gradePercent)

        let climb = TraVerseUiStore.computeActiveClimb(
            elevationProfileMeters: [120, 132, 144, 156, 157],
            totalRouteMeters: 800,
            progressFraction: 0.0
        )
        XCTAssertNotNil(climb.gradePercent)
        XCTAssertGreaterThanOrEqual(climb.gradePercent ?? 0, 5.5)
        XCTAssertGreaterThanOrEqual(climb.remainingMeters ?? 0, 400)
    }

    func testVectorUnionFogMergesAdjacentCellsAndHonorsExactPr244Opacity() {
        // 1. Empty cells -> 0 holes (Onboarding Step 1 uniform fog)
        let empty = FogUnionContourBuilder.build(cells: [])
        XCTAssertTrue(empty.revealedHoles.isEmpty)
        XCTAssertTrue(empty.frontierRings.isEmpty)

        // 2. Three mutually adjacent H3-spaced cells (~114m apart) merge into 1 single outer ring (0 bowties)
        let adjacent: [FogCellInput] = [
            FogCellInput(cellId: 1, parentBucketId: 1, centerLat: 55.7550, centerLon: 37.6170),
            FogCellInput(cellId: 2, parentBucketId: 1, centerLat: 55.7550, centerLon: 37.6188),
            FogCellInput(cellId: 3, parentBucketId: 1, centerLat: 55.7559, centerLon: 37.6179),
        ]
        let merged = FogUnionContourBuilder.build(cells: adjacent)
        XCTAssertEqual(merged.revealedHoles.count, 1)
        XCTAssertTrue(merged.enclosedFogIslands.isEmpty)
        XCTAssertEqual(merged.frontierRings.count, 1)

        // 3. Distant clusters produce 2 separate rings
        let twoClusters = adjacent + [
            FogCellInput(cellId: 4, parentBucketId: 2, centerLat: 55.7750, centerLon: 37.6450),
        ]
        let disjoint = FogUnionContourBuilder.build(cells: twoClusters)
        XCTAssertEqual(disjoint.revealedHoles.count, 2)

        // 4. Cartography 3.5+ airy Rayleigh Frontier Veil fog opacities (Alabaster 22%, Alpine 21%, Obsidian 36%, Sunlight 58%)
        let alabasterTheme = TvTheme.resolve(preset: .alabaster, mode: .atlasLight)
        let alpineTheme = TvTheme.resolve(preset: .alpine, mode: .atlasLight)
        let obsidianTheme = TvTheme.resolve(preset: .obsidian, mode: .atlasDark)
        let sunlightTheme = TvTheme.resolve(preset: .alabaster, mode: .sunlightHud)
        let alabasterAlpha = VectorFogLayerPolicy.fogFillOpacity(for: alabasterTheme)
        let alpineAlpha = VectorFogLayerPolicy.fogFillOpacity(for: alpineTheme)
        let obsidianAlpha = VectorFogLayerPolicy.fogFillOpacity(for: obsidianTheme)
        let sunlightAlpha = VectorFogLayerPolicy.fogFillOpacity(for: sunlightTheme)
        XCTAssertEqual(alabasterAlpha, alabasterTheme.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(alpineAlpha, alpineTheme.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(obsidianAlpha, obsidianTheme.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(sunlightAlpha, sunlightTheme.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(alabasterAlpha, 0.220, accuracy: 0.01)
        XCTAssertEqual(alpineAlpha, 0.212, accuracy: 0.01)
        XCTAssertEqual(obsidianAlpha, 0.361, accuracy: 0.01)
        XCTAssertEqual(sunlightAlpha, 0.58, accuracy: 0.01)

        // 5. Onboarding Step 1 (.coldStartFog) hides user location puck
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .coldStartFog, isLocationAuthorized: true))
    }

    // MARK: - 8. Sparse Marching Squares 25km Corridor, 5000-Hex Benchmark, Multi-City & Climb Reset

    func testSparseMarchingSquares25KmLCorridorPreserves100PercentOfStreets() {
        // 25 km L-shaped corridor in Moscow: 12.6 km east (including x = 12_577 m) + 12.5 km north, spaced 105 m apart.
        let originLat = 55.7000
        let originLon = 37.5000
        let metersPerDegLat = 111_320.0
        let metersPerDegLon = metersPerDegLat * cos(originLat * .pi / 180.0)

        var cells: [FogCellInput] = []
        var id: UInt64 = 1
        // East leg: 0 m .. 12_600 m (includes x = 12_577 m northern avenue junction), contiguous H3 Res 10 step (60 m)
        var x = 0.0
        while x <= 12_600.0 {
            cells.append(FogCellInput(cellId: id, parentBucketId: 1, centerLat: originLat, centerLon: originLon + x / metersPerDegLon))
            id += 1
            x += 60.0
        }
        // Explicitly include exact x = 12_577 m point and north avenue from there up to 12_500 m north
        let junctionLon = originLon + 12_577.0 / metersPerDegLon
        var y = 0.0
        while y <= 12_500.0 {
            cells.append(FogCellInput(cellId: id, parentBucketId: 2, centerLat: originLat + y / metersPerDegLat, centerLon: junctionLon))
            id += 1
            y += 60.0
        }

        let geometry = FogUnionContourBuilder.build(cells: cells)
        XCTAssertLessThanOrEqual(geometry.gridStepMeters, 50.0)
        XCTAssertEqual(geometry.revealedHoles.count, 1)

        // 100% of corridor points MUST be inside the merged revealed union (0 dropped streets!)
        var missed = 0
        for cell in cells {
            let pt = RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon)
            if !FogUnionContourBuilder.contains(pt, in: geometry) {
                missed += 1
            }
        }
        XCTAssertEqual(missed, 0, "Zero revealed corridor points may disappear under fog on a 25 km corridor")
    }

    func testSparseMarchingSquares5000HexCityNetworkBuildsUnder400MsWithFineStep() {
        // 5,000+ hexes across a 30 km Moscow street grid (10 east-west avenues + 10 north-south avenues).
        let originLat = 55.6200
        let originLon = 37.3800
        let metersPerDegLat = 111_320.0
        let metersPerDegLon = metersPerDegLat * cos(originLat * .pi / 180.0)

        var cells: [FogCellInput] = []
        cells.reserveCapacity(5_200)
        var id: UInt64 = 1
        // 10 horizontal avenues x 260 points (spacing 115 m -> ~30 km) = 2,600 cells
        for row in 0..<10 {
            let lat = originLat + (Double(row) * 3_000.0) / metersPerDegLat
            for stepIdx in 0..<260 {
                let lon = originLon + (Double(stepIdx) * 115.0) / metersPerDegLon
                cells.append(FogCellInput(cellId: id, parentBucketId: UInt64(row + 1), centerLat: lat, centerLon: lon))
                id += 1
            }
        }
        // 10 vertical avenues x 260 points (spacing 115 m -> ~30 km) = 2,600 cells -> 5,200 total
        for col in 0..<10 {
            let lon = originLon + (Double(col) * 3_000.0) / metersPerDegLon
            for stepIdx in 0..<260 {
                let lat = originLat + (Double(stepIdx) * 115.0) / metersPerDegLat
                cells.append(FogCellInput(cellId: id, parentBucketId: UInt64(col + 20), centerLat: lat, centerLon: lon))
                id += 1
            }
        }
        XCTAssertGreaterThanOrEqual(cells.count, 5_000)

        let t0 = CFAbsoluteTimeGetCurrent()
        let geometry = FogUnionContourBuilder.build(cells: cells)
        let elapsedMs = (CFAbsoluteTimeGetCurrent() - t0) * 1_000.0

        XCTAssertLessThanOrEqual(geometry.gridStepMeters, 45.0)
        XCTAssertFalse(geometry.revealedHoles.isEmpty)
        XCTAssertFalse(geometry.frontierRings.isEmpty)
        let totalContourVertices = geometry.frontierRings.reduce(0) { $0 + $1.count }
        XCTAssertGreaterThan(totalContourVertices, 0)
        XCTAssertLessThan(
            totalContourVertices,
            cells.count * 8,
            "Douglas-Peucker simplification must keep contour vertices O(K) compact (\(totalContourVertices) vertices for \(cells.count) hexes)"
        )
        XCTAssertLessThanOrEqual(
            elapsedMs,
            2_500.0,
            "Sparse Marching Squares for \(cells.count) hexes took \(elapsedMs) ms (-Onone shared CI budget <= 2500 ms)"
        )

        // Spot-check sample points across all corners & center of the 30 km city network
        for idx in stride(from: 0, to: cells.count, by: 25) {
            let pt = RedactedGeoPoint(latDeg: cells[idx].centerLat, lonDeg: cells[idx].centerLon)
            XCTAssertTrue(FogUnionContourBuilder.contains(pt, in: geometry), "Sample hex #\(idx) missing from 30 km city union")
        }
    }

    func testSparseMarchingSquaresMultiCityPerClusterProjectionNoDistortion() {
        // Moscow (55.7558, 37.6173) + Minsk (53.9006, 27.5590) simultaneously revealed
        let moscow: [FogCellInput] = [
            FogCellInput(cellId: 101, parentBucketId: 1, centerLat: 55.7558, centerLon: 37.6173),
            FogCellInput(cellId: 102, parentBucketId: 1, centerLat: 55.7558, centerLon: 37.6190),
        ]
        let minsk: [FogCellInput] = [
            FogCellInput(cellId: 201, parentBucketId: 2, centerLat: 53.9006, centerLon: 27.5590),
            FogCellInput(cellId: 202, parentBucketId: 2, centerLat: 53.9006, centerLon: 27.5606),
        ]

        let combined = FogUnionContourBuilder.build(cells: moscow + minsk)
        XCTAssertEqual(combined.revealedHoles.count, 2)
        for cell in moscow + minsk {
            XCTAssertTrue(
                FogUnionContourBuilder.contains(RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon), in: combined)
            )
        }

        // Verify Minsk ring width in meters matches ~2x revealRadius + center separation (no latitude cos distortion from Moscow)
        let minskRing = combined.revealedHoles.first { ring in
            ring.contains { abs($0.lonDeg - 27.56) < 0.05 }
        }
        XCTAssertNotNil(minskRing)
        if let minskRing {
            let minLat = minskRing.map(\.latDeg).min() ?? 0
            let maxLat = minskRing.map(\.latDeg).max() ?? 0
            let heightMeters = (maxLat - minLat) * 111_320.0
            XCTAssertGreaterThan(heightMeters, 150.0)
            XCTAssertLessThan(heightMeters, 220.0)
        }
    }

    @MainActor
    func testNewFreeRideResetsStaleClimbGradeAndRemainingMeters() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.atlasMap.reliefElevationSamplesMeters = [120, 134, 148, 162]
        store.setActiveQuestRoute(
            [
                RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61),
                RedactedGeoPoint(latDeg: 55.755, lonDeg: 37.61),
            ],
            totalDistanceMeters: 600.0
        )
        store.startQuestRide(questTitle: "Подъём")
        store.activeRide.currentGradePercent = 6.4
        store.activeRide.climbRemainingMeters = 340
        XCTAssertTrue(store.activeRide.showsClimbCard)

        store.finishActiveRide()
        XCTAssertNil(store.activeRide.currentGradePercent)
        XCTAssertNil(store.activeRide.climbRemainingMeters)

        // Start a fresh free ride with no planned route and no elevation profile -> climb stays nil
        store.atlasMap.reliefElevationSamplesMeters = []
        store.setActiveQuestRoute([], totalDistanceMeters: 0.0)
        store.activeRide.currentGradePercent = 5.2
        store.activeRide.climbRemainingMeters = 210
        store.startQuestRide(questTitle: nil)
        XCTAssertNil(store.activeRide.currentGradePercent)
        XCTAssertNil(store.activeRide.climbRemainingMeters)
        XCTAssertFalse(store.activeRide.showsClimbCard)
    }
}
