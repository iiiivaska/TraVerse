import Combine
import CoreGraphics
import Foundation
import os
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
#if canImport(UIKit)
import UIKit
#endif
@testable import TraVerseAppUI

final class GarageBike3DShowcaseTests: XCTestCase {
    private final class CountingFrameBox: @unchecked Sendable {
        let byteSize: Int
        init(byteSize: Int) { self.byteSize = byteSize }
    }

    private final class CountingFrameDecoder: StudioBikeFrameDecoding, @unchecked Sendable {
        private let lock = NSLock()
        private(set) var decodeCount: Int = 0

        func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> CountingFrameBox? {
            let data: Data?
            if let fileURL {
                data = try? Data(contentsOf: fileURL)
            } else {
                data = fallbackData()
            }
            guard let data, !data.isEmpty else { return nil }
            lock.lock()
            decodeCount += 1
            lock.unlock()
            return CountingFrameBox(byteSize: data.count)
        }

        func estimatedByteCost(for output: CountingFrameBox) -> Int {
            800 * 480 * 4
        }
    }

    private struct EmptyAssetSource: StudioBikeAssetSource {
        func assetFileURL(assetPath: String) -> URL? { nil }
        func readAssetData(assetPath: String) -> Data? { nil }
    }

    private struct CorruptManifestAssetSource: StudioBikeAssetSource {
        func assetFileURL(assetPath: String) -> URL? { nil }
        func readAssetData(assetPath: String) -> Data? {
            if assetPath == StudioBikeTurntableAssetLoader.manifestAssetPath {
                return Data("{broken json".utf8)
            }
            return nil
        }
    }

    private func resolveRepoGarageBikesRoot() throws -> URL {
        if let root = StudioBikeBundleAssetSource.resolveRepoAssetsInDebugWorkingTree() {
            return root
        }
        throw XCTSkip("Unable to resolve repo assets/garage-bikes from \(FileManager.default.currentDirectoryPath)")
    }

    func testAllFourProfilesAnd192WebPFramesLoadAndDecodeRGBAWithAlphaViaImageIO() async throws {
        let assetRoot = try resolveRepoGarageBikesRoot()
        let loader = StudioBikeTurntableAssetLoader(
            assetSource: StudioBikeDirectoryAssetSource(rootDirectoryURL: assetRoot),
            decoder: ImageIOStudioBikeFrameDecoder(),
            cacheCapacity: StudioBikeTurntableAssetLoader.defaultFrameCacheCapacity
        )

        let rawManifest = await loader.loadManifest()
        let manifest = try XCTUnwrap(rawManifest)
        XCTAssertEqual(manifest.version, GarageBikeManifest.supportedVersion)
        XCTAssertEqual(manifest.frameCount, 48)
        XCTAssertEqual(manifest.width, 800)
        XCTAssertEqual(manifest.height, 480)
        XCTAssertEqual(manifest.defaultHeroFrame, 44)
        XCTAssertEqual(loader.nsCacheCountLimit(), 12)

        let expectedMapping: [(BikeValhallaProfile, String)] = [
            (.lightGravel, "gravel"),
            (.road, "road"),
            (.city, "city"),
            (.mtb, "mtb"),
        ]

        var verifiedCount = 0
        var totalAssetBytes: Int64 = 0
        if let manifestAttrs = try? FileManager.default.attributesOfItem(
            atPath: assetRoot.appendingPathComponent("manifest.json").path
        ), let sz = manifestAttrs[.size] as? NSNumber {
            totalAssetBytes += sz.int64Value
        }

        for (profile, key) in expectedMapping {
            XCTAssertEqual(GarageBikeProfileKey.fromValhallaProfile(profile).manifestKey, key)
            let profileManifest = try XCTUnwrap(manifest.profile(profile))
            XCTAssertEqual(profileManifest.frames.count, 48)

            for frameIdx in 0..<manifest.frameCount {
                for anchorKey in GarageBikeAnchorKey.allCases {
                    let anchor = try XCTUnwrap(manifest.anchor(for: profile, frameIndex: frameIdx, anchorKey: anchorKey))
                    XCTAssertTrue((0.0...1.0).contains(anchor.u))
                    XCTAssertTrue((0.0...1.0).contains(anchor.v))
                    XCTAssertTrue((0.0...1.0).contains(anchor.radius))
                }

                let relPath = String(format: "garage-bikes/%@/frame_%02d.webp", key, frameIdx)
                XCTAssertEqual(StudioBikeTurntableAssetLoader.frameAssetPath(profile: profile, frameIndex: frameIdx, frameCount: 48), relPath)

                let fileURL = try XCTUnwrap(
                    StudioBikeDirectoryAssetSource(rootDirectoryURL: assetRoot).assetFileURL(assetPath: relPath)
                )
                let data = try Data(contentsOf: fileURL)
                XCTAssertGreaterThanOrEqual(data.count, 12)
                XCTAssertEqual(String(data: data.subdata(in: 0..<4), encoding: .ascii), "RIFF")
                XCTAssertEqual(String(data: data.subdata(in: 8..<12), encoding: .ascii), "WEBP")
                totalAssetBytes += Int64(data.count)
                verifiedCount += 1
            }

            for sampleFrame in [manifest.defaultHeroFrame, 20] {
                let rawDecoded = await loader.loadFrame(profile: profile, frameIndex: sampleFrame, frameCount: 48)
                let decoded = try XCTUnwrap(rawDecoded)
                XCTAssertEqual(decoded.width, 800)
                XCTAssertEqual(decoded.height, 480)
                let coverage = try XCTUnwrap(ImageIOStudioBikeFrameDecoder.inspectAlphaCoverage(decoded.cgImage))
                XCTAssertTrue(coverage.hasTransparentPixels, "\(key) frame_\(sampleFrame) must preserve transparent WebP studio background")
                XCTAssertTrue(coverage.hasOpaquePixels, "\(key) frame_\(sampleFrame) must decode opaque bike body pixels")
            }
        }

        XCTAssertEqual(verifiedCount, 192)
        // Gate 3 budget invariant: total garage-bikes pack <= 5.5 MiB (5_767_168 bytes).
        XCTAssertLessThanOrEqual(totalAssetBytes, Int64(5.5 * 1_048_576.0))
        XCTAssertLessThanOrEqual(loader.cachedFrameCount(), 12)
    }

