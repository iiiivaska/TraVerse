import CryptoKit
import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

private final class ReleaseTransport: URLProtocol {
    static let lock = NSLock()
    static var serve: ((URLRequest) throws -> Data)?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        do {
            guard let handler = Self.lock.withLock({ Self.serve }), let url = request.url, let client else {
                throw URLError(.unsupportedURL)
            }
            let bytes = try handler(request)
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
                                           headerFields: ["Content-Length": String(bytes.count)])!
            client.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            for i in stride(from: 0, to: bytes.count, by: 65536) {
                client.urlProtocol(self, didLoad: bytes.subdata(in: i..<min(i + 65536, bytes.count)))
            }
            client.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
}

private final class Releases: @unchecked Sendable {
    private let root = FileManager.default.temporaryDirectory.standardizedFileURL
        .appendingPathComponent(UUID().uuidString, isDirectory: true)
    let source: URL
    let shared: URL
    let install: URL
    let id = "ru-mow-moscow"
    let base = URL(string: "https://qa.invalid/")!
    private let lock = NSLock()
    private var label = "A10"
    private var requests: [String] = []
    private var intercept: ((String) throws -> Data?)?
    func interceptNext(_ body: @escaping (String) throws -> Data?) { lock.withLock { intercept = body } }
    var paths: [String] { lock.withLock { requests } }

    init() throws {
        source = root.appendingPathComponent("catalogs", isDirectory: true)
        shared = root.appendingPathComponent("transport", isDirectory: true)
        install = root.appendingPathComponent("installed", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: install, withIntermediateDirectories: true)
            try Issue381ReleaseFixtures.write(packID: id, catalogs: source, transport: shared)
        } catch {
            try? FileManager.default.removeItem(at: root)
            throw error
        }
        ReleaseTransport.lock.withLock {
            ReleaseTransport.serve = { [weak self] request in
                guard let self, let url = request.url, request.httpMethod == "GET",
                      url.absoluteString.hasPrefix(self.base.absoluteString) else { throw URLError(.unsupportedURL) }
                let key = String(url.absoluteString.dropFirst(self.base.absoluteString.count))
                let chosen = self.lock.withLock { self.requests.append(key); return self.label }
                if let body = self.lock.withLock({ self.intercept }), let bytes = try body(key) { return bytes }
                guard chosen != "offline", !key.contains("..") else { throw URLError(.notConnectedToInternet) }
                if key == "catalog.json" {
                    return try Data(contentsOf: self.catalogURL(chosen))
                }
                let folder = chosen == "B11" || chosen == "legacy-B" ? "B" : "A"
                let entry = try self.catalog(chosen).packs[0]
                guard (key as NSString).deletingLastPathComponent == (entry.manifestPath as NSString).deletingLastPathComponent,
                      ["manifest.json", "routing.tar", "basemap.pmtiles", "hex_index.bin.zst"].contains((key as NSString).lastPathComponent)
                else { throw URLError(.unsupportedURL) }
                return try Data(contentsOf: self.shared.appendingPathComponent(folder + "/" + key), options: .mappedIfSafe)
            }
        }
    }

    func close() throws {
        ReleaseTransport.lock.withLock { ReleaseTransport.serve = nil }
        try FileManager.default.removeItem(at: root)
    }

    func select(_ release: String) {
        lock.withLock { label = release; requests = []; intercept = nil }
    }

    private func catalogURL(_ label: String) -> URL {
        label == "legacy-B" ? shared.appendingPathComponent("B/catalog.json")
            : source.appendingPathComponent(label + "/catalog.json")
    }

    func catalog(_ release: String) throws -> RegionPackCatalog {
        try RegionPackCatalog.decodeAndValidate(from: Data(contentsOf: catalogURL(release)))
    }

    var installedHash: String {
        guard let bytes = try? Data(contentsOf: install.appendingPathComponent(id + "/manifest.json")) else { return "missing" }
        return SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
    }

    func loader(channel: String = "qa381") -> LiveRegionPackDownloadAdapter {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [ReleaseTransport.self]
        config.urlCache = nil
        let session = URLSession(configuration: config)
        let client = RegionPackCatalogClient(baseURL: base, cacheFileURL: install.appendingPathComponent(".catalog.json"),
                                             session: session, releaseChannel: channel)
        return LiveRegionPackDownloadAdapter(root: install, catalogClient: client, session: session)
    }
}

