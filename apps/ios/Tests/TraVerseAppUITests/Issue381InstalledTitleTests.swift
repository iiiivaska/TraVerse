import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class Issue381InstalledTitleTests: XCTestCase {
    private let id = "qa-region"
    private let title = "Тестовый регион и окрестности"

    private func manifest(_ pack: String, version: String = "v1") throws -> Data {
        try JSONSerialization.data(withJSONObject: [
            "schema_version": 1, "pack_id": pack, "pack_version": version, "graph_epoch_id": "epoch-a",
        ], options: .sortedKeys)
    }

    private func entry(_ data: Data, label: String? = nil, epoch: String = "epoch-a") -> RegionPackCatalogEntry {
        RegionPackCatalogEntry(
            packId: id, displayName: label ?? title,
            bbox: .init(minLon: 10, minLat: 20, maxLon: 11, maxLat: 21), totalBytes: 1, hexCount: 1,
            manifestPath: "packs/\(id)/v1/manifest.json",
            manifestSha256: AtlasBackupPreconditionValidator.sha256Hex(of: data), epoch: epoch
        )
    }

    func testOfflineCacheAndAbsentOrUnusableMetadata() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let dir = root.appendingPathComponent(id)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let data = try manifest(id)
        try data.write(to: dir.appendingPathComponent("manifest.json"))
        let cache = root.appendingPathComponent(".catalog-cache.json")
        let client = RegionPackCatalogClient(baseURL: nil, cacheFileURL: cache)
        let absent = try await client.loadCachedCatalog()
        XCTAssertNil(absent)
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: nil), "Офлайн-карта")
        let catalog = RegionPackCatalog(schemaVersion: 1, generatedAt: "2027-01-01T00:00:00Z", packs: [entry(data)])
        try JSONEncoder().encode(catalog).write(to: cache)
        let offline = try await client.fetchCatalog()
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: offline.packs.first), title)
        for label in [id, "  ", "строка\nвторая"] {
            XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: entry(data, label: label)), "Офлайн-карта")
        }
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: id), id)
        try Data([0xff]).write(to: cache, options: .atomic)
        let corrupt = try? await client.loadCachedCatalog()
        XCTAssertNil(corrupt)
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: corrupt?.packs.first), "Офлайн-карта")
    }

    func testLateEntryAfterSwitchOrSameIDReplacement() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let dir = root.appendingPathComponent(id)
        let other = root.appendingPathComponent("qa-other")
        for path in [dir, other] { try FileManager.default.createDirectory(at: path, withIntermediateDirectories: true) }
        let file = dir.appendingPathComponent("manifest.json")
        let data = try manifest(id)
        let stale = entry(data)
        try data.write(to: other.appendingPathComponent("manifest.json"))
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: other, entry: stale), "Офлайн-карта")
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: stale), "Офлайн-карта")
        try data.write(to: file)
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: entry(data, epoch: "old")), "Офлайн-карта")
        var repacked = data
        repacked.append(0x20)
        try repacked.write(to: file, options: .atomic)
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: stale), "Офлайн-карта")
        XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: entry(repacked)), title)
        for changed in [try manifest(id, version: "v2"), try manifest("qa-other"), Data([0xff])] {
            try changed.write(to: file, options: .atomic)
            XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: stale), "Офлайн-карта")
            XCTAssertEqual(RegionPackDisplayNameResolver.installedTitle(in: dir, entry: entry(changed)), "Офлайн-карта")
        }
    }

    @MainActor
    func testAtlasTitleWaitsForCurrentSourceAndIgnoresLateFrames() async throws {
        final class Frame: AtlasTitleRenderSource {
            let isAtlasMapVisible = true
            var atlasBasemapURL: URL?
        }

        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let a = root.appendingPathComponent("qa-a")
        let b = root.appendingPathComponent("qa-b")
        for pack in [a, b] {
            try FileManager.default.createDirectory(at: pack, withIntermediateDirectories: true)
            try Data([1]).write(to: pack.appendingPathComponent("basemap.pmtiles"))
        }
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
        let frame = Frame()
        _ = provider.beginAtlasPitch(on: frame, settings: store.makeMapViewportContext(for: .atlasCorridor))
        var titles: [String] = []
        let pending = "Офлайн-карта"

        try provider.mountInstalledPack(a)
        let sourceA = try XCTUnwrap(provider.basemap)
        frame.atlasBasemapURL = try XCTUnwrap(URL(string: "pmtiles://" + sourceA.absoluteString))
        provider.presentAtlasTitle("A") { titles.append($0) }
        XCTAssertEqual(titles, [pending])
        let first = try XCTUnwrap(provider.confirmAtlasSource(on: frame))
        await first.value
        XCTAssertEqual(titles, [pending, "A"])

        try provider.mountInstalledPack(b)
        let sourceB = try XCTUnwrap(provider.basemap)
        provider.presentAtlasTitle("B") { titles.append($0) }
        XCTAssertNil(provider.confirmAtlasSource(on: frame))
        XCTAssertEqual(titles, [pending, "A", pending])
        frame.atlasBasemapURL = try XCTUnwrap(URL(string: "pmtiles://" + sourceB.absoluteString))
        let second = try XCTUnwrap(provider.confirmAtlasSource(on: frame))
        await second.value
        XCTAssertEqual(titles, [pending, "A", pending, "B"])

        try provider.mountInstalledPack(a)
        provider.presentAtlasTitle("A") { titles.append($0) }
        frame.atlasBasemapURL = URL(string: "pmtiles://" + sourceA.absoluteString)
        let queued = try XCTUnwrap(provider.confirmAtlasSource(on: frame))
        provider.unmountInstalledPack()
        await queued.value
        XCTAssertNil(provider.confirmAtlasSource(on: frame))
        XCTAssertEqual(titles, [pending, "A", pending, "B", pending])
    }

    @MainActor
    func testLiveSelectionDoesNotRestoreUnverifiedRowTitleOrChangeTheLookupKey() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil)
        let item = entry(try manifest(id), label: "Previous catalog label")
        store.configureRegionPackCatalog(entries: [item], installedPackIds: [id], activePackId: id)
        store.onActivateManagedRegionPack = { [weak store] _ in
            store?.atlasMap.locationTitle = "Офлайн-карта"
            return true
        }
        await store.activateManagedRegionPack(packId: id)
        XCTAssertEqual(store.atlasMap.locationTitle, "Офлайн-карта")
        XCTAssertEqual(store.atlasMap.activePackName, item.displayName)
        XCTAssertEqual(store.regionPackManager.activePackId, id)
        XCTAssertNil(store.regionPackManager.homePackId)
    }
}
