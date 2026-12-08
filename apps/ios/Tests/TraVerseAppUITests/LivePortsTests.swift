import Foundation
import TraVerseDesignSystem
import MapFogEngine
import ZIPFoundation
import XCTest
import TraVerseAppCore
@testable import TraVerseAppUI

private struct ThreadCheckingBridge: NativeCoreBridging {
    var verifyEligiblePoints: @Sendable ([NativeTrackPoint]) -> Void = { _ in }
    let core: DlopenNativeCoreBridge
    func abiSnapshot() throws -> NativeCoreABISnapshot { try core.abiSnapshot() }
    func close() { core.close() }
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack {
        XCTAssertFalse(Thread.isMainThread)
        return try core.parseImportTrack(fd: fd, format: format)
    }
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] {
        XCTAssertFalse(Thread.isMainThread)
        return try core.streamImportZip(fd: fd)
    }
    func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] {
        try core.eligibleImportSegments(points, elevationProvider: elevationProvider)
    }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
        XCTAssertFalse(Thread.isMainThread)
        verifyEligiblePoints(points)
        return try core.trackToCells(points, resolution: resolution)
    }
}

private actor StorageProbe: AtlasRideStorage {
    private var seen = Set<String>()

    func hasExternalWorkout(_ id: UUID) -> Bool { seen.contains(id.uuidString) }

    func ingestHealthKitRide(json: String) throws -> Int? {
        let ride = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        let source = try XCTUnwrap(ride["provenance"] as? [String: Any])
        XCTAssertEqual(source["socialVisibilityEligible"] as? Bool, false)
        XCTAssertEqual(source["sourceProvider"] as? String, "APPLE_HEALTHKIT")
        let externalID = try XCTUnwrap(source["externalSourceId"] as? String)
        guard seen.insert(externalID).inserted else { return nil }
        return try XCTUnwrap(ride["unlockedHexIds"] as? [NSNumber]).count
    }

    func exportAtlasEntries(from mainDatabase: URL) -> [String: String] {
        ["manifest.json": "{}", "rides.json": "[]", "bikes.json": "[]", "privacy_zones.json": "[]"]
    }

    func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) throws -> Int {
        XCTAssertEqual(entries, exportAtlasEntries(from: mainDatabase))
        return 0
    }
}

