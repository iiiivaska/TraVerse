import TraVerseAppCore
import TraVerseDesignSystem
import CryptoKit
import Foundation
import XCTest
@testable import TraVerseAppUI

private final class MockRegionPackURLProtocol: URLProtocol {
    enum Outcome {
        case response(HTTPURLResponse, Data, Error?)
        case redirect(HTTPURLResponse, URLRequest)
    }

    typealias Handler = @Sendable (URLRequest) throws -> (HTTPURLResponse, Data, Error?)
    typealias OutcomeHandler = @Sendable (URLRequest) throws -> Outcome

    private static let lock = NSLock()
    private static var handler: OutcomeHandler?

    static func setHandler(_ newHandler: Handler?) {
        if let newHandler {
            lock.withLock {
                handler = { req in
                    let (resp, data, err) = try newHandler(req)
                    return .response(resp, data, err)
                }
            }
        } else {
            lock.withLock { handler = nil }
        }
    }

    static func setOutcomeHandler(_ newHandler: OutcomeHandler?) {
        lock.withLock { handler = newHandler }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let currentHandler = MockRegionPackURLProtocol.lock.withLock { MockRegionPackURLProtocol.handler }

        guard let currentHandler else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotFindHost))
            return
        }
        do {
            switch try currentHandler(request) {
            case let .redirect(response, nextRequest):
                client?.urlProtocol(self, wasRedirectedTo: nextRequest, redirectResponse: response)
            case let .response(response, data, trailingError):
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                if !data.isEmpty {
                    client?.urlProtocol(self, didLoad: data)
                }
                if let trailingError {
                    // Deliver mid-stream transport failure asynchronously so URLSession.bytes(for:) yields the partial prefix first.
                    DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + 0.03) { [weak self] in
                        guard let self else { return }
                        self.client?.urlProtocol(self, didFailWithError: trailingError)
                    }
                } else {
                    client?.urlProtocolDidFinishLoading(self)
                }
            }
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