final class Issue381ReleaseTests: XCTestCase {
    @MainActor
    func testRetryCannotReplaceAnInstalledReleaseWithoutConsent() async throws {
        let fixture = try Releases()
        defer { try? fixture.close() }
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil,
                                    regionPackDownloadPort: fixture.loader())
        let a = try fixture.catalog("A10")
        store.configureRegionPackCatalog(entries: a.packs, installedPackIds: [], activePackId: nil)
        await store.downloadManagedRegionPack(packId: fixture.id)
        XCTAssertEqual(fixture.installedHash, a.packs[0].manifestSha256)
        XCTAssertEqual(store.regionPackManager.activePackId, fixture.id)
        let home = store.regionPackManager.homePackId
        fixture.select("B11")
        store.configureRegionPackCatalog(entries: try fixture.catalog("B11").packs,
                                         installedPackIds: [fixture.id], activePackId: fixture.id)
        await store.retryRegionPackDownload()
        XCTAssertEqual(fixture.installedHash, a.packs[0].manifestSha256)
        XCTAssertFalse(fixture.paths.contains { $0.hasSuffix("/manifest.json") })
        XCTAssertEqual(store.regionPackManager.activePackId, fixture.id)
        XCTAssertEqual(store.regionPackManager.homePackId, home)
    }
}

extension Issue381ReleaseTests {
    func testReleaseWireRejectsNonCanonicalOrUnboundNumbers() throws {
        let fixture = try Releases()
        defer { try? fixture.close() }
        _ = try fixture.catalog("legacy")
        for (file, key, value) in [("A10", "release_seq", "10"), ("A12", "rollback_from_seq", "11")] {
            let text = try String(contentsOf: fixture.source.appendingPathComponent(file + "/catalog.json"), encoding: .utf8)
            let field = "\"\(key)\": \(value)"
            XCTAssertTrue(text.contains(field))
            for bad in ["null", "true", "\"10\"", "0", "-1", "10.0", "1e1", "2147483648"] {
                let body = text.replacingOccurrences(of: field, with: "\"\(key)\": \(bad)")
                XCTAssertThrowsError(try RegionPackCatalog.decodeAndValidate(from: Data(body.utf8)), "\(key)=\(bad)")
            }
        }
        let text = try String(contentsOf: fixture.source.appendingPathComponent("A12/catalog.json"), encoding: .utf8)
        let missing = text.replacingOccurrences(of: "\"release_seq\": 12,", with: "")
        XCTAssertThrowsError(try RegionPackCatalog.decodeAndValidate(from: Data(missing.utf8)))
        let invalid = text.replacingOccurrences(of: "\"rollback_from_seq\": 11", with: "\"rollback_from_seq\": 12")
        XCTAssertThrowsError(try RegionPackCatalog.decodeAndValidate(from: Data(invalid.utf8)))
    }
}

extension Issue381ReleaseTests {
    @MainActor
    func testOrdinaryLoaderCannotBypassAnInstalledRelease() async throws {
        let fixture = try Releases()
        defer { try? fixture.close() }
        let loader = fixture.loader()
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil, regionPackDownloadPort: loader)
        let a = try fixture.catalog("A10")
        store.configureRegionPackCatalog(entries: a.packs, installedPackIds: [], activePackId: nil)
        await store.downloadManagedRegionPack(packId: fixture.id)
        XCTAssertEqual(fixture.installedHash, a.packs[0].manifestSha256)
        fixture.select("B11")
        do {
            _ = try await loader.resumeDownload(packName: fixture.id)
            XCTFail("Replacement needs pinned consent")
        } catch { }
        XCTAssertEqual(fixture.installedHash, a.packs[0].manifestSha256)
        XCTAssertFalse(fixture.paths.contains { $0.hasSuffix("/manifest.json") })
    }
}

