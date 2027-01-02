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
        let maskGeom = try XCTUnwrap(maskData["geometry"] as? [String: Any])
        let maskCoords = try XCTUnwrap(maskGeom["coordinates"] as? [[[[Double]]]])

        XCTAssertEqual(overviewSrc["url"] as? String, "pmtiles://" + overview.absoluteString)
        XCTAssertEqual(basemapSrc["url"] as? String, "tv-world://127.0.0.1/v1/tilejson.json")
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

        let updatedHits = bridge.searchMultiPackGazetteer(
            query: "Елагин",
            cameraCenter: RedactedGeoPoint(latDeg: 59.97, lonDeg: 30.26)
        )
        XCTAssertEqual(updatedHits.count, 1)
        XCTAssertEqual(updatedHits.first?.entry.nameRu, "Елагин остров")
        XCTAssertEqual(spyCore.buildCount, 3)

        // 5. Delete pack B from disk -> immediately evicted from cache & search results!
        try FileManager.default.removeItem(at: packBDir)
        let afterDeleteSpb = bridge.searchMultiPackGazetteer(
            query: "Санкт-Петербург",
            cameraCenter: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.33)
        )
        XCTAssertTrue(afterDeleteSpb.isEmpty)
        XCTAssertEqual(bridge.cachedPackGazetteerIdsSnapshot(), Set(["ru-mow-moscow"]))
        XCTAssertEqual(bridge.searchMultiPackGazetteer(query: "Тверская").count, 1)
        XCTAssertEqual(spyCore.buildCount, 3)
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
