import CryptoKit
import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
import zlib
@testable import TraVerseAppUI

final class Issue383WorldTileRouterAndGazetteerTests: XCTestCase {

    // MARK: - 1. Composite World Tile Router + TraVerseWorldTileURLProtocol

    func testCompositeRouterTwoSyntheticPmTilesGzipInflationAndStatusCodes() async throws {
        let root = try makeTempDir(prefix: "tv-pr60a-router")
        defer { try? FileManager.default.removeItem(at: root) }

        let z: UInt8 = 10
        let xMoscow: UInt32 = 618
        let yMoscow: UInt32 = 320
        let xOblast: UInt32 = 620
        let yOblast: UInt32 = 321

        let moscowBox = Self.tileToLonLatBBox(z: z, x: xMoscow, y: yMoscow)
        let oblastBox = RegionPackCatalogBBox(
            minLon: moscowBox.minLon - 1.0,
            minLat: moscowBox.minLat - 1.0,
            maxLon: moscowBox.maxLon + 2.0,
            maxLat: moscowBox.maxLat + 1.0
        )

        let rawMoscowMvt = Data("MVT-MOSCOW-GZIP-PAYLOAD-V1".utf8)
        let rawOblastMvt = Data("MVT-OBLAST-RAW-PAYLOAD-V1".utf8)

        let moscowDir = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: moscowBox,
            tiles: [(Self.zxyToTileId(z: z, x: xMoscow, y: yMoscow), rawMoscowMvt)],
            gzipStored: true,
            releaseGeneration: UUID()
        )
        let oblastDir = try writeSyntheticPack(
            in: root,
            packId: "ru-mos-region",
            displayName: "Московская область",
            bbox: oblastBox,
            tiles: [(Self.zxyToTileId(z: z, x: xOblast, y: yOblast), rawOblastMvt)],
            gzipStored: false,
            releaseGeneration: UUID()
        )
        XCTAssertTrue(FileManager.default.fileExists(atPath: moscowDir.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: oblastDir.path))

