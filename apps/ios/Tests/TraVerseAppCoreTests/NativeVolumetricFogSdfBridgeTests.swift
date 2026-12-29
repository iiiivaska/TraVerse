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
        let build = try sdfSession.buildViewportR16f(
            unionSession: unionSession,
            viewport: NativeFogSdfViewportParams(
                centerLatDeg: 52.515,
                centerLonDeg: 13.362,
                zoom: 15.6,
                pitchRad: 55.0 * .pi / 180.0,
                bearingRad: 0.0,
                viewportWidthPt: 390.0,
                viewportHeightPt: 844.0,
                gridSizePx: 256
            )
        )
        XCTAssertEqual(build.r16fData.count, 256 * 256 * 2)
        XCTAssertGreaterThan(build.meta.anchorLatDeg, 52.516)
        let cur = try sdfSession.currentView()
        XCTAssertEqual(cur.meta.generationId, build.meta.generationId)

        // [P0-7] Privacy Zone patch MUST return .noOp with 0 dirty texels
        let privPatch = try sdfSession.patchUnlockedHexR16f(
            unionSession: unionSession,
            centerLatDeg: 52.5192,
            centerLonDeg: 13.3722
        )
        XCTAssertEqual(privPatch.status, .noOp)
        XCTAssertEqual(privPatch.dirtyRect.width, 0)

        // Valid 1-hex unlock outside Privacy Zone with exact H3 boundary vertices
        let newCell = try bridge.latLngToCell(lat: 52.512, lon: 13.368, resolution: 10)
        let boundary = try XCTUnwrap(H3CellGeometry.cellToBoundary(newCell))
        let okPatch = try sdfSession.patchUnlockedHexR16f(
            unionSession: unionSession,
            centerLatDeg: 52.512,
            centerLonDeg: 13.368,
            vertexPoints: boundary
        )
        XCTAssertEqual(okPatch.status, .ok)
        XCTAssertGreaterThan(okPatch.dirtyRect.width, 0)
        XCTAssertLessThanOrEqual(okPatch.dirtyRect.width, 192)
        XCTAssertEqual(okPatch.dirtySubRectR16fData.count, Int(okPatch.dirtyRect.width * okPatch.dirtyRect.height) * 2)

        // [P0-8] High-zoom z19.5 patch on 512x512 -> .needsFullRebuild
        _ = try sdfSession.buildViewportR16f(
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
        let hiPatch = try sdfSession.patchUnlockedHexR16f(
            unionSession: unionSession,
            centerLatDeg: 52.515,
            centerLonDeg: 13.362
        )
        XCTAssertEqual(hiPatch.status, .needsFullRebuild)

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
}
