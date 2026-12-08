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
        XCTAssertEqual(paths.healthKitDirectoryURL.lastPathComponent, "TraVerseHealthKit")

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

    func testLegacyHealthKitDirectoryMovesTogetherWithWAL() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: base) }
        let legacy = base.appendingPathComponent("healthkit_dir")
        try FileManager.default.createDirectory(at: legacy, withIntermediateDirectories: true)
        try Data([1]).write(to: legacy.appendingPathComponent("hk.sqlite"))
        try Data([2]).write(to: legacy.appendingPathComponent("hk.sqlite-wal"))
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        XCTAssertEqual(try Data(contentsOf: paths.healthKitSqliteURL), Data([1]))
        XCTAssertEqual(try paths.healthKitDirectoryURL.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        XCTAssertEqual(paths.healthKitDirectoryURL.lastPathComponent, "TraVerseHealthKit")
        XCTAssertEqual(paths.unlockedHexCacheURL.deletingLastPathComponent().lastPathComponent, "TraVerseCaches")
        XCTAssertEqual(try Data(contentsOf: paths.healthKitDirectoryURL.appendingPathComponent("hk.sqlite-wal")), Data([2]))
        XCTAssertFalse(FileManager.default.fileExists(atPath: legacy.path))
    }

    func testLegacyFilesMigrateIntoExistingHealthKitDirectory() throws {
        let fm = FileManager.default
        let base = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? fm.removeItem(at: base) }
        let old = base.appendingPathComponent("healthkit_dir")
        try fm.createDirectory(at: old, withIntermediateDirectories: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        for file in ["hk.sqlite", "hk.sqlite-wal", "hk.sqlite-shm"] {
            try Data(file.utf8).write(to: old.appendingPathComponent(file))
        }
        _ = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        for file in ["hk.sqlite", "hk.sqlite-wal", "hk.sqlite-shm"] {
            XCTAssertEqual(try Data(contentsOf: paths.healthKitDirectoryURL.appendingPathComponent(file)), Data(file.utf8))
        }
        XCTAssertFalse(fm.fileExists(atPath: old.path))
    }

    func testCanonicalCacheSurvivesLegacyDatabaseAndWAL() throws {
        let fm = FileManager.default
        let base = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? fm.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        try Data([1]).write(to: paths.unlockedHexCacheURL)
        let old = base.appendingPathComponent("cache")
        try fm.createDirectory(at: old, withIntermediateDirectories: true)
        try Data([2]).write(to: old.appendingPathComponent("unlocked_hexes.sqlite"))
        try Data([3]).write(to: old.appendingPathComponent("unlocked_hexes.sqlite-wal"))
        _ = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        XCTAssertEqual(try Data(contentsOf: paths.unlockedHexCacheURL), Data([1]))
        XCTAssertFalse(fm.fileExists(atPath: paths.unlockedHexCacheURL.path + "-wal"))
        XCTAssertEqual(try old.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testLegacyCleanupRemovesOrphanedSidecarsAfterMigrationAndProtectsUnknownFiles() throws {
        let fm = FileManager.default

        // Case A: interrupted post-move cleanup (targetDB exists, old has only orphaned -wal/-shm/-journal)
        let baseA = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? fm.removeItem(at: baseA) }
        let pathsA = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseA)
        try Data("migrated-hk".utf8).write(to: pathsA.healthKitSqliteURL)
        let oldA = baseA.appendingPathComponent("healthkit_dir")
        try fm.createDirectory(at: oldA, withIntermediateDirectories: true)
        for suffix in ["-wal", "-shm", "-journal"] {
            try Data("orphan".utf8).write(to: oldA.appendingPathComponent("hk.sqlite" + suffix))
        }
        _ = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseA)
        XCTAssertFalse(fm.fileExists(atPath: oldA.path))
        XCTAssertEqual(try Data(contentsOf: pathsA.healthKitSqliteURL), Data("migrated-hk".utf8))

        // Case B: migrated targetDB + unknown non-SQLite file in legacy dir -> sidecars cleaned, unknown file preserved, Apple 5.1.3 excluded
        let baseB = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? fm.removeItem(at: baseB) }
        let pathsB = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseB)
        try Data("migrated-hk".utf8).write(to: pathsB.healthKitSqliteURL)
        let oldB = baseB.appendingPathComponent("healthkit_dir")
        try fm.createDirectory(at: oldB, withIntermediateDirectories: true)
        try Data("orphan".utf8).write(to: oldB.appendingPathComponent("hk.sqlite-wal"))
        let userFile = oldB.appendingPathComponent("keep_me.dat")
        try Data("preserve".utf8).write(to: userFile)
        _ = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseB)
        XCTAssertFalse(fm.fileExists(atPath: oldB.appendingPathComponent("hk.sqlite-wal").path))
        XCTAssertEqual(try Data(contentsOf: userFile), Data("preserve".utf8))
        XCTAssertEqual(try oldB.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)

        // Case C: dual-DB conflict -> neither DB is deleted and legacy dir remains excluded from backup
        let baseC = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? fm.removeItem(at: baseC) }
        let pathsC = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseC)
        try Data("new-hk".utf8).write(to: pathsC.healthKitSqliteURL)
        let oldC = baseC.appendingPathComponent("healthkit_dir")
        try fm.createDirectory(at: oldC, withIntermediateDirectories: true)
        try Data("old-hk".utf8).write(to: oldC.appendingPathComponent("hk.sqlite"))
        _ = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseC)
        XCTAssertEqual(try Data(contentsOf: pathsC.healthKitSqliteURL), Data("new-hk".utf8))
        XCTAssertEqual(try Data(contentsOf: oldC.appendingPathComponent("hk.sqlite")), Data("old-hk".utf8))
        XCTAssertEqual(try oldC.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testAppGraphWiresAllSevenScreenPortsAndTearsDownCleanly() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let native = FakeNativeCoreBridge()
        let location = SpyLocationSessionPort()
        let hkPort = SpyHealthKitPort()
        let spies = makeSpyScreenBundle()

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: native,
            locationSession: location,
            healthKit: hkPort,
            entitlements: StubOfflineRevenueCatPort(),
            redactor: StubRedactorPort(),
            screens: spies.bundle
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

        graph.atlasMap.loadAtlas()
        graph.activeRideHud.finishRide()
        graph.postRideSummary.confirmExport()
        graph.bulkImport.cancelImport()
        graph.privacyZone.loadZones()
        graph.bikeGarage.loadGarage()
        graph.paywall.refreshEntitlement(isRideActive: false)

        XCTAssertEqual(spies.atlas.loadCalls, 1)
        XCTAssertEqual(spies.ride.finishCalls, 1)
        XCTAssertEqual(spies.summary.confirmCalls, 1)
        XCTAssertEqual(spies.imports.cancelCalls, 1)
        XCTAssertEqual(spies.privacy.loadCalls, 1)
        XCTAssertEqual(spies.garage.loadCalls, 1)
        XCTAssertEqual(spies.paywall.refreshCalls, 1)

        graph.healthKit.purgeAllHealthKitData()
        XCTAssertTrue(hkPort.didPurge)
        let remoteId = await graph.entitlements.fetchRemoteCustomerIdIfOnline()
        XCTAssertNil(remoteId)
        XCTAssertEqual(
            graph.redactor.redactMessage("failed to open hk.sqlite"),
            "failed to open [REDACTED_HEALTHKIT_PHI]"
        )

        graph.close()
        XCTAssertTrue(graph.isClosed)
        XCTAssertTrue(native.isClosed)
        XCTAssertEqual(location.stopCallCount, 1)
        XCTAssertTrue(graph.allScreenPorts.allSatisfy(\.isCleared))
        graph.close()
        XCTAssertEqual(location.stopCallCount, 1)
    }

    func testRejectsIncompatibleNativeCoreABI() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let badNative = FakeNativeCoreBridge(
            snapshot: NativeCoreABISnapshot(
                recAbiVersion: 99,
                recH3PinMajor: 4,
                routeAbiVersion: 1,
                fogAbiVersion: 1,
                fogH3PinMajor: 4
            )
        )
        let spies = makeSpyScreenBundle()
        XCTAssertThrowsError(
            try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: badNative,
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: spies.bundle
            )
        ) { error in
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
        let cell = try liveBridge.latLngToCell(lat: 55.7539, lon: 37.6208, resolution: 10)
        let center = try liveBridge.cellToLatLng(cell)
        XCTAssertEqual(center.lat, 55.7539, accuracy: 0.0007)
        XCTAssertNotEqual(try liveBridge.cellToParent(cell, resolution: 6), cell)
        let fix = NativeTrackPoint(timestampMs: 1, lat: 55.7539, lon: 37.6208)
        XCTAssertEqual(try liveBridge.trackToCells([fix], resolution: 10), [cell])
        XCTAssertThrowsError(try liveBridge.cellToParent(0, resolution: 6))
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data("<gpx><trk><trkseg><trkpt lat=\"55.7539\" lon=\"37.6208\"/></trkseg></trk></gpx>".utf8).write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let input = try FileHandle(forReadingFrom: file)
        defer { try? input.close() }
        XCTAssertEqual(try liveBridge.parseImportTrack(fd: input.fileDescriptor, format: .gpx).points.first?.lat, fix.lat)
        XCTAssertThrowsError(try liveBridge.streamImportZip(fd: input.fileDescriptor))
        XCTAssertEqual(try input.offset(), 0)
        #if os(macOS)
        let archive = file.appendingPathExtension("zip")
        let activity = file.appendingPathExtension("GPX")
        let compressed = activity.appendingPathExtension("gz")
        try FileManager.default.copyItem(at: file, to: activity)
        defer {
            try? FileManager.default.removeItem(at: activity)
            try? FileManager.default.removeItem(at: compressed)
            try? FileManager.default.removeItem(at: archive)
        }
        let gzip = Process()
        gzip.executableURL = URL(fileURLWithPath: "/usr/bin/gzip")
        gzip.arguments = ["-k", activity.path]
        try gzip.run()
        gzip.waitUntilExit()
        XCTAssertEqual(gzip.terminationStatus, 0)
        let zip = Process()
        zip.executableURL = URL(fileURLWithPath: "/usr/bin/zip")
        zip.arguments = ["-qj", archive.path, activity.path, compressed.path]
        try zip.run()
        zip.waitUntilExit()
        XCTAssertEqual(zip.terminationStatus, 0)
        let archiveInput = try FileHandle(forReadingFrom: archive)
        defer { try? archiveInput.close() }
        let tracks = try liveBridge.streamImportZip(fd: archiveInput.fileDescriptor)
        XCTAssertEqual(tracks.count, 2)
        for track in tracks {
            XCTAssertEqual(track.format, .gpx)
            XCTAssertEqual(track.points.first?.lon, fix.lon)
        }
        XCTAssertEqual(try archiveInput.offset(), 0)
        #endif
        let snap = try liveBridge.abiSnapshot()
        XCTAssertTrue(snap.isCompatible)
        XCTAssertEqual(snap.recAbiVersion, 1)
        XCTAssertEqual(snap.recH3PinMajor, 4)
        XCTAssertEqual(snap.routeAbiVersion, 1)
        XCTAssertEqual(snap.fogAbiVersion, 1)
        XCTAssertEqual(snap.fogH3PinMajor, 4)
    }
}