    func testBoundedNSCache12EvictionWraparoundPrefetchProfileSwitchAndRefCountCleanup() async throws {
        let assetRoot = try resolveRepoGarageBikesRoot()
        let decoder = CountingFrameDecoder()
        let loader = StudioBikeTurntableFrameLoader(
            assetSource: StudioBikeDirectoryAssetSource(rootDirectoryURL: assetRoot),
            decoder: decoder,
            cacheCapacity: 12
        )

        XCTAssertEqual(loader.cacheCapacity, 12)
        XCTAssertEqual(loader.nsCacheCountLimit(), 12)
        XCTAssertEqual(StudioBikeTurntableAssetLoader.buildPrefetchIndices(centerFrameIndex: 0, frameCount: 48, radius: 2), [0, 1, 47, 2, 46])
        XCTAssertEqual(StudioBikeTurntableAssetLoader.buildPrefetchIndices(centerFrameIndex: 47, frameCount: 48, radius: 2), [47, 0, 46, 1, 45])
        XCTAssertEqual(StudioBikeTurntableAssetLoader.buildPrefetchIndices(centerFrameIndex: 44, frameCount: 48, radius: 2), [44, 45, 43, 46, 42])

        let genGravel = loader.switchActiveProfile(.lightGravel)
        await loader.prefetchWindow(profile: .lightGravel, centerFrameIndex: 44, frameCount: 48, radius: 2, expectedGeneration: genGravel)
        XCTAssertEqual(loader.cachedFrameCount(), 5)
        XCTAssertEqual(decoder.decodeCount, 5)

        for idx in [42, 43, 44, 45, 46] {
            XCTAssertNotNil(loader.getCachedFrame(profile: .lightGravel, frameIndex: idx, frameCount: 48))
            _ = await loader.loadFrame(profile: .lightGravel, frameIndex: idx, frameCount: 48, expectedGeneration: genGravel)
        }
        XCTAssertEqual(decoder.decodeCount, 5)

        let genRoad = loader.switchActiveProfile(.road)
        XCTAssertNotEqual(genGravel, genRoad)
        XCTAssertEqual(loader.cachedFrameCount(), 0, "Switching profiles must evict stale previous-profile frames")
        let staleLoad = await loader.loadFrame(profile: .lightGravel, frameIndex: 10, frameCount: 48, expectedGeneration: genGravel)
        XCTAssertNil(staleLoad, "Stale generation load must cancel cleanly without polluting NSCache")
        XCTAssertEqual(loader.cachedFrameCount(), 0)

        let preCoalesceDecodes = decoder.decodeCount
        await withTaskGroup(of: CountingFrameBox?.self) { group in
            for _ in 0..<8 {
                group.addTask {
                    await loader.loadFrame(profile: .road, frameIndex: 44, frameCount: 48, expectedGeneration: genRoad)
                }
            }
            for await item in group {
                XCTAssertNotNil(item)
            }
        }
        XCTAssertEqual(decoder.decodeCount, preCoalesceDecodes + 1, "Coalesced concurrent loadFrame must decode once")
        XCTAssertEqual(loader.cachedFrameCount(), 1, "Coalesced concurrent loadFrame must keep lruKeys synced with NSCache")

        for idx in -3...50 {
            let loaded = await loader.loadFrame(profile: .road, frameIndex: idx, frameCount: 48, expectedGeneration: genRoad)
            XCTAssertNotNil(loaded)
            XCTAssertLessThanOrEqual(loader.cachedFrameCount(), 12, "NSCache exceeded 12 frames at idx=\(idx)")
        }
        XCTAssertEqual(loader.cachedFrameCount(), 12)

        XCTAssertEqual(loader.retain(), 1)
        XCTAssertEqual(loader.retain(), 2)
        XCTAssertEqual(loader.release(), 1)
        XCTAssertEqual(loader.cachedFrameCount(), 12)
        XCTAssertEqual(loader.release(), 0)
        XCTAssertEqual(loader.cachedFrameCount(), 0)
        XCTAssertEqual(loader.release(), 0)
    }

