import Foundation
import XCTest
@testable import TraVerseAppCore

final class NativeFogAndBatchH3BridgeTests: XCTestCase {
    private static func resolveUnifiedDylibPath() -> String? {
        if let envPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
           !envPath.isEmpty,
           FileManager.default.fileExists(atPath: envPath) {
            return envPath
        }
        return nil
    }

    func testModelsEnforceSharpHexDefaultAndAdr006Redaction() throws {
        XCTAssertEqual(NativeFogUnionStyle.chaikinSmooth.rawValue, 0)
        XCTAssertEqual(NativeFogUnionStyle.sharpHex.rawValue, 1)
        XCTAssertEqual(NativeFogUnionLod.auto.rawValue, 0)
        XCTAssertEqual(NativeFogUnionLod.res7.rawValue, 1)
        XCTAssertEqual(NativeFogUnionLod.res8.rawValue, 2)
        XCTAssertEqual(NativeFogUnionLod.res10.rawValue, 3)

        let cell = FogCellResolved(
            cellId: 0x8a11aa688007fff,
            res7Parent: 0x8711aa688ffffff,
            res8Parent: 0x8811aa6881fffff,
            centerLat: 55.7558,
            centerLon: 37.6173
        )
        XCTAssertFalse("\(cell)".contains("55.7558"))
        XCTAssertFalse("\(cell)".contains("37.6173"))
        XCTAssertFalse("\(cell)".contains("8a11aa688007fff"))

        let circle = NativeFogPrivacyCircle(
            effectiveLatDeg: 55.7512,
            effectiveLonDeg: 37.6184,
            effectiveRadiusMeters: 500.0
        )
        XCTAssertFalse("\(circle)".contains("55.7512"))
        XCTAssertFalse(String(reflecting: circle).contains("37.6184"))

        let bbox = NativeFogViewportBBox(minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70)
        XCTAssertFalse("\(bbox)".contains("55.70"))

        let amphQuery = NativeFogAmphitheaterQuery(
            minLat: 55.70,
            maxLat: 55.80,
            minLon: 37.55,
            maxLon: 37.70,
            zoom: 15.6,
            lodOverride: .res10,
            emitGeoJson: true,
            insetMacroMeters: 68.0,
            insetUpperMeters: 96.0
        )
        XCTAssertFalse("\(amphQuery)".contains("55.70"))
        XCTAssertFalse("\(amphQuery)".contains("37.55"))
        let amphResult = NativeFogAmphitheaterResult(
            baseMask: NativeFogRingLayer(rings: [], ringKinds: []),
            collarMask: NativeFogRingLayer(rings: [], ringKinds: []),
            macroMask: NativeFogRingLayer(rings: [], ringKinds: []),
            upperMask: NativeFogRingLayer(rings: [], ringKinds: []),
            resolvedLod: .res10,
            buildTimeUs: 150,
            maskGeoJson: "{\"lat\":55.7558}"
        )
        XCTAssertFalse("\(amphResult)".contains("55.7558"))

        let sample = NativeDemSample(latDeg: 47.3769, lonDeg: 8.5417, elevationMeters: 408)
        XCTAssertFalse("\(sample)".contains("47.3769"))
        XCTAssertFalse("\(sample)".contains("408"))

        let fake = FakeNativeCoreBridge()
        XCTAssertEqual(try fake.batchResolveFogCells([]), [])
        XCTAssertThrowsError(try fake.batchResolveFogCells([0x8a11aa688007fff])) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .unavailable)
        }
        XCTAssertThrowsError(try fake.makeFogUnionSession()) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .unavailable)
        }

        // CSR validation rejects forged/malformed polygon offsets before native invocation.
        XCTAssertThrowsError(
            try DlopenNativeCoreBridge.validateCsrPolygonBuffers(
                vertexLatsDeg: [55.0, 55.1, 55.2],
                vertexLonsDeg: [37.0, 37.1, 37.2],
                cellVertexOffsets: [0, 99]
            )
        )
        XCTAssertThrowsError(
            try DlopenNativeCoreBridge.flattenCellBoundaries([[(lat: 55.0, lon: 37.0), (lat: 55.1, lon: 37.1)]])
        )
    }

    func testLiveBatchResolveFogCells12kParityAndInvalidGuards() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native bridge tests.")
        }
        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        XCTAssertEqual(try bridge.batchResolveFogCells([]), [])

        var inputIds: [UInt64] = []
        inputIds.reserveCapacity(12_000)
        for i in 0..<12_000 {
            let row = Double(i / 120)
            let col = Double(i % 120)
            let lat = 55.65 + row * 0.0012
            let lon = 37.50 + col * 0.0018
            inputIds.append(try bridge.latLngToCell(lat: lat, lon: lon, resolution: 10))
        }

        let batch = try bridge.batchResolveFogCells(inputIds)
        XCTAssertEqual(batch.count, 12_000)

        for idx in [0, 1, 511, 4_096, 9_999, 11_999] {
            let item = batch[idx]
            XCTAssertEqual(item.cellId, inputIds[idx])
            let expectedRes7 = try bridge.cellToParent(item.cellId, resolution: 7)
            let expectedRes8 = try bridge.cellToParent(item.cellId, resolution: 8)
            let expectedCenter = try bridge.cellToLatLng(item.cellId)
            XCTAssertEqual(item.res7Parent, expectedRes7)
            XCTAssertEqual(item.res8Parent, expectedRes8)
            XCTAssertEqual(item.centerLat, expectedCenter.lat, accuracy: 1e-11)
            XCTAssertEqual(item.centerLon, expectedCenter.lon, accuracy: 1e-11)
        }

        // Invalid H3 index (0) MUST fail closed with nativeStatus(1).
        XCTAssertThrowsError(try bridge.batchResolveFogCells([inputIds[0], 0])) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .nativeStatus(1))
        }
    }

    func testLiveExactSharpHexPolygonsAndFogUnionSessionLifecycle() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native bridge tests.")
        }
        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        let origin = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10))
        let disk = H3CellGeometry.gridDiskK1(origin)
        XCTAssertEqual(disk.count, 7)

        // 1. Two adjacent Res 10 hexes -> 1 outer ring of 10 unique sharp 120-deg vertices (11 closed pairs, 0 Chaikin!) + 1 interior facet!
        let twoNeighbors = [disk[0], disk[1]]
        let twoBoundaries = try twoNeighbors.map { try XCTUnwrap(H3CellGeometry.cellToBoundary($0)) }
        let exactTwo = try bridge.buildExactSharpHexFogUnion(
            cellBoundaries: twoBoundaries,
            viewport: NativeFogViewportBBox(minLat: 55.74, maxLat: 55.77, minLon: 37.60, maxLon: 37.64),
            emitGeoJson: true
        )
        XCTAssertEqual(exactTwo.rings.count, 1)
        XCTAssertEqual(exactTwo.ringKinds, [.revealedHole])
        XCTAssertEqual(exactTwo.rings[0].count, 11)
        XCTAssertEqual(exactTwo.rings[0].first?.lat ?? 0, exactTwo.rings[0].last?.lat ?? 1, accuracy: 1e-12)
        XCTAssertEqual(exactTwo.rings[0].first?.lon ?? 0, exactTwo.rings[0].last?.lon ?? 1, accuracy: 1e-12)
        XCTAssertEqual(exactTwo.interiorFacets.count, 1)
        XCTAssertEqual(exactTwo.resolvedLod, .res10)
        XCTAssertTrue(exactTwo.maskGeoJson?.contains("\"FeatureCollection\"") == true)
        XCTAssertTrue(exactTwo.frontierGeoJson?.contains("\"FeatureCollection\"") == true)
        XCTAssertTrue(exactTwo.facetsGeoJson?.contains("\"LineString\"") == true)

        // 2. Session defaults strictly to TV_FOG_UNION_STYLE_SHARP_HEX (1), supports Zoom-LOD, privacy circle exclusion, and double-close!
        let session = try bridge.makeFogUnionSession()
        XCTAssertEqual(session.currentStyle, .sharpHex)

        let singleResolved = try bridge.batchResolveFogCells([origin])
        try session.setCells(singleResolved)

        let sharpSingle = try session.build(
            query: NativeFogUnionQuery(
                minLat: 55.74,
                maxLat: 55.77,
                minLon: 37.60,
                maxLon: 37.64,
                zoom: 14.0,
                lodOverride: .auto,
                emitGeoJson: true
            )
        )
        XCTAssertEqual(sharpSingle.resolvedLod, .res10)
        XCTAssertEqual(sharpSingle.rings.count, 1)
        // Sharp-hex Mercator rosette (k_hex=1 -> 7 sharp sub-hexes) emits 18 sharp 120-deg edges (19 closed pairs) + 12 interior facets (0 Chaikin!).
        XCTAssertEqual(sharpSingle.rings[0].count, 19)
        XCTAssertEqual(sharpSingle.interiorFacets.count, 12)

        let lowZoom = try session.build(
            query: NativeFogUnionQuery(
                minLat: 55.0,
                maxLat: 56.5,
                minLon: 36.5,
                maxLon: 38.5,
                zoom: 7.5,
                lodOverride: .auto,
                emitGeoJson: false
            )
        )
        XCTAssertEqual(lowZoom.resolvedLod, .res7)
        XCTAssertNil(lowZoom.maskGeoJson)

        // Privacy circle covering origin excludes the cell cleanly -> 0 revealed rings!
        try session.setPrivacyCircles([
            NativeFogPrivacyCircle(
                effectiveLatDeg: singleResolved[0].centerLat,
                effectiveLonDeg: singleResolved[0].centerLon,
                effectiveRadiusMeters: 600.0
            ),
        ])
        let masked = try session.build(
            query: NativeFogUnionQuery(
                minLat: 55.74,
                maxLat: 55.77,
                minLon: 37.60,
                maxLon: 37.64,
                zoom: 14.0
            )
        )
        XCTAssertEqual(masked.rings.count, 0)

        // Double-close safety + post-close fail-closed guard.
        session.close()
        session.close()
        XCTAssertTrue(session.isClosed)
        XCTAssertThrowsError(
            try session.build(
                query: NativeFogUnionQuery(minLat: 55.74, maxLat: 55.77, minLon: 37.60, maxLon: 37.64, zoom: 14.0)
            )
        ) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .bridgeClosed)
        }

        // Bridge close while another session is still open destroys handle before dlclose() without crashing on later close().
        let orphanSession = try bridge.makeFogUnionSession()
        bridge.close()
        XCTAssertTrue(orphanSession.isClosed)
        orphanSession.close()
    }

    func testLiveBuildDemReliefV2ProducesRgbaContoursAndTerracesWithZeroLeaks() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native bridge tests.")
        }
        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        var samples: [NativeDemSample] = []
        for r in 0...16 {
            for c in 0...16 {
                let lat = 47.35 + Double(r) * (0.08 / 16.0)
                let lon = 8.50 + Double(c) * (0.08 / 16.0)
                let ridge = Int16(400 + r * 35 + c * 20)
                samples.append(NativeDemSample(latDeg: lat, lonDeg: lon, elevationMeters: ridge))
            }
        }

        let alpine = try bridge.buildDemReliefV2(
            samples: samples,
            options: NativeDemReliefV2Options(
                minLat: 47.35,
                maxLat: 47.43,
                minLon: 8.50,
                maxLon: 8.58,
                maxDimensionPx: 128,
                minorStepMeters: 20,
                majorStepMeters: 100,
                palette: .alpine,
                terraceBandCount: 5,
                terraceMaxDimensionPx: 128
            )
        )
        XCTAssertGreaterThanOrEqual(alpine.width, 64)
        XCTAssertGreaterThanOrEqual(alpine.height, 64)
        XCTAssertEqual(alpine.rgbaPixels.count, alpine.width * alpine.height * 4)
        XCTAssertTrue(alpine.contoursGeoJson.contains("\"FeatureCollection\""))
        XCTAssertTrue(alpine.terracesGeoJson.contains("\"FeatureCollection\""))
        XCTAssertGreaterThan(alpine.terraceBandCount, 0)

        // Sunlight HUD palette emits transparent no-op relief (0 terrace bands).
        let sunlight = try bridge.buildDemReliefV2(
            samples: samples,
            options: NativeDemReliefV2Options(
                minLat: 47.35,
                maxLat: 47.43,
                minLon: 8.50,
                maxLon: 8.58,
                maxDimensionPx: 64,
                palette: .sunlight
            )
        )
        XCTAssertEqual(sunlight.terraceBandCount, 0)
    }

    func testLiveAmphitheaterRingsCollarDisjointnessAndGeoJson() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native bridge tests.")
        }
        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        let session = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
        defer { session.close() }

        let origin = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10))
        let resolved = try bridge.batchResolveFogCells([origin])
        try session.setCells(resolved)

        // Invalid insets must fail closed before native invocation.
        XCTAssertThrowsError(
            try session.buildAmphitheater(
                query: NativeFogAmphitheaterQuery(
                    minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70,
                    zoom: 15.6, lodOverride: .res10, emitGeoJson: false,
                    insetMacroMeters: -1.0, insetUpperMeters: 96.0
                )
            )
        ) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .nativeStatus(1))
        }
        XCTAssertThrowsError(
            try session.buildAmphitheater(
                query: NativeFogAmphitheaterQuery(
                    minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70,
                    zoom: 15.6, lodOverride: .res10, emitGeoJson: false,
                    insetMacroMeters: 96.0, insetUpperMeters: 68.0
                )
            )
        ) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .nativeStatus(1))
        }

        // RES10 Moscow oasis: M_0 (1 ring), M_collar (2 rings: outer+hole), M_1 (1 ring), M_2 (1 ring) + GeoJSON.
        let res10 = try session.buildAmphitheater(
            query: NativeFogAmphitheaterQuery(
                minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70,
                zoom: 15.6, lodOverride: .res10, emitGeoJson: true,
                insetMacroMeters: 68.0, insetUpperMeters: 96.0
            )
        )
        XCTAssertEqual(res10.resolvedLod, .res10)
        XCTAssertEqual(res10.baseMask.rings.count, 1)
        XCTAssertEqual(res10.collarMask.rings.count, 2)
        XCTAssertEqual(res10.macroMask.rings.count, 1)
        XCTAssertEqual(res10.upperMask.rings.count, 1)
        XCTAssertGreaterThan(res10.macroMask.rings[0].count, res10.baseMask.rings[0].count)
        XCTAssertGreaterThan(res10.upperMask.rings[0].count, res10.macroMask.rings[0].count)
        XCTAssertGreaterThan(res10.interiorFacets.count, 0)
        XCTAssertTrue(res10.maskGeoJson?.contains("\"Polygon\"") == true)
        XCTAssertTrue(res10.frontierGeoJson?.contains("\"LineString\"") == true)
        XCTAssertTrue(res10.collarGeoJson?.contains("\"Polygon\"") == true)
        XCTAssertTrue(res10.macroGeoJson?.contains("\"Polygon\"") == true)
        XCTAssertTrue(res10.upperGeoJson?.contains("\"Polygon\"") == true)
        XCTAssertTrue(res10.facetsGeoJson?.contains("\"LineString\"") == true)

        // RES7 disables dilation cleanly -> 0 collar rings, nil GeoJSON when emitGeoJson == false.
        let res7 = try session.buildAmphitheater(
            query: NativeFogAmphitheaterQuery(
                minLat: 55.0, maxLat: 56.5, minLon: 36.5, maxLon: 38.5,
                zoom: 7.0, lodOverride: .res7, emitGeoJson: false,
                insetMacroMeters: 68.0, insetUpperMeters: 96.0
            )
        )
        XCTAssertEqual(res7.resolvedLod, .res7)
        XCTAssertEqual(res7.collarMask.rings.count, 0)
        XCTAssertNil(res7.collarGeoJson)

        // Privacy circle masks all 4 amphitheater layers cleanly.
        try session.setPrivacyCircles([
            NativeFogPrivacyCircle(
                effectiveLatDeg: resolved[0].centerLat,
                effectiveLonDeg: resolved[0].centerLon,
                effectiveRadiusMeters: 600.0
            ),
        ])
        let masked = try session.buildAmphitheater(
            query: NativeFogAmphitheaterQuery(
                minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70,
                zoom: 15.6, lodOverride: .res10, emitGeoJson: false
            )
        )
        XCTAssertEqual(masked.baseMask.rings.count, 0)
        XCTAssertEqual(masked.collarMask.rings.count, 0)
        XCTAssertEqual(masked.macroMask.rings.count, 0)
        XCTAssertEqual(masked.upperMask.rings.count, 0)

        // Post-close fail-closed guard.
        session.close()
        XCTAssertThrowsError(
            try session.buildAmphitheater(
                query: NativeFogAmphitheaterQuery(
                    minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.70, zoom: 15.6
                )
            )
        ) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .bridgeClosed)
        }
    }
}