extension Issue381ReleaseTests {
    @MainActor
    func testManagerPinsConsentAndOnlyExplicitRollbackRestoresEarlierContent() async throws {
        let f = try Releases()
        defer { try? f.close() }
        let quota = IosKeychainQuotaStore(backing: InMemoryKeychainBackingStore(), clock: { 1_800_000_000_000 })
        try quota.switchHomeRegionPack(accessState: .free, newPackId: "ru-mos-region")
        try quota.switchHomeRegionPack(accessState: .free, newPackId: f.id)
        let db = try SqliteAtlasMainStore(mainSqliteURL: f.install.appendingPathComponent("main.sqlite"))
        defer { db.close() }
        let (ride, cells) = try seedRide(db)
        let a = try f.catalog("A10").packs[0]
        let b = try f.catalog("B11").packs[0]
        var activations: [String] = []
        func makeStore(_ channel: String = "qa381") -> TraVerseUiStore {
            let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil, quotaStore: quota,
                                        regionPackDownloadPort: f.loader(channel: channel), activeRide: .liveEmpty)
            store.onActivateManagedRegionPack = { id in activations.append(id); return true }
            return store
        }
        let store = makeStore()
        store.configureRegionPackCatalog(entries: [a], installedPackIds: [], activePackId: nil)
        await store.downloadManagedRegionPack(packId: f.id)
        XCTAssertEqual(f.installedHash, a.manifestSha256)
        let saved = try XCTUnwrap(quota.readQuotaState())
        XCTAssertEqual(saved.homeRegionPackId, f.id)
        XCTAssertNotNil(saved.lastHomePackSwitchEpochMs)
        func refresh(_ store: TraVerseUiStore, _ label: String) async throws {
            f.select(label)
            let entry = try f.catalog(label == "offline" ? "B11" : label)
            store.configureRegionPackCatalog(entries: entry.packs, installedPackIds: [f.id], activePackId: f.id)
            await store.refreshManagedRelease()
        }
        func assertIntact(_ store: TraVerseUiStore, _ entry: RegionPackCatalogEntry) throws {
            XCTAssertEqual(f.installedHash, entry.manifestSha256)
            XCTAssertEqual(store.regionPackManager.activePackId, f.id)
            XCTAssertEqual(store.regionPackManager.homePackId, f.id)
            XCTAssertEqual(try quota.readQuotaState(), saved)
            XCTAssertTrue(activations.isEmpty)
            XCTAssertEqual(try db.persistedRideCountSync(), 1)
            XCTAssertEqual(Set(try db.unlockedCellIDsSync()), Set(cells))
            XCTAssertNotNil(try db.loadMainRideSync(rideId: ride))
        }
        for label in ["A10", "A10-retry", "legacy", "offline"] {
            try await refresh(store, label)
            XCTAssertNil(store.releaseOffer)
            XCTAssertFalse(f.paths.contains { $0.hasSuffix("/manifest.json") })
        }
        let otherChannel = makeStore("another-channel")
        try await refresh(otherChannel, "B11")
        XCTAssertNil(otherChannel.releaseOffer)
        try await refresh(store, "B11")
        let offered = try XCTUnwrap(store.releaseOffer)
        XCTAssertEqual(offered.title, "Обновить")
        XCTAssertEqual(offered.target.entry, b)
        XCTAssertEqual(offered.installed.release.sequence, 10)
        XCTAssertEqual(offered.target.sequence, 11)
        try assertIntact(store, a)
        f.select("conflict-11")
        await store.confirmManagedRelease(offered)
        try assertIntact(store, a)
        XCTAssertNil(store.releaseOffer)
        XCTAssertFalse(f.paths.contains { $0.hasSuffix("/manifest.json") })
        for label in ["stale-A10", "conflict-11", "offline"] {
            try await refresh(store, label)
            XCTAssertNil(store.releaseOffer)
        }

