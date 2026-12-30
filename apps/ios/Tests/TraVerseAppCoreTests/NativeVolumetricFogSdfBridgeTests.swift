import Foundation
import XCTest
@testable import TraVerseAppCore

final class NativeVolumetricFogSdfBridgeTests: XCTestCase {
    private static func resolveUnifiedDylibPath() -> String? {
        if let envPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
           !envPath.isEmpty,
           FileManager.default.fileExists(atPath: envPath) {
            return envPath
        }
        return nil
    }

    func testModelsEnforceAdr006RedactionAndUnavailableFallbacks() {
        let vp = NativeFogSdfViewportParams(
            centerLatDeg: 55.7558,
            centerLonDeg: 37.6173,
            zoom: 15.6,
            pitchRad: 52.0 * .pi / 180.0,
            viewportWidthPt: 390.0,
            viewportHeightPt: 844.0
        )
        XCTAssertFalse("\(vp)".contains("55.7558"))
        XCTAssertFalse(String(reflecting: vp).contains("37.6173"))

        let anim = NativeFogUnlockAnimInput(latDeg: 55.7558, lonDeg: 37.6173, elapsedMs: 120.0)
        XCTAssertFalse("\(anim)".contains("55.7558"))

        let cam = NativeFogCameraFrame(
            centerLatDeg: 55.7558,
            centerLonDeg: 37.6173,
            zoom: 15.6,
            pitchRad: 0.9,
            viewportWidthPt: 390.0,
            viewportHeightPt: 844.0,
            unlockAnims: [anim]
        )
        XCTAssertFalse("\(cam)".contains("55.7558"))

        let fake = FakeNativeCoreBridge()
        XCTAssertThrowsError(try fake.volumetricFogSdfAbiVersion()) { err in
            XCTAssertEqual(err as? NativeCoreBridgeError, .unavailable)
        }
        XCTAssertThrowsError(try fake.buildVolumetricNoise3dRgba8()) { err in
            XCTAssertEqual(err as? NativeCoreBridgeError, .unavailable)
        }
        XCTAssertThrowsError(try fake.makeFogSdfSession()) { err in
            XCTAssertEqual(err as? NativeCoreBridgeError, .unavailable)
        }
    }