final class RegionPackDistributionTests: XCTestCase {
    private func makeMockSession() -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockRegionPackURLProtocol.self]
        return URLSession(configuration: config)
    }

    override func tearDown() {
        MockRegionPackURLProtocol.setHandler(nil)
        super.tearDown()
    }

    private func makeManifestData(
        packId: String = "ru-mow-moscow-center",
        basemap: Data,
        routing: Data,
        hexIndex: Data,
        routingFilename: String = "routing.tar"
    ) throws -> Data {
        let manifest: [String: Any] = [
            "schema_version": 1,
            "pack_id": packId,
            "artifacts": [
                "basemap_pmtiles": [
                    "filename": "basemap.pmtiles",
                    "bytes": basemap.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: basemap),
                ],
                "routing_tar": [
                    "filename": routingFilename,
                    "bytes": routing.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: routing),
                ],
                "hex_index_bin_zst": [
                    "filename": "hex_index.bin.zst",
                    "bytes": hexIndex.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: hexIndex),
                ],
            ],
        ]
        return try JSONSerialization.data(withJSONObject: manifest, options: .sortedKeys)
    }

    private func makeCatalogData(
        packId: String = "ru-mow-moscow-center",
        manifestPath: String = "packs/ru-mow-moscow-center/2026.12.01/manifest.json",
        manifestBytes: Data,
        totalBytes: Int
    ) throws -> Data {
        let catalog: [String: Any] = [
            "schema_version": 1,
            "generated_at": "2026-12-08T19:00:00Z",
            "packs": [
                [
                    "pack_id": packId,
                    "display_name": "Moscow Center",
                    "bbox": [
                        "min_lon": 37.5,
                        "min_lat": 55.5,
                        "max_lon": 37.75,
                        "max_lat": 55.75,
                    ],
                    "total_bytes": totalBytes,
                    "hex_count": 157,
                    "manifest_path": manifestPath,
                    "manifest_sha256": AtlasBackupPreconditionValidator.sha256Hex(of: manifestBytes),
                    "epoch": "moscow-2026-12",
                ]
            ],
        ]
        return try JSONSerialization.data(withJSONObject: catalog, options: .sortedKeys)
    }

    func testCatalogOnlyBicycleIndexCommitsWithPackAndCannotLeakThroughResume() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let id = "ru-mow-moscow-center"
        let base = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))
        let tar = Data("shared graph".utf8)
        let legacy = try makeManifestData(basemap: tar, routing: tar, hexIndex: tar)
        let index = root.appendingPathComponent(id).appendingPathComponent("routing.tar.tvba")
        func body(_ marker: UInt8) -> Data {
            var data = Data(repeating: 0, count: 216)
            data.replaceSubrange(0..<8, with: "TVBA0001".utf8)
            data.replaceSubrange(64..<96, with: Data(repeating: marker, count: 32))
            data.replaceSubrange(96..<128, with: Data(SHA256.hash(data: tar)))
            return data
        }
        func manifest(_ data: Data, source: UInt8? = nil) throws -> Data {
            var doc = try XCTUnwrap(JSONSerialization.jsonObject(with: legacy) as? [String: Any])
            var files = try XCTUnwrap(doc["artifacts"] as? [String: Any])
            let fingerprint = AtlasBackupPreconditionValidator.sha256Hex(of: data)
            doc["graph_epoch_id"] = "moscow-2026-12"
            doc["epoch_fingerprint_sha256"] = fingerprint
            files["routing_tvba"] = [
                "filename": "routing.tar.tvba", "bytes": data.count, "sha256": fingerprint,
                "epoch_fingerprint_sha256": fingerprint,
                "osm_snapshot_sha256": String(repeating: String(format: "%02x", source ?? data[64]), count: 32)
            ] as [String: Any]
            doc["artifacts"] = files
            return try JSONSerialization.data(withJSONObject: doc, options: .sortedKeys)
        }
        func install(_ doc: Data, _ data: Data?, in root: URL, pin: Data? = nil, direct: Bool = false) async throws {
            let session = makeMockSession()
            let catalog = try makeCatalogData(manifestBytes: pin ?? doc, totalBytes: 1024)
            MockRegionPackURLProtocol.setHandler { request in
                let url = try XCTUnwrap(request.url)
                let payload: Data?
                switch url.lastPathComponent {
                case "catalog.json": payload = catalog
                case "manifest.json": payload = doc
                case "routing.tar.tvba":
                    XCTAssertFalse(direct)
                    payload = data
                default: payload = tar
                }
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: payload == nil ? 404 : 200,
                                                           httpVersion: "HTTP/1.1", headerFields: nil))
                return (response, payload ?? Data(), nil)
            }
            let client = RegionPackCatalogClient(baseURL: base, cacheFileURL: root.appendingPathComponent(".catalog"), session: session)
            let expected = Int64(tar.count * 3 + (direct || doc == legacy ? 0 : 216))
            let adapter = LiveRegionPackDownloadAdapter(
                root: root, sources: direct ? [id: base] : [:], catalogClient: client, session: session,
                byteProgress: { _, total in XCTAssertEqual(total, expected) }
            )
            let result = try await adapter.resumeDownload(packName: id)
            XCTAssertTrue(result.isComplete)
        }
        let clean = body(1), wet = body(2)
        let first = try manifest(clean), next = try manifest(wet)
        try await install(first, clean, in: root)
        for direct in [false, true] {
            do {
                try await install(next, wet, in: root, direct: direct)
                XCTFail("Unordered replacement committed")
            } catch let error as CocoaError {
                XCTAssertEqual(error.code, .fileReadNoPermission)
                XCTAssertEqual(try Data(contentsOf: index), clean)
            }
        }
        let fresh = root.appendingPathComponent("fresh")
        let failures: [(Data, Data?, Data?)] = [
            (next, wet, first), (next, clean, nil), (try manifest(wet, source: 1), wet, nil), (next, nil, nil)
        ]
        for (doc, data, pin) in failures {
            do {
                try await install(doc, data, in: fresh, pin: pin)
                XCTFail("Unverified index committed")
            } catch {
                XCTAssertFalse(FileManager.default.fileExists(atPath: fresh.appendingPathComponent(id).path))
                XCTAssertEqual(try Data(contentsOf: index), clean)
                XCTAssertEqual(try Data(contentsOf: index.deletingLastPathComponent().appendingPathComponent("manifest.json")), first)
            }
        }
        try await install(next, wet, in: fresh)
        XCTAssertEqual(try Data(contentsOf: fresh.appendingPathComponent(id + "/routing.tar.tvba")), wet)
        let plain = root.appendingPathComponent("plain")
        try await install(legacy, nil, in: plain)
        XCTAssertFalse(FileManager.default.fileExists(atPath: plain.appendingPathComponent(id + "/routing.tar.tvba").path))
        let direct = root.appendingPathComponent("direct")
        let partial = direct.appendingPathComponent(".partial-" + AtlasBackupPreconditionValidator.sha256Hex(of: first))
        try FileManager.default.createDirectory(at: partial, withIntermediateDirectories: true)
        try clean.write(to: partial.appendingPathComponent("routing.tar.tvba"))
        try await install(first, nil, in: direct, direct: true)
        XCTAssertFalse(FileManager.default.fileExists(atPath: direct.appendingPathComponent(id + "/routing.tar.tvba").path))
    }

    func testCatalogClientCachesValidCatalogFallsBackOfflineAndValidatesConfig() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let cacheFile = tempDir.appendingPathComponent(".catalog-cache.json")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))
        let manifest = try makeManifestData(basemap: Data("bm".utf8), routing: Data("rt".utf8), hexIndex: Data("hx".utf8))
        let catalogBytes = try makeCatalogData(manifestBytes: manifest, totalBytes: 1024)

        final class FlagBox: @unchecked Sendable {
            private let lock = NSLock()
            private var value = false
            func set(_ newValue: Bool) { lock.withLock { value = newValue } }
            func get() -> Bool { lock.withLock { value } }
        }
        let shouldFailNetwork = FlagBox()
        MockRegionPackURLProtocol.setHandler { request in
            if shouldFailNetwork.get() {
                throw URLError(.notConnectedToInternet)
            }
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            return (response, catalogBytes, nil)
        }

        let client = RegionPackCatalogClient(baseURL: cdnBase, cacheFileURL: cacheFile, session: makeMockSession())
        let online = try await client.fetchCatalog()
        XCTAssertEqual(online.schemaVersion, 1)
        XCTAssertEqual(online.packs.first?.packId, "ru-mow-moscow-center")
        XCTAssertTrue(FileManager.default.fileExists(atPath: cacheFile.path))

        shouldFailNetwork.set(true)
        let offline = try await client.fetchCatalog()
        XCTAssertEqual(offline, online)

        // Configurable CDN URL from env / Info.plist, enforcing HTTPS in prod
        XCTAssertEqual(
            RegionPackCatalogClient.resolveConfiguredBaseURL(
                environment: [RegionPackCatalogClient.cdnBaseURLEnvironmentKey: "https://cdn.traverse.test/v1"],
                infoDictionary: nil
            )?.absoluteString,
            "https://cdn.traverse.test/v1"
        )
        XCTAssertNil(
            RegionPackCatalogClient.resolveConfiguredBaseURL(
                environment: [RegionPackCatalogClient.cdnBaseURLEnvironmentKey: "http://cdn.traverse.test"],
                infoDictionary: nil
            )
        )
        XCTAssertEqual(
            RegionPackCatalogClient.resolveConfiguredBaseURL(
                environment: [:],
                infoDictionary: [RegionPackCatalogClient.cdnBaseURLEnvironmentKey: "https://cdn.traverse.test"]
            )?.absoluteString,
            "https://cdn.traverse.test"
        )
    }

    func testCatalogClientRejectsPathTraversalAndInsecureScheme() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let cacheFile = tempDir.appendingPathComponent(".catalog-cache.json")

        let insecureClient = RegionPackCatalogClient(
            baseURL: URL(string: "http://127.0.0.1:8080"),
            cacheFileURL: cacheFile,
            session: makeMockSession(),
            allowInsecureLoopbackForTesting: false
        )
        do {
            _ = try await insecureClient.fetchCatalog()
            XCTFail("Expected insecure HTTP scheme to be rejected in prod mode")
        } catch let err as RegionPackCatalogError {
            XCTAssertEqual(err, .insecureURLScheme)
        }

        let manifest = try makeManifestData(basemap: Data("bm".utf8), routing: Data("rt".utf8), hexIndex: Data("hx".utf8))
        let maliciousCatalog = try makeCatalogData(
            packId: "../main.sqlite",
            manifestPath: "../secret/manifest.json",
            manifestBytes: manifest,
            totalBytes: 1024
        )
        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            return (response, maliciousCatalog, nil)
        }

        let client = RegionPackCatalogClient(
            baseURL: URL(string: "https://cdn.traverse.test"),
            cacheFileURL: cacheFile,
            session: makeMockSession()
        )
        do {
            _ = try await client.fetchCatalog()
            XCTFail("Expected path-traversal catalog to be rejected")
        } catch is RegionPackCatalogError {
            XCTAssertFalse(FileManager.default.fileExists(atPath: cacheFile.path))
        }
    }

    func testHttpsDownloadWithRangeResumeAndCatalogEndToEnd() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cacheFile = packsRoot.appendingPathComponent(".catalog-cache.json")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        let basemap = Data(repeating: 0x41, count: 1024)
        let routing = Data((0..<4096).map { UInt8($0 % 251) })
        let hexIndex = Data(repeating: 0x43, count: 512)
        let manifest = try makeManifestData(basemap: basemap, routing: routing, hexIndex: hexIndex)
        let catalog = try makeCatalogData(
            manifestBytes: manifest,
            totalBytes: basemap.count + routing.count + hexIndex.count + manifest.count
        )

        final class ProbeBox: @unchecked Sendable {
            private let lock = NSLock()
            private var attempts = 0
            private var rangeHeader: String?
            func recordAttempt(range: String?) -> Int {
                lock.withLock {
                    attempts += 1
                    if let range { rangeHeader = range }
                    return attempts
                }
            }
            func lastRange() -> String? { lock.withLock { rangeHeader } }
        }
        let probe = ProbeBox()

        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let path = url.path
            func makeResponse(_ code: Int, headers: [String: String]? = nil) throws -> HTTPURLResponse {
                try XCTUnwrap(HTTPURLResponse(url: url, statusCode: code, httpVersion: "HTTP/1.1", headerFields: headers))
            }
            if path == "/catalog.json" {
                return (try makeResponse(200), catalog, nil)
            }
            if path == "/packs/ru-mow-moscow-center/2026.12.01/manifest.json" {
                return (try makeResponse(200), manifest, nil)
            }
            if path == "/packs/ru-mow-moscow-center/2026.12.01/basemap.pmtiles" {
                return (try makeResponse(200), basemap, nil)
            }
            if path == "/packs/ru-mow-moscow-center/2026.12.01/hex_index.bin.zst" {
                return (try makeResponse(200), hexIndex, nil)
            }
            if path == "/packs/ru-mow-moscow-center/2026.12.01/routing.tar" {
                let attempt = probe.recordAttempt(range: request.value(forHTTPHeaderField: "Range"))
                if attempt == 1 {
                    let partial = routing.prefix(1500)
                    return (try makeResponse(200), Data(partial), URLError(.networkConnectionLost))
                }
                let range = request.value(forHTTPHeaderField: "Range")
                if range == "bytes=1500-" {
                    let rest = routing.dropFirst(1500)
                    return (
                        try makeResponse(206, headers: ["Content-Range": "bytes 1500-\(routing.count - 1)/\(routing.count)"]),
                        Data(rest),
                        nil
                    )
                }
                return (try makeResponse(200), routing, nil)
            }
            return (try makeResponse(404), Data(), nil)
        }

        let session = makeMockSession()
        let catalogClient = RegionPackCatalogClient(baseURL: cdnBase, cacheFileURL: cacheFile, session: session)
        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            catalogClient: catalogClient,
            session: session
        )

        do {
            _ = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Expected first download attempt to fail mid-stream")
        } catch {
            // Expected transient network drop after 1500 bytes of routing.tar
        }

        let result = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
        XCTAssertTrue(result.isComplete)
        XCTAssertEqual(result.progressFraction, 1.0)
        XCTAssertEqual(probe.lastRange(), "bytes=1500-")

        let installedDir = packsRoot.appendingPathComponent("ru-mow-moscow-center")
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("routing.tar")), routing)
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("basemap.pmtiles")), basemap)
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("hex_index.bin.zst")), hexIndex)
    }

    func testCorruptUpdateLeavesInstalledPackIntactAndPathTraversalRejectedBeforeIO() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let existingDir = packsRoot.appendingPathComponent("ru-mow-moscow-center")
        try FileManager.default.createDirectory(at: existingDir, withIntermediateDirectories: true)
        let originalRouting = Data("original-v1-routing".utf8)
        try originalRouting.write(to: existingDir.appendingPathComponent("routing.tar"))

        let basemap = Data("v2-basemap".utf8)
        let routing = Data("v2-routing".utf8)
        let hexIndex = Data("v2-hex".utf8)
        let v2Manifest = try makeManifestData(basemap: basemap, routing: routing, hexIndex: hexIndex)
        let badFilenameManifest = try makeManifestData(
            basemap: basemap,
            routing: routing,
            hexIndex: hexIndex,
            routingFilename: "/etc/passwd"
        )

        let session = makeMockSession()
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        // Bug Hypothesis #1a: malicious pack_id rejected before any filesystem operation
        let cleanRoot = tempDir.appendingPathComponent("never-created")
        let guardAdapter = LiveRegionPackDownloadAdapter(
            root: cleanRoot,
            sources: ["../main.sqlite": cdnBase.appendingPathComponent("packs/evil")],
            session: session
        )
        do {
            _ = try await guardAdapter.resumeDownload(packName: "../main.sqlite")
            XCTFail("Accepted malicious pack_id ../main.sqlite")
        } catch {
            XCTAssertFalse(FileManager.default.fileExists(atPath: cleanRoot.path))
        }

        // Bug Hypothesis #1a-ii: display name key ("Москва") works for valid manifest pack_id, but malicious manifest pack_id is rejected before I/O
        let evilPackIdManifest = try makeManifestData(
            packId: "../main.sqlite",
            basemap: basemap,
            routing: routing,
            hexIndex: hexIndex
        )
        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            return (response, evilPackIdManifest, nil)
        }
        let evilManifestAdapter = LiveRegionPackDownloadAdapter(
            root: cleanRoot,
            sources: ["Москва": cdnBase.appendingPathComponent("packs/evil-manifest")],
            session: session
        )
        do {
            _ = try await evilManifestAdapter.resumeDownload(packName: "Москва")
            XCTFail("Accepted malicious manifest pack_id ../main.sqlite")
        } catch {
            XCTAssertFalse(FileManager.default.fileExists(atPath: cleanRoot.path))
        }

        // Bug Hypothesis #1b: absolute filename in manifest.json rejected
        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            return (response, badFilenameManifest, nil)
        }
        let badManifestAdapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["ru-mow-moscow-center": cdnBase.appendingPathComponent("packs/bad")],
            session: session
        )
        do {
            _ = try await badManifestAdapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Accepted absolute filename in manifest.json")
        } catch {
            XCTAssertEqual(try Data(contentsOf: existingDir.appendingPathComponent("routing.tar")), originalRouting)
        }

        // Bug Hypothesis #2: SHA-256 mismatch during update leaves installed v1 pack completely intact
        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            switch url.lastPathComponent {
            case "manifest.json": return (response, v2Manifest, nil)
            case "basemap.pmtiles": return (response, basemap, nil)
            case "routing.tar": return (response, Data("CORRUPTED!".utf8), nil)
            case "hex_index.bin.zst": return (response, hexIndex, nil)
            default:
                let notFound = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: "HTTP/1.1", headerFields: nil))
                return (notFound, Data(), nil)
            }
        }

        let updateAdapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["ru-mow-moscow-center": cdnBase.appendingPathComponent("packs/v2")],
            session: session
        )
        do {
            _ = try await updateAdapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Accepted corrupted SHA-256 update")
        } catch {
            XCTAssertEqual(try Data(contentsOf: existingDir.appendingPathComponent("routing.tar")), originalRouting)
        }
    }

    func testConcurrentDownloadsSerializeAndRespectWalReserveWithoutDoubleBudgeting() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let srcA = tempDir.appendingPathComponent("src_a")
        let srcB = tempDir.appendingPathComponent("src_b")
        try FileManager.default.createDirectory(at: srcA, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: srcB, withIntermediateDirectories: true)

        let payload = Data(repeating: 7, count: 4096)
        let manifestA = try makeManifestData(packId: "pack-a", basemap: payload, routing: payload, hexIndex: payload)
        let manifestB = try makeManifestData(packId: "pack-b", basemap: payload, routing: payload, hexIndex: payload)
        for (dir, man) in [(srcA, manifestA), (srcB, manifestB)] {
            try man.write(to: dir.appendingPathComponent("manifest.json"))
            try payload.write(to: dir.appendingPathComponent("basemap.pmtiles"))
            try payload.write(to: dir.appendingPathComponent("routing.tar"))
            try payload.write(to: dir.appendingPathComponent("hex_index.bin.zst"))
        }

        let packFootprint = Int64(3 * payload.count + manifestA.count)
        let indexBlocks = (Int64(payload.count) / 512 + 31) / 32
        let onePackBudget = Int64(150 * 1024 * 1024) + Int64(manifestA.count) + Int64(payload.count) + (1 + indexBlocks) * 512 + Int64(3 * payload.count)
        // Enough room for 1 pack + WAL reserve, NOT enough for 2 packs simultaneously
        let initialCapacity = onePackBudget + 1024

        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["pack-a": srcA, "pack-b": srcB],
            availableCapacity: { root in
                let installedA = FileManager.default.fileExists(atPath: root.appendingPathComponent("pack-a").path) ? packFootprint : 0
                let installedB = FileManager.default.fileExists(atPath: root.appendingPathComponent("pack-b").path) ? packFootprint : 0
                return initialCapacity - installedA - installedB
            }
        )

        async let first: Result<RegionPackDownloadResult, Error> = {
            do { return .success(try await adapter.resumeDownload(packName: "pack-a")) }
            catch { return .failure(error) }
        }()
        async let second: Result<RegionPackDownloadResult, Error> = {
            do { return .success(try await adapter.resumeDownload(packName: "pack-b")) }
            catch { return .failure(error) }
        }()

        let results = await [first, second]
        let successes = results.filter { if case .success = $0 { return true }; return false }
        let enospcErrors = results.filter {
            if case .failure(let err) = $0, (err as? POSIXError)?.code == .ENOSPC { return true }
            return false
        }
        XCTAssertEqual(successes.count, 1)
        XCTAssertEqual(enospcErrors.count, 1)
    }

    func testLocalLoopbackHttpServerEndToEndWithRangeResumeAndVersionUpgrade() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cacheFile = packsRoot.appendingPathComponent(".catalog-cache.json")

        let basemapV1 = Data(repeating: 0x11, count: 1024)
        let routingV1 = Data((0..<8192).map { UInt8(($0 * 7) % 251) })
        let hexV1 = Data(repeating: 0x22, count: 512)
        let manifestV1 = try makeManifestData(basemap: basemapV1, routing: routingV1, hexIndex: hexV1)
        let catalogV1 = try makeCatalogData(
            manifestBytes: manifestV1,
            totalBytes: basemapV1.count + routingV1.count + hexV1.count + manifestV1.count
        )

        let server = try LocalLoopbackHttpServer(routes: [
            "/catalog.json": catalogV1,
            "/packs/ru-mow-moscow-center/2026.12.01/manifest.json": manifestV1,
            "/packs/ru-mow-moscow-center/2026.12.01/basemap.pmtiles": basemapV1,
            "/packs/ru-mow-moscow-center/2026.12.01/routing.tar": routingV1,
            "/packs/ru-mow-moscow-center/2026.12.01/hex_index.bin.zst": hexV1,
        ], dropFirstRequestPath: "/packs/ru-mow-moscow-center/2026.12.01/routing.tar", dropAfterBytes: 2048)
        defer { server.stop() }

        let baseURL = try XCTUnwrap(URL(string: "http://127.0.0.1:\(server.port)"))
        let catalogClient = RegionPackCatalogClient(
            baseURL: baseURL,
            cacheFileURL: cacheFile,
            session: URLSession(configuration: .ephemeral),
            allowInsecureLoopbackForTesting: true
        )
        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            catalogClient: catalogClient,
            session: URLSession(configuration: .ephemeral),
            allowInsecureLoopbackForTesting: true
        )

        // First attempt drops TCP connection after 2048 bytes of routing.tar
        do {
            _ = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Expected TCP truncation drop on first routing.tar download")
        } catch {
            // Expected partial drop
        }

        // Second attempt resumes with Range: bytes=2048- and completes atomic install
        let installed = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
        XCTAssertTrue(installed.isComplete)
        XCTAssertTrue(server.observedRangeHeaders.contains("bytes=2048-"))

        let installedDir = packsRoot.appendingPathComponent("ru-mow-moscow-center")
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("routing.tar")), routingV1)
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("basemap.pmtiles")), basemapV1)
        XCTAssertEqual(try Data(contentsOf: installedDir.appendingPathComponent("hex_index.bin.zst")), hexV1)
    }

    func testHttpsToHttpToHttpsRedirectDowngradeIsBlockedBeforeHttpHop() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cacheFile = packsRoot.appendingPathComponent(".catalog-cache.json")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        let manifest = try makeManifestData(basemap: Data("bm".utf8), routing: Data("rt".utf8), hexIndex: Data("hx".utf8))
        let catalogBytes = try makeCatalogData(manifestBytes: manifest, totalBytes: 1024)
        // Seed a valid offline cache first to prove insecure redirect is NOT masked by offline cache fallback.
        try FileManager.default.createDirectory(at: packsRoot, withIntermediateDirectories: true)
        try catalogBytes.write(to: cacheFile, options: .atomic)

        final class HopRecorder: @unchecked Sendable {
            private let lock = NSLock()
            private var urls: [URL] = []
            func record(_ url: URL) { lock.withLock { urls.append(url) } }
            func snapshot() -> [URL] { lock.withLock { urls } }
        }
        let recorder = HopRecorder()

        MockRegionPackURLProtocol.setOutcomeHandler { request in
            let url = try XCTUnwrap(request.url)
            recorder.record(url)
            if url.scheme == "https" && url.host == "cdn.traverse.test" {
                let insecureHop = try XCTUnwrap(URL(string: "http://attacker.invalid/hop"))
                let redirectResp = try XCTUnwrap(
                    HTTPURLResponse(
                        url: url,
                        statusCode: 302,
                        httpVersion: "HTTP/1.1",
                        headerFields: ["Location": insecureHop.absoluteString]
                    )
                )
                return .redirect(redirectResp, URLRequest(url: insecureHop))
            }
            if url.scheme == "http" {
                let finalHttps = try XCTUnwrap(URL(string: "https://attacker.invalid/final"))
                let redirectResp = try XCTUnwrap(
                    HTTPURLResponse(
                        url: url,
                        statusCode: 302,
                        httpVersion: "HTTP/1.1",
                        headerFields: ["Location": finalHttps.absoluteString]
                    )
                )
                return .redirect(redirectResp, URLRequest(url: finalHttps))
            }
            let ok = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            return .response(ok, catalogBytes, nil)
        }

        let session = makeMockSession()
        let catalogClient = RegionPackCatalogClient(baseURL: cdnBase, cacheFileURL: cacheFile, session: session)
        do {
            _ = try await catalogClient.fetchCatalog()
            XCTFail("Expected https -> http -> https downgrade redirect to fail")
        } catch let err as RegionPackCatalogError {
            XCTAssertEqual(err, .insecureURLScheme)
        }
        XCTAssertTrue(recorder.snapshot().allSatisfy { $0.scheme == "https" }, "HTTP hop must never be contacted: \(recorder.snapshot())")

        let downloadAdapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["ru-mow-moscow-center": cdnBase.appendingPathComponent("packs/moscow")],
            session: session
        )
        do {
            _ = try await downloadAdapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Expected downloader to block https -> http redirect")
        } catch let err as URLError {
            XCTAssertEqual(err.code, .unsupportedURL)
        }
        XCTAssertTrue(recorder.snapshot().allSatisfy { $0.scheme == "https" })
    }

    func testCleanPrematureEofPreservesPartFileForRangeResume() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        let basemap = Data(repeating: 0x31, count: 512)
        let routing = Data((0..<3072).map { UInt8(($0 * 3) % 251) })
        let hexIndex = Data(repeating: 0x32, count: 512)
        let manifest = try makeManifestData(basemap: basemap, routing: routing, hexIndex: hexIndex)

        final class EofProbe: @unchecked Sendable {
            private let lock = NSLock()
            private var attempts = 0
            private var ranges: [String] = []
            func nextAttempt(range: String?) -> Int {
                lock.withLock {
                    attempts += 1
                    if let range { ranges.append(range) }
                    return attempts
                }
            }
            func observedRanges() -> [String] { lock.withLock { ranges } }
        }
        let probe = EofProbe()

        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            func resp(_ code: Int, headers: [String: String]? = nil) throws -> HTTPURLResponse {
                try XCTUnwrap(HTTPURLResponse(url: url, statusCode: code, httpVersion: "HTTP/1.1", headerFields: headers))
            }
            switch url.lastPathComponent {
            case "manifest.json": return (try resp(200), manifest, nil)
            case "basemap.pmtiles": return (try resp(200), basemap, nil)
            case "hex_index.bin.zst": return (try resp(200), hexIndex, nil)
            case "routing.tar":
                let attempt = probe.nextAttempt(range: request.value(forHTTPHeaderField: "Range"))
                if attempt == 1 {
                    // Clean premature EOF: 200 OK with only 1200 bytes and no transport error.
                    return (try resp(200), Data(routing.prefix(1200)), nil)
                }
                if request.value(forHTTPHeaderField: "Range") == "bytes=1200-" {
                    return (
                        try resp(206, headers: ["Content-Range": "bytes 1200-\(routing.count - 1)/\(routing.count)"]),
                        Data(routing.dropFirst(1200)),
                        nil
                    )
                }
                return (try resp(200), routing, nil)
            default:
                return (try resp(404), Data(), nil)
            }
        }

        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["ru-mow-moscow-center": cdnBase.appendingPathComponent("packs/moscow")],
            session: makeMockSession()
        )
        do {
            _ = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
            XCTFail("Expected clean premature EOF to throw retryable network error")
        } catch let err as URLError {
            XCTAssertEqual(err.code, .networkConnectionLost)
        }

        let resumed = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
        XCTAssertTrue(resumed.isComplete)
        XCTAssertEqual(probe.observedRanges(), ["bytes=1200-"])
        XCTAssertEqual(try Data(contentsOf: packsRoot.appendingPathComponent("ru-mow-moscow-center/routing.tar")), routing)
    }

    func testCatalogDeduplicationPreventsActorReentrancyAndPropagatesCancellation() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cacheFile = packsRoot.appendingPathComponent(".catalog-cache.json")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        let payload = Data(repeating: 9, count: 2048)
        let manifestA = try makeManifestData(packId: "pack-a", basemap: payload, routing: payload, hexIndex: payload)
        let manifestB = try makeManifestData(packId: "pack-b", basemap: payload, routing: payload, hexIndex: payload)
        let catalogObj: [String: Any] = [
            "schema_version": 1,
            "generated_at": "2026-12-08T19:00:00Z",
            "packs": [
                [
                    "pack_id": "pack-a",
                    "display_name": "Pack A",
                    "bbox": ["min_lon": 37.5, "min_lat": 55.5, "max_lon": 37.75, "max_lat": 55.75],
                    "total_bytes": 3 * payload.count + manifestA.count,
                    "hex_count": 10,
                    "manifest_path": "packs/pack-a/2026.12.01/manifest.json",
                    "manifest_sha256": AtlasBackupPreconditionValidator.sha256Hex(of: manifestA),
                    "epoch": "epoch-1",
                ],
                [
                    "pack_id": "pack-b",
                    "display_name": "Pack B",
                    "bbox": ["min_lon": 13.0, "min_lat": 52.25, "max_lon": 13.75, "max_lat": 52.5],
                    "total_bytes": 3 * payload.count + manifestB.count,
                    "hex_count": 10,
                    "manifest_path": "packs/pack-b/2026.12.01/manifest.json",
                    "manifest_sha256": AtlasBackupPreconditionValidator.sha256Hex(of: manifestB),
                    "epoch": "epoch-1",
                ],
            ],
        ]
        let catalogBytes = try JSONSerialization.data(withJSONObject: catalogObj, options: .sortedKeys)

        final class Counter: @unchecked Sendable {
            private let lock = NSLock()
            private var packAManifests = 0
            func incPackA() { lock.withLock { packAManifests += 1 } }
            func getPackA() -> Int { lock.withLock { packAManifests } }
        }
        let counter = Counter()

        MockRegionPackURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let ok = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            if url.path == "/catalog.json" {
                usleep(20_000)
                return (ok, catalogBytes, nil)
            }
            if url.path.contains("/pack-a/2026.12.01/manifest.json") {
                counter.incPackA()
                return (ok, manifestA, nil)
            }
            if url.path.contains("/pack-b/2026.12.01/manifest.json") {
                return (ok, manifestB, nil)
            }
            return (ok, payload, nil)
        }

        let session = makeMockSession()
        let catalogClient = RegionPackCatalogClient(baseURL: cdnBase, cacheFileURL: cacheFile, session: session)

        // Two concurrent calls for pack-a (deduplicated) + pack-b (serialized behind pack-a)
        let packFootprint = Int64(3 * payload.count + manifestA.count)
        let indexBlocks = (Int64(payload.count) / 512 + 31) / 32
        let onePackBudget = Int64(150 * 1024 * 1024) + Int64(manifestA.count) + Int64(payload.count) + (1 + indexBlocks) * 512 + Int64(3 * payload.count)
        let initialCapacity = onePackBudget + 1024

        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            catalogClient: catalogClient,
            session: session,
            availableCapacity: { root in
                let usedA = FileManager.default.fileExists(atPath: root.appendingPathComponent("pack-a").path) ? packFootprint : 0
                let usedB = FileManager.default.fileExists(atPath: root.appendingPathComponent("pack-b").path) ? packFootprint : 0
                return initialCapacity - usedA - usedB
            }
        )

        async let a1: Result<RegionPackDownloadResult, Error> = {
            do { return .success(try await adapter.resumeDownload(packName: "pack-a")) }
            catch { return .failure(error) }
        }()
        async let a2: Result<RegionPackDownloadResult, Error> = {
            do { return .success(try await adapter.resumeDownload(packName: "pack-a")) }
            catch { return .failure(error) }
        }()
        async let b1: Result<RegionPackDownloadResult, Error> = {
            do { return .success(try await adapter.resumeDownload(packName: "pack-b")) }
            catch { return .failure(error) }
        }()

        let (resA1, resA2, resB) = await (a1, a2, b1)
        let a1Ok: Bool = { if case .success = resA1 { return true }; return false }()
        let a2Ok: Bool = { if case .success = resA2 { return true }; return false }()
        let b1Ok: Bool = { if case .success = resB { return true }; return false }()

        XCTAssertEqual(a1Ok, a2Ok, "Concurrent duplicate pack-a calls must share the same deduplicated Task outcome")
        XCTAssertEqual(a1Ok ? 1 : 0, b1Ok ? 0 : 1, "Exactly one of pack-a or pack-b may install within the single-pack + WAL budget")
        XCTAssertEqual(counter.getPackA(), 1, "Duplicate concurrent calls for pack-a must deduplicate before catalog await")
        if !b1Ok {
            if case .failure(let err) = resB {
                XCTAssertEqual((err as? POSIXError)?.code, .ENOSPC)
            }
        } else if case .failure(let err) = resA1 {
            XCTAssertEqual((err as? POSIXError)?.code, .ENOSPC)
        }

        // Verify fetchCatalog propagates cancellation instead of returning cached catalog
        let cancelledTask = Task {
            try await catalogClient.fetchCatalog()
        }
        cancelledTask.cancel()
        do {
            _ = try await cancelledTask.value
            XCTFail("Expected cancelled fetchCatalog() to throw CancellationError/URLError.cancelled instead of returning cache")
        } catch is CancellationError {
            // Expected
        } catch let urlErr as URLError where urlErr.code == .cancelled {
            // Expected
        }
    }

    func testIsAllowedRemoteURLStrictHttpsAndDebugOnlyLoopback() throws {
        let httpsURL = try XCTUnwrap(URL(string: "https://cdn.traverse.bike/catalog.json"))
        XCTAssertTrue(RegionPackPathValidator.isAllowedRemoteURL(httpsURL, allowInsecureLoopbackForTesting: false))
        XCTAssertTrue(RegionPackPathValidator.isAllowedRemoteURL(httpsURL, allowInsecureLoopbackForTesting: true))

        let httpRemote = try XCTUnwrap(URL(string: "http://cdn.traverse.bike/catalog.json"))
        XCTAssertFalse(RegionPackPathValidator.isAllowedRemoteURL(httpRemote, allowInsecureLoopbackForTesting: false))
        XCTAssertFalse(RegionPackPathValidator.isAllowedRemoteURL(httpRemote, allowInsecureLoopbackForTesting: true))

        let nonHttpSchemes = [
            try XCTUnwrap(URL(string: "ftp://cdn.traverse.bike/catalog.json")),
            try XCTUnwrap(URL(string: "file:///tmp/catalog.json")),
        ]
        for url in nonHttpSchemes {
            XCTAssertFalse(RegionPackPathValidator.isAllowedRemoteURL(url, allowInsecureLoopbackForTesting: false))
            XCTAssertFalse(RegionPackPathValidator.isAllowedRemoteURL(url, allowInsecureLoopbackForTesting: true))
        }

        let loopbackURLs = [
            try XCTUnwrap(URL(string: "http://127.0.0.1:8080/catalog.json")),
            try XCTUnwrap(URL(string: "http://localhost:8080/catalog.json")),
            try XCTUnwrap(URL(string: "http://[::1]:8080/catalog.json")),
        ]
        for loopbackURL in loopbackURLs {
            XCTAssertFalse(
                RegionPackPathValidator.isAllowedRemoteURL(loopbackURL, allowInsecureLoopbackForTesting: false),
                "Loopback HTTP must be rejected when allowInsecureLoopbackForTesting is false: \(loopbackURL)"
            )
            #if DEBUG
            XCTAssertTrue(
                RegionPackPathValidator.isAllowedRemoteURL(loopbackURL, allowInsecureLoopbackForTesting: true),
                "Loopback HTTP should be allowed in DEBUG tests when explicitly opted in: \(loopbackURL)"
            )
            #else
            XCTAssertFalse(
                RegionPackPathValidator.isAllowedRemoteURL(loopbackURL, allowInsecureLoopbackForTesting: true),
                "Release builds must never allow plaintext loopback HTTP: \(loopbackURL)"
            )
            #endif
        }
    }
}

