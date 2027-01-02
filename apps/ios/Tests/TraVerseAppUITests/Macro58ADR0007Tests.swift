import Foundation
import simd
import XCTest
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(TraVerseApp)
@testable import TraVerseApp
#else
@testable import TraVerseAppUI
#endif
#if canImport(MapLibre) && canImport(Metal) && canImport(MetalKit)
import CoreLocation
import MapLibre
import Metal
import UIKit
#endif

final class Macro58ADR0007Tests: XCTestCase {
    // Reference brute-force O(H * V) scanline evaluator for bit-exact parity testing against bucketed Macro58Rows.
    private static func bruteForceOpenMask(
        rings: [[SIMD2<Double>]],
        inverse: simd_double3x3,
        width: Int,
        height: Int
    ) -> [[Bool]] {
        var grid = Array(repeating: Array(repeating: false, count: width), count: height)
        var crossings: [Double] = []
        for y in 0..<height {
            let left = inverse * SIMD3(0.0, Double(y) + 0.5, 1.0)
            let right = inverse * SIMD3(Double(width), Double(y) + 0.5, 1.0)
            let start = SIMD2(left.x, left.y) / left.z
            let axis = SIMD2(right.x, right.y) / right.z - start
            let length2 = simd_length_squared(axis)
            let normal = SIMD2(-axis.y, axis.x)
            crossings.removeAll(keepingCapacity: true)
            for ring in rings {
                guard var a = ring.last else { continue }
                for b in ring {
                    let p = simd_dot(a - start, normal)
                    let q = simd_dot(b - start, normal)
                    if (p > 0) != (q > 0) {
                        let hit = a + (b - a) * (p / (p - q))
                        let t = min(1.0, max(0.0, simd_dot(hit - start, axis) / length2))
                        let x = Double(width) * t * left.z / ((1.0 - t) * right.z + t * left.z)
                        crossings.append(x)
                    }
                    a = b
                }
            }
            crossings.sort()
            for i in stride(from: 0, to: crossings.count, by: 2) {
                let lo = Int(ceil(crossings[i] - 0.5))
                let hi = Int(ceil(crossings[i + 1] - 0.5))
                if hi > lo {
                    for x in max(0, lo)..<min(width, hi) {
                        grid[y][x] = true
                    }
                }
            }
        }
        return grid
    }

    func testBucketedMacro58RowsMatchesBruteForceIncludingIslandsAndNearPlaneFallback() throws {
        // Projective inverse with perspective skew
        let inverse = simd_double3x3(
            SIMD3(1.0, 0.1, 0.12),
            SIMD3(0.2, 1.0, 0.02),
            SIMD3(-2.0, -1.0, 1.0)
        )
        let ring = [SIMD2(-1.7, -1.2), SIMD2(3.1, -1.2), SIMD2(3.1, 2.7), SIMD2(-1.7, 2.7)]
        let rows = try XCTUnwrap(Macro58Rows(rings: [ring], inverse: inverse, width: 19, height: 13))
        let expected = Self.bruteForceOpenMask(rings: [ring], inverse: inverse, width: 19, height: 13)
        for y in 0..<13 {
            for x in 0..<19 {
                XCTAssertEqual(rows.open(x: x, y: y), expected[y][x], "Mismatch at (\(x), \(y))")
            }
        }

        // Island + subpixel boundary parity
        let outer = [SIMD2(0.49, 0.1), SIMD2(5.49, 0.1), SIMD2(5.49, 5.9), SIMD2(0.49, 5.9)]
        let island = [SIMD2(2.0, 2.0), SIMD2(4.0, 2.0), SIMD2(4.0, 4.0), SIMD2(2.0, 4.0)]
        let islandRows = try XCTUnwrap(Macro58Rows(
            rings: [outer, island],
            inverse: matrix_identity_double3x3,
            width: 6,
            height: 6
        ))
        let expectedIsland = Self.bruteForceOpenMask(
            rings: [outer, island],
            inverse: matrix_identity_double3x3,
            width: 6,
            height: 6
        )
        for y in 0..<6 {
            for x in 0..<6 {
                XCTAssertEqual(islandRows.open(x: x, y: y), expectedIsland[y][x])
            }
        }

        // Near-plane straddling edge: construct a ground polygon extending past the horizon so forward * v has w <= 0.
        let steepInverse = simd_double3x3(
            SIMD3(1.0, 0.0, 0.0),
            SIMD3(0.0, 1.0, 0.08),
            SIMD3(-5.0, -2.0, 1.0)
        )
        let straddlingRing = [
            SIMD2(-3.0, 2.0),
            SIMD2(4.0, 2.0),
            SIMD2(4.0, 25.0),
            SIMD2(-3.0, 25.0),
        ]
        let forward = steepInverse.inverse
        let hasNonPositiveW = straddlingRing.contains { (forward * SIMD3($0.x, $0.y, 1.0)).z <= 0 }
        XCTAssertTrue(hasNonPositiveW, "Test fixture must exercise w <= 0 near-plane fallback path")
        let straddlingRows = try XCTUnwrap(Macro58Rows(
            rings: [straddlingRing],
            inverse: steepInverse,
            width: 16,
            height: 12
        ))
        let expectedStraddling = Self.bruteForceOpenMask(
            rings: [straddlingRing],
            inverse: steepInverse,
            width: 16,
            height: 12
        )
        for y in 0..<12 {
            for x in 0..<16 {
                XCTAssertEqual(straddlingRows.open(x: x, y: y), expectedStraddling[y][x], "Near-plane mismatch at (\(x), \(y))")
            }
        }
    }