        TraVerseWorldTileURLProtocol.resetDiagnosticsForTesting()
        let sessionPort = SyntheticPmTilesWorldRouterSession()
        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: sessionPort,
            bindGlobalProtocol: true
        )
        defer { coordinator.close() }

        XCTAssertTrue(coordinator.isHealthy)
        let snap = coordinator.snapshot
        XCTAssertEqual(snap.generation, 1)
        XCTAssertEqual(snap.mountedPacks.count, 2)

        // Nested smaller-area Moscow pack MUST have higher priorityRank than outer Moscow Oblast pack.
        let moscowMounted = try XCTUnwrap(snap.mountedPacks.first { $0.packId == "ru-mow-moscow" })
        let oblastMounted = try XCTUnwrap(snap.mountedPacks.first { $0.packId == "ru-mos-region" })
        XCTAssertGreaterThan(moscowMounted.priorityRank, oblastMounted.priorityRank)

        // ADR-006 redaction: description must never leak paths, pack names, or coordinates.
        XCTAssertEqual("\(moscowMounted)", "MountedIosWorldPack(<redacted>)")
        XCTAssertFalse("\(moscowMounted)".contains(root.path))
        XCTAssertFalse("\(moscowMounted)".contains("Москва"))

        // Bootstrap ephemeral URLSessionConfiguration checks (ADR-0009 §1.1).
        let config = IosWorldTileMapLibreBootstrap.makeSessionConfiguration()
        XCTAssertNil(config.urlCache)
        XCTAssertEqual(config.requestCachePolicy, .reloadIgnoringLocalCacheData)
        XCTAssertNil(config.httpCookieStorage)
        XCTAssertNil(config.urlCredentialStorage)
        XCTAssertEqual(config.protocolClasses?.count, 1)
        XCTAssertTrue(config.protocolClasses?.first === TraVerseWorldTileURLProtocol.self)

        let urlSession = URLSession(configuration: config)
        defer { urlSession.invalidateAndCancel() }

        // Route 1: TileJSON 200 + application/json + Cache-Control: no-store, max-age=0.
        let tileJsonURL = TraVerseWorldTileURLProtocol.tileJsonURL(generation: 1)
        XCTAssertEqual(tileJsonURL.absoluteString, "tv-world://127.0.0.1/v1/tilejson.json")
        let (tjData, tjResp) = try await urlSession.data(from: tileJsonURL)
        let tjHttp = try XCTUnwrap(tjResp as? HTTPURLResponse)
        XCTAssertEqual(tjHttp.statusCode, 200)
        XCTAssertEqual(tjHttp.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertEqual(tjHttp.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
        let tjObj = try XCTUnwrap(JSONSerialization.jsonObject(with: tjData) as? [String: Any])
        XCTAssertEqual(tjObj["tilejson"] as? String, "2.2.0")
        XCTAssertEqual(tjObj["tiles"] as? [String], ["tv-world://127.0.0.1/v1/tiles/{z}/{x}/{y}.pbf"])
        XCTAssertEqual(tjObj["minzoom"] as? Int, 0)
        XCTAssertEqual(tjObj["maxzoom"] as? Int, 14)

        // Route 2a: Gzipped PMTiles slice from Pack A -> inflated in-process before didLoad:.
        let moscowTileURL = try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/\(z)/\(xMoscow)/\(yMoscow).pbf"))
        let (moscowData, moscowResp) = try await urlSession.data(from: moscowTileURL)
        let moscowHttp = try XCTUnwrap(moscowResp as? HTTPURLResponse)
        XCTAssertEqual(moscowHttp.statusCode, 200)
        XCTAssertEqual(moscowHttp.value(forHTTPHeaderField: "Content-Type"), "application/x-protobuf")
        XCTAssertEqual(moscowHttp.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
        XCTAssertFalse(TraVerseWorldTileURLProtocol.hasGzipMagic(moscowData))
        XCTAssertEqual(moscowData, rawMoscowMvt)

        // Route 2b: Uncompressed PMTiles slice from Pack B -> 200 with exact bytes.
        let oblastTileURL = try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/\(z)/\(xOblast)/\(yOblast).pbf"))
        let (oblastData, oblastResp) = try await urlSession.data(from: oblastTileURL)
        let oblastHttp = try XCTUnwrap(oblastResp as? HTTPURLResponse)
        XCTAssertEqual(oblastHttp.statusCode, 200)
        XCTAssertEqual(oblastData, rawOblastMvt)

        // HEAD returns 200 with empty body.
        var headReq = URLRequest(url: moscowTileURL)
        headReq.httpMethod = "HEAD"
        let (headData, headResp) = try await urlSession.data(for: headReq)
        XCTAssertEqual((headResp as? HTTPURLResponse)?.statusCode, 200)
        XCTAssertTrue(headData.isEmpty)

        // Missing tile -> HTTP 204 No Content + no-store.
        let missURL = try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/\(z)/10/10.pbf"))
        let (missData, missResp) = try await urlSession.data(from: missURL)
        let missHttp = try XCTUnwrap(missResp as? HTTPURLResponse)
        XCTAssertEqual(missHttp.statusCode, 204)
        XCTAssertEqual(missHttp.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
        XCTAssertTrue(missData.isEmpty)

        // Malformed paths / out-of-range coordinates -> HTTP 400.
        let badURLs = [
            "tv-world://127.0.0.1/v0/tilejson.json",
            "tv-world://127.0.0.1/v1/tiles/17/0/0.pbf",
            "tv-world://127.0.0.1/v1/tiles/10/1024/0.pbf",
            "tv-world://127.0.0.1/v1/tiles/10/0/1024.pbf",
            "tv-world://127.0.0.1/v1/tiles/10/0/0.png",
            "tv-world://127.0.0.1/unknown/path",
        ]
        for raw in badURLs {
            let badURL = try XCTUnwrap(URL(string: raw))
            let (data, resp) = try await urlSession.data(from: badURL)
            let http = try XCTUnwrap(resp as? HTTPURLResponse)
            XCTAssertEqual(http.statusCode, 400, "Expected 400 for \(raw)")
            XCTAssertEqual(http.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
            XCTAssertTrue(data.isEmpty)
        }

        // Zero-leak firewall -> HTTP 403 for any external http/https, symbolic host, port, or non-GET/HEAD method.
        let blockedURLs = [
            "https://tile.openstreetmap.org/10/618/320.png",
            "http://example.com/leak",
            "tv-world://world.traverse.local/v1/tilejson.json",
            "tv-world://127.0.0.1:8080/v1/tilejson.json",
        ]
        let blockedBefore = TraVerseWorldTileURLProtocol.blockedExternalRequestCount
        for raw in blockedURLs {
            let url = try XCTUnwrap(URL(string: raw))
            let (data, resp) = try await urlSession.data(from: url)
            let http = try XCTUnwrap(resp as? HTTPURLResponse)
            XCTAssertEqual(http.statusCode, 403, "Expected 403 for \(raw)")
            XCTAssertEqual(http.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
            XCTAssertTrue(data.isEmpty)
        }
        var postReq = URLRequest(url: tileJsonURL)
        postReq.httpMethod = "POST"
        let (_, postResp) = try await urlSession.data(for: postReq)
        XCTAssertEqual((postResp as? HTTPURLResponse)?.statusCode, 403)
        XCTAssertEqual(
            TraVerseWorldTileURLProtocol.blockedExternalRequestCount,
            blockedBefore + Int64(blockedURLs.count + 1)
        )
        XCTAssertGreaterThan(TraVerseWorldTileURLProtocol.interceptedRequestCount, 0)
    }

    func testGunzipBoundedRejectsCorruptAndOversizeOver16MiB() throws {
        let sample = Data("TraVerse-MVT-Vector-Tile-Payload-1234567890".utf8)
        let compressed = try XCTUnwrap(Self.gzipDeflate(sample))
        XCTAssertTrue(TraVerseWorldTileURLProtocol.hasGzipMagic(compressed))
        XCTAssertEqual(TraVerseWorldTileURLProtocol.gunzipBounded(compressed), sample)

        // Corrupt gzip payload -> nil.
        let corrupt = Data([0x1F, 0x8B, 0x08, 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0x00, 0xFF, 0xDE, 0xAD])
        XCTAssertNil(TraVerseWorldTileURLProtocol.gunzipBounded(corrupt))

        // Oversize gzip bomb (> 16 MiB decompressed) -> rejected cleanly with nil & HTTP 204 via protocol.
        let oversizeRaw = Data(count: TraVerseWorldTileURLProtocol.maxDecompressedTileBytes + 4_096)
        let gzipBomb = try XCTUnwrap(Self.gzipDeflate(oversizeRaw))
        XCTAssertLessThan(gzipBomb.count, 128 * 1024)
        XCTAssertNil(TraVerseWorldTileURLProtocol.gunzipBounded(gzipBomb))

        let root = try makeTempDir(prefix: "tv-pr60a-bomb")
        defer { try? FileManager.default.removeItem(at: root) }
        let box = Self.tileToLonLatBBox(z: 10, x: 618, y: 320)
        _ = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: box,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data([0x01]))],
            gzipStored: false,
            releaseGeneration: nil
        )
        let bombSession = StubTileWorldRouterSession(
            tileResult: NativeWorldTileResult(
                status: .ok,
                data: gzipBomb,
                generation: 1,
                isGzipped: true,
                wasMerged: false,
                sourcePackCount: 1
            )
        )
        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: bombSession,
            bindGlobalProtocol: false
        )
        defer { coordinator.close() }

        let req = URLRequest(url: try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/10/618/320.pbf")))
        let (resp, body) = TraVerseWorldTileURLProtocol.buildResponse(for: req, coordinator: coordinator)
        XCTAssertEqual(resp.statusCode, 204)
        XCTAssertTrue(body.isEmpty)
    }

    @MainActor
    func testGenerationBumpSourceFencingMultiPolygonMaskAndThreeTierFallback() async throws {
        final class MockFrame: AtlasTitleRenderSource {
            let isAtlasMapVisible = true
            var atlasBasemapURL: URL?
        }

        let root = try makeTempDir(prefix: "tv-pr60a-fencing")
        defer { try? FileManager.default.removeItem(at: root) }

        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let boxB = RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13)
        let packADir = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("TILE-A".utf8))],
            gzipStored: true,
            releaseGeneration: UUID()
        )
        let packBDir = try writeSyntheticPack(
            in: root,
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            bbox: boxB,
            tiles: [(Self.zxyToTileId(z: 10, x: 598, y: 298), Data("TILE-B".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )

        // Symlinked pack directory must be rejected by canonicalizer.
        let externalDir = try makeTempDir(prefix: "tv-pr60a-symlink-target")
        defer { try? FileManager.default.removeItem(at: externalDir) }
        try Data("pmtiles".utf8).write(to: externalDir.appendingPathComponent("basemap.pmtiles"))
        try FileManager.default.createSymbolicLink(
            at: root.appendingPathComponent("ru-sym-escape"),
            withDestinationURL: externalDir
        )
        XCTAssertNil(
            IosWorldPackPathCanonicalizer.canonicalizeActiveBasemap(
                regionPacksRoot: root,
                packId: "ru-sym-escape"
            )
        )

        let sessionPort = SyntheticPmTilesWorldRouterSession()
        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: sessionPort,
            bindGlobalProtocol: false
        )
        defer { coordinator.close() }

        let overview = URL(fileURLWithPath: "/tmp/world-overview-z0-z6.pmtiles")
        let provider = try LiveMapLibreViewportProvider(
            installedPack: packADir,
            regionPacksRoot: root,
            route: [],
            cells: [],
            center: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62),
            packBBox: boxA,
            overviewBasemap: overview
        )
        provider.attachWorldTileRouter(coordinator)

        // Tier 1: Composite World Mode -> tv-world://127.0.0.1/v1/tilejson.json + MultiPolygon regional-mask.
        XCTAssertTrue(provider.isWorldTileRouterActive)
        XCTAssertEqual(provider.worldGeneration, 1)
        XCTAssertEqual(provider.mountedPackBBoxes.count, 2)
        XCTAssertEqual(provider.expectedAtlasSourceURL?.absoluteString, "tv-world://127.0.0.1/v1/tilejson.json")

        let compositeStyleJson = try OfflineAtlasStyle.json(
            basemap: provider.basemap,
            basemapSourceURLString: provider.effectiveBasemapSourceURLString,
            packBBox: provider.packBBox,
            packBBoxes: provider.effectiveRegionalMaskBBoxes,
            overviewBasemap: overview,
            theme: TvTheme.resolve(.atlasLight),
            relief: false
        )
        let styleObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(compositeStyleJson.utf8)) as? [String: Any])
        let sources = try XCTUnwrap(styleObj["sources"] as? [String: Any])
        let overviewSrc = try XCTUnwrap(sources["overview"] as? [String: Any])
        let basemapSrc = try XCTUnwrap(sources["basemap"] as? [String: Any])
        let maskSrc = try XCTUnwrap(sources["regional-mask"] as? [String: Any])
        let maskData = try XCTUnwrap(maskSrc["data"] as? [String: Any])
        let maskProperties = try XCTUnwrap(maskData["properties"] as? [String: Any])
        let maskGeom = try XCTUnwrap(maskData["geometry"] as? [String: Any])
        let maskCoords = try XCTUnwrap(maskGeom["coordinates"] as? [[[[Double]]]])

        XCTAssertEqual(overviewSrc["url"] as? String, "pmtiles://" + overview.absoluteString)
        XCTAssertEqual(basemapSrc["url"] as? String, "tv-world://127.0.0.1/v1/tilejson.json")
        XCTAssertTrue(maskProperties.isEmpty)
        XCTAssertEqual(maskGeom["type"] as? String, "MultiPolygon")
        XCTAssertEqual(maskCoords.count, 2)

        // Source-confirmation fencing across generation bump v1 -> v2.
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
        let frame = MockFrame()
        _ = provider.beginAtlasPitch(on: frame, settings: store.makeMapViewportContext(for: .atlasCorridor))
        var emittedCenters: [Double] = []
        provider.onAtlasViewport = { if let s = $0 { emittedCenters.append(s.center.lonDeg) } }

        func sample(_ lon: Double) -> LiveMapLibreViewportProvider.AtlasViewport {
            let rev = provider.revision
            return .init(center: RedactedGeoPoint(latDeg: 55.75, lonDeg: lon), zoom: 12.0) { provider.revision == rev }
        }

        frame.atlasBasemapURL = URL(string: "tv-world://127.0.0.1/v1/tilejson.json")
        _ = provider.confirmAtlasSource(on: frame)
        provider.submitAtlasViewport(sample(37.62), on: frame)
        XCTAssertEqual(emittedCenters, [37.62])

        // Delete pack B -> refresh bumps generation to v2, invalidates v1 tiles, and fences stale v1 frames.
        try FileManager.default.removeItem(at: packBDir)
        provider.refreshWorldTileRouter()
        XCTAssertEqual(provider.worldGeneration, 2)
        XCTAssertEqual(provider.mountedPackBBoxes, [boxA])
        XCTAssertEqual(provider.expectedAtlasSourceURL?.absoluteString, "tv-world://127.0.0.1/v2/tilejson.json")

        let staleTileReq = URLRequest(url: try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/10/618/320.pbf")))
        let (staleResp, staleBody) = TraVerseWorldTileURLProtocol.buildResponse(for: staleTileReq, coordinator: coordinator)
        XCTAssertEqual(staleResp.statusCode, 204)
        XCTAssertTrue(staleBody.isEmpty)

        var titles: [String] = []
        provider.presentAtlasTitle("Москва") { titles.append($0) }
        XCTAssertEqual(titles, ["Офлайн-карта"])
        // Frame still has v1 URL -> rejected!
        XCTAssertNil(provider.confirmAtlasSource(on: frame))
        provider.submitAtlasViewport(sample(37.70), on: frame)
        XCTAssertEqual(emittedCenters, [37.62])

        // Frame updates to v2 URL -> confirmed and title published!
        frame.atlasBasemapURL = URL(string: "tv-world://127.0.0.1/v2/tilejson.json")
        let confirmedTask = try XCTUnwrap(provider.confirmAtlasSource(on: frame))
        await confirmedTask.value
        XCTAssertEqual(titles, ["Офлайн-карта", "Москва"])
        provider.submitAtlasViewport(sample(37.71), on: frame)
        XCTAssertEqual(emittedCenters, [37.62, 37.71])

        // Tier 2: Rollback / router disabled -> single-pack fallback to pmtiles://.
        provider.enableWorldTileRouter = false
        XCTAssertFalse(provider.isWorldTileRouterActive)
        let expectedSingleURL = "pmtiles://" + (try XCTUnwrap(provider.basemap)).absoluteString
        XCTAssertEqual(provider.effectiveBasemapSourceURLString, expectedSingleURL)
        XCTAssertEqual(provider.effectiveRegionalMaskBBoxes, [boxA])
        provider.enableWorldTileRouter = true

        // Tier 3: 0 installed packs -> overview-only mode (nil expectedAtlasSourceURL does NOT block submitAtlasViewport).
        try FileManager.default.removeItem(at: packADir)
        provider.unmountInstalledPack()
        XCTAssertFalse(provider.isWorldTileRouterActive)
        XCTAssertFalse(provider.hasInstalledPack)
        XCTAssertNil(provider.effectiveBasemapSourceURLString)
        XCTAssertNil(provider.expectedAtlasSourceURL)

        let overviewOnlyJson = try OfflineAtlasStyle.json(
            basemap: provider.basemap,
            basemapSourceURLString: provider.effectiveBasemapSourceURLString,
            packBBox: provider.packBBox,
            packBBoxes: provider.effectiveRegionalMaskBBoxes,
            overviewBasemap: overview,
            theme: TvTheme.resolve(.atlasLight),
            relief: false
        )
        let overviewObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(overviewOnlyJson.utf8)) as? [String: Any])
        let overviewSources = try XCTUnwrap(overviewObj["sources"] as? [String: Any])
        XCTAssertNotNil(overviewSources["overview"])
        XCTAssertNil(overviewSources["basemap"])
        XCTAssertNil(overviewSources["regional-mask"])

        frame.atlasBasemapURL = nil
        provider.submitAtlasViewport(sample(39.50), on: frame)
        XCTAssertEqual(emittedCenters, [37.62, 37.71, 39.50])
    }

    // MARK: - 2. Multi-Pack Gazetteer Merger + Per-Pack Cache & Eviction

    func testMultiPackGazetteerTieringMaxLocalPacks4AndBorderDeduplication() {
        let camera = RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)

        // Nested city pack (smaller area) + outer oblast pack (contains camera, larger area) + 4 more packs at increasing distances.
        let moscowCity = PackGazetteerSource(
            packId: "ru-mow-moscow",
            regionLabel: "Москва",
            bbox: RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.89000, lonDeg: 37.60000), nameRu: "Приграничная улица"),
                GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.7310, lonDeg: 37.6010), nameRu: "Парк Горького"),
            ]
        )
        let moscowOblast = PackGazetteerSource(
            packId: "ru-mos-region",
            regionLabel: "Московская область",
            bbox: RegionPackCatalogBBox(minLon: 35.50, minLat: 54.50, maxLon: 40.00, maxLat: 56.90),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.9100, lonDeg: 37.7400), nameRu: "Мытищи"),
                // Duplicate within ~4.4 m (< 11 m 1e-4° bucket) of Moscow's border street -> must dedup in favor of higher-priority Moscow!
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.89003, lonDeg: 37.60002), nameRu: "Приграничная улица"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.9200, lonDeg: 37.7500), nameRu: "Областная улица"),
            ]
        )
        let pack3 = PackGazetteerSource(
            packId: "ru-klu-tula-ryazan",
            regionLabel: "Тула",
            bbox: RegionPackCatalogBBox(minLon: 36.00, minLat: 53.75, maxLon: 41.25, maxLat: 54.75),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 54.1931, lonDeg: 37.6173), nameRu: "Тула"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 54.1950, lonDeg: 37.6200), nameRu: "Тульская улица"),
            ]
        )
        let pack4 = PackGazetteerSource(
            packId: "ru-lip-tambov",
            regionLabel: "Липецк",
            bbox: RegionPackCatalogBBox(minLon: 38.25, minLat: 52.00, maxLon: 42.50, maxLat: 53.75),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 52.6088, lonDeg: 39.5992), nameRu: "Липецк"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 52.6100, lonDeg: 39.6000), nameRu: "Липецкая улица"),
            ]
        )
        let pack5 = PackGazetteerSource(
            packId: "ru-spe-saint-petersburg",
            regionLabel: "Санкт-Петербург",
            bbox: RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 59.9343, lonDeg: 30.3351), nameRu: "Санкт-Петербург"),
                GazetteerEntry(kind: .placeDistrict, coordinate: RedactedGeoPoint(latDeg: 59.9500, lonDeg: 30.3167), nameRu: "Петроградский"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 59.9350, lonDeg: 30.3250), nameRu: "Невский проспект"),
            ]
        )
        let pack6 = PackGazetteerSource(
            packId: "ru-kda-sochi",
            regionLabel: "Сочи",
            bbox: RegionPackCatalogBBox(minLon: 39.50, minLat: 43.40, maxLon: 40.20, maxLat: 43.80),
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 43.5855, lonDeg: 39.7231), nameRu: "Сочи"),
                GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 43.5700, lonDeg: 39.7400), nameRu: "Дендрарий"),
            ]
        )

        let allPacks = [pack6, pack5, moscowOblast, pack4, moscowCity, pack3]
        XCTAssertEqual("\(moscowCity)", "PackGazetteerSource(<redacted>)")

        // Ordering: nested Moscow beats outer Oblast, then Tula, Lipetsk (first 4 local packs).
        let nearest4 = IosMultiPackGazetteer.selectNearestPackIds(allPacks, cameraCenter: camera)
        XCTAssertEqual(nearest4, ["ru-mow-moscow", "ru-mos-region", "ru-klu-tula-ryazan", "ru-lip-tambov"])

        // Global tier (placeCity / placeDistrict) MUST include pack #5 (SPb) and pack #6 (Sochi).
        let spbCityHits = IosMultiPackGazetteer.search(query: "Санкт-Петербург", packs: allPacks, cameraCenter: camera)
        XCTAssertEqual(spbCityHits.count, 1)
        XCTAssertEqual(spbCityHits.first?.packId, "ru-spe-saint-petersburg")
        XCTAssertEqual(spbCityHits.first?.regionLabel, "Санкт-Петербург")

        let spbDistrictHits = IosMultiPackGazetteer.search(query: "Петроградский", packs: allPacks, cameraCenter: camera)
        XCTAssertEqual(spbDistrictHits.count, 1)
        XCTAssertEqual(spbDistrictHits.first?.packId, "ru-spe-saint-petersburg")

        let sochiCityHits = IosMultiPackGazetteer.search(query: "Сочи", packs: allPacks, cameraCenter: camera)
        XCTAssertEqual(sochiCityHits.count, 1)
        XCTAssertEqual(sochiCityHits.first?.packId, "ru-kda-sochi")

        // Local tier from pack #4 (Lipetsk) IS included; local tier from pack #5 (SPb street) and pack #6 (Sochi park) are EXCLUDED when camera is in Moscow!
        XCTAssertEqual(IosMultiPackGazetteer.search(query: "Липецкая улица", packs: allPacks, cameraCenter: camera).count, 1)
        XCTAssertTrue(IosMultiPackGazetteer.search(query: "Невский проспект", packs: allPacks, cameraCenter: camera).isEmpty)
        XCTAssertTrue(IosMultiPackGazetteer.search(query: "Дендрарий", packs: allPacks, cameraCenter: camera).isEmpty)

        // Moving camera to SPb dynamically includes SPb's local street!
        let spbCamera = RedactedGeoPoint(latDeg: 59.934, lonDeg: 30.335)
        let nevskyHits = IosMultiPackGazetteer.search(query: "Невский проспект", packs: allPacks, cameraCenter: spbCamera)
        XCTAssertEqual(nevskyHits.count, 1)
        XCTAssertEqual(nevskyHits.first?.packId, "ru-spe-saint-petersburg")
        XCTAssertEqual(nevskyHits.first?.regionLabel, "Санкт-Петербург")

        // Border deduplication within ~11 m keeps 1 result tagged with nested Moscow packId/regionLabel.
        let borderHits = IosMultiPackGazetteer.search(query: "Приграничная улица", packs: allPacks, cameraCenter: camera)
        XCTAssertEqual(borderHits.count, 1)
        XCTAssertEqual(borderHits.first?.packId, "ru-mow-moscow")
        XCTAssertEqual(borderHits.first?.regionLabel, "Москва")
    }

    func testBridgeMultiPackGazetteerCacheInvalidationOnGenerationChangeAndImmediateEvictionOnDelete() throws {
        let root = try makeTempDir(prefix: "tv-pr60a-gazetteer-bridge")
        defer { try? FileManager.default.removeItem(at: root) }
        let packsRoot = root.appendingPathComponent("region_packs", isDirectory: true)
        try FileManager.default.createDirectory(at: packsRoot, withIntermediateDirectories: true)

        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let boxB = RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13)
        let genA = UUID()
        let genB1 = UUID()
        let genB2 = UUID()

        let packADir = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("A".utf8))],
            gzipStored: false,
            releaseGeneration: genA
        )
        let packBDir = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            bbox: boxB,
            tiles: [(Self.zxyToTileId(z: 10, x: 598, y: 298), Data("B1".utf8))],
            gzipStored: false,
            releaseGeneration: genB1
        )

        let spyCore = MultiPackGazetteerSpyCore { pmtilesPath in
            if pmtilesPath.contains("ru-mow-moscow") {
                return [
                    GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
                    GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.7652, lonDeg: 37.6048), nameRu: "Тверская улица"),
                ]
            }
            if pmtilesPath.contains(genB2.uuidString) {
                return [
                    GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 59.9343, lonDeg: 30.3351), nameRu: "Санкт-Петербург"),
                    GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 59.9720, lonDeg: 30.2650), nameRu: "Елагин остров"),
                ]
            }
            return [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 59.9343, lonDeg: 30.3351), nameRu: "Санкт-Петербург"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 59.9350, lonDeg: 30.3250), nameRu: "Невский проспект"),
            ]
        }

        let mainStore = try SqliteAtlasMainStore(mainSqliteURL: root.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: root.appendingPathComponent("wal"), nativeCore: spyCore)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: mainStore,
            riderID: "rider-pr60a",
            nativeCore: spyCore,
            walRecorder: wal,
            installedPackDirectory: packADir,
            regionPacksRoot: packsRoot
        )

        // 1. Initial multi-pack search indexes both packs (2 builds) and finds entries from BOTH packs!
        let moscowHits = bridge.searchMultiPackGazetteer(
            query: "Тверская",
            cameraCenter: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
        )
        XCTAssertEqual(moscowHits.count, 1)
        XCTAssertEqual(moscowHits.first?.packId, "ru-mow-moscow")
        XCTAssertEqual(moscowHits.first?.regionLabel, "Москва")
        XCTAssertEqual(spyCore.buildCount, 2)

        // 2. Second query with unchanged files hits in-memory cache (0 new builds!) and finds SPb street too.
        let spbHits = bridge.searchMultiPackGazetteer(
            query: "Невский",
            cameraCenter: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.33)
        )
        XCTAssertEqual(spbHits.count, 1)
        XCTAssertEqual(spbHits.first?.packId, "ru-spe-saint-petersburg")
        XCTAssertEqual(spbHits.first?.regionLabel, "Санкт-Петербург")
        XCTAssertEqual(spyCore.buildCount, 2)
        XCTAssertEqual(bridge.cachedPackGazetteerIdsSnapshot(), Set(["ru-mow-moscow", "ru-spe-saint-petersburg"]))

        // 3. Macro places span BOTH packs.
        let macros = Set(bridge.multiPackGazetteerMacroEntries().map(\.nameRu))
        XCTAssertEqual(macros, Set(["Москва", "Санкт-Петербург"]))

        // 4. Update pack B release generation -> invalidates ONLY pack B (1 rebuild, not 2!).
        try writeReleaseReceipt(
            in: packBDir,
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            bbox: boxB,
            generation: genB2,
            sequence: 2
        )
        // Create hardlink .basemap-<genB2>.pmtiles so activeBasemapPath reflects the new generation.
        let baseB = packBDir.appendingPathComponent("basemap.pmtiles")
        let genB2File = packBDir.appendingPathComponent(".basemap-\(genB2.uuidString).pmtiles")
        try FileManager.default.linkItem(at: baseB, to: genB2File)
        bridge.invalidateMultiPackGazetteerIndex()

        let updatedHits = bridge.searchMultiPackGazetteer(
            query: "Елагин",
            cameraCenter: RedactedGeoPoint(latDeg: 59.97, lonDeg: 30.26)
        )
        XCTAssertEqual(updatedHits.count, 1)
        XCTAssertEqual(updatedHits.first?.entry.nameRu, "Елагин остров")
        XCTAssertEqual(spyCore.buildCount, 3)

        // 5. Delete pack B from disk -> immediately evicted from cache & search results!
        try FileManager.default.removeItem(at: packBDir)
        let evicted = bridge.evictDeletedPackGazetteers()
        XCTAssertEqual(evicted, Set(["ru-spe-saint-petersburg"]))
        let afterDeleteSpb = bridge.searchMultiPackGazetteer(
            query: "Санкт-Петербург",
            cameraCenter: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.33)
        )
        XCTAssertTrue(afterDeleteSpb.isEmpty)
        XCTAssertEqual(bridge.cachedPackGazetteerIdsSnapshot(), Set(["ru-mow-moscow"]))
        XCTAssertEqual(bridge.searchMultiPackGazetteer(query: "Тверская").count, 1)
        XCTAssertEqual(spyCore.buildCount, 3)
    }

    // MARK: - 3. R2 QA Regression Tests (DEF-1 .. DEF-7)

    func testDef1ConcurrentStartLoadingAndStopLoadingDeliversZeroPostStopCallbacksAndClearsPendingOp() throws {
        let root = try makeTempDir(prefix: "tv-pr60a-def1")
        defer { try? FileManager.default.removeItem(at: root) }
        let box = Self.tileToLonLatBBox(z: 10, x: 618, y: 320)
        _ = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: box,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("TILE-DEF1".utf8))],
            gzipStored: false,
            releaseGeneration: nil
        )

        let delayedSession = DelayedTileWorldRouterSession(
            payload: Data("TILE-DEF1-BODY".utf8),
            delayMicros: 400
        )
        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: delayedSession,
            bindGlobalProtocol: true
        )
        defer { coordinator.close() }

        let tileURL = try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/10/618/320.pbf"))

        // 1. Concurrent startLoading + stopLoading race across 80 iterations: 0 callbacks after stopLoading() returns.
        for iter in 0..<80 {
            let client = SpyURLProtocolClient()
            let proto = TraVerseWorldTileURLProtocol(
                request: URLRequest(url: tileURL),
                cachedResponse: nil,
                client: client
            )
            proto.startLoading()
            usleep(UInt32((iter % 8) * 120))
            proto.stopLoading()
            client.markStopLoadingReturned()
            // Allow worker queue to finish any in-flight work before checking post-stop invariant.
            usleep(1_000)
            XCTAssertEqual(client.callbacksAfterStopCount, 0, "Iteration \(iter) delivered callback after stopLoading() returned")
            XCTAssertFalse(proto.hasPendingOperationForTesting, "Iteration \(iter) leaked pendingOperation")
        }

        // 2. Normal completion with re-entrant stopLoading() inside didFinishLoading: no deadlock and pendingOperation cleared.
        let finishExpectation = expectation(description: "re-entrant stopLoading completes")
        let reentrantClient = SpyURLProtocolClient(callStopOnFinish: true) {
            finishExpectation.fulfill()
        }
        let normalProto = TraVerseWorldTileURLProtocol(
            request: URLRequest(url: tileURL),
            cachedResponse: nil,
            client: reentrantClient
        )
        normalProto.startLoading()
        wait(for: [finishExpectation], timeout: 5.0)
        // Wait briefly for BlockOperation defer cleanup after didFinishLoading.
        let deadline = Date().addingTimeInterval(2.0)
        while normalProto.hasPendingOperationForTesting && Date() < deadline {
            usleep(500)
        }
        XCTAssertFalse(normalProto.hasPendingOperationForTesting)
        XCTAssertEqual(reentrantClient.callbacksAfterStopCount, 0)
    }

    func testDef2RepeatedKeystrokeSearchReusesCachedEngineWithoutDiskIoOrReNormalization() throws {
        let root = try makeTempDir(prefix: "tv-pr60a-def2")
        defer { try? FileManager.default.removeItem(at: root) }
        let packsRoot = root.appendingPathComponent("region_packs", isDirectory: true)
        try FileManager.default.createDirectory(at: packsRoot, withIntermediateDirectories: true)

        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let boxB = RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13)
        let packADir = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("A".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )
        _ = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            bbox: boxB,
            tiles: [(Self.zxyToTileId(z: 10, x: 598, y: 298), Data("B".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )

        let spyCore = MultiPackGazetteerSpyCore { path in
            if path.contains("ru-mow-moscow") {
                return [
                    GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
                    GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.7652, lonDeg: 37.6048), nameRu: "Тверская улица"),
                ]
            }
            return [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 59.9343, lonDeg: 30.3351), nameRu: "Санкт-Петербург"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 59.9350, lonDeg: 30.3250), nameRu: "Невский проспект"),
            ]
        }

        let mainStore = try SqliteAtlasMainStore(mainSqliteURL: root.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: root.appendingPathComponent("wal"), nativeCore: spyCore)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: mainStore,
            riderID: "rider-def2",
            nativeCore: spyCore,
            walRecorder: wal,
            installedPackDirectory: packADir,
            regionPacksRoot: packsRoot
        )

        let moscowCam = RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
        // Warm once, then simulate sequential keystrokes ("Т", "Тв", "Тве", "Твер", "Тверс").
        _ = bridge.ensureMultiPackGazetteerSources()
        for prefix in ["Т", "Тв", "Тве", "Твер", "Тверс"] {
            let hits = bridge.searchMultiPackGazetteer(
                query: prefix,
                cameraCenter: moscowCam,
                allowSynchronousWarmup: false
            )
            XCTAssertFalse(hits.isEmpty, "Expected hit for prefix \(prefix)")
        }

        let diag = bridge.gazetteerCacheDiagnosticsForTesting()
        XCTAssertEqual(spyCore.buildCount, 2, "Per-pack .bin must be built only once per pack")
        XCTAssertEqual(diag.diskScans, 1, "Repeated keystrokes must NOT re-scan regionPacksRoot on disk")
        XCTAssertEqual(diag.engineMerges, 1, "Repeated keystrokes at same camera must reuse pre-normalized merged engine")
    }

    func testDef3NonFiniteCoordinatesNeverTrapOrViolateStrictWeakOrdering() {
        let nanPt = RedactedGeoPoint(latDeg: .nan, lonDeg: .nan)
        let posInfPt = RedactedGeoPoint(latDeg: .infinity, lonDeg: 37.6)
        let negInfPt = RedactedGeoPoint(latDeg: 55.7, lonDeg: -.infinity)

        // 1. GazetteerEntry.init and dedupKey never trap on NaN / +/-inf.
        let nanEntry = GazetteerEntry(kind: .street, coordinate: nanPt, nameRu: "Тестовая улица")
        let infEntry = GazetteerEntry(kind: .placeCity, coordinate: posInfPt, nameRu: "Бесконечность")
        let negInfEntry = GazetteerEntry(kind: .park, coordinate: negInfPt, nameRu: "Парк")
        XCTAssertTrue(nanEntry.id.contains("invalid"))
        XCTAssertTrue(IosMultiPackGazetteer.dedupKey(for: nanEntry).contains("invalid"))
        XCTAssertTrue(IosMultiPackGazetteer.dedupKey(for: infEntry).contains("invalid"))
        XCTAssertTrue(IosMultiPackGazetteer.dedupKey(for: negInfEntry).contains("invalid"))

        // 2. OfflineGazetteerParser.encode filters non-finite entries without trapping.
        let validEntry = GazetteerEntry(
            kind: .placeCity,
            coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173),
            nameRu: "Москва"
        )
        let encoded = OfflineGazetteerParser.encode([nanEntry, validEntry, infEntry])
        XCTAssertEqual((try? OfflineGazetteerParser.parse(encoded))?.map(\.nameRu), ["Москва"])

        // 3. orderPacks and search handle NaN / +/-inf cameraCenter and bboxes deterministically without violating strict weak ordering.
        let validPack = PackGazetteerSource(
            packId: "ru-mow-moscow",
            regionLabel: "Москва",
            bbox: RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95),
            entries: [validEntry, nanEntry]
        )
        let nanBBoxPack = PackGazetteerSource(
            packId: "zz-nan-pack",
            regionLabel: "NaN",
            bbox: RegionPackCatalogBBox(minLon: .nan, minLat: 55.0, maxLon: 38.0, maxLat: 56.0),
            entries: [infEntry]
        )
        let infBBoxPack = PackGazetteerSource(
            packId: "aa-inf-pack",
            regionLabel: "Inf",
            bbox: RegionPackCatalogBBox(minLon: -.infinity, minLat: 55.0, maxLon: .infinity, maxLat: 56.0),
            entries: [negInfEntry]
        )
        let mixedPacks = [nanBBoxPack, infBBoxPack, validPack]

        for badCam in [nanPt, posInfPt, negInfPt] {
            let ordered = IosMultiPackGazetteer.orderPacks(mixedPacks, relativeTo: badCam)
            XCTAssertEqual(ordered.map(\.packId), ["ru-mow-moscow", "aa-inf-pack", "zz-nan-pack"])
            let hits = IosMultiPackGazetteer.search(query: "Москва", packs: mixedPacks, cameraCenter: badCam)
            XCTAssertEqual(hits.count, 1)
            XCTAssertEqual(hits.first?.entry.nameRu, "Москва")
            XCTAssertNil(hits.first?.distanceFromCameraMeters)
            XCTAssertTrue(hits.first?.score.isFinite == true)
        }

        // Valid camera + NaN entry coordinate also scores finitely with nil distance.
        let goodCam = RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
        let nanEntryHits = IosMultiPackGazetteer.search(query: "Тестовая", packs: [validPack], cameraCenter: goodCam)
        XCTAssertEqual(nanEntryHits.count, 1)
        XCTAssertNil(nanEntryHits.first?.distanceFromCameraMeters)
        XCTAssertTrue(nanEntryHits.first?.score.isFinite == true)
    }

    func testDef4TransientGazetteerBuildFailureRecoversAndSymlinkBinURLIsRejected() throws {
        let root = try makeTempDir(prefix: "tv-pr60a-def4")
        defer { try? FileManager.default.removeItem(at: root) }
        let packsRoot = root.appendingPathComponent("region_packs", isDirectory: true)
        try FileManager.default.createDirectory(at: packsRoot, withIntermediateDirectories: true)

        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let packADir = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("A".utf8))],
            gzipStored: false,
            releaseGeneration: nil
        )

        // 1. Transient failure on first build MUST NOT poison cachedPackGazetteers with empty entries.
        let flakyCore = FlakyGazetteerSpyCore(
            failCount: 1,
            entries: [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
            ]
        )
        let mainStore = try SqliteAtlasMainStore(mainSqliteURL: root.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: root.appendingPathComponent("wal"), nativeCore: flakyCore)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: mainStore,
            riderID: "rider-def4",
            nativeCore: flakyCore,
            walRecorder: wal,
            installedPackDirectory: packADir,
            regionPacksRoot: packsRoot
        )

        let firstTry = bridge.ensureMultiPackGazetteerSources()
        XCTAssertTrue(firstTry.isEmpty)
        XCTAssertTrue(bridge.cachedPackGazetteerIdsSnapshot().isEmpty)
        XCTAssertTrue(bridge.isMultiPackGazetteerDirty)

        // Second attempt recovers cleanly and populates cache!
        let secondTry = bridge.ensureMultiPackGazetteerSources()
        XCTAssertEqual(secondTry.count, 1)
        XCTAssertEqual(secondTry.first?.entries.map(\.nameRu), ["Москва"])
        XCTAssertEqual(bridge.cachedPackGazetteerIdsSnapshot(), Set(["ru-mow-moscow"]))
        XCTAssertFalse(bridge.isMultiPackGazetteerDirty)

        // 2. Symlinked gazetteer_v1.bin MUST be rejected without reading external target!
        let externalBin = root.appendingPathComponent("secret-external-gazetteer.bin")
        let fakeData = OfflineGazetteerParser.encode([
            GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62), nameRu: "Секрет"),
        ])
        try fakeData.write(to: externalBin, options: .atomic)
        let binURL = packADir.appendingPathComponent("gazetteer_v1.bin")
        try? FileManager.default.removeItem(at: binURL)
        try FileManager.default.createSymbolicLink(at: binURL, withDestinationURL: externalBin)

        bridge.invalidateMultiPackGazetteerIndex()
        let symlinkSources = bridge.ensureMultiPackGazetteerSources()
        XCTAssertTrue(symlinkSources.isEmpty)
        XCTAssertTrue(bridge.cachedPackGazetteerIdsSnapshot().isEmpty)
    }

    func testDef5StrictCanonicalURLParsingRejectsNonCanonicalPathsWith400() throws {
        let root = try makeTempDir(prefix: "tv-pr60a-def5")
        defer { try? FileManager.default.removeItem(at: root) }
        let box = Self.tileToLonLatBBox(z: 10, x: 618, y: 320)
        _ = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: box,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("MVT".utf8))],
            gzipStored: false,
            releaseGeneration: nil
        )
        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: SyntheticPmTilesWorldRouterSession(),
            bindGlobalProtocol: false
        )
        defer { coordinator.close() }

        let nonCanonicalURLs = [
            "tv-world://127.0.0.1/v1/tilejson.json/",
            "tv-world://127.0.0.1/v1//tiles/10/618/320.pbf",
            "tv-world://127.0.0.1/v1/%74ilejson.json",
            "tv-world://127.0.0.1/v+1/tiles/+10/+618/+320.pbf",
            "tv-world://127.0.0.1/v1/tiles/+10/618/320.pbf",
            "tv-world://127.0.0.1/v1/tilejson.json?x=1#f",
            "tv-world://127.0.0.1/v1/tilejson.json?",
            "tv-world://127.0.0.1/v1/tilejson.json#",
            "tv-world://127.0.0.1/v01/tilejson.json",
            "tv-world://127.0.0.1/v1/tiles/010/618/320.pbf",
            "tv-world://127.0.0.1/v1/tiles/10/618/320.pbf?foo=1",
            "tv-world://127.0.0.1/v1/tiles/10/618/320.pbf#frag",
        ]
        for raw in nonCanonicalURLs {
            let url = try XCTUnwrap(URL(string: raw))
            let (resp, body) = TraVerseWorldTileURLProtocol.buildResponse(for: URLRequest(url: url), coordinator: coordinator)
            XCTAssertEqual(resp.statusCode, 400, "Expected HTTP 400 for non-canonical URL \(raw)")
            XCTAssertEqual(resp.value(forHTTPHeaderField: "Cache-Control"), "no-store, max-age=0")
            XCTAssertTrue(body.isEmpty)
        }

        // Valid canonical z=0, x=0, y=0 tile still parses cleanly (not 400).
        let z0URL = try XCTUnwrap(URL(string: "tv-world://127.0.0.1/v1/tiles/0/0/0.pbf"))
        let (z0Resp, _) = TraVerseWorldTileURLProtocol.buildResponse(for: URLRequest(url: z0URL), coordinator: coordinator)
        XCTAssertEqual(z0Resp.statusCode, 204)
    }

    @MainActor
    func testDef6EnableWorldTileRouterToggleAndSingleRevisionIncrement() throws {
        final class MockFrame: AtlasTitleRenderSource {
            let isAtlasMapVisible = true
            var atlasBasemapURL: URL?
        }

        let root = try makeTempDir(prefix: "tv-pr60a-def6")
        defer { try? FileManager.default.removeItem(at: root) }
        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let boxB = RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13)
        let packADir = try writeSyntheticPack(
            in: root,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("A".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )

        let coordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: root,
            session: SyntheticPmTilesWorldRouterSession(),
            bindGlobalProtocol: false
        )
        defer { coordinator.close() }

        let provider = try LiveMapLibreViewportProvider(
            installedPack: packADir,
            regionPacksRoot: root,
            route: [],
            cells: [],
            center: RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62),
            packBBox: boxA
        )
        provider.attachWorldTileRouter(coordinator)

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
        let frame = MockFrame()
        _ = provider.beginAtlasPitch(on: frame, settings: store.makeMapViewportContext(for: .atlasCorridor))
        frame.atlasBasemapURL = URL(string: "tv-world://127.0.0.1/v1/tilejson.json")
        _ = provider.confirmAtlasSource(on: frame)

        // 1. Runtime toggle enableWorldTileRouter = false bumps revision and resets renderedAtlasSource!
        let revBeforeDisable = provider.revision
        provider.enableWorldTileRouter = false
        XCTAssertEqual(provider.revision, revBeforeDisable + 1)
        XCTAssertFalse(provider.isWorldTileRouterActive)
        // Old composite URL no longer confirms single-pack source; new pmtiles:// URL must confirm.
        XCTAssertNil(provider.confirmAtlasSource(on: frame))
        var fallbackTitles: [String] = []
        provider.presentAtlasTitle("Москва") { fallbackTitles.append($0) }
        XCTAssertEqual(fallbackTitles, ["Офлайн-карта"])

        // Re-enabling bumps revision again cleanly.
        let revBeforeEnable = provider.revision
        provider.enableWorldTileRouter = true
        XCTAssertEqual(provider.revision, revBeforeEnable + 1)
        XCTAssertTrue(provider.isWorldTileRouterActive)

        // 2. Installing pack B + mountInstalledPack(..., refreshWorldRouter: true) updates both basemap & world router in EXACTLY ONE revision bump.
        let packBDir = try writeSyntheticPack(
            in: root,
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            bbox: boxB,
            tiles: [(Self.zxyToTileId(z: 10, x: 598, y: 298), Data("B".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )
        let revBeforeMount = provider.revision
        try provider.mountInstalledPack(
            packBDir,
            center: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.33),
            packBBox: boxB,
            refreshWorldRouter: true
        )
        XCTAssertEqual(provider.revision, revBeforeMount + 1, "Combined mount + world router refresh must increment revision exactly once")
        XCTAssertEqual(provider.worldGeneration, 2)
        XCTAssertEqual(provider.mountedPackBBoxes.count, 2)
    }

    // MARK: - 4. R3 Regression Tests (PRRT_kwDOWJDyy87LV5a8 — Post-Warmup Search Replay)

    @MainActor
    func testR3OfflineSearchReplaysAutomaticallyAfterWarmupAndGuardsClearedClosedOrStaleQuery() async throws {
        let root = try makeTempDir(prefix: "tv-pr60a-r3-replay")
        defer { try? FileManager.default.removeItem(at: root) }
        let packsRoot = root.appendingPathComponent("region_packs", isDirectory: true)
        try FileManager.default.createDirectory(at: packsRoot, withIntermediateDirectories: true)

        let boxA = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let packADir = try writeSyntheticPack(
            in: packsRoot,
            packId: "ru-mow-moscow",
            displayName: "Москва",
            bbox: boxA,
            tiles: [(Self.zxyToTileId(z: 10, x: 618, y: 320), Data("A".utf8))],
            gzipStored: false,
            releaseGeneration: UUID()
        )

        let spyCore = MultiPackGazetteerSpyCore { _ in
            [
                GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
                GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.7652, lonDeg: 37.6048), nameRu: "Тверская улица"),
                GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.7310, lonDeg: 37.6010), nameRu: "Парк Горького"),
            ]
        }

        func makeBridge(subDir: String) throws -> TraVerseLiveRuntimeBridge {
            let dbDir = root.appendingPathComponent(subDir, isDirectory: true)
            try FileManager.default.createDirectory(at: dbDir, withIntermediateDirectories: true)
            let mainStore = try SqliteAtlasMainStore(mainSqliteURL: dbDir.appendingPathComponent("main.sqlite"))
            let wal = LiveWalRideRecorder(walDirectoryURL: dbDir.appendingPathComponent("wal"), nativeCore: spyCore)
            return TraVerseLiveRuntimeBridge(
                persistence: mainStore,
                riderID: "rider-\(subDir)",
                nativeCore: spyCore,
                walRecorder: wal,
                installedPackDirectory: packADir,
                regionPacksRoot: packsRoot
            )
        }

        // 1. Query entered BEFORE ensureOfflineGazetteerLoaded() finishes -> initially empty, then auto-replays!
        do {
            let bridge = try makeBridge(subDir: "case1")
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let gate = AsyncWarmupGate()
            let replayed = expectation(description: "warmup auto-replayed query")
            let searchCalls = LockedSearchCounter()

            store.onEnsureGazetteerReady = { [weak bridge] in
                await gate.wait()
                guard let bridge else { return false }
                let sources = bridge.ensureMultiPackGazetteerSources()
                return sources.contains { !$0.entries.isEmpty }
            }
            store.onSearchOfflineGazetteer = { [weak bridge] query, cameraCenter in
                guard let bridge else { return [] }
                let results = bridge.searchMultiPackGazetteer(
                    query: query,
                    cameraCenter: cameraCenter,
                    allowSynchronousWarmup: false
                )
                searchCalls.increment()
                if !results.isEmpty {
                    replayed.fulfill()
                }
                return results
            }

            store.setOfflineSearchActive(true)
            store.ensureOfflineGazetteerLoaded()
            store.performOfflineSearch(query: "Тверская")
            XCTAssertTrue(store.atlasMap.offlineSearchResults.isEmpty)
            XCTAssertFalse(store.atlasMap.isGazetteerReady)
            XCTAssertEqual(searchCalls.value, 1)

            gate.open()
            await fulfillment(of: [replayed], timeout: 5.0)
            XCTAssertTrue(store.atlasMap.isGazetteerReady)
            XCTAssertEqual(store.atlasMap.offlineSearchResults.map(\.entry.nameRu), ["Тверская улица"])
            XCTAssertEqual(searchCalls.value, 2)
        }

        // 2. Query edited ("Тверская" -> "Парк") before warmup finishes -> replays ONLY latest query!
        do {
            let bridge = try makeBridge(subDir: "case2")
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let gate = AsyncWarmupGate()
            let replayed = expectation(description: "latest edited query replayed")

            store.onEnsureGazetteerReady = { [weak bridge] in
                await gate.wait()
                guard let bridge else { return false }
                return bridge.ensureMultiPackGazetteerSources().contains { !$0.entries.isEmpty }
            }
            store.onSearchOfflineGazetteer = { [weak bridge] query, cameraCenter in
                guard let bridge else { return [] }
                let results = bridge.searchMultiPackGazetteer(
                    query: query,
                    cameraCenter: cameraCenter,
                    allowSynchronousWarmup: false
                )
                if !results.isEmpty {
                    replayed.fulfill()
                }
                return results
            }

            store.setOfflineSearchActive(true)
            store.ensureOfflineGazetteerLoaded()
            store.performOfflineSearch(query: "Тверская")
            store.performOfflineSearch(query: "Парк")
            XCTAssertTrue(store.atlasMap.offlineSearchResults.isEmpty)

            gate.open()
            await fulfillment(of: [replayed], timeout: 5.0)
            XCTAssertEqual(store.atlasMap.offlineSearchQuery, "Парк")
            XCTAssertEqual(store.atlasMap.offlineSearchResults.map(\.entry.nameRu), ["Парк Горького"])
        }

        // 3. Query cleared ("") before warmup finishes -> warmup updates isGazetteerReady without overwriting UI!
        do {
            let bridge = try makeBridge(subDir: "case3")
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let gate = AsyncWarmupGate()
            let loaderFinished = expectation(description: "loader completed after clear")
            let searchCalls = LockedSearchCounter()

            store.onEnsureGazetteerReady = { [weak bridge] in
                await gate.wait()
                guard let bridge else { return false }
                let ready = bridge.ensureMultiPackGazetteerSources().contains { !$0.entries.isEmpty }
                loaderFinished.fulfill()
                return ready
            }
            store.onSearchOfflineGazetteer = { [weak bridge] query, cameraCenter in
                searchCalls.increment()
                return bridge?.searchMultiPackGazetteer(
                    query: query,
                    cameraCenter: cameraCenter,
                    allowSynchronousWarmup: false
                ) ?? []
            }

            store.setOfflineSearchActive(true)
            store.ensureOfflineGazetteerLoaded()
            store.performOfflineSearch(query: "Тверская")
            XCTAssertEqual(searchCalls.value, 1)
            store.performOfflineSearch(query: "")

            gate.open()
            await fulfillment(of: [loaderFinished], timeout: 5.0)
            for _ in 0..<5 { await Task.yield() }
            XCTAssertTrue(store.atlasMap.isGazetteerReady)
            XCTAssertEqual(store.atlasMap.offlineSearchQuery, "")
            XCTAssertTrue(store.atlasMap.offlineSearchResults.isEmpty)
            XCTAssertEqual(searchCalls.value, 1, "Cleared query must NOT trigger post-warmup search")
        }

        // 4. Search sheet dismissed (setOfflineSearchActive(false)) before warmup finishes -> no redundant search!
        do {
            let bridge = try makeBridge(subDir: "case4")
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let gate = AsyncWarmupGate()
            let loaderFinished = expectation(description: "loader completed after dismiss")
            let searchCalls = LockedSearchCounter()

            store.onEnsureGazetteerReady = { [weak bridge] in
                await gate.wait()
                guard let bridge else { return false }
                let ready = bridge.ensureMultiPackGazetteerSources().contains { !$0.entries.isEmpty }
                loaderFinished.fulfill()
                return ready
            }
            store.onSearchOfflineGazetteer = { [weak bridge] query, cameraCenter in
                searchCalls.increment()
                return bridge?.searchMultiPackGazetteer(
                    query: query,
                    cameraCenter: cameraCenter,
                    allowSynchronousWarmup: false
                ) ?? []
            }

            store.setOfflineSearchActive(true)
            store.ensureOfflineGazetteerLoaded()
            store.performOfflineSearch(query: "Тверская")
            XCTAssertEqual(searchCalls.value, 1)
            store.setOfflineSearchActive(false)

            gate.open()
            await fulfillment(of: [loaderFinished], timeout: 5.0)
            for _ in 0..<5 { await Task.yield() }
            XCTAssertTrue(store.atlasMap.isGazetteerReady)
            XCTAssertTrue(store.atlasMap.offlineSearchResults.isEmpty)
            XCTAssertEqual(searchCalls.value, 1, "Dismissed search must NOT trigger post-warmup search")
        }

        // 5. Direct background warmup via scheduleBackgroundGazetteerRefreshIfNeeded (TraVerseApp.swift path) auto-replays!
        do {
            let bridge = try makeBridge(subDir: "case5")
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let replayed = expectation(description: "background refresh callback replayed search")

            store.onSearchOfflineGazetteer = { [weak bridge, weak store] query, cameraCenter in
                guard let bridge else { return [] }
                if store?.isReplayingOfflineSearchAfterWarmup != true {
                    bridge.scheduleBackgroundGazetteerRefreshIfNeeded { [weak store] ready in
                        Task { @MainActor in
                            store?.handleGazetteerWarmupCompleted(isReady: ready)
                        }
                    }
                }
                let results = bridge.searchMultiPackGazetteer(
                    query: query,
                    cameraCenter: cameraCenter,
                    allowSynchronousWarmup: false
                )
                if !results.isEmpty {
                    replayed.fulfill()
                }
                return results
            }

            store.performOfflineSearch(query: "Тверская")
            XCTAssertTrue(store.atlasMap.offlineSearchResults.isEmpty)

            await fulfillment(of: [replayed], timeout: 5.0)
            XCTAssertTrue(store.atlasMap.isGazetteerReady)
            XCTAssertEqual(store.atlasMap.offlineSearchResults.map(\.entry.nameRu), ["Тверская улица"])
        }

        // 6. Stale generation 1 finishing AFTER generation 2 must NOT overwrite isGazetteerReady!
        do {
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
            let gate1 = AsyncWarmupGate()
            let gate2 = AsyncWarmupGate()
            let gen1Started = expectation(description: "gen 1 started")
            let gen1Done = expectation(description: "stale gen 1 returned")
            let gen2Done = expectation(description: "current gen 2 returned")
            let callIndex = LockedSearchCounter()

            store.onEnsureGazetteerReady = {
                let idx = callIndex.incrementAndGet()
                if idx == 1 {
                    gen1Started.fulfill()
                    await gate1.wait()
                    gen1Done.fulfill()
                    return false
                } else {
                    await gate2.wait()
                    gen2Done.fulfill()
                    return true
                }
            }

            store.ensureOfflineGazetteerLoaded() // gen 1
            await fulfillment(of: [gen1Started], timeout: 5.0)
            store.ensureOfflineGazetteerLoaded() // gen 2

            gate2.open()
            await fulfillment(of: [gen2Done], timeout: 5.0)
            for _ in 0..<5 { await Task.yield() }
            XCTAssertTrue(store.atlasMap.isGazetteerReady)

            gate1.open()
            await fulfillment(of: [gen1Done], timeout: 5.0)
            for _ in 0..<5 { await Task.yield() }
            XCTAssertTrue(store.atlasMap.isGazetteerReady, "Stale generation 1 must not clobber generation 2 state")
        }
    }

    // MARK: - Synthetic PMTiles v3 & Fixture Helpers

    private func makeTempDir(prefix: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func writeSyntheticPack(
        in root: URL,
        packId: String,
        displayName: String,
        bbox: RegionPackCatalogBBox,
        tiles: [(UInt64, Data)],
        gzipStored: Bool,
        releaseGeneration: UUID?
    ) throws -> URL {
        let dir = root.appendingPathComponent(packId, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Self.writeSyntheticPmTiles(
            to: dir.appendingPathComponent("basemap.pmtiles"),
            tiles: tiles,
            gzipStored: gzipStored
        )
        let manifestData = Self.makeManifestData(packId: packId, displayName: displayName, bbox: bbox)
        try manifestData.write(to: dir.appendingPathComponent("manifest.json"), options: .atomic)
        if let releaseGeneration {
            try writeReleaseReceipt(
                in: dir,
                packId: packId,
                displayName: displayName,
                bbox: bbox,
                generation: releaseGeneration,
                sequence: 1
            )
        }
        return dir
    }

    private func writeReleaseReceipt(
        in dir: URL,
        packId: String,
        displayName: String,
        bbox: RegionPackCatalogBBox,
        generation: UUID,
        sequence: Int
    ) throws {
        let manifestData = try Data(contentsOf: dir.appendingPathComponent("manifest.json"))
        let sha = SHA256.hash(data: manifestData).map { String(format: "%02x", $0) }.joined()
        let entryJson = """
        {
          "pack_id": "\(packId)",
          "display_name": "\(displayName)",
          "bbox": {
            "min_lon": \(bbox.minLon),
            "min_lat": \(bbox.minLat),
            "max_lon": \(bbox.maxLon),
            "max_lat": \(bbox.maxLat)
          },
          "total_bytes": 1024,
          "hex_count": 100,
          "manifest_path": "packs/\(packId)/v1/manifest.json",
          "manifest_sha256": "\(sha)",
          "release_seq": \(sequence),
          "epoch": "2027-01"
        }
        """
        let entry = try JSONDecoder().decode(RegionPackCatalogEntry.self, from: Data(entryJson.utf8))
        let release = try PackRelease(source: "https://cdn.traverse.test", channel: "stable", entry: entry)
        let installed = InstalledPackRelease(release: release, generation: generation)
        try JSONEncoder().encode(installed).write(
            to: dir.appendingPathComponent(".installed-release.json"),
            options: .atomic
        )
    }

    private static func makeManifestData(
        packId: String,
        displayName: String,
        bbox: RegionPackCatalogBBox
    ) -> Data {
        let json = """
        {
          "schema_version": 1,
          "pack_id": "\(packId)",
          "pack_version": "v1",
          "display_name": "\(displayName)",
          "graph_epoch_id": "2027-01",
          "min_compatible_abi_version": 1,
          "valhalla_graph_schema_version": "3.9",
          "bbox": {
            "min_lon": \(bbox.minLon),
            "min_lat": \(bbox.minLat),
            "max_lon": \(bbox.maxLon),
            "max_lat": \(bbox.maxLat)
          }
        }
        """
        return Data(json.utf8)
    }

    private static func tileToLonLatBBox(z: UInt8, x: UInt32, y: UInt32) -> RegionPackCatalogBBox {
        let n = Double(UInt64(1) << UInt64(z))
        let minLon = (Double(x) / n) * 360.0 - 180.0
        let maxLon = (Double(x + 1) / n) * 360.0 - 180.0
        let maxLat = atan(sinh(Double.pi * (1.0 - 2.0 * Double(y) / n))) * 180.0 / Double.pi
        let minLat = atan(sinh(Double.pi * (1.0 - 2.0 * Double(y + 1) / n))) * 180.0 / Double.pi
        return RegionPackCatalogBBox(minLon: minLon, minLat: minLat, maxLon: maxLon, maxLat: maxLat)
    }

    fileprivate static func zxyToTileId(z: UInt8, x: UInt32, y: UInt32) -> UInt64 {
        if z == 0 { return 0 }
        let n = UInt64(1) << UInt64(z)
        let base = ((UInt64(1) << UInt64(2 * Int(z))) - 1) / 3
        var tx = UInt64(x)
        var ty = UInt64(y)
        var d: UInt64 = 0
        var s = n >> 1
        while s > 0 {
            let rx: UInt64 = (tx & s) != 0 ? 1 : 0
            let ry: UInt64 = (ty & s) != 0 ? 1 : 0
            d += s * s * ((3 * rx) ^ ry)
            if ry == 0 {
                if rx == 1 {
                    tx = (n - 1) - tx
                    ty = (n - 1) - ty
                }
                swap(&tx, &ty)
            }
            s >>= 1
        }
        return base + d
    }

    private static func gzipDeflate(_ raw: Data) -> Data? {
        var stream = z_stream()
        let initCode = deflateInit2_(
            &stream,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            16 + MAX_WBITS,
            8,
            Z_DEFAULT_STRATEGY,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initCode == Z_OK else { return nil }
        defer { deflateEnd(&stream) }

        var out = Data()
        let chunkSize = 16_384
        var chunk = [Bytef](repeating: 0, count: chunkSize)

        return raw.withUnsafeBytes { rawIn -> Data? in
            if !raw.isEmpty {
                guard let baseIn = rawIn.bindMemory(to: Bytef.self).baseAddress else { return nil }
                stream.next_in = UnsafeMutablePointer(mutating: baseIn)
                stream.avail_in = uInt(raw.count)
            }
            var status: Int32 = Z_OK
            repeat {
                status = chunk.withUnsafeMutableBufferPointer { outBuf in
                    stream.next_out = outBuf.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return deflate(&stream, Z_FINISH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    out.append(contentsOf: chunk.prefix(produced))
                }
            } while status == Z_OK
            return status == Z_STREAM_END ? out : nil
        }
    }

    private static func appendVarint(_ dst: inout Data, _ value: UInt64) {
        var v = value
        while v >= 0x80 {
            dst.append(UInt8((v & 0x7F) | 0x80))
            v >>= 7
        }
        dst.append(UInt8(v))
    }

    private static func appendLeU64(_ dst: inout Data, _ v: UInt64) {
        for shift in stride(from: 0, to: 64, by: 8) {
            dst.append(UInt8((v >> shift) & 0xFF))
        }
    }

    private static func writeSyntheticPmTiles(to url: URL, tiles: [(UInt64, Data)], gzipStored useGzip: Bool) throws {
        let sorted = tiles.sorted { $0.0 < $1.0 }
        var blob = Data()
        var offsets: [UInt64] = []
        var lengths: [UInt64] = []
        for (_, rawMvt) in sorted {
            let stored = useGzip ? (gzipDeflate(rawMvt) ?? rawMvt) : rawMvt
            offsets.append(UInt64(blob.count))
            lengths.append(UInt64(stored.count))
            blob.append(stored)
        }

        var rawDir = Data()
        appendVarint(&rawDir, UInt64(sorted.count))
        var lastId: UInt64 = 0
        for (tid, _) in sorted {
            appendVarint(&rawDir, tid - lastId)
            lastId = tid
        }
        for _ in sorted { appendVarint(&rawDir, 1) }
        for len in lengths { appendVarint(&rawDir, len) }
        for i in sorted.indices {
            if i > 0 && offsets[i] == offsets[i - 1] + lengths[i - 1] {
                appendVarint(&rawDir, 0)
            } else {
                appendVarint(&rawDir, offsets[i] + 1)
            }
        }
        let dirBytes = useGzip ? (gzipDeflate(rawDir) ?? rawDir) : rawDir

        var file = Data("PMTiles".utf8)
        file.append(3)
        appendLeU64(&file, 127)
        appendLeU64(&file, UInt64(dirBytes.count))
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, 0)
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, 0)
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, UInt64(blob.count))
        appendLeU64(&file, UInt64(sorted.count))
        appendLeU64(&file, UInt64(sorted.count))
        appendLeU64(&file, UInt64(sorted.count))
        file.append(1)
        file.append(useGzip ? 2 : 1)
        file.append(useGzip ? 2 : 1)
        file.append(1)
        file.append(7)
        file.append(14)
        while file.count < 127 { file.append(0) }
        file.append(dirBytes)
        file.append(blob)
        try file.write(to: url, options: .atomic)
    }
}

