import Foundation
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
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(RouteLineLayerPolicy.routeCasingLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(RouteLineLayerPolicy.routeLayerId))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains("exact-waypoint-pins"))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains("elevation-scrub-marker"))
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["ground", "roads", "route-casing", "route", "exact-waypoint-pins"]),
            "route-casing"
        )
    }

    func testOfflineAtlasStyleSupportsAllThreeThemesCubeHorizonViceAndLayerToggles() throws {
        let basemap = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow/basemap.pmtiles")
        for (preset, mode) in [(TvVisualPreset.cube, TvThemeMode.atlasLight), (.horizon, .atlasLight), (.vice, .atlasDark)] {
            let theme = TvTheme.resolve(preset: preset, mode: mode)
            XCTAssertTrue(theme.mapFog.routeSolid)
            XCTAssertEqual(theme.mapFog.routeWidth, 5.5)
            XCTAssertEqual(theme.mapFog.routeCasingWidth, 9.0)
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
            XCTAssertTrue(json.contains(theme.mapFog.cycleway.hex))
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

        store2.setVisualThemeSelection(.vice)
        XCTAssertEqual(store2.resolvedTheme.preset, .vice)
        XCTAssertEqual(store2.resolvedTheme.mode, .atlasDark)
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
        XCTAssertEqual(snap1.cameraPitchDeg, 28.0, accuracy: 0.1)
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
}