    func testEmptyM0ProducesZeroSpansWithoutNilAndRejectsInvalidTransform() throws {
        let rows = try XCTUnwrap(Macro58Rows(
            rings: [],
            inverse: matrix_identity_double3x3,
            width: 64,
            height: 32
        ))
        XCTAssertEqual(rows.offsets.count, 33)
        XCTAssertTrue(rows.offsets.allSatisfy { $0 == 0 })
        XCTAssertTrue(rows.spans.isEmpty)
        XCTAssertFalse(rows.open(x: 10, y: 10))

        var invalid = matrix_identity_double3x3
        invalid[0].z = -1.0
        XCTAssertNil(Macro58Rows(rings: [], inverse: invalid, width: 64, height: 32))
        XCTAssertNil(Macro58Rows(rings: [], inverse: simd_double3x3(diagonal: .zero), width: 64, height: 32))
    }

    func testMacro58RowsSupportsUpTo65536VerticesAndCleanlyFallsBackAboveLimit() throws {
        // 5,000 vertices (> old 4096 cap)
        var rings5k: [[SIMD2<Double>]] = []
        rings5k.reserveCapacity(1250)
        for i in 0..<1250 {
            let ox = Double((i % 25) * 4) + 0.25
            let oy = Double((i / 25) * 4) + 0.25
            rings5k.append([
                SIMD2(ox, oy),
                SIMD2(ox + 2.0, oy),
                SIMD2(ox + 2.0, oy + 2.0),
                SIMD2(ox, oy + 2.0),
            ])
        }
        let rows5k = try XCTUnwrap(Macro58Rows(
            rings: rings5k,
            inverse: matrix_identity_double3x3,
            width: 128,
            height: 220
        ))
        XCTAssertTrue(rows5k.open(x: 1, y: 1))
        XCTAssertFalse(rows5k.open(x: 3, y: 1))

        // Exact 65,536 vertex ceiling (16,384 quads)
        var rings65k: [[SIMD2<Double>]] = []
        rings65k.reserveCapacity(16_384)
        for i in 0..<16_384 {
            let ox = Double(i % 128) * 10.0 + 2000.0
            let oy = Double(i / 128) * 10.0 + 2000.0
            rings65k.append([
                SIMD2(ox, oy),
                SIMD2(ox + 1.0, oy),
                SIMD2(ox + 1.0, oy + 1.0),
                SIMD2(ox, oy + 1.0),
            ])
        }
        XCTAssertEqual(rings65k.reduce(0) { $0 + $1.count }, Macro58Rows.maxVertices)
        let rows65k = Macro58Rows(rings: rings65k, inverse: matrix_identity_double3x3, width: 64, height: 64)
        XCTAssertNotNil(rows65k)

        // 65,537 vertices (> ceiling) must cleanly return nil for vector fallback
        var ringsOver = rings65k
        ringsOver[0].append(SIMD2(2000.0, 2000.5))
        XCTAssertEqual(ringsOver.reduce(0) { $0 + $1.count }, Macro58Rows.maxVertices + 1)
        XCTAssertNil(Macro58Rows(rings: ringsOver, inverse: matrix_identity_double3x3, width: 64, height: 64))
    }

    // Regression test for QA-ADR0007-P2-02: finite ya = pa.y / pa.z >= 2^63 when pa.z ≈ 2e-9 must never SIGTRAP.
    func testMacro58RowsClampsExtremeNearPlaneProjectedYWithoutIntOverflow() throws {
        // bigScaleInverse has inverse col1 = (0, 1e12, -1e-3), so at targetY = (1 - 2e-9) / 1e-3:
        // pa.z = 2e-9 (> 1e-9), pa.y = ~1e15, ya = pa.y / pa.z = ~5e23 > Double(Int.max).
        let bigScaleInverse = simd_double3x3(
            SIMD3(1.0, 0.0, 0.0),
            SIMD3(0.0, 1e-12, 1e-15),
            SIMD3(0.0, 0.0, 1.0)
        )
        let bigForward = bigScaleInverse.inverse
        let targetY = (1.0 - 2e-9) / 1e-3
        let extremeVertex = SIMD2<Double>(4.0, targetY)
        let projected = bigForward * SIMD3(extremeVertex.x, extremeVertex.y, 1.0)
        XCTAssertGreaterThan(projected.z, 1e-9)
        XCTAssertLessThan(projected.z, 1e-8)
        let ya = projected.y / projected.z
        XCTAssertTrue(ya.isFinite)
        XCTAssertGreaterThan(abs(ya), Double(Int.max), "Fixture must exceed Int.max to prove clamp prevents SIGTRAP")

        let ring = [
            SIMD2<Double>(2.0, 0.0),
            SIMD2<Double>(12.0, 0.0),
            SIMD2<Double>(12.0, targetY),
            SIMD2<Double>(2.0, targetY),
        ]
        let rows = try XCTUnwrap(Macro58Rows(rings: [ring], inverse: bigScaleInverse, width: 32, height: 24))
        let expected = Self.bruteForceOpenMask(rings: [ring], inverse: bigScaleInverse, width: 32, height: 24)
        for y in 0..<24 {
            for x in 0..<32 {
                XCTAssertEqual(rows.open(x: x, y: y), expected[y][x], "Overflow-clamp parity mismatch at (\(x), \(y))")
            }
        }
    }