// MARK: - Pure-Swift Synthetic PMTiles v3 World Router Session for macOS SwiftPM Tests

private final class SyntheticPmTilesWorldRouterSession: WorldTileRouterSessionPort, @unchecked Sendable {
    private struct IndexedArchive {
        let entry: NativeWorldPackEntry
        let tileCompressionGzip: Bool
        let tiles: [UInt64: Data]
    }

    private let lock = NSLock()
    private var closed = false
    private var currentGen: UInt64 = 0
    private var archives: [IndexedArchive] = []

    var isClosed: Bool {
        lock.withLock { closed }
    }

    func setPacks(_ packs: [NativeWorldPackEntry]) throws -> UInt64 {
        let parsed: [IndexedArchive] = try packs.map { entry in
            let fileData = try Data(contentsOf: URL(fileURLWithPath: entry.basemapPmtilesPath))
            let (isGzip, tiles) = try Self.parsePmTilesV3(fileData)
            return IndexedArchive(entry: entry, tileCompressionGzip: isGzip, tiles: tiles)
        }.sorted { lhs, rhs in
            if lhs.entry.priorityRank != rhs.entry.priorityRank {
                return lhs.entry.priorityRank > rhs.entry.priorityRank
            }
            return lhs.entry.packId < rhs.entry.packId
        }
        return lock.withLock {
            currentGen &+= 1
            archives = parsed
            return currentGen
        }
    }