    func testMissingOrCorruptManifestFailsGracefullyWithoutCrashing() async {
        let missingLoader = StudioBikeTurntableAssetLoader(
            assetSource: EmptyAssetSource(),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        let missingManifest = await missingLoader.loadManifest()
        XCTAssertNil(missingManifest)
        let missingFrame = await missingLoader.loadFrame(profile: .lightGravel, frameIndex: 44, frameCount: 48)
        XCTAssertNil(missingFrame)

        let corruptLoader = StudioBikeTurntableAssetLoader(
            assetSource: CorruptManifestAssetSource(),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        let corruptManifest = await corruptLoader.loadManifest()
        XCTAssertNil(corruptManifest)
    }

    func testUnified060And085WearPinPolicyZeroGreenPaintOnHealthyAndExactAspectFitProjection() async throws {
        let assetRoot = try resolveRepoGarageBikesRoot()
        let manifestData = try Data(contentsOf: assetRoot.appendingPathComponent("manifest.json"))
        let manifest = try XCTUnwrap(GarageBikeManifest.parseManifestData(manifestData))

        // 360x220 stage -> 800x480 (5:3) aspect-fits to 360x216 centered vertically with offsetY = 2.0 pt!
        let contentRect = StudioBikeTurntableProjection.computeContentRect(
            stageWidthPt: 360.0,
            stageHeightPt: 220.0,
            frameWidth: 800,
            frameHeight: 480
        )
        XCTAssertEqual(contentRect.width, 360.0, accuracy: 1e-6)
        XCTAssertEqual(contentRect.height, 216.0, accuracy: 1e-6)
        XCTAssertEqual(contentRect.offsetX, 0.0, accuracy: 1e-6)
        XCTAssertEqual(contentRect.offsetY, 2.0, accuracy: 1e-6)

        // 1. Healthy parts (wear < 0.60, >40% remaining): ZERO visible pins, ZERO green paint across all 5 components!
        let healthyInputs = [
            StudioBikeWearInput(anchorKey: .chain, wearRatio: 0.0),
            StudioBikeWearInput(anchorKey: .brakePads, wearRatio: 0.46),
            StudioBikeWearInput(anchorKey: .tires, wearRatio: 0.59),
            StudioBikeWearInput(anchorKey: .cassette, wearRatio: 0.25),
            StudioBikeWearInput(anchorKey: .forkService, wearRatio: 0.10),
        ]
        let healthyPins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .lightGravel,
            frameIndex: manifest.defaultHeroFrame,
            wearInputs: healthyInputs,
            selectedAnchorKey: .chain,
            contentRect: contentRect
        )
        XCTAssertTrue(healthyPins.isEmpty, "Healthy parts (< 0.60 wear) must render 0 dots / 0 green paint on studio bike")

        // 2. MTB Hero frame 44 (drive-side 3/4): warning tires (0.70) + critical chain (0.92), occluded brakePads (0.75) hidden!
        let mtbMixedInputs = [
            StudioBikeWearInput(anchorKey: .chain, labelRu: "Цепь", wearRatio: 0.92, remainingPercent: 8, remainingDetailRu: "40 км", serviceActionLabelRu: "Смазал"),
            StudioBikeWearInput(anchorKey: .brakePads, labelRu: "Колодки", wearRatio: 0.75, remainingPercent: 25, remainingDetailRu: "375 км", serviceActionLabelRu: "Заменил"),
            StudioBikeWearInput(anchorKey: .tires, labelRu: "Покрышки", wearRatio: 0.70, remainingPercent: 30, remainingDetailRu: "1 200 км", serviceActionLabelRu: "Заменил"),
            StudioBikeWearInput(anchorKey: .forkService, labelRu: "ТО вилки", wearRatio: 0.20, remainingPercent: 80, remainingDetailRu: "800 км", serviceActionLabelRu: "Обслужил"),
        ]
        let mtbHeroPins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .mtb,
            frameIndex: 44,
            wearInputs: mtbMixedInputs,
            selectedAnchorKey: .chain,
            contentRect: contentRect
        )
        XCTAssertEqual(mtbHeroPins.map(\.anchorKey), [.chain, .tires])
        let chainPin = try XCTUnwrap(mtbHeroPins.first(where: { $0.anchorKey == .chain }))
        let tiresPin = try XCTUnwrap(mtbHeroPins.first(where: { $0.anchorKey == .tires }))
        XCTAssertEqual(chainPin.presentation.visibility, .compactDotCritical)
        XCTAssertTrue(chainPin.presentation.showSoftHalo)
        XCTAssertTrue(chainPin.presentation.showExpandedPill)
        XCTAssertEqual(chainPin.pillText, "Цепь · 40 км")
        XCTAssertEqual(tiresPin.presentation.visibility, .compactDotAmber)
        XCTAssertFalse(tiresPin.presentation.showSoftHalo)
        XCTAssertFalse(tiresPin.presentation.showExpandedPill)

        // Verify exact (u, v) -> viewport coordinate formula!
        let rawChainAnchor = try XCTUnwrap(manifest.anchor(for: .mtb, frameIndex: 44, anchorKey: .chain))
        XCTAssertEqual(chainPin.projected.x, contentRect.offsetX + rawChainAnchor.u * contentRect.width, accuracy: 1e-6)
        XCTAssertEqual(chainPin.projected.y, contentRect.offsetY + rawChainAnchor.v * contentRect.height, accuracy: 1e-6)

        // 3. Road rotated to frame 20 (~150 deg non-drive): brakePads visible & expanded, chain occluded!
        let roadNonDrivePins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .road,
            frameIndex: 20,
            wearInputs: mtbMixedInputs,
            selectedAnchorKey: .brakePads,
            contentRect: contentRect
        )
        let padsPin = try XCTUnwrap(roadNonDrivePins.first(where: { $0.anchorKey == .brakePads }))
        XCTAssertNil(roadNonDrivePins.first(where: { $0.anchorKey == .chain }))
        XCTAssertEqual(padsPin.presentation.visibility, .compactDotAmber)
        XCTAssertTrue(padsPin.presentation.showExpandedPill)
        XCTAssertEqual(padsPin.pillText, "Колодки · 375 км")