    // Regression test for QA-ADR0007-P3-02: composite FogCellsRevisionKey prevents arithmetic collisions.
    func testFogCellsRevisionKeyHasNoArithmeticHashCollision() {
        let a = FogCellsRevisionKey(cellsRevision: 1, liveSessionCellsRevision: 0, includeLiveSessionCells: true)
        let b = FogCellsRevisionKey(cellsRevision: 0, liveSessionCellsRevision: 31, includeLiveSessionCells: true)
        XCTAssertNotEqual(a, b)
        let c = FogCellsRevisionKey(cellsRevision: 1, liveSessionCellsRevision: 0, includeLiveSessionCells: false)
        XCTAssertNotEqual(a, c)
    }

    func testCloudDeckPatternCouplingExcludesClearTileWhenUsesGpuMacroDeckIsFalse() throws {
        let model = MapElevation(
            theme: .alabaster,
            pitch: 55.0,
            projection: MapCameraProjection(eyeZM: 600.0, maxSlope: 2.8)
        )
        let zoom = 16.5
        for deck in [MapElevation.Deck.crown, MapElevation.Deck.micro] {
            let plateau = model.height(deck, zoom: zoom)
            let localHeights = [0.0, 32, 64, 96, 128, 160, 192, 216, 240, 268, 300, 336, 486, 729].map {
                model.localHeight(deck, zoom: zoom, clearanceM: $0)
            }
            let expectedFull = deck == .crown
                ? Cartography35PatternAtlas.cloudCrownImageId
                : Cartography35PatternAtlas.cloudMicroImageId

            #if canImport(MapLibre) && canImport(UIKit)
            let fallbackObj = MainActor.assumeIsolated {
                Cartography35FogStyleApplier.cloudDeckPatternObject(
                    deck: deck,
                    localHeights: localHeights,
                    plateau: plateau,
                    usesGpuMacroDeck: false
                )
            }
            XCTAssertEqual(fallbackObj as? String, expectedFull)

            let gpuObj = MainActor.assumeIsolated {
                Cartography35FogStyleApplier.cloudDeckPatternObject(
                    deck: deck,
                    localHeights: localHeights,
                    plateau: plateau,
                    usesGpuMacroDeck: true
                )
            }
            let gpuJson = try JSONSerialization.data(withJSONObject: gpuObj)
            let gpuText = try XCTUnwrap(String(data: gpuJson, encoding: .utf8))
            XCTAssertTrue(gpuText.contains(Cartography35PatternAtlas.cloudClearImageId))
            for level in 0..<Cartography35PatternAtlas.cloudFeatherLevels.count {
                let id = deck == .crown
                    ? Cartography35PatternAtlas.cloudCrownFeatherImageId(level: level)
                    : Cartography35PatternAtlas.cloudMicroFeatherImageId(level: level)
                XCTAssertTrue(gpuText.contains(id), "Missing feather level \(id)")
            }
            XCTAssertTrue(gpuText.contains(expectedFull))
            #else
            XCTAssertGreaterThan(plateau, 0)
            XCTAssertEqual(Cartography35PatternAtlas.cloudFeatherLevels, [0.10, 0.28, 0.52, 0.78])
            #endif
        }
    }