        try await refresh(store, "B11")
        let substituted = try XCTUnwrap(store.releaseOffer)
        f.interceptNext { key in
            guard key == b.manifestPath else { return nil }
            return try Data(contentsOf: f.shared.appendingPathComponent("A/" + a.manifestPath))
        }
        await store.confirmManagedRelease(substituted)
        try assertIntact(store, a)
        XCTAssertNil(store.releaseOffer)

        try await refresh(store, "B11")
        let cancellable = try XCTUnwrap(store.releaseOffer)
        let waiting = expectation(description: "last catalog read after staging")
        let resume = DispatchSemaphore(value: 0)
        f.interceptNext { key in
            if key == "catalog.json" && f.paths.contains(where: { $0.hasSuffix("/routing.tar") }) {
                waiting.fulfill()
                guard resume.wait(timeout: .now() + 15) == .success else { throw URLError(.timedOut) }
            }
            return nil
        }
        let first = Task { await store.confirmManagedRelease(cancellable) }
        await fulfillment(of: [waiting], timeout: 65)
        store.cancelManagedRegionPackDownload(packId: f.id)
        resume.signal()
        await first.value
        try assertIntact(store, a)
        XCTAssertNil(store.releaseOffer)

        let restored = makeStore()
        try await refresh(restored, "conflict-11")
        XCTAssertNil(restored.releaseOffer)
        try await refresh(restored, "B11")
        let retry = try XCTUnwrap(restored.releaseOffer)
        XCTAssertNotEqual(retry.id, cancellable.id)
        f.select("B11")
        let one = Task { await restored.confirmManagedRelease(retry) }
        let two = Task { await restored.confirmManagedRelease(retry) }
        await one.value
        await two.value
        XCTAssertEqual(f.paths.filter { $0.hasSuffix("/manifest.json") }, [b.manifestPath])
        XCTAssertEqual(f.paths.filter { $0.hasSuffix("/routing.tar") }.count, 1)
        try assertIntact(restored, b)

        let cold = makeStore()
        for label in ["stale-A10", "conflict-11", "B11"] {
            try await refresh(cold, label)
            XCTAssertNil(cold.releaseOffer)
        }
        try await refresh(cold, "A12")
        let rollback = try XCTUnwrap(cold.releaseOffer)
        XCTAssertTrue(rollback.isRollback)
        XCTAssertEqual(rollback.target.sequence, 12)
        XCTAssertEqual(rollback.installed.release.sequence, 11)
        try assertIntact(cold, b)
        await cold.confirmManagedRelease(retry)
        try assertIntact(cold, b)
        await cold.confirmManagedRelease(rollback)
        try assertIntact(cold, a)
        try await refresh(cold, "B11")
        XCTAssertNil(cold.releaseOffer)
    }
}