    func getTile(z: UInt8, x: UInt32, y: UInt32) throws -> NativeWorldTileResult {
        let tileId = Issue383WorldTileRouterAndGazetteerTests.zxyToTileId(z: z, x: x, y: y)
        return lock.withLock {
            guard !closed else { return NativeWorldTileResult(status: .notFound) }
            for archive in archives {
                if let bytes = archive.tiles[tileId] {
                    return NativeWorldTileResult(
                        status: .ok,
                        data: bytes,
                        generation: currentGen,
                        isGzipped: archive.tileCompressionGzip,
                        wasMerged: false,
                        sourcePackCount: 1
                    )
                }
            }
            return NativeWorldTileResult(status: .notFound)
        }
    }

    func generation() throws -> UInt64 {
        lock.withLock { currentGen }
    }

    func close() {
        lock.withLock {
            closed = true
            archives.removeAll()
        }
    }

    private static func readLeU64(_ data: Data, offset: Int) -> UInt64 {
        var out: UInt64 = 0
        for i in 0..<8 {
            out |= UInt64(data[data.startIndex + offset + i]) << UInt64(i * 8)
        }
        return out
    }

    private static func readVarint(_ data: Data, pos: inout Int) -> UInt64 {
        var result: UInt64 = 0
        var shift: UInt64 = 0
        while pos < data.count {
            let b = UInt64(data[data.startIndex + pos])
            pos += 1
            result |= (b & 0x7F) << shift
            if (b & 0x80) == 0 { return result }
            shift += 7
        }
        return result
    }

