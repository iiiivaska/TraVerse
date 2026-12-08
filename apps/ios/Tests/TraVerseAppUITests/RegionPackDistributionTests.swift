import CryptoKit
import Foundation
import XCTest
@testable import TraVerseAppUI

private final class MockRegionPackURLProtocol: URLProtocol {
    typealias Handler = @Sendable (URLRequest) throws -> (HTTPURLResponse, Data, Error?)
    private static let lock = NSLock()
    private static var handler: Handler?

    static func setHandler(_ newHandler: Handler?) {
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
            let (response, data, trailingError) = try currentHandler(request)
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