extension Issue381ReleaseTests {
    private func seedRide(_ db: SqliteAtlasMainStore) throws -> (String, [UInt64]) {
        let cells: [UInt64] = [621807530997415935, 621807530998366207, 621807530998267903]
        let ride = TraVerseUuidV7Generator.generate()
        try db.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: ride, riderId: TraVerseUuidV7Generator.generate(), title: "Synthetic ride",
            startedAtMs: 1_790_000_000_000, endedAtMs: 1_790_000_060_000, distanceMeters: 248,
            startH3Res8: 0x8811aa7abdfffff, unlockedHexIds: cells, res7FilterHexIds: [],
            fixes: [NativeTrackPoint(timestampMs: 1_790_000_000_000, lat: 55.7558, lon: 37.6193),
                    NativeTrackPoint(timestampMs: 1_790_000_060_000, lat: 55.7569, lon: 37.6158)]
        ))
        return (ride, cells)
    }

    private func snapshot(_ f: Releases) throws -> [String: String] {
        let directory = f.install.appendingPathComponent(f.id)
        let attrs = try FileManager.default.attributesOfItem(atPath: directory.path)
        var result = ["directory": try XCTUnwrap(attrs[.systemFileNumber] as? NSNumber).stringValue]
        for name in ["manifest.json", "basemap.pmtiles", "routing.tar", "hex_index.bin.zst"] {
            let bytes = try Data(contentsOf: directory.appendingPathComponent(name), options: .mappedIfSafe)
            result[name] = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.appendingPathComponent(".installed-release.json").path))
        return result
    }

    @MainActor
    func testLegacyRetryCannotReplaceAnInstalledPackWithoutAReceipt() async throws {
        let f = try Releases()
        defer { try? f.close() }
        let a = try f.catalog("legacy").packs[0]
        let b = try f.catalog("legacy-B").packs[0]
        XCTAssertNil(a.releaseSequence)
        XCTAssertNil(b.releaseSequence)
        XCTAssertEqual(a.packId, b.packId)
        XCTAssertNotEqual(a.manifestSha256, b.manifestSha256)
        let loader = f.loader()
        f.select("legacy")
        let initial = try await loader.resumeDownload(packName: f.id)
        XCTAssertTrue(initial.isComplete)
        let before = try snapshot(f)
        XCTAssertEqual(before["manifest.json"], a.manifestSha256)
        let source = f.shared.appendingPathComponent("A/" + a.manifestPath).deletingLastPathComponent()
        for (name, hash) in before where name != "directory" {
            let bytes = try Data(contentsOf: source.appendingPathComponent(name), options: .mappedIfSafe)
            XCTAssertEqual(hash, SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined())
        }

        let quota = IosKeychainQuotaStore(backing: InMemoryKeychainBackingStore(), clock: { 1_800_000_000_000 })
        try quota.switchHomeRegionPack(accessState: .free, newPackId: "ru-mos-region")
        try quota.switchHomeRegionPack(accessState: .free, newPackId: f.id)
        let saved = try XCTUnwrap(quota.readQuotaState())
        XCTAssertNotNil(saved.lastHomePackSwitchEpochMs)
        let db = try SqliteAtlasMainStore(mainSqliteURL: f.install.appendingPathComponent("main.sqlite"))
        defer { db.close() }
        let (ride, cells) = try seedRide(db)
        let history = try XCTUnwrap(db.loadMainRideSync(rideId: ride))
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil, quotaStore: quota,
                                    regionPackDownloadPort: loader, activeRide: .liveEmpty)
        var selections: [String] = []
        store.onActivateManagedRegionPack = { id in selections.append(id); return true }
        store.configureRegionPackCatalog(entries: [a], installedPackIds: [f.id], activePackId: nil)
        await store.activateManagedRegionPack(packId: f.id)
        let retry = try await loader.resumeDownload(packName: f.id)
        XCTAssertTrue(retry.isComplete)
        XCTAssertEqual(try snapshot(f), before)

        f.select("legacy-B")
        do {
            let result = try await loader.resumeDownload(packName: f.id)
            XCTFail("Unordered replacement completed: \(result.isComplete), requests: \(f.paths)")
        } catch let error as CocoaError {
            XCTAssertEqual(error.code, .fileReadNoPermission)
        }
        XCTAssertEqual(f.paths, ["catalog.json"])
        XCTAssertEqual(try snapshot(f), before)
        XCTAssertEqual(store.regionPackManager.activePackId, f.id)
        XCTAssertEqual(selections, [f.id])
        XCTAssertEqual(try quota.readQuotaState(), saved)
        XCTAssertEqual(try db.persistedRideCountSync(), 1)
        XCTAssertEqual(try db.loadMainRideSync(rideId: ride), history)
        XCTAssertEqual(Set(try db.unlockedCellIDsSync()), Set(cells))
    }

    func testLegacyFirstInstallCannotDisplaceAnotherWinnerDuringTransfer() async throws {
        let f = try Releases()
        defer { try? f.close() }
        let a = try f.catalog("legacy").packs[0]
        let local = f.shared.appendingPathComponent("A/" + a.manifestPath).deletingLastPathComponent()
        let writer = LiveRegionPackDownloadAdapter(root: f.install, sources: [f.id: local])
        let waiting = expectation(description: "B started with an empty destination")
        let resume = DispatchSemaphore(value: 0)
        f.select("legacy-B")
        f.interceptNext { key in
            if key.hasSuffix("/basemap.pmtiles") {
                waiting.fulfill()
                guard resume.wait(timeout: .now() + 30) == .success else { throw URLError(.timedOut) }
            }
            return nil
        }
        let loader = f.loader()
        let pending = Task { try await loader.resumeDownload(packName: f.id) }
        await fulfillment(of: [waiting], timeout: 15)
        let winner: [String: String]
        do {
            defer { resume.signal() }
            let installed = try await writer.resumeDownload(packName: f.id)
            XCTAssertTrue(installed.isComplete)
            winner = try snapshot(f)
            XCTAssertEqual(winner["manifest.json"], a.manifestSha256)
        }
        do {
            _ = try await pending.value
            XCTFail("First install overwrote a concurrent winner")
        } catch let error as CocoaError {
            XCTAssertEqual(error.code, .fileReadNoPermission)
        }
        XCTAssertEqual(try snapshot(f), winner)
    }
}