    #if canImport(MapLibre) && canImport(Metal) && canImport(MetalKit)
    @MainActor
    private final class InlineStyleLoadDelegate: NSObject, @preconcurrency MLNMapViewDelegate {
        let onLoad: @MainActor (MLNStyle) -> Void
        init(onLoad: @escaping @MainActor (MLNStyle) -> Void) {
            self.onLoad = onLoad
        }
        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            onLoad(style)
        }
    }

    @MainActor
    private func makeLoadedMapView() async throws -> (MLNMapView, MLNStyle, InlineStyleLoadDelegate) {
        let map = MLNMapView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let exp = expectation(description: "MLNStyle loaded")
        var loadedStyle: MLNStyle?
        let delegate = InlineStyleLoadDelegate { style in
            loadedStyle = style
            exp.fulfill()
        }
        map.delegate = delegate
        map.styleJSON = """
        {"version":8,"name":"ADR0007Test","sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#ffffff"}}]}
        """
        await fulfillment(of: [exp], timeout: 10.0)
        return (map, try XCTUnwrap(loadedStyle), delegate)
    }

    @MainActor
    func testSyncElevationCouplesCrownAndMicroToActiveMacro58LayerOnRealMLNStyle() async throws {
        let (map, style, delegate) = try await makeLoadedMapView()
        defer { _ = delegate; _ = map }

        Cartography35PatternAtlas.registerImages(on: style, theme: .alabaster)
        XCTAssertNotNil(style.image(forName: Cartography35PatternAtlas.cloudClearImageId))
        for level in 0..<Cartography35PatternAtlas.cloudFeatherLevels.count {
            XCTAssertNotNil(style.image(forName: Cartography35PatternAtlas.cloudCrownFeatherImageId(level: level)))
            XCTAssertNotNil(style.image(forName: Cartography35PatternAtlas.cloudMicroFeatherImageId(level: level)))
        }

        let model = MapElevation(
            theme: .alabaster,
            pitch: 55.0,
            projection: MapCameraProjection(eyeZM: 600.0, maxSlope: 2.8)
        )

        // 1. Vector fallback (usesGpuMacroDeck == false): fog-cloud-macro is FillExtrusion, crown/micro NEVER use fog-cloud-clear-16.
        Cartography35FogStyleApplier.applyFogLayers(
            on: style,
            fogGeo: .empty,
            theme: .alabaster,
            frame: nil,
            live: true,
            macroOverride: nil,
            usesGpuMacroDeck: false
        )
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) is MLNFillExtrusionStyleLayer)

        Cartography35FogStyleApplier.syncElevation(
            on: style,
            model: model,
            zoom: 16.5,
            updateBuildings: false,
            usesGpuMacroDeck: false
        )
        let crownLayer = try XCTUnwrap(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudCrownLayerId) as? MLNFillExtrusionStyleLayer)
        let microLayer = try XCTUnwrap(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMicroLayerId) as? MLNFillExtrusionStyleLayer)
        XCTAssertFalse(crownLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)
        XCTAssertFalse(microLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)

        // Safety invariant: passing usesGpuMacroDeck: true while macro layer is still vector MUST NOT clear 0..216 m.
        Cartography35FogStyleApplier.syncElevation(
            on: style,
            model: model,
            zoom: 16.5,
            updateBuildings: false,
            usesGpuMacroDeck: true
        )
        XCTAssertFalse(crownLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)
        XCTAssertFalse(microLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)

        // 2. Active valid Macro58Layer: coupled gating turns on fog-cloud-clear-16 + plateau feathers.
        let macroLayer = Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        macroLayer.submit(
            on: map,
            theme: .alabaster,
            provider: provider,
            maskEpoch: MacroMaskEpoch(providerPrivacyEpoch: provider.privacyMaskEpoch, maskPrivacyZones: false, styleEpoch: 1),
            geometryRevision: 0,
            maskPrivacyZones: false,
            includeLiveSessionCells: true,
            isEmptyMask: true,
            cameraFrame: nil
        )
        XCTAssertTrue(macroLayer.hasValidMacroDeckFrame, "Empty M0 must stay valid without revocation")

        Cartography35FogStyleApplier.applyFogLayers(
            on: style,
            fogGeo: .empty,
            theme: .alabaster,
            frame: nil,
            live: true,
            macroOverride: macroLayer,
            usesGpuMacroDeck: true
        )
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) === macroLayer)

        // Verify all 7 gating conditions in shouldUseGpuMacroDeck
        XCTAssertTrue(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: true, theme: .alabaster, isPreview: false, styleKind: .atlasCorridor,
            zoom: 16.5, style: style, macroLayer: macroLayer
        ))
        XCTAssertFalse(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: false, theme: .alabaster, isPreview: false, styleKind: .atlasCorridor,
            zoom: 16.5, style: style, macroLayer: macroLayer
        ))
        XCTAssertFalse(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: true, theme: .sunlightHud, isPreview: false, styleKind: .atlasCorridor,
            zoom: 16.5, style: style, macroLayer: macroLayer
        ))
        XCTAssertFalse(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: true, theme: .alabaster, isPreview: true, styleKind: .atlasCorridor,
            zoom: 16.5, style: style, macroLayer: macroLayer
        ))
        XCTAssertFalse(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: true, theme: .alabaster, isPreview: false, styleKind: .sharePostcard,
            zoom: 16.5, style: style, macroLayer: macroLayer
        ))
        XCTAssertFalse(Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
            live: true, theme: .alabaster, isPreview: false, styleKind: .atlasCorridor,
            zoom: 10.9, style: style, macroLayer: macroLayer
        ))

        Cartography35FogStyleApplier.syncElevation(
            on: style,
            model: model,
            zoom: 16.5,
            updateBuildings: false,
            usesGpuMacroDeck: true
        )
        XCTAssertTrue(crownLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)
        XCTAssertTrue(microLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudClearImageId) ?? false)
        XCTAssertTrue(crownLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudCrownFeatherImageId(level: 0)) ?? false)
        XCTAssertTrue(microLayer.fillExtrusionPattern?.description.contains(Cartography35PatternAtlas.cloudMicroFeatherImageId(level: 3)) ?? false)

        macroLayer.retire()
    }

    @MainActor
    func testMacro58LayerIgnoresGpsOverlayTicksAndUnbindsSynchronouslyOnMaskEpochTransition() async throws {
        let (map, _, delegate) = try await makeLoadedMapView()
        defer { _ = delegate }

        let initialSubviewsCount = map.subviews.count
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let layer = Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
        defer { layer.retire() }

        let sampleRing = [
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6160),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6180),
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6180),
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6160),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6160),
        ]
        let binding = Macro58SdfBinding(
            anchorLatDeg: 55.7530,
            anchorLonDeg: 37.6170,
            widthMeters: 1200.0,
            heightMeters: 1200.0,
            metersPerTexel: 1200.0 / 256.0,
            widthPx: 256,
            heightPx: 256
        )

        let initialEpoch = MacroMaskEpoch(
            providerPrivacyEpoch: provider.privacyMaskEpoch,
            maskPrivacyZones: false,
            styleEpoch: 1
        )
        layer.submit(
            on: map,
            theme: .alabaster,
            provider: provider,
            maskEpoch: initialEpoch,
            geometryRevision: provider.fogCellsRevision,
            maskPrivacyZones: false,
            includeLiveSessionCells: true,
            isEmptyMask: false,
            cameraFrame: nil
        )
        layer.installSyntheticSdfSlotForTesting(
            maskEpoch: try XCTUnwrap(layer.currentMaskEpoch),
            geometryRevision: provider.fogCellsRevision,
            rings: [sampleRing],
            binding: binding,
            gridSizePx: 256
        )
        XCTAssertTrue(layer.hasValidMacroDeckFrame)
        XCTAssertTrue(layer.hasBoundSdfSlot)

        let unbindsBefore = layer.unbindCountForTesting
        let rebuildsBefore = layer.rebuildEnqueueCountForTesting
        let liveRevBefore = provider.liveOverlayRevision
        let fogCellsRevBefore = provider.fogCellsRevision

        // Simulate 1 Hz GPS track ticks without any new H3 hexes or privacy change.
        for step in 1...3 {
            let track = [
                RedactedGeoPoint(latDeg: 55.7525, lonDeg: 37.6165),
                RedactedGeoPoint(latDeg: 55.7525 + Double(step) * 0.0001, lonDeg: 37.6170),
            ]
            provider.updateLiveRideOverlay(sessionCells: [], liveTrack: track)
        }

        XCTAssertGreaterThan(provider.liveOverlayRevision, liveRevBefore)
        XCTAssertEqual(provider.fogCellsRevision, fogCellsRevBefore)
        XCTAssertTrue(layer.hasValidMacroDeckFrame, "GPS polyline ticks must NOT revoke Macro58Layer")
        XCTAssertTrue(layer.hasBoundSdfSlot)
        XCTAssertEqual(layer.unbindCountForTesting, unbindsBefore)
        XCTAssertEqual(layer.rebuildEnqueueCountForTesting, rebuildsBefore)

        // Synchronous privacy mask_epoch transition must fail-closed IMMEDIATELY with zero black UIView shields.
        provider.updateMaskedPrivacyZones(
            [NativeCircle(lat: 55.7530, lon: 37.6170, radiusMeters: 350.0)],
            extraTrimMeters: nil
        )
        XCTAssertFalse(layer.hasValidMacroDeckFrame, "Privacy mask_epoch transition must unbind synchronously (fail-closed)")
        XCTAssertFalse(layer.hasBoundSdfSlot, "Stale SDF slot must be cleared synchronously on mask_epoch change")
        XCTAssertGreaterThan(layer.unbindCountForTesting, unbindsBefore)

        // Verify zero black UIView shields were ever attached to MLNMapView in production builds.
        XCTAssertEqual(map.subviews.count, initialSubviewsCount)
        let hasBlackShield = map.subviews.contains { $0.backgroundColor == .black }
        XCTAssertFalse(hasBlackShield, "Production Macro58Layer must never attach a black UIView shield")

        // Verify adaptive grid sizing policy (256 during gesture/ride/thermal >= .fair, 512 idle nominal).
        XCTAssertEqual(Macro58Layer.desiredGridSizePx(isInteracting: true, isRecordingActive: false, thermalState: .nominal), 256)
        XCTAssertEqual(Macro58Layer.desiredGridSizePx(isInteracting: false, isRecordingActive: true, thermalState: .nominal), 256)
        XCTAssertEqual(Macro58Layer.desiredGridSizePx(isInteracting: false, isRecordingActive: false, thermalState: .fair), 256)
        XCTAssertEqual(Macro58Layer.desiredGridSizePx(isInteracting: false, isRecordingActive: false, thermalState: .serious), 256)
        XCTAssertEqual(Macro58Layer.desiredGridSizePx(isInteracting: false, isRecordingActive: false, thermalState: .nominal), 512)
    }

    // Regression test for QA-ADR0007-P1-01: 3-slot sdfTextureRing skips inFlight slots and allocates transient texture when all 3 are busy.
    @MainActor
    func testSdfTextureRingSkipsInFlightSlotsAndFallsBackToTransientWhenAllThreeBusy() throws {
        guard let device = MTLCreateSystemDefaultDevice() else {
            throw XCTSkip("No Metal device available")
        }
        let layer = Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
        defer { layer.retire() }

        let a0 = try XCTUnwrap(layer.acquireSdfTexture(device: device, width: 64, height: 64))
        XCTAssertEqual(a0.slotIndex, 0)
        layer.markSdfSlotInFlightForTesting(0)

        let a1 = try XCTUnwrap(layer.acquireSdfTexture(device: device, width: 64, height: 64))
        XCTAssertEqual(a1.slotIndex, 1)
        XCTAssertFalse(a1.texture === a0.texture)
        layer.markSdfSlotInFlightForTesting(1)

        let a2 = try XCTUnwrap(layer.acquireSdfTexture(device: device, width: 64, height: 64))
        XCTAssertEqual(a2.slotIndex, 2)
        XCTAssertFalse(a2.texture === a0.texture)
        XCTAssertFalse(a2.texture === a1.texture)
        layer.markSdfSlotInFlightForTesting(2)

        XCTAssertEqual(layer.sdfInFlightCountsForTesting, [1, 1, 1])

        // All 3 ring slots are busy on GPU -> must allocate transient texture (slotIndex == nil) without touching ring slots!
        let transient = try XCTUnwrap(layer.acquireSdfTexture(device: device, width: 64, height: 64))
        XCTAssertNil(transient.slotIndex)
        XCTAssertFalse(transient.texture === a0.texture)
        XCTAssertFalse(transient.texture === a1.texture)
        XCTAssertFalse(transient.texture === a2.texture)
        XCTAssertEqual(layer.sdfInFlightCountsForTesting, [1, 1, 1])

        // Release slot 1 (simulating command.addCompletedHandler) -> next acquire must reuse slot 1's texture!
        layer.completeSdfSlotForTesting(1)
        XCTAssertEqual(layer.sdfInFlightCountsForTesting, [1, 0, 1])

        let reused = try XCTUnwrap(layer.acquireSdfTexture(device: device, width: 64, height: 64))
        XCTAssertEqual(reused.slotIndex, 1)
        XCTAssertTrue(reused.texture === a1.texture)
    }

    // Regression test for QA-ADR0007-P1-02: 2+ coalesced privacy updates before one submit must stay synchronized with zero thrashing.
    @MainActor
    func testCoalescedPrivacyMaskEpochUpdatesConvergeWithoutEndlessUnbindThrashing() async throws {
        let (map, _, delegate) = try await makeLoadedMapView()
        defer { _ = delegate }

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let layer = Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
        defer { layer.retire() }

        let ring = [
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6160),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6180),
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6180),
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6160),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6160),
        ]
        let binding = Macro58SdfBinding(
            anchorLatDeg: 55.7530,
            anchorLonDeg: 37.6170,
            widthMeters: 1200.0,
            heightMeters: 1200.0,
            metersPerTexel: 1200.0 / 256.0,
            widthPx: 256,
            heightPx: 256
        )

        let styleEpoch: UInt64 = 1
        let startEpoch = MacroMaskEpoch(
            providerPrivacyEpoch: provider.privacyMaskEpoch,
            maskPrivacyZones: true,
            styleEpoch: styleEpoch
        )
        layer.submit(
            on: map,
            theme: .alabaster,
            provider: provider,
            maskEpoch: startEpoch,
            geometryRevision: provider.fogCellsRevision,
            maskPrivacyZones: true,
            includeLiveSessionCells: false,
            isEmptyMask: false,
            cameraFrame: nil
        )
        layer.installSyntheticSdfSlotForTesting(
            maskEpoch: startEpoch,
            geometryRevision: provider.fogCellsRevision,
            rings: [ring],
            binding: binding
        )
        XCTAssertTrue(layer.hasValidMacroDeckFrame)

        // Fire 3 consecutive privacy updates before a single SwiftUI syncFogOverlay/submit runs.
        for i in 1...3 {
            provider.updateMaskedPrivacyZones(
                [NativeCircle(lat: 55.7530 + Double(i) * 0.001, lon: 37.6170, radiusMeters: 300.0 + Double(i) * 20.0)],
                extraTrimMeters: nil
            )
        }
        XCTAssertEqual(provider.privacyMaskEpoch, 3)
        XCTAssertFalse(layer.hasValidMacroDeckFrame)
        XCTAssertFalse(layer.hasBoundSdfSlot)
        let unbindsAfterCoalesced = layer.unbindCountForTesting

        // Coordinator submits once using the unified provider.privacyMaskEpoch (3) — must NOT trigger extra unbind!
        let convergedEpoch = MacroMaskEpoch(
            providerPrivacyEpoch: provider.privacyMaskEpoch,
            maskPrivacyZones: true,
            styleEpoch: styleEpoch
        )
        XCTAssertEqual(layer.currentMaskEpoch, convergedEpoch)
        layer.submit(
            on: map,
            theme: .alabaster,
            provider: provider,
            maskEpoch: convergedEpoch,
            geometryRevision: provider.fogCellsRevision,
            maskPrivacyZones: true,
            includeLiveSessionCells: false,
            isEmptyMask: false,
            cameraFrame: nil
        )
        XCTAssertEqual(layer.unbindCountForTesting, unbindsAfterCoalesced)

        // Once the masked SDF completes for convergedEpoch, repeated pan/zoom submit calls must NEVER unbind!
        layer.installSyntheticSdfSlotForTesting(
            maskEpoch: convergedEpoch,
            geometryRevision: provider.fogCellsRevision,
            rings: [ring],
            binding: binding
        )
        XCTAssertTrue(layer.hasValidMacroDeckFrame)
        for _ in 0..<5 {
            layer.submit(
                on: map,
                theme: .alabaster,
                provider: provider,
                maskEpoch: convergedEpoch,
                geometryRevision: provider.fogCellsRevision,
                maskPrivacyZones: true,
                includeLiveSessionCells: false,
                isEmptyMask: false,
                cameraFrame: nil
            )
        }
        XCTAssertTrue(layer.hasValidMacroDeckFrame)
        XCTAssertTrue(layer.hasBoundSdfSlot)
        XCTAssertEqual(layer.unbindCountForTesting, unbindsAfterCoalesced)
    }

    // Regression test for QA-ADR0007-P2-01: recovery from vector fallback after background/foreground without camera move & on empty M0.
    @MainActor
    func testMacro58LayerRecoversFromBackgroundFallbackWithoutCameraMoveAndOnEmptyM0() async throws {
        let (map, style, delegate) = try await makeLoadedMapView()
        defer { _ = delegate }

        Cartography35PatternAtlas.registerImages(on: style, theme: .alabaster)
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let layer = Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
        defer { layer.retire() }

        var reconcileCalls = 0
        layer.onReadinessChanged = { [weak style, weak layer] in
            guard let style, let layer else { return }
            reconcileCalls += 1
            let existing = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
            if layer.hasValidMacroDeckFrame {
                if existing !== layer {
                    if let existing { style.removeLayer(existing) }
                    if let veil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) {
                        style.insertLayer(layer, above: veil)
                    } else {
                        style.addLayer(layer)
                    }
                }
            } else if existing is Macro58Layer {
                if let existing { style.removeLayer(existing) }
                if let src = style.source(withIdentifier: VectorFogLayerPolicy.deckSourceId)
                    ?? style.source(withIdentifier: VectorFogLayerPolicy.fogFillSourceId) {
                    let vector = MLNFillExtrusionStyleLayer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId, source: src)
                    if let veil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) {
                        style.insertLayer(vector, above: veil)
                    } else {
                        style.addLayer(vector)
                    }
                }
            }
        }

        // Case 1: Empty M0 enters background fallback (layer removed from style), then returns via didBecomeActiveNotification with ZERO camera move.
        let epoch = MacroMaskEpoch(providerPrivacyEpoch: provider.privacyMaskEpoch, maskPrivacyZones: false, styleEpoch: 1)
        layer.submit(
            on: map,
            theme: .alabaster,
            provider: provider,
            maskEpoch: epoch,
            geometryRevision: 0,
            maskPrivacyZones: false,
            includeLiveSessionCells: true,
            isEmptyMask: true,
            cameraFrame: nil
        )
        Cartography35FogStyleApplier.applyFogLayers(
            on: style,
            fogGeo: .empty,
            theme: .alabaster,
            frame: nil,
            live: true,
            macroOverride: layer,
            usesGpuMacroDeck: true
        )
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) === layer)

        layer.simulateFallbackForTesting()
        XCTAssertFalse(layer.hasValidMacroDeckFrame)
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) is MLNFillExtrusionStyleLayer)

        let callsBeforeForeground = reconcileCalls
        NotificationCenter.default.post(name: UIApplication.didBecomeActiveNotification, object: nil)
        XCTAssertFalse(layer.isFallbackActiveForTesting)
        XCTAssertTrue(layer.hasValidMacroDeckFrame)
        XCTAssertGreaterThan(reconcileCalls, callsBeforeForeground)
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) === layer)

        // Case 2: Empty M0 also recovers via updateCamera at z >= 11 without requiring non-empty SDF.
        layer.simulateFallbackForTesting()
        XCTAssertFalse(layer.hasValidMacroDeckFrame)
        let stationaryFrame = MapCameraProjectionLayer.Frame(
            projection: MapCameraProjection(eyeZM: 500.0, maxSlope: 2.0),
            zoom: 16.5,
            pitch: 55.0,
            bearing: 0.0,
            centerLatDeg: 55.7530,
            centerLonDeg: 37.6170,
            viewportWidthPt: 390.0,
            viewportHeightPt: 844.0,
            nearClippedProjColMajor: Array(repeating: 0.0, count: 16)
        )
        layer.updateCamera(frame: stationaryFrame, isInteracting: false, isRecordingActive: false)
        XCTAssertFalse(layer.isFallbackActiveForTesting)
        XCTAssertTrue(layer.hasValidMacroDeckFrame)
        XCTAssertTrue(style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) === layer)
    }

    func testMacro58PlaneAnchorLocalGroundProjectionMatchesFogVolumetricSdfFormula() throws {
        // Orthographic-like camera centered at (55.7530, 37.6170) z16 while SDF anchor is offset by ~120 m NE.
        let zoom = 16.0
        let world = 512.0 * exp2(zoom)
        let center = CLLocationCoordinate2D(latitude: 55.7530, longitude: 37.6170)
        let width = 400
        let rows = 400
        func northing(_ lat: Double) -> Double { (1.0 - asinh(tan(lat * .pi / 180.0)) / .pi) * world / 2.0 }
        let cx = (center.longitude + 180.0) * world / 360.0
        let cy = northing(center.latitude)

        // Build exact top-down NDC projection mapping world pixels (cx + dx, cy + dy) -> NDC (2*dx/width, -2*dy/rows).
        let sx = 2.0 / Double(width)
        let sy = -2.0 / Double(rows)
        let proj = simd_double4x4(
            SIMD4(sx, 0, 0, 0),
            SIMD4(0, sy, 0, 0),
            SIMD4(0, 0, -1e-4, 0),
            SIMD4(-cx * sx, -cy * sy, 0.5, 1.0)
        )

        let anchorLat = 55.7538
        let anchorLon = 37.6184
        let widthM = 2048.0
        let heightM = 2048.0
        let mpt = widthM / 512.0
        let binding = Macro58SdfBinding(
            anchorLatDeg: anchorLat,
            anchorLonDeg: anchorLon,
            widthMeters: widthM,
            heightMeters: heightM,
            metersPerTexel: mpt,
            widthPx: 512,
            heightPx: 512
        )
        let ring = [
            RedactedGeoPoint(latDeg: 55.7528, lonDeg: 37.6168),
            RedactedGeoPoint(latDeg: 55.7528, lonDeg: 37.6172),
            RedactedGeoPoint(latDeg: 55.7532, lonDeg: 37.6172),
            RedactedGeoPoint(latDeg: 55.7532, lonDeg: 37.6168),
            RedactedGeoPoint(latDeg: 55.7528, lonDeg: 37.6168),
        ]

        // 1. Empty M0 case succeeds with hasSdf == false and 0 spans.
        let emptyPlane = try XCTUnwrap(Macro58Plane(
            matrix: proj,
            center: center,
            zoom: zoom,
            height: 0,
            width: width,
            rows: rows,
            rings: [],
            sdf: nil
        ))
        XCTAssertFalse(emptyPlane.hasSdf)
        XCTAssertEqual(emptyPlane.featherWidthM, 0)
        XCTAssertTrue(emptyPlane.mask.spans.isEmpty)
        XCTAssertTrue(emptyPlane.overscanMarginOk)

        // 2. Non-empty M0 with offset anchor verifies < 0.5 * mpt UV agreement with fog_volumetric_sdf.cpp.
        let plane = try XCTUnwrap(Macro58Plane(
            matrix: proj,
            center: center,
            zoom: zoom,
            height: 0,
            width: width,
            rows: rows,
            rings: [ring],
            sdf: binding
        ))
        XCTAssertTrue(plane.hasSdf)
        XCTAssertTrue(plane.overscanMarginOk)
        XCTAssertEqual(plane.subtexelZeroBiasM, Float(0.25 * mpt), accuracy: 1e-4)

        // Evaluate pixel (200, 200) -> geographic center (55.7530, 37.6170)
        let p = SIMD3<Float>(200.0, 200.0, 1.0)
        let gw = simd_dot(SIMD3(plane.groundUniforms[2].x, plane.groundUniforms[2].y, plane.groundUniforms[2].z), p)
        let eastM = simd_dot(SIMD3(plane.groundUniforms[0].x, plane.groundUniforms[0].y, plane.groundUniforms[0].z), p) / gw
        let northM = simd_dot(SIMD3(plane.groundUniforms[1].x, plane.groundUniforms[1].y, plane.groundUniforms[1].z), p) / gw

        // Ground truth from fog_volumetric_sdf.cpp geo_to_anchor_local_m
        let circumCosAnchor = 40_075_016.68557849 * cos(anchorLat * .pi / 180.0)
        let anchorMercY = 0.5 - log(tan(0.25 * .pi + 0.5 * anchorLat * .pi / 180.0)) / (2.0 * .pi)
        let centerMercY = 0.5 - log(tan(0.25 * .pi + 0.5 * center.latitude * .pi / 180.0)) / (2.0 * .pi)
        let expectedEastM = ((center.longitude - anchorLon) / 360.0) * circumCosAnchor
        let expectedNorthM = -(centerMercY - anchorMercY) * circumCosAnchor

        XCTAssertLessThan(abs(Double(eastM) - expectedEastM), 0.5 * mpt)
        XCTAssertLessThan(abs(Double(northM) - expectedNorthM), 0.5 * mpt)
    }
    #endif
}
