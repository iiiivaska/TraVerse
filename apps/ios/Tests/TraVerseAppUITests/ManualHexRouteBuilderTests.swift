import Foundation
import XCTest
@testable import TraVerseAppCore
@testable import TraVerseAppUI

final class ManualHexRouteBuilderTests: XCTestCase {

    func testPlannerToggleAddDeselectLimitAndOutOfBounds() {
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        let resolver: (RedactedGeoPoint) -> UInt64? = { pt in
            UInt64(abs(Int((pt.latDeg * 10_000).rounded()))) * 1_000_000
                + UInt64(abs(Int((pt.lonDeg * 10_000).rounded())))
        }
        let centerResolver: (UInt64) -> RedactedGeoPoint? = { cell in
            RedactedGeoPoint(
                latDeg: Double(cell / 1_000_000) / 10_000.0,
                lonDeg: Double(cell % 1_000_000) / 10_000.0
            )
        }

        // Outside Region Pack rejected
        let outside = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.33),
            current: [],
            unlockedHexIds: [],
            activePackBBox: bbox,
            cellResolver: resolver,
            centerResolver: centerResolver
        )
        XCTAssertEqual(outside, .outsideRegionPack)

        // Add up to 5 hexes
        var selected: [ManualSelectedRouteHex] = []
        for idx in 1...5 {
            let tap = RedactedGeoPoint(latDeg: 55.70 + Double(idx) * 0.01, lonDeg: 37.60 + Double(idx) * 0.01)
            let outcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
                tap: tap,
                current: selected,
                unlockedHexIds: [],
                activePackBBox: bbox,
                cellResolver: resolver,
                centerResolver: centerResolver
            )
            guard case .updated(let next) = outcome else {
                XCTFail("Expected updated for hex \(idx)")
                return
            }
            selected = next
        }
        XCTAssertEqual(selected.count, 5)
        XCTAssertEqual(selected[0].description, "ManualSelectedRouteHex(<redacted>)")

        // 6th hex hits limit
        let sixth = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap: RedactedGeoPoint(latDeg: 55.78, lonDeg: 37.68),
            current: selected,
            unlockedHexIds: [],
            activePackBBox: bbox,
            cellResolver: resolver,
            centerResolver: centerResolver
        )
        XCTAssertEqual(sixth, .limitReached(maxHexes: 5))

        // Tapping an existing hex deselects it
        let deselect = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap: selected[1].center,
            current: selected,
            unlockedHexIds: [],
            activePackBBox: bbox,
            cellResolver: resolver,
            centerResolver: centerResolver
        )
        guard case .updated(let afterDeselect) = deselect else {
            XCTFail("Expected updated after deselect")
            return
        }
        XCTAssertEqual(afterDeselect.count, 4)
        XCTAssertFalse(afterDeselect.contains(where: { $0.hexId == selected[1].hexId }))
    }

    func testBuildWaypointsSupportsSingleHexLoopAndDeduplication() {
        let bbox = RegionPackCatalogBBox(minLon: 37.4, minLat: 55.6, maxLon: 37.8, maxLat: 55.8)
        let hex1 = ManualSelectedRouteHex(
            hexId: 0x8a11aa688007fff,
            center: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.65),
            isUnexplored: true
        )

        // Single hex without GPS falls back to pack center -> [packCenter, hex1]
        let oneWay = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected: [hex1],
            riderOrigin: nil,
            activePackBBox: bbox,
            returnToOrigin: false
        )
        XCTAssertEqual(oneWay.count, 2)
        XCTAssertEqual(oneWay[0].latDeg, 55.7, accuracy: 1e-6)
        XCTAssertEqual(oneWay[1], hex1.center)

        // Loop appends origin at tail -> [packCenter, hex1, packCenter]
        let loop = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected: [hex1],
            riderOrigin: nil,
            activePackBBox: bbox,
            returnToOrigin: true
        )
        XCTAssertEqual(loop.count, 3)
        XCTAssertEqual(loop.first, loop.last)
    }

    func testSerializeGpxStripsXml10ForbiddenControlCharsAndPreservesUnclippedStart() throws {
        let homeStart = RedactedGeoPoint(latDeg: 55.752012, lonDeg: 37.617534)
        let target = RedactedGeoPoint(latDeg: 55.764100, lonDeg: 37.630200)
        let hex = ManualSelectedRouteHex(hexId: 0x8a11aa688007fff, center: target, isUnexplored: true)

        let xml = try ManualHexRoutePlanner.serializePlannedRouteGpx(
            routeName: "Loop\u{0000}\u{0007}\u{001F}\u{FFFE}\u{FFFF}\t& <North>",
            routePoints: [homeStart, target],
            selectedHexes: [hex],
            metadataDescription: "Line1\nLine2\u{0008}",
            elevationProvider: { _, _ in 148.6 }
        )

        XCTAssertTrue(xml.hasPrefix("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"))
        XCTAssertTrue(xml.contains("<name>Loop\t&amp; &lt;North&gt;</name>"))
        XCTAssertTrue(xml.contains("<desc>Line1\nLine2</desc>"))
        XCTAssertTrue(xml.contains("<wpt lat=\"55.764100\" lon=\"37.630200\">"))
        XCTAssertTrue(xml.contains("<trkpt lat=\"55.752012\" lon=\"37.617534\">"))
        XCTAssertTrue(xml.contains("<ele>148.6</ele>"))
        for scalar in xml.unicodeScalars {
            let code = scalar.value
            XCTAssertFalse((code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) || (code >= 0xFFFE && code <= 0xFFFF))
        }
    }

    func testFogLayerZOrderAndNonReloadSyncPlanForManualHexes() {
        XCTAssertTrue(FogLayerZOrderPolicy.groundedBelowBuildings3DLayerIds.contains("manual-hex-fill"))
        XCTAssertTrue(FogLayerZOrderPolicy.groundedBelowBuildings3DLayerIds.contains("manual-hex-stroke"))
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains("manual-hex-pins"))
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["ground", "roads", "manual-hex-fill", "buildings-3d", "route-stroke-xray", "manual-hex-pins"]),
            "route-stroke-xray"
        )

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
            manualHexRevisionChanged: true
        )
        XCTAssertFalse(plan.reloadStyle)
        XCTAssertTrue(plan.syncManualHexes)
        XCTAssertFalse(plan.syncFog)
        XCTAssertTrue(plan.needsAnyOverlaySync)
    }

    @MainActor
    func testUiStoreManualBuilderTapLoopExportAndCleanExit() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        store.onActivePackBBox = { bbox }
        store.onResolveH3Cell = { pt in
            UInt64(abs(Int((pt.latDeg * 10_000).rounded()))) * 1_000_000
                + UInt64(abs(Int((pt.lonDeg * 10_000).rounded())))
        }
        store.onResolveH3Center = { cell in
            RedactedGeoPoint(
                latDeg: Double(cell / 1_000_000) / 10_000.0,
                lonDeg: Double(cell % 1_000_000) / 10_000.0
            )
        }
        store.onComputeManualRoute = { waypoints, selected, returnToOrigin, profile in
            let metrics = QuestRouteMetrics(
                distanceMeters: Double(waypoints.count) * 1_500.0,
                estimatedMinutes: waypoints.count * 5,
                newHexCount: selected.count * 4,
                totalRouteHexCount: selected.count * 5,
                elevationGainMeters: 35.0,
                maxGradePercent: 2.8,
                peakElevationMeters: 162.0,
                elevationProfileMeters: [130.0, 162.0],
                hasDemData: true,
                profile: profile,
                questTitle: ManualHexRoutePlanner.sectorTitle(hexCount: selected.count, returnToOrigin: returnToOrigin),
                questSubtitle: "Офлайн-маршрут"
            )
            return ManualComputedRouteResult(routePoints: waypoints, metrics: metrics)
        }

        store.setManualRouteBuilderActive(true)
        XCTAssertTrue(store.atlasMap.isManualRouteBuilderActive)

        // Tap 5 hexes -> ok, 6th hex -> exact Russian limit toast
        for idx in 1...5 {
            store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.70 + Double(idx) * 0.01, lonDeg: 37.60 + Double(idx) * 0.01))
        }
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 5)
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.78, lonDeg: 37.68))
        XCTAssertEqual(store.atlasMap.manualRouteToastMessage, "Максимум 5 гексов в маршруте")

        // Toggle loop and wait briefly for async task
        store.toggleManualRouteLoop()
        XCTAssertTrue(store.atlasMap.manualRouteReturnToOrigin)
        try await Task.sleep(nanoseconds: 80_000_000)
        XCTAssertTrue(store.atlasMap.manualRouteHasComputedRoute)
        XCTAssertGreaterThan(store.atlasMap.manualRouteDistanceKm, 0.0)

        // Export GPX
        let url = await store.exportManualRouteGpx()
        XCTAssertNotNil(url)
        if let url {
            let xml = try String(contentsOf: url, encoding: .utf8)
            XCTAssertTrue(xml.contains("<gpx version=\"1.1\""))
            XCTAssertTrue(xml.contains("<wpt "))
        }

        // Exiting builder cleanly clears selected hexes
        store.setManualRouteBuilderActive(false)
        XCTAssertFalse(store.atlasMap.isManualRouteBuilderActive)
        XCTAssertTrue(store.atlasMap.manualSelectedHexes.isEmpty)
        XCTAssertFalse(store.atlasMap.manualRouteHasComputedRoute)
    }

    @MainActor
    func testUiStoreRapidManualTapsDiscardStaleRouteComputation() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        store.onActivePackBBox = { bbox }
        store.onResolveH3Cell = { pt in
            UInt64(abs(Int((pt.latDeg * 10_000).rounded()))) * 1_000_000
                + UInt64(abs(Int((pt.lonDeg * 10_000).rounded())))
        }
        store.onResolveH3Center = { cell in
            RedactedGeoPoint(
                latDeg: Double(cell / 1_000_000) / 10_000.0,
                lonDeg: Double(cell % 1_000_000) / 10_000.0
            )
        }
        store.onComputeManualRoute = { waypoints, selected, returnToOrigin, profile in
            // First tap sleeps longer than second tap to simulate out-of-order Valhalla responses.
            if selected.count == 1 {
                try? await Task.sleep(nanoseconds: 120_000_000)
            } else {
                try? await Task.sleep(nanoseconds: 10_000_000)
            }
            let metrics = QuestRouteMetrics(
                distanceMeters: Double(selected.count) * 2_000.0,
                estimatedMinutes: selected.count * 6,
                newHexCount: selected.count * 5,
                totalRouteHexCount: selected.count * 5,
                elevationGainMeters: Double(selected.count) * 12.0,
                maxGradePercent: 2.0,
                peakElevationMeters: 150.0,
                elevationProfileMeters: [138.0, 150.0],
                hasDemData: true,
                profile: profile,
                questTitle: ManualHexRoutePlanner.sectorTitle(hexCount: selected.count, returnToOrigin: returnToOrigin),
                questSubtitle: "Офлайн-маршрут"
            )
            return ManualComputedRouteResult(routePoints: waypoints, metrics: metrics)
        }

        store.setManualRouteBuilderActive(true)
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.74, lonDeg: 37.61))
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62))

        try await Task.sleep(nanoseconds: 180_000_000)
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 2)
        XCTAssertTrue(store.atlasMap.manualRouteHasComputedRoute)
        XCTAssertEqual(store.atlasMap.manualRouteDistanceKm, 4.0, accuracy: 1e-6)
        XCTAssertEqual(store.atlasMap.manualRouteNewHexCount, 10)
    }

    @MainActor
    func testBikeProfileSwitchSelectAndSavePreserveManualHexesAndPassSelectedProfile() async throws {
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            isDevProUnlockActive: true,
            atlasMap: .liveEmpty,
            bikeGarage: .liveEmpty
        )
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        store.onActivePackBBox = { bbox }
        store.onResolveH3Cell = { pt in
            UInt64(abs(Int((pt.latDeg * 10_000).rounded()))) * 1_000_000
                + UInt64(abs(Int((pt.lonDeg * 10_000).rounded())))
        }
        store.onResolveH3Center = { cell in
            RedactedGeoPoint(
                latDeg: Double(cell / 1_000_000) / 10_000.0,
                lonDeg: Double(cell % 1_000_000) / 10_000.0
            )
        }

        var regenerateQuestCallCount = 0
        store.onRegenerateQuest = {
            regenerateQuestCallCount += 1
        }
        var computedProfiles: [BikeValhallaProfile] = []
        store.onComputeManualRoute = { waypoints, selected, returnToOrigin, profile in
            computedProfiles.append(profile)
            let metrics = QuestRouteMetrics(
                distanceMeters: 3_200.0,
                estimatedMinutes: 10,
                newHexCount: selected.count * 3,
                totalRouteHexCount: selected.count * 4,
                elevationGainMeters: 24.0,
                maxGradePercent: 2.0,
                peakElevationMeters: 150.0,
                elevationProfileMeters: [130.0, 150.0],
                hasDemData: true,
                profile: profile,
                questTitle: ManualHexRoutePlanner.sectorTitle(hexCount: selected.count, returnToOrigin: returnToOrigin),
                questSubtitle: "Офлайн-маршрут"
            )
            return ManualComputedRouteResult(routePoints: waypoints, metrics: metrics)
        }

        let defaultCityBike = PersistedBikeWithMileage(
            bike: PersistedBike(id: TraVerseUuidV7Generator.generate(), name: "City Bike", valhallaProfile: .city, isDefault: true),
            totalDistanceMeters: 100_000,
            rideCount: 5
        )
        let secondaryMtbBike = PersistedBikeWithMileage(
            bike: PersistedBike(id: TraVerseUuidV7Generator.generate(), name: "Trail MTB", valhallaProfile: .mtb, isDefault: false),
            totalDistanceMeters: 50_000,
            rideCount: 2
        )
        store.applyGarageBikes([defaultCityBike, secondaryMtbBike])

        // Activate builder and select 2 hexes under City profile
        store.setManualRouteBuilderActive(true)
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.74, lonDeg: 37.61))
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62))
        try await Task.sleep(nanoseconds: 60_000_000)
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 2)
        XCTAssertEqual(computedProfiles.last, .city)
        XCTAssertEqual(store.atlasMap.manualRouteProfileTag, "VALHALLA · ГОРОД")

        // 1. switchActiveBikeValhallaProfile(.road) keeps manual hexes, does NOT call regenerateQuest(), and recomputes with .road
        XCTAssertTrue(store.switchActiveBikeValhallaProfile(.road))
        try await Task.sleep(nanoseconds: 60_000_000)
        XCTAssertEqual(regenerateQuestCallCount, 0)
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 2)
        XCTAssertEqual(computedProfiles.last, .road)
        XCTAssertEqual(store.atlasMap.manualRouteProfileTag, "VALHALLA · ШОССЕ")

        // 2. selectGarageBike(secondaryMtbBike) switches to non-default MTB bike and recomputes with .mtb
        store.selectGarageBike(id: secondaryMtbBike.id)
        try await Task.sleep(nanoseconds: 60_000_000)
        XCTAssertEqual(regenerateQuestCallCount, 0)
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 2)
        XCTAssertEqual(computedProfiles.last, .mtb)
        XCTAssertEqual(store.atlasMap.manualRouteProfileTag, "VALHALLA · MTB")

        // 3. saveGarageBike updating selected bike profile to .lightGravel updates tag and recomputes with .lightGravel
        XCTAssertTrue(
            store.saveGarageBike(
                id: secondaryMtbBike.id,
                name: "Trail MTB",
                profile: .lightGravel,
                isDefault: false
            )
        )
        try await Task.sleep(nanoseconds: 60_000_000)
        XCTAssertEqual(regenerateQuestCallCount, 0)
        XCTAssertEqual(store.atlasMap.manualSelectedHexes.count, 2)
        XCTAssertEqual(computedProfiles.last, .lightGravel)
        XCTAssertEqual(store.atlasMap.manualRouteProfileTag, "VALHALLA · ЛЁГКИЙ ГРЕВЕЛ")
    }

    @MainActor
    func testStartManualRouteRideSurfacesGpsDeniedErrorInBuilderToast() async throws {
        let baseDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("trv-manual-gps-denied-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: baseDir) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseDir)
        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: ManualBuilderStubNativeCore(),
            locationSession: DeniedManualRideLocationSession(),
            healthKit: ManualBuilderStubHealthKit(),
            entitlements: ManualBuilderStubEntitlements(),
            redactor: TraVerseProductionRedactor(),
            screens: ManualBuilderStubScreens.bundle()
        )
        let store = TraVerseUiStore(
            appGraph: graph,
            initialRoute: .mapHomeDefault,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        let bbox = RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.9)
        store.onActivePackBBox = { bbox }
        store.onResolveH3Cell = { _ in 0x8a11aa688007fff }
        store.onResolveH3Center = { _ in RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62) }
        store.onComputeManualRoute = { waypoints, selected, returnToOrigin, profile in
            let metrics = QuestRouteMetrics(
                distanceMeters: 2_500.0,
                estimatedMinutes: 8,
                newHexCount: 6,
                totalRouteHexCount: 8,
                elevationGainMeters: 15.0,
                maxGradePercent: 1.5,
                peakElevationMeters: 145.0,
                elevationProfileMeters: [130.0, 145.0],
                hasDemData: true,
                profile: profile,
                questTitle: ManualHexRoutePlanner.sectorTitle(hexCount: selected.count, returnToOrigin: returnToOrigin),
                questSubtitle: "Офлайн-маршрут"
            )
            return ManualComputedRouteResult(routePoints: waypoints, metrics: metrics)
        }

        store.setManualRouteBuilderActive(true)
        store.handleManualRouteMapTap(at: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62))
        try await Task.sleep(nanoseconds: 60_000_000)
        XCTAssertTrue(store.atlasMap.manualRouteHasComputedRoute)

        store.startManualRouteRide()
        XCTAssertFalse(store.activeRide.isRideActive)
        XCTAssertTrue(store.atlasMap.manualRouteToastIsError)
        XCTAssertTrue(store.atlasMap.manualRouteToastMessage?.contains("Доступ к GPS отключён") == true)
    }

    func testStaleAutoQuestResultDiscardedWhenManualBuilderActiveOrSuperseded() {
        XCTAssertTrue(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 4,
                currentGeneration: 4,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false
            )
        )
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 4,
                currentGeneration: 4,
                isManualRouteBuilderActive: true,
                hasManualSelectedHexes: false
            )
        )
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 4,
                currentGeneration: 4,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: true
            )
        )
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: false,
                startedGeneration: 4,
                currentGeneration: 5,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false
            )
        )
        XCTAssertTrue(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: true,
                startedGeneration: 6,
                currentGeneration: 6,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false
            )
        )
        XCTAssertFalse(
            ManualHexRoutePlanner.shouldApplyAutoQuestResult(
                updatePackMount: true,
                startedGeneration: 5,
                currentGeneration: 6,
                isManualRouteBuilderActive: false,
                hasManualSelectedHexes: false
            )
        )
    }
}