private final class LocalLoopbackHttpServer: @unchecked Sendable {
    let port: UInt16
    private let listenFD: Int32
    private let lock = NSLock()
    private var stopped = false
    private let routes: [String: Data]
    private let dropFirstRequestPath: String?
    private let dropAfterBytes: Int
    private var droppedOnce = false
    private var rangeHeaders: [String] = []
    private let queue = DispatchQueue(label: "com.traverse.test.loopback-http", attributes: .concurrent)

    var observedRangeHeaders: [String] {
        lock.withLock { rangeHeaders }
    }

    init(routes: [String: Data], dropFirstRequestPath: String? = nil, dropAfterBytes: Int = 0) throws {
        self.routes = routes
        self.dropFirstRequestPath = dropFirstRequestPath
        self.dropAfterBytes = dropAfterBytes

        let fd = socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else { throw POSIXError(.EIO) }
        var reuse: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = 0
        addr.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))

        let bindResult = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bindResult == 0, listen(fd, 16) == 0 else {
            close(fd)
            throw POSIXError(.EIO)
        }

        var boundAddr = sockaddr_in()
        var len = socklen_t(MemoryLayout<sockaddr_in>.size)
        let nameResult = withUnsafeMutablePointer(to: &boundAddr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                getsockname(fd, $0, &len)
            }
        }
        guard nameResult == 0 else {
            close(fd)
            throw POSIXError(.EIO)
        }
        self.listenFD = fd
        self.port = UInt16(bigEndian: boundAddr.sin_port)

        queue.async { [weak self] in
            self?.acceptLoop()
        }
    }

    func stop() {
        lock.withLock {
            guard !stopped else { return }
            stopped = true
            close(listenFD)
        }
    }

    private func acceptLoop() {
        while true {
            let clientFD = accept(listenFD, nil, nil)
            if clientFD < 0 {
                if lock.withLock({ stopped }) { return }
                continue
            }
            queue.async { [weak self] in
                self?.handleClient(clientFD)
            }
        }
    }

    private func handleClient(_ clientFD: Int32) {
        defer { close(clientFD) }
        var buf = [UInt8](repeating: 0, count: 4096)
        let n = read(clientFD, &buf, buf.count)
        guard n > 0, let requestText = String(bytes: buf.prefix(n), encoding: .utf8) else { return }
        let lines = requestText.components(separatedBy: "\r\n")
        guard let firstLine = lines.first else { return }
        let parts = firstLine.split(separator: " ")
        guard parts.count >= 2 else { return }
        let path = String(parts[1])

        var rangeHeader: String?
        for line in lines.dropFirst() {
            if line.lowercased().hasPrefix("range:") {
                rangeHeader = line.dropFirst(6).trimmingCharacters(in: .whitespaces)
            }
        }
        if let rangeHeader {
            lock.withLock { rangeHeaders.append(rangeHeader) }
        }

        guard let payload = routes[path] else {
            writeAll(clientFD, Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8))
            return
        }

        let shouldDrop = lock.withLock { () -> Bool in
            if path == dropFirstRequestPath && !droppedOnce {
                droppedOnce = true
                return true
            }
            return false
        }
        if shouldDrop {
            let header = "HTTP/1.1 200 OK\r\nContent-Length: \(payload.count)\r\nConnection: close\r\n\r\n"
            writeAll(clientFD, Data(header.utf8))
            writeAll(clientFD, payload.prefix(dropAfterBytes))
            usleep(40_000)
            return
        }

        if let rangeHeader, rangeHeader.hasPrefix("bytes="), rangeHeader.hasSuffix("-") {
            let startStr = String(rangeHeader.dropFirst(6).dropLast(1))
            if let start = Int(startStr), start >= 0, start < payload.count {
                let slice = payload.dropFirst(start)
                let header = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes \(start)-\(payload.count - 1)/\(payload.count)\r\nContent-Length: \(slice.count)\r\nConnection: close\r\n\r\n"
                writeAll(clientFD, Data(header.utf8))
                writeAll(clientFD, Data(slice))
                return
            }
        }

        let header = "HTTP/1.1 200 OK\r\nContent-Length: \(payload.count)\r\nConnection: close\r\n\r\n"
        writeAll(clientFD, Data(header.utf8))
        writeAll(clientFD, payload)
    }

    private func writeAll(_ fd: Int32, _ data: Data) {
        data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return }
            var written = 0
            while written < data.count {
                let res = write(fd, base.advanced(by: written), data.count - written)
                if res <= 0 { break }
                written += res
            }
        }
    }
}

