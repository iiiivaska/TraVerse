import Foundation
import os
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

    // Regression test for DEF-04: sub-epsilon return to exact 0.0 (3D -> 2D) MUST always update buildings-3d.
    func testElevationSyncCacheAlwaysUpdatesBuildingsAcrossZeroBoundary() {
        var cache = ElevationSyncCache()
        let styleA: UInt = 0x3003

        // Enter shallow 3D just above zero (0.001 < 0.002 epsilon).
        let nearZeroSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 15.0,
            pitch: 4.04,
            maxSlope: 0.45,
            heightFactor: 0.001,
            usesGpuMacroDeck: true,
            macroLayerActive: true
        )
        XCTAssertTrue(cache.evaluate(signature: nearZeroSig, rawHeightFactor: 0.001, allowBuildingsUpdate: true).shouldUpdateBuildings)

        // Final step back to exact 2D (0.001 -> 0.0): delta is 0.001 < 0.002, MUST still trigger building zeroing.
        let flatSig = ElevationSyncSignature(
            styleToken: styleA,
            themeKey: "alabaster",
            zoom: 15.0,
            pitch: 0.0,
            maxSlope: 0.42,
            heightFactor: 0.0,
            usesGpuMacroDeck: true,
            macroLayerActive: true
        )
        XCTAssertTrue(
            cache.evaluate(signature: flatSig, rawHeightFactor: 0.0, allowBuildingsUpdate: true).shouldUpdateBuildings,
            "Returning from 0.001 -> 0.0 must never leave non-zero residual buildings-3d height"
        )

        // Staying at 0.0 -> 0.0 must NOT trigger updates.
        XCTAssertFalse(cache.evaluate(signature: flatSig, rawHeightFactor: 0.0, allowBuildingsUpdate: true).shouldUpdateBuildings)

        // Leaving 0.0 -> 0.001 (entering 3D) MUST update buildings-3d immediately.
        XCTAssertTrue(
            cache.evaluate(signature: nearZeroSig, rawHeightFactor: 0.001, allowBuildingsUpdate: true).shouldUpdateBuildings,
            "Transitioning 0.0 -> 0.001 must immediately update buildings-3d"
        )
    }

    // Regression test for DEF-06: NaN, ±infinity, and extreme finite Doubles must never SIGTRAP in ElevationSyncSignature.
    func testElevationSyncSignatureClampsNonFiniteAndExtremeValuesWithoutTrap() {
        let nonFiniteCases: [(Double, Double, Double, Double)] = [
            (.nan, .nan, .nan, .nan),
            (.infinity, .infinity, .infinity, .infinity),
            (-.infinity, -.infinity, -.infinity, -.infinity),
            (1e300, 1e300, 1e300, 1e300),
            (-1e300, -1e300, -1e300, -1e300),
        ]
        for (z, p, s, h) in nonFiniteCases {
            let sig = ElevationSyncSignature(
                styleToken: 0x4004,
                themeKey: "obsidian",
                zoom: z,
                pitch: p,
                maxSlope: s,
                heightFactor: h,
                usesGpuMacroDeck: false,
                macroLayerActive: false
            )
            XCTAssertEqual(sig, sig)
        }
        let nanSig = ElevationSyncSignature(
            styleToken: 0x4004,
            themeKey: "obsidian",
            zoom: .nan,
            pitch: .nan,
            maxSlope: .nan,
            heightFactor: .nan,
            usesGpuMacroDeck: false,
            macroLayerActive: false
        )
        XCTAssertEqual(nanSig.zoomBucket, Int.min)
        XCTAssertEqual(nanSig.pitchBucket, Int.min)
        XCTAssertEqual(nanSig.maxSlopeBucket, Int.max)
        XCTAssertEqual(nanSig.heightFactorBucket, Int.min)
    }

    // MARK: - 2. CloudBandsRevisionGate: revision fencing & DEF-01 state machine transitions

    func testCloudBandsRevisionFencingDiscardsStaleResultsAndStyleChanges() async throws {
        var gate = CloudBandsRevisionGate()
        let style1: UInt = 0xAA01
        let style2: UInt = 0xBB02
        let samplePoly = Self.makeWorldBandSample()

        let gen1 = gate.beginAsyncBuild()
        let gen2 = gate.beginAsyncBuild()
        XCTAssertNotEqual(gen1, gen2)

        // Stale gen1 result MUST be rejected when gen2 is active.
        XCTAssertFalse(
            gate.commitAsyncResult(
                generation: gen1,
                digest: 111,
                styleToken: style1,
                currentStyleToken: style1,
                bands: samplePoly
            ),
            "Stale CloudBands generation must never overwrite newer request"
        )
        XCTAssertNil(gate.lastAppliedDigest)

        // Result for wrong style MUST be rejected even with matching generation.
        XCTAssertFalse(
            gate.commitAsyncResult(
                generation: gen2,
                digest: 222,
                styleToken: style1,
                currentStyleToken: style2,
                bands: samplePoly
            ),
            "CloudBands result for stale MLNStyle must be rejected"
        )

        // Matching generation + current style commits cleanly and populates digest cache.
        XCTAssertTrue(
            gate.commitAsyncResult(
                generation: gen2,
                digest: 222,
                styleToken: style1,
                currentStyleToken: style1,
                bands: samplePoly
            )
        )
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

    // Regression tests for DEF-01: G1 -> empty -> G1, A -> B (in-flight) -> A, and live -> non-live -> live.
    func testCloudBandsRevisionGateProtectsM0AcrossEmptyInFlightAndLiveTransitions() {
        let style1: UInt = 0xCC01
        let bandsA = Self.makeWorldBandSample(label: "A")
        let bandsB = Self.makeWorldBandSample(label: "B")

        // Scenario 1: G1 -> empty -> G1 on same styleToken
        do {
            var gate = CloudBandsRevisionGate()
            let gen1 = gate.beginAsyncBuild()
            XCTAssertTrue(gate.commitAsyncResult(generation: gen1, digest: 1001, styleToken: style1, currentStyleToken: style1, bands: bandsA))
            XCTAssertTrue(gate.isAlreadyApplied(digest: 1001, styleToken: style1))

            // Pan to unexplored fog (empty M0 overwrites deckSource with "world").
            gate.markNonBandedFallbackApplied()
            XCTAssertFalse(
                gate.isAlreadyApplied(digest: 1001, styleToken: style1),
                "G1 -> empty -> G1 MUST NOT falsely report G1 as already applied over 'world'"
            )
            // Cache still enables instant recovery when panning back to G1.
            XCTAssertEqual(gate.cachedBands(forDigest: 1001), bandsA)
            gate.markApplied(digest: 1001, styleToken: style1, bands: bandsA)
            XCTAssertTrue(gate.isAlreadyApplied(digest: 1001, styleToken: style1))
        }

        // Scenario 2: A -> B (in-flight) -> A on same styleToken
        do {
            var gate = CloudBandsRevisionGate()
            let genA = gate.beginAsyncBuild()
            XCTAssertTrue(gate.commitAsyncResult(generation: genA, digest: 2001, styleToken: style1, currentStyleToken: style1, bands: bandsA))

            // Pan to B: temporary fogFillShape(B) replaces A on deckSource while B computes in background.
            let genB = gate.beginAsyncBuild()
            XCTAssertFalse(
                gate.isAlreadyApplied(digest: 2001, styleToken: style1),
                "beginAsyncBuild(B) must clear lastAppliedDigest(A) because deckSource now holds fogFillShape(B)"
            )

            // Pan back to A while B is still in-flight -> restore A from cache (or start fresh A build), fencing B!
            XCTAssertEqual(gate.cachedBands(forDigest: 2001), bandsA)
            gate.markApplied(digest: 2001, styleToken: style1, bands: bandsA)
            XCTAssertTrue(gate.isAlreadyApplied(digest: 2001, styleToken: style1))

            // Late completion of B MUST be rejected and MUST NOT overwrite A!
            XCTAssertFalse(
                gate.commitAsyncResult(generation: genB, digest: 2002, styleToken: style1, currentStyleToken: style1, bands: bandsB),
                "In-flight B must be fenced out after returning to A"
            )
            XCTAssertTrue(gate.isAlreadyApplied(digest: 2001, styleToken: style1))
        }

        // Scenario 3: live -> non-live (preview/sunlight/postcard) -> live on same styleToken
        do {
            var gate = CloudBandsRevisionGate()
            let gen1 = gate.beginAsyncBuild()
            XCTAssertTrue(gate.commitAsyncResult(generation: gen1, digest: 3001, styleToken: style1, currentStyleToken: style1, bands: bandsA))
            XCTAssertTrue(gate.isAlreadyApplied(digest: 3001, styleToken: style1))

            // Entering !live / sunlight overwrites deckSource with flat fogFillShape.
            gate.markNonBandedFallbackApplied()
            XCTAssertFalse(
                gate.isAlreadyApplied(digest: 3001, styleToken: style1),
                "live -> non-live -> live must clear lastAppliedDigest so bands are reapplied on return"
            )
            XCTAssertEqual(gate.cachedBands(forDigest: 3001), bandsA)
        }
    }

    // Regression test for DEF-02: cancelling parent Task via withTaskCancellationHandler immediately aborts CloudBands.buildBands.
    func testCloudBandsCancellationInterruptsBuildAndReturnsNil() async {
        let geom = Self.makeHexagonClusterGeometry()

        // 1. Pre-cancelled token immediately returns nil on entry.
        let immediateNil = CloudBands.buildBands(geom, isCancelled: { true })
        XCTAssertNil(immediateNil, "Pre-cancelled buildBands must return nil immediately")

        // 2. Cooperative cancellation mid-loop (after 2 band checks) aborts early and returns nil.
        let counter = OSAllocatedUnfairLock<Int>(initialState: 0)
        let abortedNil = CloudBands.buildBands(geom, isCancelled: {
            counter.withLock { count in
                count += 1
                return count >= 3
            }
        })
        XCTAssertNil(abortedNil, "Mid-loop cancellation must abort buildBands and return nil")
        let checksPerformed = counter.withLock { $0 }
        XCTAssertEqual(checksPerformed, 3, "buildBands should stop as soon as cancellation triggers")

        // 3. Parent Task.cancel() propagated via withTaskCancellationHandler cancels detached worker cleanly.
        let cancelFlag = OSAllocatedUnfairLock<Bool>(initialState: false)
        let worker = Task.detached(priority: .userInitiated) { () -> [CloudBands.BandPolygon]? in
            // Spin-wait briefly for cancellation signal before starting heavy CGPath work
            while !Task.isCancelled && !cancelFlag.withLock({ $0 }) {
                try? await Task.sleep(nanoseconds: 1_000_000)
            }
            return CloudBands.buildBands(geom, isCancelled: {
                Task.isCancelled || cancelFlag.withLock { $0 }
            })
        }
        let parent = Task { () -> [CloudBands.BandPolygon]? in
            await withTaskCancellationHandler {
                await worker.value
            } onCancel: {
                cancelFlag.withLock { $0 = true }
                worker.cancel()
            }
        }
        parent.cancel()
        let result = await parent.value
        XCTAssertNil(result, "Cancelling parent task must propagate to detached CloudBands worker and return nil")
        XCTAssertTrue(cancelFlag.withLock { $0 })
    }

    // MARK: - 3. CloudBands geometry: all 14 bands, M0 == 0, concave + enclosedFogIslands & NaN rejection

    func testCloudBandsGeometryPreservesAllBandsAndZeroM0Intersection() throws {
        let emptyBands = try XCTUnwrap(CloudBands.buildBands(.empty))
        XCTAssertEqual(emptyBands.count, 1)
        XCTAssertEqual(emptyBands[0].band, "world")

        // Reject NaN/Inf geometry cleanly (DEF-06).
        let nanRing = [
            RedactedGeoPoint(latDeg: .nan, lonDeg: 37.61),
            RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62),
            RedactedGeoPoint(latDeg: 55.76, lonDeg: 37.62),
            RedactedGeoPoint(latDeg: .nan, lonDeg: 37.61),
        ]
        XCTAssertNil(CloudBands.buildBands(FogUnionGeometry(revealedHoles: [nanRing], enclosedFogIslands: [], frontierRings: [], internalFacetSegments: [])))

        let geometry = Self.makeHexagonClusterGeometry()
        let digest1 = CloudBands.digest(of: geometry)
        let digest2 = CloudBands.digest(of: geometry)
        XCTAssertEqual(digest1, digest2)

        let bands = try XCTUnwrap(CloudBands.buildBands(geometry))
        let labels = Set(bands.map(\.band))
        for idx in 0..<CloudBands.clearances.count {
            XCTAssertTrue(labels.contains(String(idx)), "Missing clearance band \(idx)")
        }

        // Validate closed rings & verify 0 band polygons cover open M0 holes (M0 == 0 invariant).
        for band in bands {
            XCTAssertGreaterThanOrEqual(band.exterior.count, 4)
            XCTAssertEqual(band.exterior.first, band.exterior.last, "Exterior ring for band \(band.band) must be closed")
            for hole in band.holes {
                XCTAssertGreaterThanOrEqual(hole.count, 4)
                XCTAssertEqual(hole.first, hole.last, "Interior hole for band \(band.band) must be closed")
            }
        }

        let openCenters = [
            RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423),
            RedactedGeoPoint(latDeg: 55.753500, lonDeg: 37.622000),
        ]
        for center in openCenters {
            XCTAssertTrue(FogUnionContourBuilder.contains(center, in: geometry), "Fixture center must be inside M0")
            for band in bands {
                XCTAssertFalse(
                    Self.pointInPolygonWithHoles(center, exterior: band.exterior, holes: band.holes),
                    "Band \(band.band) illegally covers open M0 center \(center)"
                )
            }
        }
    }

    // Regression test for DEF-03: concave ring + enclosedFogIslands courtyard with fail-closed nesting and M0 == 0.
    func testCloudBandsGeometryWithConcaveRingAndEnclosedFogIslandPreservesM0Zero() throws {
        // Large explored donut (outer square ~1.2 km × 1.2 km) with a concave notch AND an unexplored inner fog island (~350 m × 350 m).
        let outerRevealed: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7460, lonDeg: 37.6100),
            RedactedGeoPoint(latDeg: 55.7460, lonDeg: 37.6280),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6280),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6240), // concave inward notch
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6240),
            RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6280),
            RedactedGeoPoint(latDeg: 55.7580, lonDeg: 37.6280),
            RedactedGeoPoint(latDeg: 55.7580, lonDeg: 37.6100),
            RedactedGeoPoint(latDeg: 55.7460, lonDeg: 37.6100),
        ]
        let innerFogIsland: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.6165),
            RedactedGeoPoint(latDeg: 55.7535, lonDeg: 37.6165),
            RedactedGeoPoint(latDeg: 55.7535, lonDeg: 37.6215),
            RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.6215),
            RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.6165),
        ]
        let geometry = FogUnionGeometry(
            revealedHoles: [outerRevealed],
            enclosedFogIslands: [innerFogIsland],
            frontierRings: [outerRevealed, innerFogIsland],
            internalFacetSegments: []
        )

        let bands = try XCTUnwrap(CloudBands.buildBands(geometry), "Concave ring + enclosedFogIsland must build cleanly with fail-closed check")
        let labels = Set(bands.map(\.band))
        for idx in 0..<CloudBands.clearances.count {
            XCTAssertTrue(labels.contains(String(idx)), "Missing clearance band \(idx) for concave + island geometry")
        }

        // Open revealed corridor points (between outerRevealed and innerFogIsland) MUST NEVER be covered by any band (M0 == 0).
        let openCorridorPoints = [
            RedactedGeoPoint(latDeg: 55.7480, lonDeg: 37.6190), // south open corridor
            RedactedGeoPoint(latDeg: 55.7560, lonDeg: 37.6190), // north open corridor
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6130), // west open corridor
        ]
        for pt in openCorridorPoints {
            XCTAssertTrue(FogUnionContourBuilder.contains(pt, in: geometry), "Test point \(pt) must be inside open M0")
            for band in bands {
                XCTAssertFalse(
                    Self.pointInPolygonWithHoles(pt, exterior: band.exterior, holes: band.holes),
                    "Band \(band.band) illegally covers open concave M0 corridor point \(pt)"
                )
            }
        }

        // Enclosed fog island center is unexplored fog (not M0), so it MUST be covered by a cloud band.
        let islandCenter = RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6190)
        XCTAssertFalse(FogUnionContourBuilder.contains(islandCenter, in: geometry), "Island center must NOT be in open M0")
        let coveredByBand = bands.contains { Self.pointInPolygonWithHoles(islandCenter, exterior: $0.exterior, holes: $0.holes) }
        XCTAssertTrue(coveredByBand, "Unexplored enclosedFogIsland center must remain covered by fog bands")
    }

    // MARK: - Helpers

    private static func makeWorldBandSample(label: String = "world") -> [CloudBands.BandPolygon] {
        [CloudBands.BandPolygon(
            band: label,
            exterior: [
                RedactedGeoPoint(latDeg: -85, lonDeg: -180),
                RedactedGeoPoint(latDeg: -85, lonDeg: 180),
                RedactedGeoPoint(latDeg: 85, lonDeg: 180),
                RedactedGeoPoint(latDeg: 85, lonDeg: -180),
                RedactedGeoPoint(latDeg: -85, lonDeg: -180),
            ],
            holes: []
        )]
    }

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
