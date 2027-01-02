import Foundation
import TraVerseAppCore
import XCTest
#if canImport(TraVerseApp)
@testable import TraVerseApp
#else
@testable import TraVerseAppUI
#endif

final class Issue422IosMapPerfPr1Tests: XCTestCase {
    // MARK: - 1. ElevationSyncCache: 0 MLNStyle mutations during 120 pan frames & 3D cos(lat) drift

    func testElevationSyncCacheZeroMutationsAcross120PanFramesAnd3DCosLatDrift() {
        var cache = ElevationSyncCache()
        let styleA: UInt = 0x1001
        let styleB: UInt = 0x2002

        // Frame 0: initial 2D pan frame syncs once.
        let initialSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 14.5,
            pitch: 0.0,
            maxSlope: 0.42,
            heightFactor: 0.0,
            usesGpuMacroDeck: true,
            macroLayerActive: true
        )
        let first = cache.evaluate(signature: initialSig, rawHeightFactor: 0.0, allowBuildingsUpdate: true)
        XCTAssertTrue(first.shouldSyncDecks)
        XCTAssertTrue(first.shouldUpdateBuildings)
        XCTAssertTrue(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 1, usesGpuMacroDeck: true))
        XCTAssertTrue(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudMicroLayerId, plateauIndex: 1, usesGpuMacroDeck: true))

        // 120 consecutive 2D pan frames at constant zoom/pitch: 0 deck mutations, 0 building mutations, 0 pattern mutations.
        var panDeckMutations = 0
        var panBuildingMutations = 0
        var panPatternMutations = 0
        for frame in 0..<120 {
            let sig = ElevationSyncSignature(
                styleToken: styleA,
                themeKey: "alabaster",
                zoom: 14.5 + Double(frame % 2) * 1e-6,
                pitch: 0.0,
                maxSlope: 0.42,
                heightFactor: 0.0,
                usesGpuMacroDeck: true,
                macroLayerActive: true
            )
            let d = cache.evaluate(signature: sig, rawHeightFactor: 0.0, allowBuildingsUpdate: true)
            if d.shouldSyncDecks { panDeckMutations += 1 }
            if d.shouldUpdateBuildings { panBuildingMutations += 1 }
            if cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 1, usesGpuMacroDeck: true) {
                panPatternMutations += 1
            }
        }
        XCTAssertEqual(panDeckMutations, 0, "Expected 0 deck MLNStyle mutations across 120 flat pan frames")
        XCTAssertEqual(panBuildingMutations, 0, "Expected 0 building MLNStyle mutations across 120 flat pan frames")
        XCTAssertEqual(panPatternMutations, 0, "Expected 0 fillExtrusionPattern mutations across 120 flat pan frames")

        // Switch to 3D pitch = 45°: must update immediately once.
        let baseHeightFactor = 0.724
        let tiltSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 15.5,
            pitch: 45.0,
            maxSlope: 1.85,
            heightFactor: baseHeightFactor,
            usesGpuMacroDeck: true,
            macroLayerActive: true
        )
        let tiltDecision = cache.evaluate(signature: tiltSig, rawHeightFactor: baseHeightFactor, allowBuildingsUpdate: true)
        XCTAssertTrue(tiltDecision.shouldSyncDecks)
        XCTAssertTrue(tiltDecision.shouldUpdateBuildings)

        // 120 frames of 3D N/S panning with 1e-7 cos(lat) heightFactor drift per frame (total 1.2e-5 << 0.002 epsilon):
        // must produce 0 deck and 0 buildings-3d mutations.
        var pan3DDeckMutations = 0
        var pan3DBuildingMutations = 0
        for frame in 1...120 {
            let drifted = baseHeightFactor + Double(frame) * 1e-7
            let sig = ElevationSyncSignature(
                styleToken: styleA,
                themeKey: "alabaster",
                zoom: 15.5,
                pitch: 45.0,
                maxSlope: 1.85,
                heightFactor: drifted,
                usesGpuMacroDeck: true,
                macroLayerActive: true
            )
            let d = cache.evaluate(signature: sig, rawHeightFactor: drifted, allowBuildingsUpdate: true)
            if d.shouldSyncDecks { pan3DDeckMutations += 1 }
            if d.shouldUpdateBuildings { pan3DBuildingMutations += 1 }
        }
        XCTAssertEqual(pan3DDeckMutations, 0, "Expected 0 deck mutations on 1e-7 cos(lat) drift in 3D pan")
        XCTAssertEqual(pan3DBuildingMutations, 0, "Expected 0 buildings-3d mutations on 1e-7 cos(lat) drift in 3D pan")

        // Real zoom change (>= 0.02) updates decks immediately, but pattern stays cached if plateauIndex unchanged.
        let zoomSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 15.75,
            pitch: 45.0,
            maxSlope: 1.85,
            heightFactor: baseHeightFactor,
            usesGpuMacroDeck: true,
            macroLayerActive: true
        )
        let zoomDecision = cache.evaluate(signature: zoomSig, rawHeightFactor: baseHeightFactor, allowBuildingsUpdate: true)
        XCTAssertTrue(zoomDecision.shouldSyncDecks)
        XCTAssertFalse(zoomDecision.shouldUpdateBuildings)
        XCTAssertFalse(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 1, usesGpuMacroDeck: true))
        XCTAssertTrue(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 4, usesGpuMacroDeck: true))

        // GPU macro toggle (usesGpuMacroDeck true -> false) updates decks & pattern immediately.
        let fallbackSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 15.75,
            pitch: 45.0,
            maxSlope: 1.85,
            heightFactor: baseHeightFactor,
            usesGpuMacroDeck: false,
            macroLayerActive: false
        )
        XCTAssertTrue(cache.evaluate(signature: fallbackSig, rawHeightFactor: baseHeightFactor, allowBuildingsUpdate: true).shouldSyncDecks)
        XCTAssertTrue(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 4, usesGpuMacroDeck: false))

        // Style reload (styleA -> styleB) invalidates everything and forces fresh sync + pattern assignment.
        let reloadedSig = ElevationSyncSignature(
            styleToken: styleB,
            themeKey: "alabaster",
            zoom: 15.75,
            pitch: 45.0,
            maxSlope: 1.85,
            heightFactor: baseHeightFactor,
            usesGpuMacroDeck: false,
            macroLayerActive: false
        )
        let reloadDecision = cache.evaluate(signature: reloadedSig, rawHeightFactor: baseHeightFactor, allowBuildingsUpdate: true)
        XCTAssertTrue(reloadDecision.shouldSyncDecks)
        XCTAssertTrue(reloadDecision.shouldUpdateBuildings)
        XCTAssertTrue(cache.shouldAssignPattern(layerID: VectorFogLayerPolicy.fogCloudCrownLayerId, plateauIndex: 4, usesGpuMacroDeck: false))
    }

    // MARK: - 2. CloudBandsRevisionGate: async revision fencing, stale drop & digest cache

    func testCloudBandsRevisionFencingDiscardsStaleResultsAndStyleChanges() async throws {
        var gate = CloudBandsRevisionGate()
        let style1: UInt = 0xAA01
        let style2: UInt = 0xBB02

        let samplePoly = [CloudBands.BandPolygon(
            band: "world",
            exterior: [
                RedactedGeoPoint(latDeg: -85, lonDeg: -180),
                RedactedGeoPoint(latDeg: -85, lonDeg: 180),
                RedactedGeoPoint(latDeg: 85, lonDeg: 180),
                RedactedGeoPoint(latDeg: 85, lonDeg: -180),
                RedactedGeoPoint(latDeg: -85, lonDeg: -180),
            ],
            holes: []
        )]

        let gen1 = gate.beginAsyncBuild()
        let gen2 = gate.beginAsyncBuild()
        XCTAssertNotEqual(gen1, gen2)

        // Stale gen1 result MUST be rejected when gen2 is active.
        let committedStale = gate.commitAsyncResult(
            generation: gen1,
            digest: 111,
            styleToken: style1,
            currentStyleToken: style1,
            bands: samplePoly
        )
        XCTAssertFalse(committedStale, "Stale CloudBands generation must never overwrite newer request")
        XCTAssertNil(gate.lastAppliedDigest)

        // Result for wrong style MUST be rejected even with matching generation.
        let committedWrongStyle = gate.commitAsyncResult(
            generation: gen2,
            digest: 222,
            styleToken: style1,
            currentStyleToken: style2,
            bands: samplePoly
        )
        XCTAssertFalse(committedWrongStyle, "CloudBands result for stale MLNStyle must be rejected")

        // Matching generation + current style commits cleanly and populates digest cache.
        let committedFresh = gate.commitAsyncResult(
            generation: gen2,
            digest: 222,
            styleToken: style1,
            currentStyleToken: style1,
            bands: samplePoly
        )
        XCTAssertTrue(committedFresh)
        XCTAssertTrue(gate.isAlreadyApplied(digest: 222, styleToken: style1))
        XCTAssertEqual(gate.cachedBands(forDigest: 222), samplePoly)

        // After style reload reset, digest cache survives for fast reuse while isAlreadyApplied resets.
        gate.resetForStyleChange()
        XCTAssertFalse(gate.isAlreadyApplied(digest: 222, styleToken: style2))
        XCTAssertEqual(gate.cachedBands(forDigest: 222), samplePoly)

        // Verify background Task.detached computes valid bands off-main-thread.
        let geom = Self.makeHexagonClusterGeometry()
        let detachedBands = await Task.detached(priority: .userInitiated) {
            CloudBands.buildBands(geom)
        }.value
        XCTAssertNotNil(detachedBands)
        XCTAssertFalse(detachedBands?.isEmpty ?? true)
    }

    // MARK: - 3. CloudBands geometry: all 14 bands valid & zero intersection with open M0 holes

    func testCloudBandsGeometryPreservesAllBandsAndZeroM0Intersection() throws {
        let emptyBands = try XCTUnwrap(CloudBands.buildBands(.empty))
        XCTAssertEqual(emptyBands.count, 1)
        XCTAssertEqual(emptyBands[0].band, "world")

        let geometry = Self.makeHexagonClusterGeometry()
        let digest1 = CloudBands.digest(of: geometry)
        let digest2 = CloudBands.digest(of: geometry)
        XCTAssertEqual(digest1, digest2)

        let bands = try XCTUnwrap(CloudBands.buildBands(geometry))
        let labels = Set(bands.map(\.band))
        for idx in 0..<CloudBands.clearances.count {
            XCTAssertTrue(labels.contains(String(idx)), "Missing clearance band \(idx)")
        }

        // Validate closed rings & verify 0 band vertices fall inside open M0 holes (M0 == 0 invariant).
        for band in bands {
            XCTAssertGreaterThanOrEqual(band.exterior.count, 4)
            XCTAssertEqual(band.exterior.first, band.exterior.last, "Exterior ring for band \(band.band) must be closed")
            for hole in band.holes {
                XCTAssertGreaterThanOrEqual(hole.count, 4)
                XCTAssertEqual(hole.first, hole.last, "Interior hole for band \(band.band) must be closed")
            }
        }

        // Test open M0 center points: none may lie inside any cloud band polygon.
        let openCenters = [
            RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423),
            RedactedGeoPoint(latDeg: 55.753500, lonDeg: 37.622000),
        ]
        for center in openCenters {
            XCTAssertTrue(FogUnionContourBuilder.contains(center, in: geometry), "Fixture center must be inside M0")
            for band in bands {
                let insideBand = Self.pointInPolygonWithHoles(center, exterior: band.exterior, holes: band.holes)
                XCTAssertFalse(insideBand, "Band \(band.band) illegally covers open M0 center \(center)")
            }
        }
    }

    // MARK: - Helpers

    private static func makeHexagonClusterGeometry() -> FogUnionGeometry {
        func hexRing(centerLat: Double, centerLon: Double, radiusLat: Double, radiusLon: Double) -> [RedactedGeoPoint] {
            var ring: [RedactedGeoPoint] = []
            for i in 0..<6 {
                let angle = Double(i) * .pi / 3.0
                ring.append(RedactedGeoPoint(
                    latDeg: centerLat + sin(angle) * radiusLat,
                    lonDeg: centerLon + cos(angle) * radiusLon
                ))
            }
            ring.append(ring[0])
            return ring
        }
        let h1 = hexRing(centerLat: 55.751244, centerLon: 37.618423, radiusLat: 0.00072, radiusLon: 0.00128)
        let h2 = hexRing(centerLat: 55.753500, centerLon: 37.622000, radiusLat: 0.00072, radiusLon: 0.00128)
        return FogUnionGeometry(
            revealedHoles: [h1, h2],
            enclosedFogIslands: [],
            frontierRings: [h1, h2],
            internalFacetSegments: []
        )
    }

    private static func pointInRing(_ p: RedactedGeoPoint, ring: [RedactedGeoPoint]) -> Bool {
        guard ring.count >= 4 else { return false }
        var inside = false
        var j = ring.count - 1
        for i in 0..<ring.count {
            let yi = ring[i].latDeg, xi = ring[i].lonDeg
            let yj = ring[j].latDeg, xj = ring[j].lonDeg
            if ((yi > p.latDeg) != (yj > p.latDeg))
                && (p.lonDeg < (xj - xi) * (p.latDeg - yi) / ((yj - yi) == 0 ? 1e-12 : (yj - yi)) + xi) {
                inside.toggle()
            }
            j = i
        }
        return inside
    }

    private static func pointInPolygonWithHoles(
        _ p: RedactedGeoPoint,
        exterior: [RedactedGeoPoint],
        holes: [[RedactedGeoPoint]]
    ) -> Bool {
        guard pointInRing(p, ring: exterior) else { return false }
        for hole in holes where pointInRing(p, ring: hole) {
            return false
        }
        return true
    }
}