final class LivePortsTests: XCTestCase {
    func bridge() throws -> DlopenNativeCoreBridge {
        guard let path = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"] else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run native integration tests")
        }
        return try DlopenNativeCoreBridge(libraryPath: path)
    }

    @MainActor
    func testImportComputesResolutionTenCellsOffMainThread() async throws {
        let core = try bridge()
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".gpx")
        defer { try? FileManager.default.removeItem(at: file) }
        try Data("<gpx><trk><trkseg><trkpt lat=\"55.75\" lon=\"37.62\"/></trkseg></trk></gpx>".utf8).write(to: file)
        let expected = try core.latLngToCell(lat: 55.75, lon: 37.62, resolution: 10)
        let adapter = NativeActivityImportAdapter(nativeCore: ThreadCheckingBridge(core: core)) { tracks in
            XCTAssertFalse(Thread.isMainThread)
            XCTAssertEqual(tracks.first?.cells, [expected])
        }
        let result = try await adapter.startImport(fileURLs: [file])
        XCTAssertEqual(result.queuedFileCount, 1)
    }
    func testImportUnlocksOnlyCyclingPrefixBeforeMotorizedTailAndTeleport() async throws {
        let core = try bridge()
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".gpx")
        defer { try? FileManager.default.removeItem(at: file) }
        let samples = [(0.0, "00"), (0.001, "20"), (0.0031, "30"), (0.0052, "40"), (0.0073, "50"), (1.0, "51")]
        let points = samples.map { lat, seconds in
            "<trkpt lat=\"\(lat)\" lon=\"0\"><time>2025-01-01T00:00:\(seconds)Z</time></trkpt>"
        }.joined()
        try Data("<gpx><trk><trkseg>\(points)</trkseg></trk></gpx>".utf8).write(to: file)
        let expected = try samples.prefix(2).map { try core.latLngToCell(lat: $0.0, lon: 0, resolution: 10) }
        let rejected = try samples.dropFirst(2).map { try core.latLngToCell(lat: $0.0, lon: 0, resolution: 10) }
        let bridge = ThreadCheckingBridge(verifyEligiblePoints: { points in
            XCTAssertEqual(points.map(\.lat), [0.0, 0.001])
        }, core: core)
        let descending: NativeElevationProvider = { lat, _ in 500 - lat * 111_200 * 0.05 }
        for provider in [nil, descending] {
            let adapter = NativeActivityImportAdapter(nativeCore: bridge, elevationProvider: provider) { tracks in
                let cells = Set(try XCTUnwrap(tracks.first).cells)
                XCTAssertTrue(cells.isSuperset(of: expected))
                XCTAssertTrue(cells.isDisjoint(with: rejected))
                XCTAssertEqual(tracks.first?.track.points.count, 6)
            }
            let result = try await adapter.startImport(fileURLs: [file])
            XCTAssertGreaterThan(try XCTUnwrap(result.completedHexCount), 0)
        }
    }

    func testImportRejectsSustainedFastTrackWithoutDEM() async throws {
        try await checkSustainedImport(elevationProvider: nil, shouldUnlock: false)
    }

    func testImportUsesDEMToDistinguishFlatRoadFromDescent() async throws {
        try await checkSustainedImport(elevationProvider: { _, _ in 500 }, shouldUnlock: false)
        try await checkSustainedImport(elevationProvider: { lat, _ in 500 - lat * 111_200 * 0.05 }, shouldUnlock: true)
    }

    private func checkSustainedImport(elevationProvider: NativeElevationProvider?, shouldUnlock: Bool) async throws {
        let core = try bridge()
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".gpx")
        defer { try? FileManager.default.removeItem(at: file) }
        let latitudes = [0.0, 0.001375, 0.002750, 0.004125, 0.005500]
        let points = zip(latitudes, ["00", "10", "20", "30", "40"]).map { lat, seconds in
            "<trkpt lat=\"\(lat)\" lon=\"0\"><time>2025-01-01T00:00:\(seconds)Z</time></trkpt>"
        }.joined()
        try Data("<gpx><trk><trkseg>\(points)</trkseg></trk></gpx>".utf8).write(to: file)
        let slowReference = latitudes.enumerated().map { index, lat in
            NativeTrackPoint(timestampMs: Int64(index + 1) * 30_000, lat: lat, lon: 0)
        }
        let expected = try core.trackToCells(slowReference, resolution: 10)
        XCTAssertFalse(expected.isEmpty)
        let adapter = NativeActivityImportAdapter(nativeCore: core, elevationProvider: elevationProvider) { tracks in
            XCTAssertEqual(try XCTUnwrap(tracks.first).cells, shouldUnlock ? expected : [])
        }
        let result = try await adapter.startImport(fileURLs: [file])
        XCTAssertEqual(result.queuedFileCount, 1)
    }

    private func writePack(at source: URL, data: Data) throws -> Data {
        try FileManager.default.createDirectory(at: source, withIntermediateDirectories: true)
        let sha = AtlasBackupPreconditionValidator.sha256Hex(of: data)
        var artifacts: [String: Any] = [:]
        for (key, name) in [("basemap_pmtiles", "basemap.pmtiles"), ("routing_tar", "routing.tar"), ("hex_index_bin_zst", "hex_index.bin.zst")] {
            artifacts[key] = ["filename": name, "bytes": data.count, "sha256": sha]
            try data.write(to: source.appendingPathComponent(name))
        }
        let manifest: [String: Any] = ["schema_version": 1, "pack_id": "moscow", "artifacts": artifacts]
        let bytes = try JSONSerialization.data(withJSONObject: manifest, options: .sortedKeys)
        try bytes.write(to: source.appendingPathComponent("manifest.json"))
        return bytes
    }

    func testRegionPackKeepsWALReserveAndInstalledPackOnENOSPC() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: base) }
        let source = base.appendingPathComponent("source")
        let root = base.appendingPathComponent("region_packs")
        let active = root.appendingPathComponent("moscow")
        try FileManager.default.createDirectory(at: active, withIntermediateDirectories: true)
        let marker = active.appendingPathComponent("previous")
        try Data([1]).write(to: marker)
        let data = Data(repeating: 1, count: 512)
        let manifest = try writePack(at: source, data: data)
        let stage = root.appendingPathComponent(".partial-" + AtlasBackupPreconditionValidator.sha256Hex(of: manifest))
        let stagedTar = data.count + 1024
        let required = Int64(150 * 1024 * 1024 + manifest.count + stagedTar + 3 * data.count)
        let low = LiveRegionPackDownloadAdapter(root: root, sources: ["moscow": source], availableCapacity: { _ in required - 1 })
        do {
            _ = try await low.resumeDownload(packName: "moscow")
            XCTFail("Installed without the GPS WAL reserve")
        } catch { XCTAssertEqual((error as? POSIXError)?.code, .ENOSPC) }
        XCTAssertFalse(FileManager.default.fileExists(atPath: stage.path))
        XCTAssertEqual(try Data(contentsOf: marker), Data([1]))

        let first = stage.appendingPathComponent("basemap.pmtiles")
        let interrupted = LiveRegionPackDownloadAdapter(root: root, sources: ["moscow": source], availableCapacity: { _ in
            FileManager.default.fileExists(atPath: first.path) ? 150 * 1024 * 1024 : required
        })
        do {
            _ = try await interrupted.resumeDownload(packName: "moscow")
            XCTFail("Continued after available capacity fell to the WAL reserve")
        } catch { XCTAssertEqual((error as? POSIXError)?.code, .ENOSPC) }
        XCTAssertEqual(try Data(contentsOf: first), data)
        XCTAssertFalse(FileManager.default.fileExists(atPath: stage.appendingPathComponent("routing.tar").path))
        XCTAssertEqual(try Data(contentsOf: marker), Data([1]))

        let resumed = LiveRegionPackDownloadAdapter(root: root, sources: ["moscow": source],
            availableCapacity: { _ in required - Int64(data.count) })
        let result = try await resumed.resumeDownload(packName: "moscow")
        XCTAssertTrue(result.isComplete)
        XCTAssertEqual(try Data(contentsOf: active.appendingPathComponent("routing.tar")), data)
    }

    func testRegionPackRejectsDamagedArtifactThenResumes() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: base) }
        let source = base.appendingPathComponent("source")
        let destination = base.appendingPathComponent("region_packs")
        let data = Data("region".utf8)
        _ = try writePack(at: source, data: data)
        let routing = source.appendingPathComponent("routing.tar")
        try Data("broken".utf8).write(to: routing)
        let adapter = LiveRegionPackDownloadAdapter(root: destination, sources: ["moscow": source])
        do {
            _ = try await adapter.resumeDownload(packName: "moscow")
            XCTFail("Accepted corrupted routing data")
        } catch { }
        XCTAssertFalse(FileManager.default.fileExists(atPath: destination.appendingPathComponent("moscow").path))
        try data.write(to: routing)
        let installed = try await adapter.resumeDownload(packName: "moscow")
        XCTAssertTrue(installed.isComplete)
        XCTAssertEqual(try Data(contentsOf: destination.appendingPathComponent("moscow/routing.tar")), data)
    }
    func testExportSplitsAtZoneAndEscapesRouteTitle() async throws {
        let adapter = LiveRouteGpxExportAdapter(nativeCore: try bridge(), plannedRoute: {
            [NativeTrackPoint(timestampMs: 1, lat: 0, lon: -0.02), NativeTrackPoint(timestampMs: 2, lat: 0, lon: 0.02)]
        }, activeZones: { [NativeCircle(lat: 0, lon: 0, radiusMeters: 500)] })
        let result = try await adapter.exportSharedGpx(title: "A & B", source: .plannedRoute)
        defer { try? FileManager.default.removeItem(at: result.fileURL) }
        let xml = try String(contentsOf: result.fileURL)
        XCTAssertTrue(xml.contains("A &amp; B"))
        XCTAssertEqual(xml.components(separatedBy: "<trkseg>").count - 1, 2)
    }
    func testPersonalBikeComputerKeepsStartWhileSharingMasksIt() async throws {
        let home = NativeTrackPoint(timestampMs: 1, lat: 0.00001, lon: -0.00001)
        let outside = NativeTrackPoint(timestampMs: 2, lat: 0, lon: 0.02)
        let adapter = LiveRouteGpxExportAdapter(nativeCore: try bridge(), plannedRoute: { [home, outside] },
            activeZones: { [NativeCircle(lat: 0, lon: 0, radiusMeters: 500)] })
        let personal = try await adapter.exportPlannedRouteGpx(routeTitle: "Garmin")
        defer { try? FileManager.default.removeItem(at: personal.fileURL) }
        let start = #"<trkpt lat="0.0000100" lon="-0.0000100"/>"#
        XCTAssertTrue(try String(contentsOf: personal.fileURL).contains(start))
        for source in [SharedGpxSource.plannedRoute, .completedRide([home, outside])] {
            let shared = try await adapter.exportSharedGpx(title: "Ride", source: source)
            defer { try? FileManager.default.removeItem(at: shared.fileURL) }
            XCTAssertFalse(try String(contentsOf: shared.fileURL).contains(start))
        }
    }

    func testLogicalBackupWithChecksumAndAndroidArchiveWithoutSidecar() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        defer { try? FileManager.default.removeItem(at: base) }
        let adapter = LiveAtlasBackupAdapter(storage: StorageProbe())
        let backup = try await adapter.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: base)
        let archive = try Archive(url: backup.archiveURL, accessMode: .read)
        XCTAssertTrue(Set(["manifest.json", "rides.json", "bikes.json", "privacy_zones.json"]).isSubset(of: Set(archive.map(\.path))))
        XCTAssertNil(archive["main.sqlite"])
        let sidecar = backup.archiveURL.appendingPathExtension("sha256")
        XCTAssertEqual(try String(contentsOf: sidecar), backup.sha256Hex)
        try FileManager.default.removeItem(at: sidecar)
        let restore = try await adapter.restoreAtlasZip(archiveURL: backup.archiveURL, mainSqliteURL: paths.mainSqliteURL)
        XCTAssertEqual(restore.restoredRideCount, 0)
        do {
            _ = try await adapter.exportAtlasZip(mainSqliteURL: paths.healthKitSqliteURL, destinationDirectoryURL: base)
            XCTFail("Accepted HealthKit database")
        } catch { XCTAssertEqual(error as? TraVerseAtlasBackupError, .healthKitPhiPathForbidden) }
    }
    func testRepeatedHealthKitImportSkipsPreviouslyStoredWorkoutBeforeReadingRoute() async throws {
        actor Store: CyclingWorkoutReading {
            let id = UUID()
            private(set) var routeReads = 0

            func authorizedCyclingWorkouts() async throws -> [CyclingWorkout] {
                [CyclingWorkout(id: id, startMs: 1, endMs: 2, distance: 0) { await self.readRoute() }]
            }

            func readRoute() -> [NativeTrackPoint] {
                routeReads += 1
                return [NativeTrackPoint(timestampMs: 1, lat: 55.75, lon: 37.62)]
            }
        }
        let store = Store()
        let adapter = LiveHealthKitImportAdapter(store: store, storage: StorageProbe(), nativeCore: try bridge(), riderID: TraVerseUuidV7Generator.generate())
        let result = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(result, HealthKitImportResult(importedRideCount: 1, unlockedHexCount: 1))
        let repeatImport = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(repeatImport, HealthKitImportResult(importedRideCount: 0, unlockedHexCount: 0))
        let reads = await store.routeReads
        XCTAssertEqual(reads, 1)
    }
    func testStyleUsesInstalledMoscowTilesAndThemePalette() throws {
        for mode in TvThemeMode.allCases {
            let theme = TvTheme.resolve(mode)
            let url = URL(fileURLWithPath: "/tmp/region_packs/moscow/basemap.pmtiles")
            let json = try OfflineAtlasStyle.json(basemap: url, theme: theme, relief: true)
            let style = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
            let sources = try XCTUnwrap(style["sources"] as? [String: [String: String]])
            XCTAssertEqual(sources["basemap"]?["url"], "pmtiles://" + url.absoluteString)
            XCTAssertTrue(json.contains("© OpenStreetMap contributors"))
            let layers = try XCTUnwrap(style["layers"] as? [[String: Any]])
            XCTAssertEqual(layers.first { $0["id"] as? String == "buildings-3d" }?["type"] as? String, "fill-extrusion")
            XCTAssertTrue(json.contains(theme.rawColors.surfaceBase.hex))
        }
    }
    func testStandaloneGzipAndZipUseNativeFITParser() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: base) }
        let compressed = base.appendingPathComponent("activity.fit.gz")
        // Gzipped output of the SDK's build_synthetic_fit(true, true) fixture.
        let fixture = "H4sIAAAAAAAC/+NTMOGIZWBg0HPzDKk75QBkMTAzMrUwMbVwcLAzKDCc4A+uzCvJcA8IdmRgEGJgZGVkYGRKYmAQYWD5y9LGwNLKyNIKVMzIwMzA1HB3h7Poz3DVg/51nMVcq3afOZokEKG6qbKOs4JLUMk4fyoA/o0/O20AAAA="
        try XCTUnwrap(Data(base64Encoded: fixture)).write(to: compressed)
        let archive = base.appendingPathComponent("activities.zip")
        try Archive(url: archive, accessMode: .create).addEntry(with: compressed.lastPathComponent, relativeTo: base)
        let adapter = NativeActivityImportAdapter(nativeCore: ThreadCheckingBridge(core: try bridge())) { activities in
            XCTAssertEqual(activities.map { $0.track.points.count }, [2, 2])
            XCTAssertTrue(activities.allSatisfy { !$0.cells.isEmpty })
        }
        let result = try await adapter.startImport(fileURLs: [compressed, archive])
        XCTAssertEqual(result.queuedFileCount, 2)
    }
    @MainActor
    func testViewportRejectsExternalTilePathAndRecreatesMaskAfterResize() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let installed = root.appendingPathComponent("moscow")
        try FileManager.default.createDirectory(at: installed, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        try Data().write(to: installed.appendingPathComponent("basemap.pmtiles"))
        let center = RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
        XCTAssertThrowsError(try LiveMapLibreViewportProvider(installedPack: installed, regionPacksRoot: root.appendingPathComponent("other"),
            route: [], cells: [], center: center))
        let provider = try LiveMapLibreViewportProvider(installedPack: installed, regionPacksRoot: root, route: [], cells: [], center: center)
        let controller = try provider.makeController()
        let box = GeoBoundingBox(minLat: 55.74, maxLat: 55.76, minLon: 37.61, maxLon: 37.63)
        let cells = [FogCellInput(cellId: 1, parentBucketId: 1, centerLat: center.latDeg, centerLon: center.lonDeg)]
        let snapshot = try OffscreenFogSnapshotRenderer().renderSnapshot(maskedCells: cells, maskedCorridors: [], viewport: box, zoom: 14)
        XCTAssertTrue(controller.updateFogGeometry(buffer: snapshot.geometry, dirtyRegion: box, viewportPixels: (100, 200)))
        controller.invalidateVisibilityMask()
        XCTAssertTrue(controller.updateFogGeometry(buffer: snapshot.geometry, dirtyRegion: box, viewportPixels: (200, 300)))
        XCTAssertEqual(controller.latestVisibilityMaskDescriptor?.width, 100)
    }

    @MainActor
    func testHealthKitImportUpdatesAlreadyOpenFogViewport() async throws {
        struct Import: TraVerseHealthKitImportPort {
            func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult {
                HealthKitImportResult(importedRideCount: 1, unlockedHexCount: 1)
            }
        }
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let pack = root.appendingPathComponent("moscow")
        try FileManager.default.createDirectory(at: pack, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        try Data().write(to: pack.appendingPathComponent("basemap.pmtiles"))
        let map = try LiveMapLibreViewportProvider(installedPack: pack, regionPacksRoot: root, route: [], cells: [],
            center: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62))
        let viewport = try map.openViewport()
        let box = GeoBoundingBox(minLat: 55.74, maxLat: 55.76, minLon: 37.61, maxLon: 37.63)
        let generation = try viewport.submit(bounds: box, zoom: 15, pitch: 0)
        let before = try XCTUnwrap(viewport.controller.waitLatestGeometry(minGenerationId: generation))
        XCTAssertEqual(before.culledCellCount, 0)
        _ = viewport.controller.updateFogGeometry(buffer: before, dirtyRegion: box)
        let core = try bridge()
        let cell = try core.latLngToCell(lat: 55.75, lon: 37.62, resolution: 10)
        let store = TraVerseUiStore(mapViewportProvider: map, refreshMapCells: {
            try await map.reloadExploredCells(nativeCore: core) { [cell] }
        }, healthKitImportPort: Import())
        await store.requestHealthKitImport()
        let after = try XCTUnwrap(viewport.controller.waitLatestGeometry(minGenerationId: generation + 1))
        XCTAssertEqual(after.culledCellCount, 1)
        XCTAssertTrue(viewport.controller.updateFogGeometry(buffer: after, dirtyRegion: box))
        let refreshed = expectation(description: "Manual Territory refresh clears revoked cells")
        let manualStore = TraVerseUiStore(mapViewportProvider: map, refreshMapCells: {
            try await map.reloadExploredCells(nativeCore: core) { [] }
            refreshed.fulfill()
        })
        manualStore.refreshTerritory()
        await fulfillment(of: [refreshed], timeout: 5)
        let cleared = try XCTUnwrap(viewport.controller.waitLatestGeometry(minGenerationId: after.generationId + 1))
        XCTAssertEqual(cleared.culledCellCount, 0)
    }

    func testRestoreRejectsHealthKitEntryEvenWithValidChecksum() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let file = root.appendingPathComponent("main.sqlite")
        let original = Data("existing".utf8)
        try original.write(to: file)
        let zip = root.appendingPathComponent("archive.zip")
        let writer = try Archive(url: zip, accessMode: .create)
        try writer.addEntry(with: "main.sqlite", relativeTo: root)
        try writer.addEntry(with: "hk.sqlite", fileURL: file)
        let digest = AtlasBackupPreconditionValidator.sha256Hex(of: try Data(contentsOf: zip))
        try Data(digest.utf8).write(to: zip.appendingPathExtension("sha256"))
        do {
            _ = try await LiveAtlasBackupAdapter(storage: StorageProbe()).restoreAtlasZip(archiveURL: zip, mainSqliteURL: file)
            XCTFail("Accepted archive containing hk.sqlite")
        } catch { }
        XCTAssertEqual(try Data(contentsOf: file), original)
    }
}
