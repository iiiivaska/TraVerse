import Foundation
import MapFogEngine
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class Issue378MultiPackDemParityTests: XCTestCase {
    private func candidate(_ packId: String, minLon: Double, minLat: Double, maxLon: Double, maxLat: Double) -> DemViewportPackCandidate {
        DemViewportPackCandidate(
            packId: packId,
            directory: URL(fileURLWithPath: "/tmp/\(packId)", isDirectory: true),
            bbox: RegionPackCatalogBBox(minLon: minLon, minLat: minLat, maxLon: maxLon, maxLat: maxLat)
        )
    }

    func testSelectViewportDemPacksPicksTwoAdjacentTulaLipetskPacksAtBorder() {
        let tula = candidate("ru-klu-tula-ryazan", minLon: 36.0, minLat: 53.75, maxLon: 41.25, maxLat: 54.75)
        let lipetsk = candidate("ru-lip-tambov", minLon: 38.25, minLat: 52.0, maxLon: 42.5, maxLat: 53.75)

        let selected = Cartography35DemReliefCache.selectViewportDemPacks(
            mountedPacks: [tula, lipetsk],
            minLat: 53.55,
            maxLat: 53.95,
            minLon: 39.2,
            maxLon: 40.2,
            zoom: 11.0
        )
        XCTAssertEqual(selected.count, 2)
        XCTAssertEqual(Set(selected.map(\.packId)), Set(["ru-klu-tula-ryazan", "ru-lip-tambov"]))
    }

    func testSelectViewportDemPacksSuppressesNestedMoscowCityInsideMoscowOblast() {
        let moscowCity = candidate("ru-mow-moscow", minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let moscowOblast = candidate("ru-mos-region", minLon: 35.15, minLat: 54.25, maxLon: 40.25, maxLat: 56.95)
        let tula = candidate("ru-tul-oblast", minLon: 35.80, minLat: 52.90, maxLon: 38.95, maxLat: 54.85)

        let selected = Cartography35DemReliefCache.selectViewportDemPacks(
            mountedPacks: [moscowCity, moscowOblast, tula],
            minLat: 54.4,
            maxLat: 55.9,
            minLon: 37.1,
            maxLon: 38.0,
            zoom: 11.0
        )
        XCTAssertEqual(selected.map(\.packId), ["ru-mos-region", "ru-tul-oblast"])
    }

    func testSelectViewportDemPacksReturnsEmptyForZeroPacksOrLowZoomOrNonFinite() {
        let tula = candidate("ru-klu-tula-ryazan", minLon: 36.0, minLat: 53.75, maxLon: 41.25, maxLat: 54.75)

        XCTAssertTrue(
            Cartography35DemReliefCache.selectViewportDemPacks(
                mountedPacks: [],
                minLat: 53.5,
                maxLat: 54.5,
                minLon: 37.0,
                maxLon: 38.0,
                zoom: 11.0
            ).isEmpty
        )
        XCTAssertTrue(
            Cartography35DemReliefCache.selectViewportDemPacks(
                mountedPacks: [tula],
                minLat: 53.8,
                maxLat: 54.2,
                minLon: 37.0,
                maxLon: 38.0,
                zoom: 6.5
            ).isEmpty
        )
        XCTAssertTrue(
            Cartography35DemReliefCache.selectViewportDemPacks(
                mountedPacks: [tula],
                minLat: .nan,
                maxLat: 54.2,
                minLon: 37.0,
                maxLon: 38.0,
                zoom: 11.0
            ).isEmpty
        )
    }

    func testSelectViewportDemPacksCapsToTwoSlotsByCenterDistanceAndArea() {
        let packCenter = candidate("pack-center", minLon: 37.0, minLat: 55.0, maxLon: 38.0, maxLat: 56.0)
        let packNear = candidate("pack-near", minLon: 38.0, minLat: 55.0, maxLon: 39.0, maxLat: 56.0)
        let packFar = candidate("pack-far", minLon: 35.0, minLat: 55.0, maxLon: 36.5, maxLat: 56.0)

        let selected = Cartography35DemReliefCache.selectViewportDemPacks(
            mountedPacks: [packFar, packNear, packCenter],
            minLat: 55.2,
            maxLat: 55.8,
            minLon: 36.2,
            maxLon: 38.4,
            zoom: 10.0
        )
        XCTAssertEqual(selected.count, Cartography35DemReliefCache.maxActiveDemSlots)
        XCTAssertEqual(selected.map(\.packId), ["pack-center", "pack-near"])
    }

    func testMergeDemContourFeatureCollectionsMergesTwoAndSkipsEmptyOrMalformed() throws {
        let first = #"{"type":"FeatureCollection","name":"pack-1","features":[{"type":"Feature","properties":{"ele":160,"major":1},"geometry":{"type":"LineString","coordinates":[[37.4,55.7],[37.5,55.8]]}}]}"#
        let second = #"{"type":"FeatureCollection","bbox":[38,52,42,53.75],"features":[{"type":"Feature","properties":{"ele":200,"major":1},"geometry":{"type":"LineString","coordinates":[[39.6,53.7],[39.7,53.8]]}}]}"#
        let empty = #"{"type":"FeatureCollection","features":[]}"#
        let malformed = "{not-valid-json"
        let wrongType = #"{"type":"Point","coordinates":[37.5,55.7]}"#

        let merged = Cartography35DemReliefCache.mergeDemContourFeatureCollections([
            "",
            malformed,
            wrongType,
            first,
            empty,
            second,
        ])
        let json = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(merged.utf8)) as? [String: Any]
        )
        XCTAssertEqual(json["type"] as? String, "FeatureCollection")
        XCTAssertNil(json["name"], "Extra per-pack metadata must not leak into merged FeatureCollection")
        XCTAssertNil(json["bbox"], "Extra per-pack bbox metadata must not leak into merged FeatureCollection")
        let features = try XCTUnwrap(json["features"] as? [[String: Any]])
        XCTAssertEqual(features.count, 2)

        let emptyMerged = Cartography35DemReliefCache.mergeDemContourFeatureCollections(["", malformed, empty])
        let emptyJson = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(emptyMerged.utf8)) as? [String: Any]
        )
        XCTAssertEqual(emptyJson["type"] as? String, "FeatureCollection")
        XCTAssertEqual((emptyJson["features"] as? [Any])?.count, 0)
    }

    func testPurgeLegacyV2CacheRemovesOnlyV2ArtifactsAndPreservesV3Files() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("issue378-v2-purge-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let legacyFiles = [
            "dem_contours_v2.geojson",
            "dem_terraces_v2.geojson",
            "dem_bounds_v2.meta",
            "dem_relief_v2_alabaster.png",
            ".dem_relief_v2_alabaster.meta.json",
            "dem_relief_v2_obsidian.png",
        ]
        let v3AndPackFiles = [
            "hex_index.bin.zst",
            "dem_relief_v3_alabaster.png",
            "dem_contours_v3.geojson",
            ".dem_relief_v3_alabaster.meta.json",
        ]
        for name in legacyFiles + v3AndPackFiles {
            try Data("payload".utf8).write(to: dir.appendingPathComponent(name))
        }

        let removedCount = Cartography35DemReliefCache.purgeLegacyV2Cache(in: dir)
        XCTAssertEqual(removedCount, legacyFiles.count)

        for name in legacyFiles {
            XCTAssertFalse(FileManager.default.fileExists(atPath: dir.appendingPathComponent(name).path), "Legacy file \(name) must be removed")
        }
        for name in v3AndPackFiles {
            XCTAssertTrue(FileManager.default.fileExists(atPath: dir.appendingPathComponent(name).path), "Active v3/pack file \(name) must be preserved")
        }
    }

    func testSecondaryDemSlotIdentifiersAndZOrderInvariants() {
        XCTAssertEqual(Cartography35DemReliefCache.hillshadeSecondarySourceId, "dem-hillshade-source-2")
        XCTAssertEqual(Cartography35DemReliefCache.hillshadeSecondaryLayerId, "dem-hillshade-raster-2")
        XCTAssertEqual(Cartography35DemReliefCache.maxActiveDemSlots, 2)
        XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(Cartography35DemReliefCache.contoursLabelLayerId))
        XCTAssertFalse(FogLayerZOrderPolicy.aboveFogLayerIds.contains(Cartography35DemReliefCache.hillshadeLayerId))
        XCTAssertFalse(FogLayerZOrderPolicy.aboveFogLayerIds.contains(Cartography35DemReliefCache.hillshadeSecondaryLayerId))
    }

    private func writeSyntheticPack(
        root: URL,
        packId: String,
        minLon: Double,
        minLat: Double,
        maxLon: Double,
        maxLat: Double
    ) throws -> URL {
        let dir = root.appendingPathComponent(packId, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let manifest = """
        {"bbox":{"min_lon":\(minLon),"min_lat":\(minLat),"max_lon":\(maxLon),"max_lat":\(maxLat)}}
        """
        try Data(manifest.utf8).write(to: dir.appendingPathComponent("manifest.json"))
        try Data("PMTiles".utf8).write(to: dir.appendingPathComponent("basemap.pmtiles"))
        return dir
    }

    @MainActor
    func testDemViewportTrackedWhileReliefDisabledSelectsCurrentRegionImmediatelyOnEnable() throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("issue378-def1-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        _ = try writeSyntheticPack(root: root, packId: "ru-mos-region", minLon: 35.15, minLat: 54.80, maxLon: 40.25, maxLat: 56.95)
        _ = try writeSyntheticPack(root: root, packId: "ru-klu-tula-ryazan", minLon: 36.0, minLat: 53.75, maxLon: 41.25, maxLat: 54.75)
        _ = try writeSyntheticPack(root: root, packId: "ru-lip-tambov", minLon: 38.25, minLat: 52.0, maxLon: 42.5, maxLat: 53.75)

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        let moscowViewport = GeoBoundingBox(minLat: 55.5, maxLat: 55.9, minLon: 37.3, maxLon: 37.9)
        let borderViewport = GeoBoundingBox(minLat: 53.55, maxLat: 53.95, minLon: 39.2, maxLon: 40.2)

        // 1) Relief ON in Region A (Moscow)
        provider.updateDemViewport(bounds: moscowViewport, zoom: 11.0, theme: .alabaster, reliefEnabled: true)
        XCTAssertEqual(provider.selectedDemPacksForCurrentViewport().map(\.packId), ["ru-mos-region"])

        // 2) Relief OFF, then pan camera to Region B+C border (Tula + Lipetsk)
        provider.ensureDemReliefIfNeeded(theme: .alabaster, reliefEnabled: false)
        provider.updateDemViewport(bounds: borderViewport, zoom: 11.0, theme: .alabaster, reliefEnabled: false)

        // 3) Toggle Relief ON without moving camera -> must select Tula + Lipetsk immediately, not stale Moscow
        provider.ensureDemReliefIfNeeded(theme: .alabaster, reliefEnabled: true)
        XCTAssertEqual(
            Set(provider.selectedDemPacksForCurrentViewport().map(\.packId)),
            Set(["ru-klu-tula-ryazan", "ru-lip-tambov"])
        )
    }

    func testDemPackCandidateCacheReusesResultsAndInvalidatesOnDirectoryChangeOrExplicitReset() throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("issue378-def2-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let packA = candidate("ru-klu-tula-ryazan", minLon: 36.0, minLat: 53.75, maxLon: 41.25, maxLat: 54.75)
        let packB = candidate("ru-lip-tambov", minLon: 38.25, minLat: 52.0, maxLon: 42.5, maxLat: 53.75)

        var cache = DemPackCandidateCache()
        var loadCount = 0
        var backingPacks = [packA]

        let first = cache.resolve(root: root, mountedBasemap: nil, mountedPackBBox: nil) {
            loadCount += 1
            return backingPacks
        }
        XCTAssertEqual(loadCount, 1)
        XCTAssertEqual(first.map(\.packId), ["ru-klu-tula-ryazan"])

        // Repeated calls with unchanged directory and mount state must hit cache without re-reading manifests.
        let second = cache.resolve(root: root, mountedBasemap: nil, mountedPackBBox: nil) {
            loadCount += 1
            return backingPacks
        }
        XCTAssertEqual(loadCount, 1)
        XCTAssertEqual(second.map(\.packId), ["ru-klu-tula-ryazan"])

        // Adding a new pack directory mutates regionPacksRoot mtime/nlink and must invalidate cache.
        _ = try writeSyntheticPack(root: root, packId: "ru-lip-tambov", minLon: 38.25, minLat: 52.0, maxLon: 42.5, maxLat: 53.75)
        backingPacks = [packA, packB]
        let third = cache.resolve(root: root, mountedBasemap: nil, mountedPackBBox: nil) {
            loadCount += 1
            return backingPacks
        }
        XCTAssertEqual(loadCount, 2)
        XCTAssertEqual(third.map(\.packId), ["ru-klu-tula-ryazan", "ru-lip-tambov"])

        // Explicit invalidate() forces a reload even when directory metadata is unchanged.
        cache.invalidate()
        _ = cache.resolve(root: root, mountedBasemap: nil, mountedPackBBox: nil) {
            loadCount += 1
            return backingPacks
        }
        XCTAssertEqual(loadCount, 3)

        // Changing mounted basemap URL also invalidates cache.
        let mountedURL = root.appendingPathComponent("ru-lip-tambov/basemap.pmtiles")
        _ = cache.resolve(root: root, mountedBasemap: mountedURL, mountedPackBBox: packB.bbox) {
            loadCount += 1
            return backingPacks
        }
        XCTAssertEqual(loadCount, 4)
    }
}
