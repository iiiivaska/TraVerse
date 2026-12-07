import Foundation
import XCTest
@testable import TraVerseAppCore

final class TraVerseAppGraphTests: XCTestCase {
    func testStoragePathsEnforceHealthKitPhysicalIsolation() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        XCTAssertNotEqual(paths.mainSqliteURL, paths.healthKitSqliteURL)
        XCTAssertNotEqual(
            paths.mainSqliteURL.deletingLastPathComponent(),
            paths.healthKitSqliteURL.deletingLastPathComponent()
        )
        XCTAssertEqual(paths.healthKitSqliteURL.lastPathComponent, "hk.sqlite")
        XCTAssertEqual(paths.healthKitDirectoryURL.lastPathComponent, "healthkit_dir")

        let sharedDir = base.appendingPathComponent("shared", isDirectory: true)
        XCTAssertThrowsError(
            try TraVerseStoragePaths(
                mainSqliteURL: sharedDir.appendingPathComponent("main.sqlite"),
                healthKitDirectoryURL: sharedDir,
                healthKitSqliteURL: sharedDir.appendingPathComponent("hk.sqlite"),
                unlockedHexCacheURL: base.appendingPathComponent("cache/unlocked_hexes.sqlite"),
                walDirectoryURL: base.appendingPathComponent("wal")
            )
        ) { error in
            XCTAssertEqual(error as? TraVerseStoragePathError, .healthKitNotIsolatedInDedicatedDirectory)
        }
    }

    func testAppGraphWiresAllSevenScreenPortsAndTearsDownCleanly() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let native = InMemoryNativeCoreBridge()
        let hkPort = IsolatedHealthKitPort()
        let nowMs: Int64 = 1_770_000_000_000
        let revenueCat = FailOpenRevenueCatPort(
            lastVerifiedOnlineEpochMs: nowMs - 86_400_000,
            paidThroughEpochMs: nowMs + 5 * 86_400_000
        )

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: native,
            healthKit: hkPort,
            entitlements: revenueCat
        )

        XCTAssertEqual(graph.allScreenPorts.count, 7)
        XCTAssertEqual(
            Set(graph.allScreenPorts.map(\.screenIdentifier)),
            Set([
                "AtlasMapViewModel",
                "ActiveRideHudViewModel",
                "PostRideSummaryViewModel",
                "BulkImportViewModel",
                "PrivacyZoneViewModel",
                "BikeGarageViewModel",
                "PaywallViewModel",
            ])
        )

        try graph.activeRideHud.startRide(rideId: "ride-01")
        XCTAssertTrue(graph.activeRideHud.isRecording)
        XCTAssertEqual(graph.activeRideHud.finishRide(), "ride-01")

        graph.mainStore.saveMainRide(rideId: "ride-01", hexes: [0x8a1f1d488007fff])
        hkPort.importCyclingWorkout(externalId: "hk-01", unlockedHexes: [0x8a1f1d48800ffff])
        graph.atlasMap.refreshTerritory(
            mainHexes: graph.mainStore.unlockedMainHexes,
            healthKitHexes: hkPort.unlockedHealthKitHexes
        )
        XCTAssertEqual(graph.atlasMap.unlockedHexCount, 2)

        hkPort.purgeAllHealthKitData()
        XCTAssertEqual(hkPort.storedHealthKitRideCount, 0)
        XCTAssertEqual(graph.mainStore.mainRideCount, 1)
        graph.atlasMap.refreshTerritory(
            mainHexes: graph.mainStore.unlockedMainHexes,
            healthKitHexes: hkPort.unlockedHealthKitHexes
        )
        XCTAssertEqual(graph.atlasMap.unlockedHexCount, 1)

        graph.postRideSummary.loadRide(rideId: "hk-01", isHealthKitOrigin: true)
        XCTAssertFalse(graph.postRideSummary.isSocialShareAllowed)
        graph.postRideSummary.loadRide(rideId: "ride-01", isHealthKitOrigin: false)
        XCTAssertTrue(graph.postRideSummary.isSocialShareAllowed)

        graph.bulkImport.recordImportedRide(rideId: "gpx-01")
        XCTAssertEqual(graph.bulkImport.importedRideCount, 1)

        XCTAssertFalse(graph.privacyZone.addPrivacyZone(name: "TooSmall", radiusMeters: 200.0))
        XCTAssertTrue(graph.privacyZone.addPrivacyZone(name: "Home", radiusMeters: 500.0))
        XCTAssertEqual(graph.privacyZone.zoneCount, 1)

        graph.bikeGarage.addBike(name: "Gravel Explorer")
        XCTAssertEqual(graph.bikeGarage.bikeNames, ["Gravel Explorer"])

        XCTAssertEqual(
            graph.paywall.refreshEntitlement(nowEpochMs: nowMs, isRideActive: false),
            .proOfflineGrace
        )

        XCTAssertEqual(
            graph.redactor.redactMessage("failed to open hk.sqlite"),
            "failed to open [REDACTED_HEALTHKIT_PHI]"
        )

        graph.close()
        XCTAssertTrue(graph.isClosed)
        XCTAssertTrue(native.isClosed)
        XCTAssertTrue(graph.allScreenPorts.allSatisfy(\.isCleared))
        graph.close()
        XCTAssertTrue(graph.isClosed)
    }

    func testRejectsIncompatibleNativeCoreABI() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let badNative = InMemoryNativeCoreBridge(
            snapshot: NativeCoreABISnapshot(
                recAbiVersion: 99,
                recH3PinMajor: 4,
                routeAbiVersion: 1,
                fogAbiVersion: 1,
                fogH3PinMajor: 4
            )
        )
        XCTAssertThrowsError(try TraVerseAppGraph(storagePaths: paths, nativeCore: badNative)) { error in
            guard case NativeCoreBridgeError.incompatibleABI = error else {
                return XCTFail("Expected incompatibleABI, got \(error)")
            }
        }
    }

    func testDlopenNativeCoreBridgeWhenDylibProvidedOrMissing() throws {
        XCTAssertThrowsError(try DlopenNativeCoreBridge(libraryPath: "/nonexistent/libtraverse_native_core.dylib"))

        guard let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"], !dylibPath.isEmpty else {
            return
        }
        let liveBridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { liveBridge.close() }
        let snap = try liveBridge.abiSnapshot()
        XCTAssertTrue(snap.isCompatible)
        XCTAssertEqual(snap.recAbiVersion, 1)
        XCTAssertEqual(snap.recH3PinMajor, 4)
        XCTAssertEqual(snap.routeAbiVersion, 1)
        XCTAssertEqual(snap.fogAbiVersion, 1)
        XCTAssertEqual(snap.fogH3PinMajor, 4)
    }
}