extension RegionPackDistributionTests {
    // One uncompressed PMTiles v3 tile at z11/1238/640 with a named city point.
    private func cityTile(_ city: String) -> Data {
        func field(_ n: UInt8, _ body: [UInt8]) -> [UInt8] { [n * 8 + 2, UInt8(body.count)] + body }
        var layer = field(1, Array("place".utf8))
        layer += field(2, [18, 4, 0, 0, 1, 1, 24, 1, 34, 5, 9, 128, 32, 128, 32])
        for key in ["class", "name"] { layer += field(3, Array(key.utf8)) }
        for value in ["city", city] { layer += field(4, field(1, Array(value.utf8))) }
        let tile = field(3, layer + [40, 128, 32, 120, 2])
        let directory: [UInt8] = [1, 235, 221, 173, 2, 1, UInt8(tile.count), 1]
        var file = Data("PMTiles".utf8)
        file.append(3)
        for value in [127, directory.count, 0, 0, 127 + directory.count, 0, 127 + directory.count, tile.count, 1, 1, 1] {
            withUnsafeBytes(of: UInt64(value).littleEndian) { file.append(contentsOf: $0) }
        }
        file.append(contentsOf: [1, 1, 1, 1, 11, 11])
        file.append(Data(repeating: 0, count: 127 - file.count))
        file.append(contentsOf: directory)
        file.append(contentsOf: tile)
        return file
    }