        // Verify token mapping across Alabaster Light, Obsidian Dark, and SunlightHUD.
        for preset in TvVisualPreset.allCases {
            let colors = TvTheme.resolve(preset: preset).colors
            XCTAssertEqual(GarageWearHighlightPolicy.wearColorByRemainingResource(0.59, colors: colors), colors.wearOk)
            XCTAssertEqual(GarageWearHighlightPolicy.wearColorByRemainingResource(0.60, colors: colors), colors.wearSoon)
            XCTAssertEqual(GarageWearHighlightPolicy.wearColorByRemainingResource(0.84, colors: colors), colors.wearSoon)
            XCTAssertEqual(GarageWearHighlightPolicy.wearColorByRemainingResource(0.85, colors: colors), colors.wearOverdue)
            XCTAssertEqual(GarageWearHighlightPolicy.studioWearPinColor(.hidden, colors: colors), Color.clear)
            XCTAssertEqual(GarageWearHighlightPolicy.studioWearPinColor(.compactDotAmber, colors: colors), colors.wearSoon)
            XCTAssertEqual(GarageWearHighlightPolicy.studioWearPinColor(.compactDotCritical, colors: colors), colors.wearOverdue)
        }
    }

    func testExpandedPillClampsInside220PtStageAtAllCornersWithoutClipping() {
        let stageW = 360.0
        let stageH = 220.0
        let pillW = 168.0
        let pillH = 34.0
        let clearance = 12.0
        let pad = 8.0

        let testAnchors: [(Double, Double)] = [
            (0.0, 0.0),
            (stageW, 0.0),
            (0.0, stageH),
            (stageW, stageH),
            (180.0, 110.0),
        ]
        for (ax, ay) in testAnchors {
            let origin = StudioBikeTurntableProjection.computeClampedPillOrigin(
                anchorXPt: ax,
                anchorYPt: ay,
                pillWidthPt: pillW,
                pillHeightPt: pillH,
                stageWidthPt: stageW,
                stageHeightPt: stageH,
                dotClearancePt: clearance,
                edgePaddingPt: pad
            )
            XCTAssertGreaterThanOrEqual(origin.xPt, pad)
            XCTAssertLessThanOrEqual(origin.xPt + pillW, stageW - pad)
            XCTAssertGreaterThanOrEqual(origin.yPt, pad)
            XCTAssertLessThanOrEqual(origin.yPt + pillH, stageH - pad)
        }

        let topFlip = StudioBikeTurntableProjection.computeClampedPillOrigin(
            anchorXPt: 180.0,
            anchorYPt: 14.0,
            pillWidthPt: pillW,
            pillHeightPt: pillH,
            stageWidthPt: stageW,
            stageHeightPt: stageH,
            dotClearancePt: clearance,
            edgePaddingPt: pad
        )
        XCTAssertFalse(topFlip.placedAboveDot, "Near top edge, pill must flip below pin dot to avoid clipping")
        XCTAssertGreaterThanOrEqual(topFlip.yPt, pad)
    }

    @MainActor
    func testTurntableDragWraparoundInertiaTouchDownInterruptionAndReduceMotion() {
        let heroAngle = GarageBikeTurntableMath.frameIndexToAngleDeg(44, frameCount: 48)
        XCTAssertEqual(heroAngle, 330.0, accuracy: 1e-6)

        // Full viewport drag advances 240 deg and wraps cleanly across 360 -> 0 -> 210 deg (frame 28).
        let afterDrag = GarageBikeTurntableMath.advanceAngleFromDrag(
            currentAngleDeg: heroAngle,
            dragDeltaPt: 360.0,
            viewportWidthPt: 360.0
        )
        XCTAssertEqual(afterDrag, 210.0, accuracy: 1e-6)
        XCTAssertEqual(GarageBikeTurntableMath.angleToFrameIndex(afterDrag, frameCount: 48), 28)

        // Negative drag across 0 deg wraps cleanly to 47..0.
        let negWrap = GarageBikeTurntableMath.advanceAngleFromDrag(
            currentAngleDeg: 5.0,
            dragDeltaPt: -30.0,
            viewportWidthPt: 360.0
        )
        XCTAssertEqual(negWrap, 345.0, accuracy: 1e-6)
        XCTAssertEqual(GarageBikeTurntableMath.angleToFrameIndex(negWrap, frameCount: 48), 46)

        // Shortest-arc hero snap from 15 deg crosses 0 deg to -30 deg, NOT +315 deg.
        let snapTarget = GarageBikeTurntableMath.nearestHeroSnapTarget(currentAngleDeg: 15.0, heroFrame: 44, frameCount: 48)
        XCTAssertEqual(snapTarget, -30.0, accuracy: 1e-6)

        // Controller touch-down immediately interrupts active inertia, and reduceMotion disables inertia completely.
        let controller = StudioBikeTurntableController()
        XCTAssertEqual(controller.currentFrameIndex, 44)
        XCTAssertFalse(controller.hasDraggedStage)

        controller.handleDragChanged(deltaPt: 90.0, viewportWidthPt: 360.0, reduceMotion: false)
        XCTAssertTrue(controller.hasDraggedStage)
        XCTAssertEqual(controller.angleDeg, 30.0, accuracy: 1e-6)

        controller.handleDragEnded(velocityPtPerSec: 1_800.0, viewportWidthPt: 360.0, reduceMotion: false)
        XCTAssertTrue(controller.isAnimatingMotion)
        controller.handleTouchDown()
        XCTAssertFalse(controller.isAnimatingMotion, "Touch-down must immediately interrupt active inertia")

        // Reduce motion disables inertia spin while keeping direct scrubbing & step rotation instant.
        controller.handleDragEnded(velocityPtPerSec: 1_800.0, viewportWidthPt: 360.0, reduceMotion: true)
        XCTAssertFalse(controller.isAnimatingMotion)
        controller.orientToPreferredAngle(for: .brakePads, reduceMotion: true)
        XCTAssertEqual(controller.angleDeg, 150.0, accuracy: 1e-6)
        XCTAssertEqual(controller.currentFrameIndex, 20)
    }

    func testHaloFreezesWithReduceMotionAndResumesItsFourSecondCycle() {
        func sample(_ seconds: TimeInterval, reduceMotion: Bool) -> CGFloat {
            StudioBikeHalo.progress(at: Date(timeIntervalSinceReferenceDate: seconds), isPulsing: !reduceMotion)
        }

        XCTAssertEqual(sample(0, reduceMotion: false), 0)
        XCTAssertEqual(sample(1, reduceMotion: true), 0.45)
        XCTAssertEqual(sample(2, reduceMotion: true), 0.45)
        XCTAssertEqual(sample(2, reduceMotion: false), 1)
        XCTAssertEqual(sample(3, reduceMotion: false), 0.5, accuracy: 1e-6)
        XCTAssertEqual(sample(4, reduceMotion: false), 0)
    }

    private func forkInput(km: Double, days: Double) throws -> StudioBikeWearInput {
        let now: Int64 = 1_760_000_000_000
        let schedule = PersistedMaintenanceSchedule(
            id: "01900000-0000-7000-8000-000000000352",
            bikeId: "01900000-0000-7000-8000-000000000351",
            componentName: MaintenanceComponentPreset.forkService.defaultTitleRu,
            intervalMeters: 1_000_000,
            intervalDays: 180,
            lastServicedAtMs: now - Int64((days * Double(SmartGarage22Evaluator.millisPerDay)).rounded()),
            lastServicedOdometerMeters: 0
        )
        let status = SmartGarage22Evaluator.evaluateComponent(
            schedule: schedule,
            meta: .init(scheduleId: schedule.id, presetKind: MaintenanceComponentPreset.forkService.rawValue),
            backupEligibleBikeOdometerMeters: km * 1_000,
            nowEpochMs: now
        )
        return try XCTUnwrap(StudioBikeWearInput.build(
            from: [status], fallbackChainWearFraction: 0, fallbackPadsWearFraction: 0
        ).first)
    }

    func testPinsUseRawBindingWearOnBothAxesBeforeRoundingRemainingPercent() throws {
        let cases: [(Double, GarageWearTier)] = [
            (0.599, .healthy), (0.600, .dueSoon), (0.601, .dueSoon),
            (0.846, .dueSoon), (0.849, .dueSoon), (0.850, .critical), (0.851, .critical),
            (0.998, .critical), (1.0, .overdue), (1.001, .overdue),
        ]
        for (wear, tier) in cases {
            for input in try [forkInput(km: wear * 1_000, days: 30), forkInput(km: 100, days: wear * 180)] {
                XCTAssertEqual(input.wearRatio, wear, accuracy: 1e-10)
                XCTAssertEqual(GarageWearHighlightPolicy.evaluatePin(wearRatio: input.wearRatio).tier, tier, "wear=\(wear)")
            }
        }
        let rounded = try forkInput(km: 846, days: 150)
        XCTAssertEqual(rounded.remainingPercent, 15)
        XCTAssertEqual(GarageWearHighlightPolicy.pinVisibility(rounded.wearRatio), .compactDotAmber)
    }

    func testPillDistinguishesRoundedZeroFromExactLimitAndOverrun() throws {
        XCTAssertEqual(try forkInput(km: 998, days: 150).remainingDetailRu, "2 км")
        XCTAssertEqual(try forkInput(km: 999.8, days: 150).remainingDetailRu, "<1 км")
        XCTAssertEqual(try forkInput(km: 1_000, days: 150).remainingDetailRu, "0 км")
        XCTAssertEqual(try forkInput(km: 1_002, days: 150).remainingDetailRu, "−2 км")
        XCTAssertEqual(try forkInput(km: 900, days: 179.5).remainingDetailRu, "1 дн.")
        XCTAssertEqual(try forkInput(km: 900, days: 180).remainingDetailRu, "0 дн.")
        XCTAssertEqual(try forkInput(km: 900, days: 180.5).remainingDetailRu, "просрочено на 1 дн.")
    }

    func testDualAxisForkServiceWearDetailRespectsTimeVsDistanceBindingAxis() throws {
        let bikeId = "01900000-0000-7000-8000-000000000351"
        let dayMs = SmartGarage22Evaluator.millisPerDay
        let nowMs: Int64 = 1_760_000_000_000
        let forkScheduleId = "01900000-0000-7000-8000-000000000352"
        let forkMeta = PersistedMaintenanceScheduleMeta(
            scheduleId: forkScheduleId,
            presetKind: MaintenanceComponentPreset.forkService.rawValue
        )

        // 1. Time-bound warning: 150 / 180 days elapsed, only 100 / 1 000 km ridden -> must show "30 дн." (NOT "900 км").
        let timeWarningSchedule = PersistedMaintenanceSchedule(
            id: forkScheduleId,
            bikeId: bikeId,
            componentName: MaintenanceComponentPreset.forkService.defaultTitleRu,
            intervalMeters: 1_000_000,
            intervalDays: 180,
            lastServicedAtMs: nowMs - 150 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let timeWarningStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: timeWarningSchedule,
            meta: forkMeta,
            backupEligibleBikeOdometerMeters: 1_100_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(timeWarningStatus.bindingAxis, .time)
        XCTAssertEqual(timeWarningStatus.remainingDays, 30)
        XCTAssertEqual(timeWarningStatus.remainingKm ?? -1, 900.0, accuracy: 1e-6)
        let timeWarningInput = try XCTUnwrap(
            StudioBikeWearInput.build(
                from: [timeWarningStatus],
                fallbackChainWearFraction: 0.0,
                fallbackPadsWearFraction: 0.0
            ).first
        )
        XCTAssertEqual(timeWarningInput.anchorKey, .forkService)
        XCTAssertEqual(timeWarningInput.remainingDetailRu, "30 дн.")

        // 2. Time-bound overdue: 195 / 180 days elapsed, only 100 / 1 000 km ridden -> must show "просрочено на 15 дн." (NOT km).
        let timeOverdueSchedule = PersistedMaintenanceSchedule(
            id: forkScheduleId,
            bikeId: bikeId,
            componentName: MaintenanceComponentPreset.forkService.defaultTitleRu,
            intervalMeters: 1_000_000,
            intervalDays: 180,
            lastServicedAtMs: nowMs - 195 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let timeOverdueStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: timeOverdueSchedule,
            meta: forkMeta,
            backupEligibleBikeOdometerMeters: 1_100_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(timeOverdueStatus.bindingAxis, .time)
        XCTAssertEqual(timeOverdueStatus.remainingPercent, 0)
        XCTAssertEqual(timeOverdueStatus.overdueByDays, 15)
        let timeOverdueInput = try XCTUnwrap(
            StudioBikeWearInput.build(
                from: [timeOverdueStatus],
                fallbackChainWearFraction: 0.0,
                fallbackPadsWearFraction: 0.0
            ).first
        )
        XCTAssertEqual(timeOverdueInput.remainingDetailRu, "просрочено на 15 дн.")

        // 3. Exact 180-day boundary on time axis with 100 km ridden -> "0 дн." (NOT "0 км").
        let timeBoundarySchedule = PersistedMaintenanceSchedule(
            id: forkScheduleId,
            bikeId: bikeId,
            componentName: MaintenanceComponentPreset.forkService.defaultTitleRu,
            intervalMeters: 1_000_000,
            intervalDays: 180,
            lastServicedAtMs: nowMs - 180 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let timeBoundaryStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: timeBoundarySchedule,
            meta: forkMeta,
            backupEligibleBikeOdometerMeters: 1_100_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(timeBoundaryStatus.bindingAxis, .time)
        XCTAssertEqual(timeBoundaryStatus.remainingPercent, 0)
        let timeBoundaryInput = try XCTUnwrap(
            StudioBikeWearInput.build(
                from: [timeBoundaryStatus],
                fallbackChainWearFraction: 0.0,
                fallbackPadsWearFraction: 0.0
            ).first
        )
        XCTAssertEqual(timeBoundaryInput.remainingDetailRu, "0 дн.")

        // 4. Distance-bound warning & overdue on the same dual-axis fork preset still format km.
        let distWarningSchedule = PersistedMaintenanceSchedule(
            id: forkScheduleId,
            bikeId: bikeId,
            componentName: MaintenanceComponentPreset.forkService.defaultTitleRu,
            intervalMeters: 1_000_000,
            intervalDays: 180,
            lastServicedAtMs: nowMs - 30 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let distWarningStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: distWarningSchedule,
            meta: forkMeta,
            backupEligibleBikeOdometerMeters: 1_750_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(distWarningStatus.bindingAxis, .distance)
        let distWarningInput = try XCTUnwrap(
            StudioBikeWearInput.build(
                from: [distWarningStatus],
                fallbackChainWearFraction: 0.0,
                fallbackPadsWearFraction: 0.0
            ).first
        )
        XCTAssertEqual(distWarningInput.remainingDetailRu, "250 км")

        let distOverdueStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: distWarningSchedule,
            meta: forkMeta,
            backupEligibleBikeOdometerMeters: 2_120_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(distOverdueStatus.bindingAxis, .distance)
        let distOverdueInput = try XCTUnwrap(
            StudioBikeWearInput.build(
                from: [distOverdueStatus],
                fallbackChainWearFraction: 0.0,
                fallbackPadsWearFraction: 0.0
            ).first
        )
        XCTAssertEqual(distOverdueInput.remainingDetailRu, "−120 км")
    }

    @MainActor
    func testControllerDeinitSafetyNetReleasesLoaderWithoutExplicitDetachAndAvoidsDoubleRelease() {
        let loader = StudioBikeTurntableAssetLoader(
            assetSource: EmptyAssetSource(),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        XCTAssertEqual(loader.activeConsumerCount(), 0)

        do {
            let orphanController = StudioBikeTurntableController()
            orphanController.attach(loader: loader, profile: .lightGravel)
            XCTAssertEqual(loader.activeConsumerCount(), 1)
        }
        XCTAssertEqual(
            loader.activeConsumerCount(),
            0,
            "Deallocating StudioBikeTurntableController without detach() must release its retain on assetLoader"
        )

        let baselineLoader = StudioBikeTurntableAssetLoader(
            assetSource: EmptyAssetSource(),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        _ = baselineLoader.retain()
        do {
            let cleanController = StudioBikeTurntableController()
            cleanController.attach(loader: baselineLoader, profile: .road)
            XCTAssertEqual(baselineLoader.activeConsumerCount(), 2)
            cleanController.detach()
            XCTAssertEqual(baselineLoader.activeConsumerCount(), 1)
        }
        XCTAssertEqual(
            baselineLoader.activeConsumerCount(),
            1,
            "deinit after explicit detach() must never double-release assetLoader"
        )
        _ = baselineLoader.release()
    }

    private final class PausedAssetSource: StudioBikeAssetSource {
        let started = XCTestExpectation(description: "Visible WebP requested")
        let resume = DispatchSemaphore(value: 0)
        private let pending = OSAllocatedUnfairLock(initialState: true)
        private let source: StudioBikeDirectoryAssetSource
        private let target: String

        init(root: URL, profile: BikeValhallaProfile, index: Int) {
            source = StudioBikeDirectoryAssetSource(rootDirectoryURL: root)
            target = StudioBikeTurntableAssetLoader.frameAssetPath(profile: profile, frameIndex: index)
        }

        func assetFileURL(assetPath: String) -> URL? {
            if assetPath == target, pending.withLock({ first in
                defer { first = false }
                return first
            }) {
                started.fulfill()
                XCTAssertEqual(resume.wait(timeout: .now() + 5), .success)
            }
            return source.assetFileURL(assetPath: assetPath)
        }
    }

    func testMemoryWarningDuringAttachRestoresMTBHeroAndPins() async throws {
        try await assertVisibleFrameRecovery(.attach)
    }

    func testMemoryWarningDuringProfileSwitchRestoresMTBHeroAndPins() async throws {
        try await assertVisibleFrameRecovery(.switchProfile)
    }

    func testMemoryWarningDuringRotationKeepsPinsWithRoadFrameUntilStepLoads() async throws {
        try await assertVisibleFrameRecovery(.rotate)
    }

    private enum VisibleRead { case attach, switchProfile, rotate }

    @MainActor
    private func assertVisibleFrameRecovery(_ scenario: VisibleRead) async throws {
        let root = try resolveRepoGarageBikesRoot()
        let profile: BikeValhallaProfile = scenario == .rotate ? .road : .mtb
        let index = scenario == .rotate ? 8 : 44
        let gate = PausedAssetSource(root: root, profile: profile, index: index)
        let loader = StudioBikeTurntableAssetLoader(assetSource: gate, decoder: ImageIOStudioBikeFrameDecoder())
        let controller = StudioBikeTurntableController()
        defer {
            controller.detach()
            XCTAssertEqual(loader.activeConsumerCount(), 0)
            XCTAssertEqual(loader.cachedFrameCount(), 0)
        }

        if scenario != .attach {
            let ready = expectation(description: "Road 44")
            let token = controller.$displayedFrame.compactMap { $0 }.first().sink { _ in ready.fulfill() }
            controller.attach(loader: loader, profile: .road)
            await fulfillment(of: [ready], timeout: 5)
            token.cancel()
        }

        let inputs = GarageBikeAnchorKey.allCases.map { StudioBikeWearInput(anchorKey: $0, wearRatio: 0.91) }
        let rect = StudioBikeTurntableProjection.computeContentRect(stageWidthPt: 330, stageHeightPt: 220)
        func visiblePins() -> [ProjectedStudioWearPin] {
            controller.displayedPins(profile: profile, wearInputs: inputs, selectedAnchorKey: nil, contentRect: rect)
        }
        func referencePins(_ frame: Int) -> [ProjectedStudioWearPin] {
            StudioBikeTurntableProjection.resolveWearPins(
                manifest: controller.manifest, profile: profile, frameIndex: frame,
                wearInputs: inputs, selectedAnchorKey: nil, contentRect: rect
            )
        }

        let previous = controller.displayedFrame
        let restored = expectation(description: "\(scenario) visible frame")
        let token = controller.$displayedFrame.dropFirst().compactMap { $0 }.first().sink { _ in restored.fulfill() }
        switch scenario {
        case .attach: controller.attach(loader: loader, profile: profile)
        case .switchProfile: controller.switchProfile(profile, reduceMotion: true)
        case .rotate: controller.rotateByStep(degrees: 90, reduceMotion: true)
        }
        await fulfillment(of: [gate.started], timeout: 5)
        let generation = loader.currentProfileGeneration()
        #if canImport(UIKit)
        NotificationCenter.default.post(name: UIApplication.didReceiveMemoryWarningNotification, object: nil)
        #else
        loader.clearFrames()
        #endif
        XCTAssertNotEqual(loader.currentProfileGeneration(), generation)
        XCTAssertEqual(loader.cachedFrameCount(), 0)
        if scenario == .rotate {
            XCTAssertTrue(controller.displayedFrame === previous)
            XCTAssertEqual(visiblePins(), referencePins(44))
            XCTAssertNotEqual(visiblePins(), referencePins(index))
        } else {
            XCTAssertNil(controller.displayedFrame)
            XCTAssertTrue(visiblePins().isEmpty)
        }
        gate.resume.signal()
        await fulfillment(of: [restored], timeout: 3)
        token.cancel()

        let expected = try XCTUnwrap(loader.getCachedFrame(profile: profile, frameIndex: index))
        XCTAssertTrue(controller.displayedFrame === expected.cgImage, "\(scenario)")
        let file = root.appendingPathComponent(scenario == .rotate ? "road/frame_08.webp" : "mtb/frame_44.webp")
        let reference = ImageIOStudioBikeFrameDecoder().decode(fileURL: file, fallbackData: nil)
        let pixels = try XCTUnwrap(controller.displayedFrame?.dataProvider?.data)
        XCTAssertEqual(pixels as Data, try XCTUnwrap(reference?.cgImage.dataProvider?.data) as Data)
        XCTAssertFalse(visiblePins().isEmpty)
        XCTAssertEqual(visiblePins(), referencePins(index))
        XCTAssertEqual(controller.displayedFrameProfile, profile)
        XCTAssertEqual(loader.cachedFrameCount(), 1)
    }

    private final class PublicationGate: StudioBikeFrameDecoding, Sendable {
        let started: [XCTestExpectation]
        let resume: [DispatchSemaphore]
        private let counts = OSAllocatedUnfairLock(initialState: (decodes: 0, costs: 0))

        init(pauses: Int) {
            started = (0..<pauses).map { XCTestExpectation(description: "Frame decoded, cost pending for waiter \($0)") }
            resume = (0..<pauses).map { _ in DispatchSemaphore(value: 0) }
        }

        var decodeCount: Int { counts.withLock { $0.decodes } }

        func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> CountingFrameBox? {
            counts.withLock {
                $0.decodes += 1
                return CountingFrameBox(byteSize: $0.decodes)
            }
        }

        func estimatedByteCost(for output: CountingFrameBox) -> Int {
            let index = counts.withLock { counts in
                defer { counts.costs += 1 }
                return counts.costs
            }
            if started.indices.contains(index) {
                started[index].fulfill()
                XCTAssertEqual(resume[index].wait(timeout: .now() + 5), .success)
            }
            return output.byteSize
        }
    }

    func testSameGenerationSharesDecodedFrameUntilCachePublication() async {
        let gate = PublicationGate(pauses: 1)
        let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: gate)
        loader.retain()
        let generation = loader.switchActiveProfile(.road)
        let first = Task {
            await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: generation)
        }
        await fulfillment(of: [gate.started[0]], timeout: 5)
        XCTAssertEqual(loader.cachedFrameCount(), 0)
        let second = await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: generation)
        gate.resume[0].signal()
        let original = await first.value

        XCTAssertEqual(gate.decodeCount, 1)
        XCTAssertEqual(second?.byteSize, 1)
        XCTAssertTrue(original === second)
        XCTAssertTrue(loader.getCachedFrame(profile: .road, frameIndex: 44) === second)
        XCTAssertEqual(loader.cachedFrameCount(), 1)
        loader.release()
        XCTAssertEqual(loader.cachedFrameCount(), 0)
    }

    func testCancelledWaiterCannotRemoveAnotherPendingPublication() async {
        for changeGeneration in [false, true] {
            let gate = PublicationGate(pauses: 2)
            let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: gate)
            loader.retain()
            loader.switchActiveProfile(.road)
            let first = Task { await loader.loadFrame(profile: .road, frameIndex: 44) }
            await fulfillment(of: [gate.started[0]], timeout: 5)
            if changeGeneration { loader.clearFrames() }
            let second = Task { await loader.loadFrame(profile: .road, frameIndex: 44) }
            await fulfillment(of: [gate.started[1]], timeout: 5)
            first.cancel()
            gate.resume[0].signal()
            let cancelled = await first.value
            XCTAssertNil(cancelled)
            XCTAssertEqual(loader.cachedFrameCount(), 0)

            let third = await loader.loadFrame(profile: .road, frameIndex: 44)
            gate.resume[1].signal()
            let surviving = await second.value
            XCTAssertEqual(gate.decodeCount, changeGeneration ? 2 : 1)
            XCTAssertEqual(third?.byteSize, changeGeneration ? 2 : 1)
            XCTAssertTrue(surviving === third)
            XCTAssertTrue(loader.getCachedFrame(profile: .road, frameIndex: 44) === third)
            loader.release()
            XCTAssertEqual(loader.cachedFrameCount(), 0)
        }
    }

    func testFailedDecodeDoesNotPreventRetryForSameGeneration() async {
        final class RetryDecoder: StudioBikeFrameDecoding, Sendable {
            let attempts = OSAllocatedUnfairLock(initialState: 0)

            func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> CountingFrameBox? {
                attempts.withLock {
                    $0 += 1
                    return $0 == 1 ? nil : CountingFrameBox(byteSize: 1024)
                }
            }

            func estimatedByteCost(for output: CountingFrameBox) -> Int { output.byteSize }
        }

        let decoder = RetryDecoder()
        let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: decoder)
        let generation = loader.switchActiveProfile(.road)
        let failed = await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: generation)
        XCTAssertNil(failed)
        XCTAssertEqual(loader.cachedFrameCount(), 0)
        let retried = await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: generation)
        XCTAssertNotNil(retried)
        XCTAssertTrue(loader.getCachedFrame(profile: .road, frameIndex: 44) === retried)
        XCTAssertEqual(decoder.attempts.withLock { $0 }, 2)
    }

    func testInvalidationDuringCostEstimationPreventsLateCachePublication() async {
        final class CostGate: StudioBikeFrameDecoding, Sendable {
            let started = XCTestExpectation(description: "Computing frame cost")
            let resume = DispatchSemaphore(value: 0)

            func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> CountingFrameBox? {
                CountingFrameBox(byteSize: 1024)
            }

            func estimatedByteCost(for output: CountingFrameBox) -> Int {
                started.fulfill()
                XCTAssertEqual(resume.wait(timeout: .now() + 5), .success)
                return output.byteSize
            }
        }

        enum Invalidation: CaseIterable { case cancel, release, reacquire, clear, switchProfile }
        for action in Invalidation.allCases {
            let gate = CostGate()
            let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: gate)
            loader.retain()
            let generation = loader.switchActiveProfile(.road)
            let task = Task {
                await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: action == .clear ? nil : generation)
            }
            await fulfillment(of: [gate.started], timeout: 5)
            switch action {
            case .cancel: task.cancel()
            case .release: loader.release()
            case .reacquire:
                loader.release()
                loader.retain()
                XCTAssertNotEqual(loader.switchActiveProfile(.road), generation)
            case .clear: loader.clearFrames()
            case .switchProfile: loader.switchActiveProfile(.mtb)
            }
            gate.resume.signal()
            let result = await task.value
            XCTAssertNil(result, "\(action)")
            XCTAssertEqual(loader.cachedFrameCount(), 0, "\(action)")
            XCTAssertNil(loader.getCachedFrame(profile: .road, frameIndex: 44), "\(action)")
        }
    }

    private final class GatedFrameDecoder: StudioBikeFrameDecoding, Sendable {
        let started = XCTestExpectation(description: "Decoding first frame")
        let resume = DispatchSemaphore(value: 0)
        private let firstDecode = DispatchSemaphore(value: 1)

        func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> CountingFrameBox? {
            if firstDecode.wait(timeout: .now()) == .success {
                defer { firstDecode.signal() }
                started.fulfill()
                XCTAssertEqual(resume.wait(timeout: .now() + 5), .success)
                return CountingFrameBox(byteSize: 1024)
            }
            return CountingFrameBox(byteSize: 2048)
        }

        func estimatedByteCost(for output: CountingFrameBox) -> Int { output.byteSize }
    }

    func testInFlightDecodeFromPreviousProfileCannotInsertIntoCacheAfterProfileSwitch() async {
        let gate = GatedFrameDecoder()
        let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: gate)
        let generation = loader.switchActiveProfile(.lightGravel)
        let staleTask = Task {
            await loader.loadFrame(profile: .lightGravel, frameIndex: 44, expectedGeneration: generation)
        }
        await fulfillment(of: [gate.started], timeout: 5)
        XCTAssertNotEqual(loader.switchActiveProfile(.road), generation)
        gate.resume.signal()

        let staleResult = await staleTask.value
        XCTAssertNil(staleResult)
        XCTAssertEqual(loader.cachedFrameCount(), 0)
        XCTAssertNil(loader.getCachedFrame(profile: .lightGravel, frameIndex: 44))
    }

    func testSameProfileReacquireCannotCoalesceWithOrLoseFrameToOldDecode() async {
        let gate = GatedFrameDecoder()
        let loader = StudioBikeTurntableFrameLoader(assetSource: EmptyAssetSource(), decoder: gate)
        loader.retain()
        loader.switchActiveProfile(.road)
        let staleTask = Task {
            await loader.loadFrame(profile: .road, frameIndex: 44)
        }
        await fulfillment(of: [gate.started], timeout: 5)
        loader.release()
        loader.retain()
        let generation = loader.switchActiveProfile(.road)
        let fresh = await loader.loadFrame(profile: .road, frameIndex: 44, expectedGeneration: generation)
        gate.resume.signal()
        let stale = await staleTask.value

        XCTAssertNil(stale)
        XCTAssertEqual(fresh?.byteSize, 2048)
        XCTAssertTrue(loader.getCachedFrame(profile: .road, frameIndex: 44) === fresh)
        XCTAssertEqual(loader.cachedFrameCount(), 1)
        loader.release()
        XCTAssertEqual(loader.cachedFrameCount(), 0)
    }
}