    private static func parsePmTilesV3(_ data: Data) throws -> (tileGzip: Bool, tiles: [UInt64: Data]) {
        guard data.count >= 127,
              String(decoding: data.prefix(7), as: UTF8.self) == "PMTiles",
              data[data.startIndex + 7] == 3 else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let rootDirOffset = Int(readLeU64(data, offset: 8))
        let rootDirLen = Int(readLeU64(data, offset: 16))
        let tileDataOffset = Int(readLeU64(data, offset: 56))
        let internalCompression = data[data.startIndex + 97]
        let tileCompression = data[data.startIndex + 98]

        let rawDirSlice = data.subdata(in: rootDirOffset..<(rootDirOffset + rootDirLen))
        let dirData: Data
        if internalCompression == 2 {
            guard let inflated = TraVerseWorldTileURLProtocol.gunzipBounded(rawDirSlice) else {
                throw CocoaError(.fileReadCorruptFile)
            }
            dirData = inflated
        } else {
            dirData = rawDirSlice
        }

        var pos = 0
        let n = Int(readVarint(dirData, pos: &pos))
        var tileIds: [UInt64] = []
        var lastId: UInt64 = 0
        for _ in 0..<n {
            lastId += readVarint(dirData, pos: &pos)
            tileIds.append(lastId)
        }
        for _ in 0..<n { _ = readVarint(dirData, pos: &pos) } // runLengths
        var lengths: [Int] = []
        for _ in 0..<n { lengths.append(Int(readVarint(dirData, pos: &pos))) }
        var offsets: [Int] = []
        for i in 0..<n {
            let v = Int(readVarint(dirData, pos: &pos))
            if v == 0 && i > 0 {
                offsets.append(offsets[i - 1] + lengths[i - 1])
            } else {
                offsets.append(v - 1)
            }
        }

        var tiles: [UInt64: Data] = [:]
        for i in 0..<n {
            let start = tileDataOffset + offsets[i]
            let end = start + lengths[i]
            if start >= 0 && end <= data.count {
                tiles[tileIds[i]] = data.subdata(in: start..<end)
            }
        }
        return (tileCompression == 2, tiles)
    }
}