    func testLiveVolumetricNoiseLutSdfGuardsAndMurmanskFrameUniforms() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native bridge tests.")
        }
        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        XCTAssertEqual(try bridge.volumetricFogSdfAbiVersion(), 1)
        let w156 = try bridge.volumetricFogDissolveWidthMeters(zoom: 15.6)
        XCTAssertGreaterThanOrEqual(w156, 95.0)
        XCTAssertLessThanOrEqual(w156, 115.0)

        let lut = try bridge.buildVolumetricNoise3dRgba8(sizePx: 64, seed: 0x54564647)
        XCTAssertEqual(lut.count, 64 * 64 * 64 * 4)
        XCTAssertThrowsError(try bridge.buildVolumetricNoise3dRgba8(sizePx: 48, seed: 1))

        let origin = try bridge.latLngToCell(lat: 52.515, lon: 13.362, resolution: 10)
        let disk = try bridge.gridDiskK1(origin)
        let resolved = try bridge.batchResolveFogCells(disk)

        let unionSession = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
        try unionSession.setCells(resolved)
        try unionSession.setPrivacyCircles([
            NativeFogPrivacyCircle(effectiveLatDeg: 52.519, effectiveLonDeg: 13.372, effectiveRadiusMeters: 420.0),
        ])

        let sdfSession = try bridge.makeFogSdfSession()
        let vp = NativeFogSdfViewportParams(centerLatDeg: 52.515, centerLonDeg: 13.362, zoom: 15.6,
            pitchRad: 55.0 * .pi / 180, viewportWidthPt: 390, viewportHeightPt: 844, gridSizePx: 256)
        XCTAssertThrowsError(try sdfSession.buildViewportR16f(unionSession: unionSession, viewport: vp)) { error in
            XCTAssertEqual(error as? NativeCoreBridgeError, .nativeStatus(NativeFogSdfStatus.needsExactM0.rawValue))
        }
        let denied = try sdfSession.buildPairedViewportR16f(unionSession: unionSession, viewport: vp)
        XCTAssertEqual(denied.status, .needsExactM0)
        XCTAssertTrue(denied.r16fData.isEmpty && denied.exactM0 == nil && denied.meta == nil)
        try unionSession.setExactH3Cells(disk)
        let build = try sdfSession.buildPairedViewportR16f(unionSession: unionSession, viewport: vp)
        XCTAssertEqual(build.status, .ok)
        XCTAssertEqual(build.r16fData.count, 256 * 256 * 2)
        XCTAssertGreaterThan(try XCTUnwrap(build.meta).anchorLatDeg, 52.516)
        XCTAssertEqual(build.exactM0?.rings.count, 1)
        let frozen = Array(build.r16fData)
        let cur = try sdfSession.currentPairedView()
        XCTAssertEqual(cur.generationId, build.generationId)
        XCTAssertThrowsError(try sdfSession.currentView())
        let privId = try bridge.latLngToCell(lat: 52.5192, lon: 13.3722, resolution: 10)
        let privPatch = try sdfSession.patchPairedHexR16f(unionSession: unionSession, cellId: privId)
        XCTAssertEqual(privPatch.status, .noOp)
        XCTAssertEqual(privPatch.dirtyRect, NativeFogSdfDirtyRect())
        XCTAssertTrue(privPatch.r16fData.isEmpty && privPatch.exactM0 == nil && privPatch.meta == nil)
        XCTAssertEqual(try sdfSession.currentPairedView().generationId, build.generationId)
        XCTAssertEqual(try sdfSession.currentPairedView().r16fData, build.r16fData)
        let newCell = try bridge.latLngToCell(lat: 52.512, lon: 13.368, resolution: 10)
        let okPatch = try sdfSession.patchPairedHexR16f(unionSession: unionSession, cellId: newCell)
        XCTAssertEqual(okPatch.status, .ok)
        XCTAssertGreaterThan(okPatch.dirtyRect.width, 0)
        XCTAssertLessThanOrEqual(okPatch.dirtyRect.width, 192)
        XCTAssertEqual(okPatch.r16fData.count, Int(okPatch.dirtyRect.width * okPatch.dirtyRect.height) * 2)
        XCTAssertEqual(okPatch.generationId, build.generationId + 1)
        XCTAssertEqual(okPatch.exactM0?.rings.count, 2)
        XCTAssertEqual(try sdfSession.currentPairedView().generationId, okPatch.generationId)
        XCTAssertTrue(build.r16fData.elementsEqual(frozen))
        let other = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
        defer { other.close() }
        try other.setExactH3Cells(disk)
        XCTAssertThrowsError(try sdfSession.buildPairedViewportR16f(unionSession: other, viewport: vp))
        XCTAssertThrowsError(try sdfSession.currentPairedView())
        try other.setPrivacyCircles([.init(effectiveLatDeg: 52.515, effectiveLonDeg: 13.362, effectiveRadiusMeters: 500)])
        XCTAssertEqual(try sdfSession.buildPairedViewportR16f(unionSession: unionSession, viewport: vp).status, .ok)
        let stale = try sdfSession.patchPairedHexR16f(unionSession: other, cellId: origin)
        XCTAssertEqual(stale.status, .needsFullRebuild)
        XCTAssertTrue(stale.r16fData.isEmpty && stale.exactM0 == nil && stale.meta == nil)
        XCTAssertThrowsError(try sdfSession.currentPairedView())
        XCTAssertEqual(try sdfSession.patchPairedHexR16f(unionSession: unionSession, cellId: origin).status, .needsFullRebuild)
        let masked = try sdfSession.buildPairedViewportR16f(unionSession: other, viewport: vp)
        XCTAssertEqual(masked.exactM0?.rings.count, 0)
        XCTAssertEqual(try sdfSession.buildPairedViewportR16f(unionSession: unionSession, viewport: vp).r16fData, build.r16fData)
        XCTAssertThrowsError(try unionSession.setExactH3Cells([0]))
        XCTAssertThrowsError(try sdfSession.currentPairedView())
        try unionSession.setExactH3Cells(disk)

        // [P0-8] High-zoom z19.5 patch on 512x512 -> .needsFullRebuild
        let hi = try sdfSession.buildPairedViewportR16f(
            unionSession: unionSession,
            viewport: NativeFogSdfViewportParams(
                centerLatDeg: 52.515,
                centerLonDeg: 13.362,
                zoom: 19.5,
                pitchRad: 55.0 * .pi / 180.0,
                viewportWidthPt: 390.0,
                viewportHeightPt: 844.0,
                gridSizePx: 512
            )
        )
        XCTAssertEqual(hi.status, .ok)
        let hiPatch = try sdfSession.patchPairedHexR16f(unionSession: unionSession, cellId: origin)
        XCTAssertThrowsError(try sdfSession.currentPairedView())
        XCTAssertEqual(hiPatch.status, .needsFullRebuild)
        XCTAssertNil(hiPatch.meta)
        XCTAssertEqual(hiPatch.dirtyRect, NativeFogSdfDirtyRect())
        XCTAssertThrowsError(try sdfSession.currentView())
        XCTAssertEqual(try sdfSession.patchUnlockedHexR16f(unionSession: unionSession,
            centerLatDeg: 52.519, centerLonDeg: 13.372).status, .needsFullRebuild)

        // [P0-9] Murmansk 69N z20 landscape safe altitude scaling + Stage 2 Obsidian caps + [P1-10b] 650 ms slots
        var obsTheme = try bridge.defaultVolumetricFogTheme(.obsidian)
        obsTheme.lightEnergyFloor = 0.12
        obsTheme.maxCloudAlpha = 0.96
        obsTheme.reliefPeekThrough = 0.60
        let murmanskCam = NativeFogCameraFrame(
            centerLatDeg: 68.97,
            centerLonDeg: 33.08,
            zoom: 20.0,
            pitchRad: 55.0 * .pi / 180.0,
            bearingRad: 0.3,
            viewportWidthPt: 844.0,
            viewportHeightPt: 390.0,
            windTimeSeconds: 10.0,
            unlockAnims: [
                NativeFogUnlockAnimInput(latDeg: 68.97, lonDeg: 33.08, radiusMeters: 140.0, elapsedMs: 325.0),
                NativeFogUnlockAnimInput(latDeg: 68.971, lonDeg: 33.081, radiusMeters: 140.0, elapsedMs: 700.0),
            ]
        )
        let ubo = try bridge.computeVolumetricFrameUniforms(sdfMeta: nil, camera: murmanskCam, theme: obsTheme)
        XCTAssertEqual(ubo.rawBytes.count, 288)
        XCTAssertLessThan(ubo.scaledTopHeightMeters, ubo.cameraAltitudeMeters)
        XCTAssertGreaterThan(ubo.scaledBaseHeightMeters, 0)
        XCTAssertGreaterThanOrEqual(ubo.lightEnergyFloor, 0.38 - 1e-5)
        XCTAssertLessThanOrEqual(ubo.maxCloudAlpha, 0.72 + 1e-5)
        XCTAssertEqual(ubo.activeUnlockSlotCount, 1)
        XCTAssertEqual(ubo.floats[59], 0.875, accuracy: 1e-3)
        XCTAssertTrue(ubo.isEnabled)

        // Sunlight HUD disables GPU raymarch cleanly
        let sunUbo = try bridge.computeVolumetricFrameUniforms(
            sdfMeta: nil,
            camera: murmanskCam,
            theme: try bridge.defaultVolumetricFogTheme(.sunlight)
        )
        XCTAssertFalse(sunUbo.isEnabled)
        XCTAssertEqual(sunUbo.maxCloudAlpha, 0.0)

        // SDK Trap #3: degree pitch rejected
        let badDegCam = NativeFogCameraFrame(
            centerLatDeg: 68.97,
            centerLonDeg: 33.08,
            zoom: 20.0,
            pitchRad: 55.0,
            viewportWidthPt: 844.0,
            viewportHeightPt: 390.0
        )
        XCTAssertThrowsError(try bridge.computeVolumetricFrameUniforms(sdfMeta: nil, camera: badDegCam, theme: obsTheme))

        // Double-close + orphan SDF session close before dlclose()
        sdfSession.close()
        sdfSession.close()
        XCTAssertTrue(sdfSession.isClosed)
        XCTAssertThrowsError(try sdfSession.currentView()) { err in
            XCTAssertEqual(err as? NativeCoreBridgeError, .bridgeClosed)
        }
        unionSession.close()

        let orphanSdf = try bridge.makeFogSdfSession()
        bridge.close()
        XCTAssertTrue(orphanSdf.isClosed)
        orphanSdf.close()
    }

    func testLiveExactMaskAndSourceTransitions() throws {
        guard let path = Self.resolveUnifiedDylibPath() else { throw XCTSkip("Requires unified core") }
        let bridge = try DlopenNativeCoreBridge(libraryPath: path)
        defer { bridge.close() }
        let u = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
        let s = try bridge.makeFogSdfSession()
        let ids = try [13.36, 13.369].map { try bridge.latLngToCell(lat: 52.515, lon: $0, resolution: 10) }
        let cells = try bridge.batchResolveFogCells(ids)
        let boundaries = try ids.map { id in
            try XCTUnwrap(H3CellGeometry.cellToBoundary(id)).map { (lat: $0.latDeg, lon: $0.lonDeg) }
        }
        let a = cells[0], b = cells[1]
        let zones = cells.map {
            NativeFogPrivacyCircle(effectiveLatDeg: $0.centerLat, effectiveLonDeg: $0.centerLon, effectiveRadiusMeters: 500)
        }
        let vp = NativeFogSdfViewportParams(centerLatDeg: 52.515, centerLonDeg: 13.364, zoom: 16,
            pitchRad: 0, viewportWidthPt: 390, viewportHeightPt: 844, gridSizePx: 256)
        func build() throws -> NativeFogSdfBuildResult {
            try s.buildViewportR16f(unionSession: u, viewport: vp)
        }
        func compare(_ visible: [Int], mask: [NativeFogPrivacyCircle] = [], line: UInt = #line) throws {
            let ref = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
            let fresh = try bridge.makeFogSdfSession()
            defer { fresh.close(); ref.close() }
            try ref.setPrivacyCircles(mask)
            _ = try ref.buildExactSharpHexPolygons(cellBoundaries: visible.map { boundaries[$0] })
            let expected = try fresh.buildViewportR16f(unionSession: ref, viewport: vp)
            let actual = try build()
            XCTAssertTrue(actual.r16fData == expected.r16fData, line: line)
            XCTAssertEqual(actual.meta.sourceRingCount, UInt32(visible.count), line: line)
            XCTAssertEqual(try s.currentView(), actual, line: line)
        }
        func stale(line: UInt = #line) throws {
            XCTAssertThrowsError(try s.currentView(), line: line)
            let result = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: b.centerLat,
                centerLonDeg: b.centerLon, vertexCoordsDeg: boundaries[1])
            XCTAssertEqual(result.status, .needsFullRebuild, line: line)
            XCTAssertNil(result.meta, line: line)
            XCTAssertTrue(result.dirtySubRectR16fData.isEmpty, line: line)
        }

        _ = try u.buildExactSharpHexPolygons(cellBoundaries: [boundaries[0]])
        XCTAssertThrowsError(try build())
        try stale()
        try u.setCells([a])
        XCTAssertThrowsError(try build())
        try stale()
        try u.setPrivacyCircles([])
        func restoreExact() throws {
            XCTAssertThrowsError(try build()) { err in
                XCTAssertEqual(err as? NativeCoreBridgeError, .nativeStatus(NativeFogSdfStatus.needsExactM0.rawValue))
            }
            try u.setExactH3Cells([ids[0]])
        }
        try restoreExact()
        let legacy = try build()
        let touching = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: a.centerLat, centerLonDeg: a.centerLon, vertexCoordsDeg: boundaries[0])
        XCTAssertEqual(touching.status, .needsFullRebuild)
        XCTAssertNil(touching.meta)
        XCTAssertEqual(touching.dirtyRect, NativeFogSdfDirtyRect())
        try stale()
        let shift = 520.0 / (6378137.0 * cos(a.centerLat * .pi / 180)) * 180 / .pi
        try u.setPrivacyCircles([.init(effectiveLatDeg: a.centerLat, effectiveLonDeg: a.centerLon - shift,
                                      effectiveRadiusMeters: 500)])
        try compare([])
        let edge = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: a.centerLat, centerLonDeg: a.centerLon, vertexCoordsDeg: boundaries[0])
        XCTAssertEqual(edge.status, .noOp)
        XCTAssertEqual(try s.currentView().meta.sourceRingCount, 0)
        try u.setPrivacyCircles([])
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        let low = NativeFogSdfViewportParams(centerLatDeg: a.centerLat, centerLonDeg: a.centerLon, zoom: 11,
            pitchRad: .pi / 3, viewportWidthPt: 390, viewportHeightPt: 844)
        let auto = try s.buildPairedViewportR16f(unionSession: u, viewport: low)
        XCTAssertEqual(auto.meta?.resolvedLod, .res10)
        XCTAssertEqual(auto.exactM0?.rings.count, 1)
        XCTAssertEqual(auto.exactM0?.rings.first?.count, 7)
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: [boundaries[0]])
        for size: UInt32 in [0, 256, 512] {
            for lod: NativeFogUnionLod in [.auto, .res7, .res8, .res10] {
                let under = NativeFogSdfViewportParams(centerLatDeg: a.centerLat, centerLonDeg: a.centerLon, zoom: 11,
                    pitchRad: .pi / 3, viewportWidthPt: 390, viewportHeightPt: 844, gridSizePx: size, lodOverride: lod)
                XCTAssertThrowsError(try s.buildViewportR16f(unionSession: u, viewport: under)) { error in
                    XCTAssertEqual(error as? NativeCoreBridgeError, .nativeStatus(NativeFogSdfStatus.needsExactM0.rawValue))
                }
                try stale()
            }
        }
        try u.setCells([a])
        try restoreExact()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        let maskedSource = try bridge.makeFogUnionSession(defaultStyle: .sharpHex)
        defer { maskedSource.close() }
        try maskedSource.setCells([a])
        try maskedSource.setExactH3Cells([ids[0]])
        try maskedSource.setPrivacyCircles([zones[0]])
        let frozen = Array(legacy.r16fData)
        let mismatch = try s.patchUnlockedHexR16f(unionSession: maskedSource, centerLatDeg: a.centerLat,
            centerLonDeg: a.centerLon, vertexCoordsDeg: boundaries[0])
        XCTAssertEqual(mismatch.status, .needsFullRebuild)
        XCTAssertNil(mismatch.meta)
        XCTAssertEqual(mismatch.dirtyRect, NativeFogSdfDirtyRect())
        XCTAssertTrue(mismatch.dirtySubRectR16fData.isEmpty)
        try stale()
        XCTAssertTrue(legacy.r16fData.elementsEqual(frozen))
        let safe = try s.buildViewportR16f(unionSession: maskedSource, viewport: vp)
        XCTAssertEqual(safe.meta.sourceRingCount, 0)
        XCTAssertTrue(safe.r16fData != legacy.r16fData)
        XCTAssertGreaterThan(safe.meta.generationId, legacy.meta.generationId)
        let delayed = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: a.centerLat, centerLonDeg: a.centerLon)
        XCTAssertEqual(delayed.status, .needsFullRebuild)
        XCTAssertThrowsError(try s.currentView())
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        XCTAssertThrowsError(try s.patchUnlockedHexR16f(unionSession: maskedSource, centerLatDeg: a.centerLat,
            centerLonDeg: a.centerLon, vertexCoordsDeg: []))
        try stale()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        maskedSource.close()
        XCTAssertThrowsError(try s.patchUnlockedHexR16f(unionSession: maskedSource, centerLatDeg: a.centerLat,
            centerLonDeg: a.centerLon))
        try stale()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: [boundaries[1]])
        try stale()
        try compare([1])
        let q = NativeFogUnionQuery(minLat: 52.5, maxLat: 52.53, minLon: 13.34, maxLon: 13.39, zoom: 16)
        XCTAssertEqual(try u.build(query: q).rings.count, 1)
        XCTAssertEqual(try u.buildAmphitheater(query: .init(base: q)).baseMask.rings.count, 1)
        try compare([1])
        try u.setCells([a])
        try stale()
        try restoreExact()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: boundaries)
        try u.setPrivacyCircles([zones[0]])
        try stale()
        try compare([1], mask: [zones[0]])
        try u.setPrivacyCircles([zones[1]])
        try compare([0], mask: [zones[1]])
        try u.setPrivacyCircles([])
        try u.setPrivacyCircles([zones[1]])
        try stale()
        let masked = try u.buildExactSharpHexPolygons(cellBoundaries: boundaries)
        XCTAssertEqual(masked.rings.count, 1)
        try compare([0], mask: [zones[1]])
        let before = try s.currentView()
        let hidden = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: a.centerLat,
            centerLonDeg: a.centerLon, vertexCoordsDeg: boundaries[1])
        XCTAssertEqual(hidden.status, .noOp)
        XCTAssertTrue(hidden.dirtySubRectR16fData.isEmpty)
        XCTAssertEqual(try s.currentView(), before)
        try u.setPrivacyCircles([])
        try compare([0, 1])
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: [])
        try compare([])
        let empty = try s.currentView()
        let emptyBytes = Array(empty.r16fData)
        let patch = try s.patchUnlockedHexR16f(unionSession: u, centerLatDeg: a.centerLat,
            centerLonDeg: a.centerLon, vertexCoordsDeg: boundaries[0])
        XCTAssertEqual(patch.status, .ok)
        let patched = try s.currentView()
        XCTAssertTrue(empty.r16fData.elementsEqual(emptyBytes))
        XCTAssertEqual(patched.meta.generationId, empty.meta.generationId + 1)
        XCTAssertNotEqual(patched.r16fData, empty.r16fData)
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: [boundaries[0]])
        let full = try build()
        for i in stride(from: 1, to: full.r16fData.count, by: 2) {
            if (full.r16fData[i] ^ patched.r16fData[i]) & 0x80 != 0 { XCTFail("Patch sign mismatch"); break }
        }
        let away = NativeFogPrivacyCircle(effectiveLatDeg: 0, effectiveLonDeg: 0, effectiveRadiusMeters: 500)
        let limit = Array(repeating: away, count: 4095) + [zones[0]]
        try u.setPrivacyCircles(limit)
        try compare([])
        XCTAssertThrowsError(try u.setPrivacyCircles([away] + limit))
        try stale()
        XCTAssertThrowsError(try build())
        try u.setCells([a])
        XCTAssertThrowsError(try build())
        try u.setPrivacyCircles([])
        try restoreExact()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        let invalidViewport = NativeFogSdfViewportParams(centerLatDeg: 0, centerLonDeg: 0, zoom: 16,
            pitchRad: 0, viewportWidthPt: 390, viewportHeightPt: 844, nearClippedProjColMajor: [1])
        XCTAssertThrowsError(try s.buildViewportR16f(unionSession: u, viewport: invalidViewport))
        try stale()
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        XCTAssertThrowsError(try u.setPrivacyCircles([away, .init(effectiveLatDeg: 0, effectiveLonDeg: 0, effectiveRadiusMeters: .nan)]))
        try stale()
        XCTAssertThrowsError(try u.build(query: q))
        XCTAssertThrowsError(try u.buildAmphitheater(query: .init(base: q)))
        try u.setPrivacyCircles([])
        XCTAssertTrue(try build().r16fData == legacy.r16fData)
        XCTAssertThrowsError(try u.buildExactSharpHexPolygons(cellBoundaries: [[]]))
        try stale()
        try u.setCells([a])
        XCTAssertThrowsError(try build())
        XCTAssertEqual(try u.build(query: q).rings.count, 1)
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: boundaries)
        try compare([0, 1])
        XCTAssertThrowsError(try u.setCells([.init(cellId: 1, res7Parent: 0, res8Parent: 0, centerLat: .nan, centerLon: 0)]))
        _ = try u.buildExactSharpHexPolygons(cellBoundaries: boundaries)
        XCTAssertThrowsError(try build())
        try u.setCells([])
        try compare([])
        u.close()
        XCTAssertThrowsError(try s.currentView())
    }
}