private final class DeniedManualRideLocationSession: LocationSessionPort, @unchecked Sendable {
    var authorizationStatus: LocationAuthorizationStatus { .denied }
    func startBackgroundSession(rideId: String) throws { throw LiveCoreLocationError.permissionDenied }
    func stopBackgroundSession() {}
}

private final class ManualBuilderStubNativeCore: NativeCoreBridging, @unchecked Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }
    func close() {}
}

private final class ManualBuilderStubHealthKit: HealthKitPort, @unchecked Sendable {
    func purgeAllHealthKitData() {}
}

private final class ManualBuilderStubEntitlements: RevenueCatEntitlementPort, @unchecked Sendable {
    func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
}

private enum ManualBuilderStubScreens {
    static func bundle() -> PresentationScreenBundle {
        PresentationScreenBundle(
            atlasMap: TraVerseLiveScreenPort(id: "atlas"),
            activeRideHud: TraVerseLiveScreenPort(id: "hud"),
            postRideSummary: TraVerseLiveScreenPort(id: "summary"),
            bulkImport: TraVerseLiveScreenPort(id: "import"),
            privacyZone: TraVerseLiveScreenPort(id: "privacy"),
            bikeGarage: TraVerseLiveScreenPort(id: "garage"),
            paywall: TraVerseLiveScreenPort(id: "paywall")
        )
    }
}