private final class StubTileWorldRouterSession: WorldTileRouterSessionPort, @unchecked Sendable {
    private let lock = NSLock()
    private var closed = false
    private var gen: UInt64 = 0
    private let tileResult: NativeWorldTileResult

    init(tileResult: NativeWorldTileResult) {
        self.tileResult = tileResult
    }

    var isClosed: Bool { lock.withLock { closed } }

    func setPacks(_ packs: [NativeWorldPackEntry]) throws -> UInt64 {
        lock.withLock {
            gen &+= 1
            return gen
        }
    }

    func getTile(z: UInt8, x: UInt32, y: UInt32) throws -> NativeWorldTileResult {
        tileResult
    }

    func generation() throws -> UInt64 { lock.withLock { gen } }

    func close() { lock.withLock { closed = true } }
}

private final class MultiPackGazetteerSpyCore: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    private var _buildCount = 0
    private let entriesForPath: @Sendable (String) -> [GazetteerEntry]

    init(entriesForPath: @escaping @Sendable (String) -> [GazetteerEntry]) {
        self.entriesForPath = entriesForPath
    }

    var buildCount: Int { lock.withLock { _buildCount } }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        throw NativeCoreBridgeError.unavailable
    }

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        0x8a11aa780007fff
    }

    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        (55.75, 37.62)
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        0x8711aa780ffffff
    }

    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        lock.withLock { _buildCount += 1 }
        let entries = entriesForPath(pmtilesPath)
        let data = OfflineGazetteerParser.encode(entries)
        try data.write(to: URL(fileURLWithPath: outputBinPath), options: .atomic)
        return NativeGazetteerBuildStats(tilesScanned: 2, entriesWritten: UInt32(entries.count), elapsedMs: 1)
    }

    func close() {}
}