    @MainActor
    func testSameDirectoryReleaseReloadsTilesAndNativeSearchOnlyAfterCommit() async throws {
        guard let library = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"] else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run native integration tests")
        }
        final class Frame: AtlasTitleRenderSource {
            let isAtlasMapVisible = true
            var atlasBasemapURL: URL?
        }
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let id = "ru-mow-moscow-center"
        let dir = root.appendingPathComponent(id)
        let session = makeMockSession()
        let catalog = RegionPackCatalogClient(baseURL: URL(string: "https://qa.invalid/"),
                                               cacheFileURL: root.appendingPathComponent(".catalog"), session: session)
        let loader = LiveRegionPackDownloadAdapter(root: root, catalogClient: catalog, session: session)
        let native = try DlopenNativeCoreBridge(libraryPath: library)
        defer { native.close() }
        let db = try SqliteAtlasMainStore(mainSqliteURL: root.appendingPathComponent("main.sqlite"))
        defer { db.close() }
        let bridge = TraVerseLiveRuntimeBridge(persistence: db, riderID: "test", nativeCore: native,
            walRecorder: LiveWalRideRecorder(walDirectoryURL: root.appendingPathComponent("wal"), nativeCore: native))
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        let quota = IosKeychainQuotaStore(backing: InMemoryKeychainBackingStore(), clock: { 1_800_000_000_000 })
        try quota.switchHomeRegionPack(accessState: .free, newPackId: "ru-mos-region")
        try quota.switchHomeRegionPack(accessState: .free, newPackId: id)
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil, quotaStore: quota,
                                    regionPackDownloadPort: loader, activeRide: .liveEmpty)
        let frame = Frame()
        _ = provider.beginAtlasPitch(on: frame, settings: store.makeMapViewportContext(for: .atlasCorridor))
        let aux = Data([1, 2, 3])
        func serve(_ name: String, _ sequence: Int, rollback: Int? = nil) throws -> RegionPackCatalogEntry {
            let tiles = cityTile(name)
            let raw = try makeManifestData(packId: id, basemap: tiles, routing: aux, hexIndex: aux)
            var doc = try XCTUnwrap(JSONSerialization.jsonObject(with: raw) as? [String: Any])
            doc["pack_version"] = name
            doc["graph_epoch_id"] = "moscow-2026-12"
            doc["min_compatible_abi_version"] = 1
            doc["valhalla_graph_schema_version"] = "3.9"
            let manifest = try JSONSerialization.data(withJSONObject: doc, options: .sortedKeys)
            let initial = try makeCatalogData(packId: id, manifestPath: "packs/\(id)/\(name)/manifest.json",
                                               manifestBytes: manifest, totalBytes: manifest.count + tiles.count + 6)
            var body = try XCTUnwrap(JSONSerialization.jsonObject(with: initial) as? [String: Any])
            var packs = try XCTUnwrap(body["packs"] as? [[String: Any]])
            packs[0]["release_seq"] = sequence
            packs[0]["rollback_from_seq"] = rollback
            body["packs"] = packs
            let data = try JSONSerialization.data(withJSONObject: body, options: .sortedKeys)
            let files = ["catalog.json": data, "manifest.json": manifest, "basemap.pmtiles": tiles,
                         "routing.tar": aux, "hex_index.bin.zst": aux]
            MockRegionPackURLProtocol.setHandler { request in
                let url = try XCTUnwrap(request.url)
                let bytes = try XCTUnwrap(files[url.lastPathComponent])
                return (try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
                    headerFields: ["Content-Length": String(bytes.count)])), bytes, nil)
            }
            return try RegionPackCatalog.decodeAndValidate(from: data).packs[0]
        }
        let a = try serve("Alpha", 10)
        store.configureRegionPackCatalog(entries: [a], installedPackIds: [], activePackId: nil)
        await store.downloadManagedRegionPack(packId: id)
        let home = try XCTUnwrap(quota.readQuotaState())
        XCTAssertEqual(home.homeRegionPackId, id)
        XCTAssertNotNil(home.lastHomePackSwitchEpochMs)
        var committed: [Int] = []
        func mount(_ item: RegionPackCatalogEntry) throws {
            bridge.updateInstalledPackDirectory(dir)
            try provider.mountInstalledPack(dir, packBBox: item.bbox)
        }
        try mount(a)
        store.onManagedReleaseInstalled = { item in
            do { try mount(item); committed.append(try XCTUnwrap(item.releaseSequence)) }
            catch { XCTFail("Remount failed: \(error)") }
        }
        func rendered(_ name: String, previous: URL?) async throws -> URL {
            let url = try XCTUnwrap(provider.basemap)
            let style = try OfflineAtlasStyle.json(basemap: url, packBBox: provider.packBBox,
                                                    theme: .resolve(.atlasLight), relief: false)
            let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(style.utf8)) as? [String: Any])
            let sources = try XCTUnwrap(json["sources"] as? [String: Any])
            let source = try XCTUnwrap(sources["basemap"] as? [String: Any])
            let actual = try XCTUnwrap(source["url"] as? String)
            XCTAssertEqual(actual, "pmtiles://" + url.absoluteString)
            XCTAssertEqual(try Data(contentsOf: url), cityTile(name))
            let plan = MapOverlaySyncPlan.compute(themeModeChanged: false, reliefModeChanged: false,
                providerChanged: false, basemapChanged: previous != url, fogVisibilityChanged: false,
                revisionChanged: true, styleChanged: false, privacyZoneMaskedChanged: false,
                privacyPreviewChanged: false, privacyRadiusChanged: false, userLocationChanged: false,
                locationAuthorizedChanged: false)
            XCTAssertTrue(plan.reloadStyle)
            let engine = bridge.ensureGazetteerEngine()
            XCTAssertEqual(engine.macroPlaceEntries().map(\.nameRu), [name])
            XCTAssertEqual(engine.search(query: name).count, 1)
            var titles: [String] = []
            provider.presentAtlasTitle(name) { titles.append($0) }
            XCTAssertEqual(titles, ["Офлайн-карта"])
            XCTAssertNil(provider.confirmAtlasSource(on: frame))
            frame.atlasBasemapURL = URL(string: actual)
            await provider.confirmAtlasSource(on: frame)?.value
            XCTAssertEqual(titles.last, name)
            XCTAssertEqual(try quota.readQuotaState(), home)
            return url
        }
        let original = try await rendered("Alpha", previous: nil)
        let originalEngine = bridge.ensureGazetteerEngine()
        let b = try serve("Bravo", 11)
        XCTAssertEqual(a.bbox, b.bbox)
        await store.refreshManagedRelease()
        let rejected = try XCTUnwrap(store.releaseOffer)
        _ = try serve("Alpha", 11)
        await store.confirmManagedRelease(rejected)
        XCTAssertTrue(committed.isEmpty)
        XCTAssertEqual(try InstalledPackRelease.read(dir).release.entry, a)
        try mount(a)
        XCTAssertEqual(provider.basemap, original)
        XCTAssertTrue(bridge.ensureGazetteerEngine() === originalEngine)
        var unchanged = ""
        provider.presentAtlasTitle("Alpha") { unchanged = $0 }
        XCTAssertEqual(unchanged, "Alpha")
        XCTAssertEqual(try quota.readQuotaState(), home)
        _ = try serve("Bravo", 11)
        await store.refreshManagedRelease()
        let update = try XCTUnwrap(store.releaseOffer)
        await store.confirmManagedRelease(update)
        XCTAssertEqual(committed, [11])
        XCTAssertEqual(try InstalledPackRelease.read(dir).release.entry, b)
        let second = try await rendered("Bravo", previous: original)
        let restored = try serve("Alpha", 12, rollback: 11)
        await store.refreshManagedRelease()
        let rollback = try XCTUnwrap(store.releaseOffer)
        XCTAssertTrue(rollback.isRollback)
        await store.confirmManagedRelease(rollback)
        XCTAssertEqual(committed, [11, 12])
        XCTAssertEqual(try InstalledPackRelease.read(dir).release.entry, restored)
        let third = try await rendered("Alpha", previous: second)
        XCTAssertNotEqual(third, original)
    }
}