extension Issue381ReleaseTests {
    @MainActor
    func testManagerCancellationStopsAtPinnedMapGETAndAllowsFreshConsent() async throws {
        let f = try Releases()
        defer { try? f.close() }
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil,
                                    regionPackDownloadPort: f.loader(), activeRide: .liveEmpty)
        let a = try f.catalog("A10").packs[0]
        store.configureRegionPackCatalog(entries: [a], installedPackIds: [], activePackId: nil)
        await store.downloadManagedRegionPack(packId: f.id)
        let directory = f.install.appendingPathComponent(f.id)
        let installed = try InstalledPackRelease.read(directory)
        XCTAssertEqual(installed.release.entry, a)
        f.select("B11")
        let b = try f.catalog("B11").packs[0]
        store.configureRegionPackCatalog(entries: [b], installedPackIds: [f.id], activePackId: f.id)
        let mapPath = (b.manifestPath as NSString).deletingLastPathComponent + "/basemap.pmtiles"
        let stage = f.install.appendingPathComponent(".partial-" + b.manifestSha256)
        var completions: [String] = []
        store.onManagedReleaseInstalled = { completions.append($0.manifestSha256) }
        await store.refreshManagedRelease()
        let old = try XCTUnwrap(store.releaseOffer)
        XCTAssertEqual(old.target.entry, b)
        f.select("B11")
        let entered = expectation(description: "B11 map GET for \(old.id)")
        let proceed = DispatchSemaphore(value: 0)
        f.interceptNext { path in
            if path == mapPath {
                entered.fulfill()
                guard proceed.wait(timeout: .now() + 15) == .success else { throw URLError(.timedOut) }
            }
            return nil
        }
        let first = Task { await store.confirmManagedRelease(old) }
        await fulfillment(of: [entered], timeout: 20)
        XCTAssertEqual(store.regionPackManager.downloadingPackId, f.id)
        XCTAssertTrue(FileManager.default.fileExists(atPath: stage.path))
        store.cancelManagedRegionPackDownload(packId: f.id)
        proceed.signal()
        await first.value
        XCTAssertEqual(f.paths, ["catalog.json", b.manifestPath, mapPath])
        XCTAssertNil(store.regionPackManager.downloadingPackId)
        XCTAssertFalse(FileManager.default.fileExists(atPath: stage.path))
        XCTAssertEqual(try InstalledPackRelease.read(directory), installed)
        XCTAssertTrue(completions.isEmpty)

        await store.refreshManagedRelease()
        let retry = try XCTUnwrap(store.releaseOffer)
        XCTAssertNotEqual(retry.id, old.id)
        XCTAssertEqual(retry.target.entry, b)
        f.select("B11")
        await store.confirmManagedRelease(old)
        XCTAssertTrue(f.paths.isEmpty)
        XCTAssertEqual(store.releaseOffer, retry)
        await store.confirmManagedRelease(retry)
        let final = try InstalledPackRelease.read(directory)
        XCTAssertEqual(final.generation, retry.id)
        XCTAssertEqual(final.release.entry, b)
        XCTAssertEqual(completions, [b.manifestSha256])
        XCTAssertFalse(FileManager.default.fileExists(atPath: stage.path))
    }
}