private final class DelayedTileWorldRouterSession: WorldTileRouterSessionPort, @unchecked Sendable {
    private let lock = NSLock()
    private var closed = false
    private var gen: UInt64 = 0
    private let payload: Data
    private let delayMicros: UInt32

    init(payload: Data, delayMicros: UInt32) {
        self.payload = payload
        self.delayMicros = delayMicros
    }

    var isClosed: Bool { lock.withLock { closed } }

    func setPacks(_ packs: [NativeWorldPackEntry]) throws -> UInt64 {
        lock.withLock {
            gen &+= 1
            return gen
        }
    }

    func getTile(z: UInt8, x: UInt32, y: UInt32) throws -> NativeWorldTileResult {
        if delayMicros > 0 {
            usleep(delayMicros)
        }
        let g = lock.withLock { gen }
        return NativeWorldTileResult(status: .ok, data: payload, generation: g, isGzipped: false, wasMerged: false, sourcePackCount: 1)
    }

    func generation() throws -> UInt64 { lock.withLock { gen } }

    func close() { lock.withLock { closed = true } }
}

private final class SpyURLProtocolClient: NSObject, URLProtocolClient, @unchecked Sendable {
    private let lock = NSLock()
    private var stopReturned = false
    private var _callbacksAfterStopCount = 0
    private let callStopOnFinish: Bool
    private let onFinish: (@Sendable () -> Void)?

    init(callStopOnFinish: Bool = false, onFinish: (@Sendable () -> Void)? = nil) {
        self.callStopOnFinish = callStopOnFinish
        self.onFinish = onFinish
    }

    var callbacksAfterStopCount: Int {
        lock.withLock { _callbacksAfterStopCount }
    }

    func markStopLoadingReturned() {
        lock.withLock { stopReturned = true }
    }

    private func recordCallback() {
        lock.withLock {
            if stopReturned {
                _callbacksAfterStopCount += 1
            }
        }
    }

    func urlProtocol(_ protocol: URLProtocol, wasRedirectedTo request: URLRequest, redirectResponse: URLResponse) {
        recordCallback()
    }

    func urlProtocol(_ protocol: URLProtocol, cachedResponseIsValid cachedResponse: CachedURLResponse) {
        recordCallback()
    }

    func urlProtocol(_ protocol: URLProtocol, didReceive response: URLResponse, cacheStoragePolicy policy: URLCache.StoragePolicy) {
        recordCallback()
    }

    func urlProtocol(_ protocol: URLProtocol, didLoad data: Data) {
        recordCallback()
    }

    func urlProtocolDidFinishLoading(_ protocol: URLProtocol) {
        recordCallback()
        if callStopOnFinish {
            `protocol`.stopLoading()
            markStopLoadingReturned()
        }
        onFinish?()
    }

    func urlProtocol(_ protocol: URLProtocol, didFailWithError error: any Error) {
        recordCallback()
    }

    func urlProtocol(_ protocol: URLProtocol, didReceive challenge: URLAuthenticationChallenge) {
        recordCallback()
    }

    func urlProtocol(_ protocol: URLProtocol, didCancel challenge: URLAuthenticationChallenge) {
        recordCallback()
    }
}

private final class FlakyGazetteerSpyCore: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    private var remainingFailures: Int
    private let entries: [GazetteerEntry]

    init(failCount: Int, entries: [GazetteerEntry]) {
        self.remainingFailures = failCount
        self.entries = entries
    }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        throw NativeCoreBridgeError.unavailable
    }

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        0x8a11aa780007fff
    }

    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        (55.75, 37.62)
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        0x8711aa780ffffff
    }

    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        let shouldFail: Bool = lock.withLock {
            if remainingFailures > 0 {
                remainingFailures -= 1
                return true
            }
            return false
        }
        if shouldFail {
            throw NativeCoreBridgeError.unavailable
        }
        let data = OfflineGazetteerParser.encode(entries)
        try data.write(to: URL(fileURLWithPath: outputBinPath), options: .atomic)
        return NativeGazetteerBuildStats(tilesScanned: 1, entriesWritten: UInt32(entries.count), elapsedMs: 1)
    }

    func close() {}
}

private final class AsyncWarmupGate: @unchecked Sendable {
    private let lock = NSLock()
    private var isOpen = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func wait() async {
        await withCheckedContinuation { continuation in
            let resumeImmediately: Bool = lock.withLock {
                if isOpen { return true }
                waiters.append(continuation)
                return false
            }
            if resumeImmediately {
                continuation.resume()
            }
        }
    }

    func open() {
        let pending: [CheckedContinuation<Void, Never>] = lock.withLock {
            isOpen = true
            let copy = waiters
            waiters.removeAll()
            return copy
        }
        for waiter in pending {
            waiter.resume()
        }
    }
}

private final class LockedSearchCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0

    var value: Int { lock.withLock { count } }

    func increment() {
        lock.withLock { count += 1 }
    }

    func incrementAndGet() -> Int {
        lock.withLock {
            count += 1
            return count
        }
    }
}
