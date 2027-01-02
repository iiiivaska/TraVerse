import AVFoundation
#if canImport(Darwin)
import Darwin
#endif
import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class HealthKitLocalVisualExportTests: XCTestCase {
    private let homeZone = PersistedPrivacyZone(
        id: "pz-home-hk",
        name: "Дом",
        kind: "HOME",
        centerLatDeg: 55.7520,
        centerLonDeg: 37.6150,
        radiusMeters: 500.0,
        jitterLatDeg: 0.0,
        jitterLonDeg: 0.0,
        createdAtMs: 1_700_000_000_000,
        active: true
    )

    @MainActor
    func testDefaultFailClosedAndOptInLocalTimeLapsePostcardAndMp4WithPrivacyZoneMasking() async throws {
        // 1 hex inside Home Privacy Zone (MUST be masked even after HK opt-in), 4 hexes safely outside Home.
        let homeHex = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7520, lon: 37.6150))
        let outerCoords: [(Double, Double)] = [
            (55.7720, 37.6420),
            (55.7760, 37.6520),
            (55.7800, 37.6620),
            (55.7840, 37.6720),
        ]
        let outerHexes = try outerCoords.map { try XCTUnwrap(H3CellGeometry.latLngToCell(lat: $0.0, lon: $0.1)) }
        let allHkUnlocks: [PersistedTimedHexUnlock] = ([homeHex] + outerHexes).enumerated().map { idx, hexId in
            PersistedTimedHexUnlock(
                hexId: hexId,
                unlockedAtMs: 1_750_000_000_000 + Int64(idx) * 300_000,
                isSocialAndBackupEligible: false
            )
        }
        let hkRideId = TraVerseUuidV7Generator.generate(timestampMs: 1_750_000_000_000)
        let hkSummary = PersistedRideSummary(
            id: hkRideId,
            riderId: "rider-1",
            title: "Велотренировка Apple Watch",
            startedAtMs: 1_750_000_000_000,
            endedAtMs: 1_750_002_000_000,
            distanceMeters: 16_400.0,
            unlockedHexCount: allHkUnlocks.count,
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.voiceClockEpochMs = { 1_750_010_000_000 }
        store.onActivePrivacyZones = { [self] in [self.homeZone] }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }
        store.onLoadShareSafeHexUnlockTimeline = { [] }
        store.onLoadPersonalHexUnlockTimeline = { allHkUnlocks }
        store.onLoadRideSummaries = { [hkSummary] }

        store.openAtlasTimeLapse()
        store.loadAtlasTimeLapse(reduceMotion: true)
        await store.waitForTimeLapseLoad()

        XCTAssertTrue(store.timeLapse.hasHealthKitData)
        XCTAssertFalse(store.timeLapse.includeHealthKitVisualsOnDevice, "HK visual opt-in MUST default to OFF")
        XCTAssertTrue(store.requiresHealthKitOptInForTimeLapseExport)

        // 1. Default fail-closed: both Postcard timeline and Video export MUST reject HK-only data.
        XCTAssertNil(store.buildShareSafeTimeLapseTimelineForExport())
        XCTAssertNil(store.buildTimeLapseTimelineForExport(includeHealthKitVisualsOnDevice: false))

        let defaultRejectedPlan = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: allHkUnlocks,
            rideSummaries: [hkSummary],
            activePrivacyZones: [homeZone],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 42,
            resolution: .hd720p,
            cityNameRu: "Москва"
        )
        if case .rejected(let msg, let excludedHk, _) = defaultRejectedPlan {
            XCTAssertTrue(msg.contains("Apple Health"))
            XCTAssertEqual(excludedHk, allHkUnlocks.count)
        } else {
            XCTFail("Expected default TimeLapseVideoExportPlanner.buildPlan to fail closed on HK-only inputs")
        }

        // Disable local preview Privacy Zone toggle to prove export STILL enforces Privacy Zone masking!
        store.setTimeLapseMaskPrivacyZones(false, reduceMotion: true)
        XCTAssertFalse(store.timeLapse.isMaskPrivacyZonesEnabled)

        // 2. Opt-in Time-Lapse Postcard: includes outer HK hexes, strictly masks Home Privacy Zone, writes to Caches/TraVerseShareTemp/
        store.setTimeLapseIncludeHealthKitVisualsOnDevice(true)
        XCTAssertFalse(store.requiresHealthKitOptInForTimeLapseExport)
        let optInTimeline = try XCTUnwrap(store.buildTimeLapseTimelineForExport(includeHealthKitVisualsOnDevice: true))
        XCTAssertTrue(optInTimeline.privacyZonesMasked)
        XCTAssertEqual(optInTimeline.maskedPrivacyZoneHexCount, 1)
        XCTAssertFalse(optInTimeline.sortedHexes.contains { $0.hexId == homeHex }, "Home Privacy Zone hex must NEVER appear in opted-in HK postcard")
        XCTAssertEqual(Set(optInTimeline.sortedHexes.map(\.hexId)), Set(outerHexes))

        let kf = try XCTUnwrap(optInTimeline.keyframeAtProgress(1.0))
        let coords = optInTimeline.hexesAtKeyframe(kf.index).compactMap { H3CellGeometry.cellToLatLng($0.hexId) }
        let postcardURL = try XCTUnwrap(AtlasTimeLapseView.renderEraPostcardPng(
            keyframe: kf,
            coordinates: coords,
            regionName: "Москва",
            activePrivacyZoneCount: 1,
            privacyRadiusMeters: 500,
            theme: TvTheme.resolve(.atlasLight)
        ))
        XCTAssertTrue(postcardURL.path.contains(TraVerseShareTempStorage.directoryName))
        XCTAssertFalse(postcardURL.path.contains("/Documents/"))
        let excludedValues = try postcardURL.deletingLastPathComponent().resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(excludedValues.isExcludedFromBackup, true)
        let pngData = try Data(contentsOf: postcardURL)
        XCTAssertGreaterThan(pngData.count, 1_000)
        TraVerseShareTempStorage.cleanupExportedFile(at: postcardURL)
        XCTAssertFalse(FileManager.default.fileExists(atPath: postcardURL.path), "Temp postcard PNG must be cleaned up post-share")

        // 3. Opt-in Time-Lapse 9:16 MP4: builds valid 210-frame plan, masks Home hex before camera framing, encodes real H.264 MP4
        let optInPlanResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: allHkUnlocks,
            rideSummaries: [hkSummary],
            activePrivacyZones: [homeZone],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 42,
            resolution: .hd720p,
            totalRideableHexCount: 1_000,
            cityNameRu: "Москва",
            includeHealthKitVisualsOnDevice: true
        )
        guard case .ready(let plan) = optInPlanResult else {
            return XCTFail("Expected opted-in HK video export plan to succeed")
        }
        XCTAssertTrue(plan.hasActivePrivacyZone)
        XCTAssertTrue(plan.privacyBadgeTextRu.contains("Дом скрыт"))
        XCTAssertEqual(plan.effectivePrivacyMasks.count, 1)
        XCTAssertFalse(plan.timeline.sortedHexes.contains { $0.hexId == homeHex })
        XCTAssertEqual(Set(plan.timeline.sortedHexes.map { $0.hexId }), Set(outerHexes))
        // Post-mask camera center must center around outer hexes (~55.778, 37.657), not pulled to Home (55.752, 37.615).
        XCTAssertGreaterThan(plan.cameraFrame.centerLatDeg, 55.770)
        XCTAssertGreaterThan(plan.cameraFrame.centerLonDeg, 37.648)

        let exporter = TimeLapseMp4Exporter()
        let mp4URL = try await exporter.exportMp4(
            plan: plan,
            theme: TvTheme.resolve(.atlasLight),
            baseMapImage: nil,
            gazetteerEntries: [],
            nativeCore: nil
        )
        XCTAssertTrue(mp4URL.path.contains(TraVerseShareTempStorage.directoryName))
        XCTAssertFalse(mp4URL.path.contains("/Documents/"))
        let asset = AVURLAsset(url: mp4URL)
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        let audioTracks = try await asset.loadTracks(withMediaType: .audio)
        XCTAssertEqual(videoTracks.count, 1)
        XCTAssertEqual(audioTracks.count, 0)
        TraVerseShareTempStorage.cleanupExportedFile(at: mp4URL)
        XCTAssertFalse(FileManager.default.fileExists(atPath: mp4URL.path), "Temp MP4 must be cleaned up post-share")

        // 4. Re-opening Time-Lapse resets opt-in consent back to OFF.
        store.openAtlasTimeLapse()
        XCTAssertFalse(store.timeLapse.includeHealthKitVisualsOnDevice)
    }

    @MainActor
    func testRideDetailHealthKitOptInPostcardEnforcesPrivacyZoneWhileBlockingGpxAndSavedRoutes() async throws {
        let trackPoints: [PersistedTrackPoint] = [
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.5900, timestampMs: 1_700_000_000_000, altitudeMeters: 140),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6000, timestampMs: 1_700_000_060_000, altitudeMeters: 148),
            // Inside Home Privacy Zone (55.7520, 37.6150) — MUST be clipped out!
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6150, timestampMs: 1_700_000_120_000, altitudeMeters: 152),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6300, timestampMs: 1_700_000_180_000, altitudeMeters: 160),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6400, timestampMs: 1_700_000_240_000, altitudeMeters: 156),
        ]
        let hkId = TraVerseUuidV7Generator.generate()
        let hkDetail = PersistedRideDetail(
            id: hkId,
            riderId: "rider-1",
            title: "Велотренировка Apple Health",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_000_240_000,
            distanceMeters: 4_200.0,
            unlockedHexIds: [0x8a1f1d48a4b7fff, 0x8a1f1d48a4b7ffe],
            track: PersistedTrack(id: "t-hk", rideId: hkId, segments: [PersistedTrackSegment(index: 0, points: trackPoints)]),
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                externalSourceId: "HK-WORKOUT-SECRET-UUID-999"
            )
        )

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.onActivePrivacyZones = { [self] in [self.homeZone] }
        store.onLoadRideDetail = { id in id == hkId ? hkDetail : nil }

        store.openRideDetail(rideId: hkId)
        await store.waitForRideDetailLoad()

        // Default flags & fail-closed guards remain strictly intact
        XCTAssertFalse(store.rideDetail.isExternalShareAllowed)
        XCTAssertTrue(store.rideDetail.isOnDeviceVisualPostcardAllowed)
        XCTAssertTrue(store.rideDetail.requiresHealthKitVisualConsent)
        XCTAssertNil(store.prepareMaskedSegmentsForExternalRideExport())
        XCTAssertNil(RideDetailView.renderRideDetailPostcardPng(
            ride: hkDetail,
            displayTitle: "Велотренировка Apple Health",
            maskedSegments: [],
            elevationProfile: store.rideDetail.elevationProfile,
            activePrivacyZoneCount: 1,
            theme: TvTheme.resolve(.atlasLight)
        ))

        // Turn OFF local preview Privacy Zone mask to verify opt-in postcard export STILL masks Home into 2 disjoint segments!
        store.toggleRideDetailPrivacyPreview()
        XCTAssertFalse(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertEqual(store.rideDetail.displaySegments.count, 1)

        // Opt-in local visual postcard succeeds with mandatory Privacy Zone clipping
        let optInSegments = try XCTUnwrap(store.prepareMaskedSegmentsForExternalRideExport(includeHealthKitVisualsOnDevice: true))
        XCTAssertEqual(optInSegments.count, 2, "Opt-in HK postcard MUST clip Home Privacy Zone into 2 disjoint segments")
        let allExportedPoints = optInSegments.flatMap(\.points)
        XCTAssertFalse(allExportedPoints.contains { abs($0.lonDeg - 37.6150) < 0.001 }, "Home coordinate must never leak into opt-in HK postcard")

        let pngURL = try XCTUnwrap(RideDetailView.renderRideDetailPostcardPng(
            ride: hkDetail,
            displayTitle: "Велотренировка Apple Health",
            maskedSegments: optInSegments,
            elevationProfile: store.rideDetail.elevationProfile,
            activePrivacyZoneCount: 1,
            activePrivacyRadiusMeters: 500,
            theme: TvTheme.resolve(.atlasLight),
            includeHealthKitVisualsOnDevice: true
        ))
        XCTAssertTrue(pngURL.lastPathComponent.hasPrefix("traverse-ride-detail-9x16-"))
        XCTAssertTrue(pngURL.lastPathComponent.hasSuffix(".png"))
        XCTAssertTrue(pngURL.path.contains(TraVerseShareTempStorage.directoryName))
        let pngData = try Data(contentsOf: pngURL)
        XCTAssertEqual(Array(pngData.prefix(8)), [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
        // Zero HealthKit identifiers in rendered PNG bytes
        XCTAssertNil(String(data: pngData, encoding: .isoLatin1)?.range(of: "HK-WORKOUT-SECRET-UUID-999"))
        TraVerseShareTempStorage.cleanupExportedFile(at: pngURL)

        // Hard Apple 5.1.3 red lines STILL block raw .gpx export and saved_routes (repeatRideAsRoute)
        let blockedGpx = await store.exportRideDetailGpx()
        XCTAssertNil(blockedGpx, "Raw .gpx export of Apple Health ride MUST remain blocked")
        XCTAssertFalse(store.repeatRideAsRoute(hkDetail, saveToLibrary: true), "saved_routes MUST remain blocked for Apple Health ride")
        XCTAssertFalse(store.repeatRideAsRoute(hkDetail, saveToLibrary: false), "repeatRideAsRoute MUST remain blocked for Apple Health ride")
    }

    @MainActor
    func testMilestonePostcardOptInIncludesHealthKitHexesAndForcesPrivacyZoneMasking() throws {
        let homeHex = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7520, lon: 37.6150))
        let hkOuterA = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7750, lon: 37.6450))
        let hkOuterB = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7800, lon: 37.6550))

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.onActivePrivacyZones = { [self] in [self.homeZone] }
        store.onShareableUnlockedHexIds = { [] } // main.sqlite has 0 shareable hexes
        store.onUnlockedHexIds = { [homeHex, hkOuterA, hkOuterB] } // personal cache includes HK hexes
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }
        store.onResolveH3Neighbors = { [$0] }

        store.openMilestonePostcard()
        XCTAssertFalse(store.includeHealthKitInMilestonePostcard, "Milestone HK opt-in must default to OFF")
        XCTAssertTrue(store.hasHealthKitHexesForMilestonePostcard)

        // Default (opt-in OFF): 0 dots because main.sqlite has 0 shareable hexes
        let defaultSpec = store.prepareMilestonePostcard(includeHealthKitVisualsOnDevice: false)
        XCTAssertTrue(defaultSpec.dots.isEmpty)

        // Opt-in ON: even if caller requests maskPrivacyZones: false, HK export MUST force Privacy Zone masking
        // and privacySummaryText MUST honestly reflect HK local inclusion (NEVER "без данных Apple Health" — DEF-2).
        let optInSpec = store.buildLiveMilestonePostcardSpec(
            includeHealthKitVisualsOnDevice: true,
            maskPrivacyZones: false
        )
        XCTAssertTrue(optInSpec.showPrivacyZoneChip, "Privacy Zone masking MUST be forced ON when HK hexes are included")
        XCTAssertEqual(optInSpec.maskedOutHexCount, 1, "Home hex must be masked out")
        XCTAssertEqual(optInSpec.dots.count, 2, "Only the 2 outer HK hexes should render")
        XCTAssertFalse(optInSpec.privacySummaryText.contains("без данных Apple Health"), "HK opt-in footer must never claim 'без данных Apple Health'")
        XCTAssertTrue(optInSpec.privacySummaryText.contains("локально, без биометрии"))
        XCTAssertTrue(optInSpec.privacySummaryText.contains("Зона «Дом» скрыта"))

        // Also check 0-zone HK opt-in Milestone footer never claims Home is hidden
        store.onActivePrivacyZones = { [] }
        let zeroZoneOptInSpec = store.buildLiveMilestonePostcardSpec(
            includeHealthKitVisualsOnDevice: true,
            maskPrivacyZones: true
        )
        XCTAssertFalse(zeroZoneOptInSpec.showPrivacyZoneChip)
        XCTAssertFalse(zeroZoneOptInSpec.privacySummaryText.contains("без данных Apple Health"))
        XCTAssertTrue(zeroZoneOptInSpec.privacySummaryText.contains("Зона «Дом» не настроена"))
        XCTAssertFalse(zeroZoneOptInSpec.privacySummaryText.contains("Зона «Дом» скрыта"))

        let pngURL = try XCTUnwrap(DataMilestoneShareCardView.renderMilestonePostcardPng(
            spec: optInSpec,
            theme: TvTheme.resolve(.atlasLight)
        ))
        XCTAssertTrue(pngURL.lastPathComponent.hasPrefix("traverse-milestone-9x16-"))
        XCTAssertTrue(pngURL.lastPathComponent.hasSuffix(".png"))
        XCTAssertTrue(pngURL.path.contains(TraVerseShareTempStorage.directoryName))
        TraVerseShareTempStorage.cleanupExportedFile(at: pngURL)
    }

    func testHealthKitConsentDispatchStateDefersExportUntilDismissAndResetsOnCancel() {
        var state = HealthKitConsentDispatchState()
        XCTAssertNil(state.presentedKind)
        XCTAssertNil(state.consumeConfirmedActionOnDismiss())

        // Request -> confirm -> presentedKind closes immediately while action waits for onDismiss
        state.requestConsent(for: .rideDetailPostcard)
        XCTAssertEqual(state.presentedKind, .rideDetailPostcard)
        state.confirmConsent()
        XCTAssertNil(state.presentedKind)
        XCTAssertEqual(state.confirmedActionPendingDismiss, .rideDetailPostcard)
        XCTAssertEqual(state.consumeConfirmedActionOnDismiss(), .rideDetailPostcard)
        XCTAssertNil(state.consumeConfirmedActionOnDismiss(), "Confirmed action must be consumed exactly once")

        // Request -> cancel -> nothing runs on dismiss
        state.requestConsent(for: .timeLapseVideo)
        state.cancelConsent()
        XCTAssertNil(state.presentedKind)
        XCTAssertNil(state.consumeConfirmedActionOnDismiss())

        // Request -> interactive swipe-down dismissal (binding cleared to nil directly) -> nothing runs on dismiss
        state.requestConsent(for: .timeLapsePostcard)
        state.presentedKind = nil
        XCTAssertNil(state.consumeConfirmedActionOnDismiss())
    }

    func testPrivacyZoneCopyParameterizedByActivePrivacyZoneCountWithZeroContradiction() {
        let captionWithZone = HealthKitVisualExportCopy.honestHelperCaptionRu(hasActivePrivacyZone: true)
        let captionWithoutZone = HealthKitVisualExportCopy.honestHelperCaptionRu(hasActivePrivacyZone: false)
        XCTAssertTrue(captionWithZone.contains("зона «Дом» скрыта"))
        XCTAssertFalse(captionWithoutZone.localizedCaseInsensitiveContains("Дом» скрыта"))
        XCTAssertTrue(captionWithoutZone.contains("Зона «Дом» не настроена"))

        let statusLineWithZone = HealthKitVisualExportCopy.privacyStatusLineRu(
            activePrivacyZoneCount: 1,
            activePrivacyRadiusMeters: 500
        )
        let statusLineWithoutZone = HealthKitVisualExportCopy.privacyStatusLineRu(
            activePrivacyZoneCount: 0,
            activePrivacyRadiusMeters: nil
        )
        XCTAssertEqual(statusLineWithZone, "Зона «Дом» скрыта (500 м)")
        XCTAssertFalse(statusLineWithoutZone.localizedCaseInsensitiveContains("Дом» скрыта"))
        XCTAssertTrue(statusLineWithoutZone.contains("Зона «Дом» не настроена"))

        let rideNoteWithZone = RideDetailUiSnapshot.healthKitGpxAndRepeatBlockedNoteRu(hasActivePrivacyZone: true)
        let rideNoteWithoutZone = RideDetailUiSnapshot.healthKitGpxAndRepeatBlockedNoteRu(hasActivePrivacyZone: false)
        XCTAssertTrue(rideNoteWithZone.contains("зона «Дом» скрыта"))
        XCTAssertFalse(rideNoteWithoutZone.localizedCaseInsensitiveContains("Дом» скрыта"))
        XCTAssertTrue(rideNoteWithoutZone.contains("Зона «Дом» не настроена"))
    }

    @MainActor
    func testShareTempStoragePurgeAllAndCancelReadyVideoCleanupAndRealRidePostcardMapCompositor() async throws {
        // 1. TraVerseShareTempStorage.purgeAll() removes stale crash artifacts
        let tempDir = TraVerseShareTempStorage.shareTempDirectory()
        let staleFile = tempDir.appendingPathComponent("stale-crash-\(UUID().uuidString).png")
        try Data("stale".utf8).write(to: staleFile, options: .atomic)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staleFile.path))
        TraVerseShareTempStorage.purgeAll()
        XCTAssertFalse(FileManager.default.fileExists(atPath: staleFile.path))

        // 2. cancelTimeLapseVideoExport() deletes unconsumed .ready(outputURL) file
        let readyMp4 = tempDir.appendingPathComponent("traverse-timelapse-\(UUID().uuidString.lowercased()).mp4")
        try Data("mp4bytes".utf8).write(to: readyMp4, options: .atomic)
        let store = TraVerseUiStore(initialRoute: .atlasTimeLapse)
        store.timeLapse.videoExportState = .ready(outputURL: readyMp4)
        store.cancelTimeLapseVideoExport()
        XCTAssertEqual(store.timeLapse.videoExportState, .idle)
        XCTAssertFalse(FileManager.default.fileExists(atPath: readyMp4.path), "Unconsumed .ready MP4 must be deleted on cancel")

        // 3. Real 1080x1920 Ride Postcard map compositor + UUID PNG naming
        let hkId = TraVerseUuidV7Generator.generate()
        let outerHex = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7750, lon: 37.6450))
        let pts = [
            PersistedTrackPoint(latDeg: 55.7700, lonDeg: 37.6400, timestampMs: 1_700_000_000_000, altitudeMeters: 145),
            PersistedTrackPoint(latDeg: 55.7800, lonDeg: 37.6550, timestampMs: 1_700_000_120_000, altitudeMeters: 162),
        ]
        let seg = PersistedTrackSegment(index: 0, points: pts)
        let hkRide = PersistedRideDetail(
            id: hkId,
            riderId: "rider-1",
            title: "Apple Watch · Набережные",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_001_800_000,
            distanceMeters: 12_400.0,
            unlockedHexIds: [outerHex],
            track: PersistedTrack(id: "t1", rideId: hkId, segments: [seg]),
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )
        let mapImg = await TimeLapseMp4Exporter.renderRidePostcardMapImage(
            ride: hkRide,
            maskedSegments: [seg],
            activePrivacyZones: [homeZone],
            theme: TvTheme.resolve(.atlasLight)
        )
        let cgMap = try XCTUnwrap(mapImg)
        XCTAssertEqual(cgMap.width, 1080)
        XCTAssertEqual(cgMap.height, 1920)

        let url1 = try XCTUnwrap(RideDetailView.renderRideDetailPostcardPng(
            ride: hkRide,
            displayTitle: "Apple Watch · Набережные",
            maskedSegments: [seg],
            elevationProfile: RideElevationProfileSnapshot(elevationGainMeters: 42, elevationProfileMeters: [145, 162]),
            activePrivacyZoneCount: 1,
            activePrivacyRadiusMeters: 500,
            theme: TvTheme.resolve(.atlasLight),
            includeHealthKitVisualsOnDevice: true,
            preRenderedMapImage: cgMap
        ))
        let url2 = try XCTUnwrap(RideDetailView.renderRideDetailPostcardPng(
            ride: hkRide,
            displayTitle: "Apple Watch · Набережные",
            maskedSegments: [seg],
            elevationProfile: RideElevationProfileSnapshot(elevationGainMeters: 42, elevationProfileMeters: [145, 162]),
            activePrivacyZoneCount: 1,
            activePrivacyRadiusMeters: 500,
            theme: TvTheme.resolve(.atlasLight),
            includeHealthKitVisualsOnDevice: true,
            preRenderedMapImage: cgMap
        ))
        XCTAssertNotEqual(url1, url2, "Exported PNGs must use unique UUID filenames")
        TraVerseShareTempStorage.cleanupExportedFile(at: url1)
        TraVerseShareTempStorage.cleanupExportedFile(at: url2)
    }

    func testApple513IsolationUnchangedForBackupMainSqliteAndRedactorAndInfoPlistWordingUpdated() throws {
        // 1. Info.plist NSHealthShareUsageDescription has honest Option B wording (zero ambiguous "Health data never leaves your device.")
        let appDir = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("TraVerseApp", isDirectory: true)
        let infoData = try Data(contentsOf: appDir.appendingPathComponent("Info.plist"))
        let info = try XCTUnwrap(PropertyListSerialization.propertyList(from: infoData, format: nil) as? [String: Any])
        let healthShareDesc = try XCTUnwrap(info["NSHealthShareUsageDescription"] as? String)
        XCTAssertFalse(healthShareDesc.contains("Health data never leaves your device."))
        XCTAssertTrue(healthShareDesc.contains("never uploads Health data to any server, iCloud, or third party"))
        XCTAssertTrue(healthShareDesc.contains("explicitly choose to save or share them"))

        // 2. Redactor still strips HealthKit terms & coordinates
        let redactor = TraVerseProductionRedactor()
        let redacted = redactor.redactMessage(
            "HKWorkoutRoute 55.7520, 37.6150 heartRate=158 TraVerseHealthKit/hk.sqlite"
        )
        XCTAssertFalse(redacted.contains("55.7520"))
        XCTAssertFalse(redacted.contains("37.6150"))
        XCTAssertFalse(redacted.contains("hk.sqlite"))
    }

    private func buildMinimalMp4ExportPlan() throws -> TimeLapseVideoExportPlan {
        let hex = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7720, lon: 37.6420))
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: [
                PersistedTimedHexUnlock(hexId: hex, unlockedAtMs: 1_750_000_000_000, isSocialAndBackupEligible: true),
            ],
            rideSummaries: [],
            activePrivacyZones: [],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 42,
            resolution: .hd720p,
            totalRideableHexCount: 1_000,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planResult else {
            XCTFail("Expected ready MP4 export plan")
            throw TimeLapseMp4ExportError.encoderInitializationFailed
        }
        return plan
    }

    private func assertValidReadableMp4(at url: URL) async throws {
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path), "Expected MP4 file at \(url.path)")
        let data = try Data(contentsOf: url)
        XCTAssertGreaterThan(data.count, 10_000, "Encoded MP4 must have non-trivial size")
        // ISO BMFF / MP4 container header: bytes 4..<8 == "ftyp"
        XCTAssertEqual(Array(data[4..<8]), Array("ftyp".utf8), "MP4 must start with valid ISO BMFF ftyp box")

        let asset = AVURLAsset(url: url)
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        let audioTracks = try await asset.loadTracks(withMediaType: .audio)
        XCTAssertEqual(videoTracks.count, 1)
        XCTAssertEqual(audioTracks.count, 0)
        let naturalSize = try await videoTracks[0].load(.naturalSize)
        XCTAssertEqual(Int(naturalSize.width), 720)
        XCTAssertEqual(Int(naturalSize.height), 1280)
        let duration = try await asset.load(.duration)
        XCTAssertEqual(CMTimeGetSeconds(duration), 7.0, accuracy: 0.25)

        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = CMTime(value: 2, timescale: 30)
        let frame = try generator.copyCGImage(at: CMTime(seconds: 2.0, preferredTimescale: 600), actualTime: nil)
        XCTAssertEqual(frame.width, 720)
        XCTAssertEqual(frame.height, 1280)
    }

    func testParallelExportsWithIsolatedDirectoriesPreserveActiveTempDuringPurgeAllAndProduceValidMp4s() async throws {
        let fm = FileManager.default
        let plan = try buildMinimalMp4ExportPlan()
        let rootA = fm.temporaryDirectory.appendingPathComponent("tv386-iso-a-\(UUID().uuidString)", isDirectory: true)
        let rootB = fm.temporaryDirectory.appendingPathComponent("tv386-iso-b-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: rootA, withIntermediateDirectories: true)
        try fm.createDirectory(at: rootB, withIntermediateDirectories: true)
        defer {
            try? fm.removeItem(at: rootA)
            try? fm.removeItem(at: rootB)
        }

        let scopeA = TraVerseShareTempScope(baseDirectory: rootA, ownerId: "worker-a")
        let scopeB = TraVerseShareTempScope(baseDirectory: rootB, ownerId: "worker-b")
        XCTAssertNotEqual(scopeA.directory().standardizedFileURL, scopeB.directory().standardizedFileURL)

        let staleB = scopeB.directory().appendingPathComponent("stale-crash-b.png")
        try Data("stale".utf8).write(to: staleB, options: .atomic)

        let arrivedAtBarrier = DispatchSemaphore(value: 0)
        let releaseBarrier = DispatchSemaphore(value: 0)
        let exporterA = TimeLapseMp4Exporter(storageScope: scopeA)
        let defaultMoveA = exporterA.atomicMoveFile
        exporterA.atomicMoveFile = { source, destination in
            XCTAssertTrue(source.lastPathComponent.hasSuffix(".mp4.tmp"))
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))
            arrivedAtBarrier.signal()
            XCTAssertEqual(releaseBarrier.wait(timeout: .now() + 30), .success)
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path), "Active .mp4.tmp of A must survive purgeAll of B")
            try defaultMoveA(source, destination)
        }

        let exportATask = Task.detached {
            try await exporterA.exportMp4(
                plan: plan,
                theme: TvTheme.resolve(.atlasLight),
                baseMapImage: nil,
                gazetteerEntries: [],
                nativeCore: nil
            )
        }

        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            DispatchQueue.global(qos: .userInitiated).async {
                _ = arrivedAtBarrier.wait(timeout: .now() + 30)
                continuation.resume()
            }
        }

        // Purge B's isolated directory and run B's export while A is held right before atomicMoveFile.
        scopeB.purgeAll()
        XCTAssertFalse(fm.fileExists(atPath: staleB.path), "purgeAll must remove stale files in B's own scope")

        let exporterB = TimeLapseMp4Exporter(storageScope: scopeB)
        let urlB = try await exporterB.exportMp4(
            plan: plan,
            theme: TvTheme.resolve(.atlasLight),
            baseMapImage: nil,
            gazetteerEntries: [],
            nativeCore: nil
        )
        defer { scopeB.cleanupExportedFile(at: urlB) }

        releaseBarrier.signal()
        let urlA = try await exportATask.value
        defer { scopeA.cleanupExportedFile(at: urlA) }

        XCTAssertTrue(urlA.resolvingSymlinksInPath().path.hasPrefix(scopeA.directory().resolvingSymlinksInPath().path + "/"))
        XCTAssertTrue(urlB.resolvingSymlinksInPath().path.hasPrefix(scopeB.directory().resolvingSymlinksInPath().path + "/"))
        try await assertValidReadableMp4(at: urlA)
        try await assertValidReadableMp4(at: urlB)

        let remainingA = try fm.contentsOfDirectory(at: scopeA.directory(), includingPropertiesForKeys: nil)
        let remainingB = try fm.contentsOfDirectory(at: scopeB.directory(), includingPropertiesForKeys: nil)
        XCTAssertEqual(remainingA.map(\.lastPathComponent), [urlA.lastPathComponent])
        XCTAssertEqual(remainingB.map(\.lastPathComponent), [urlB.lastPathComponent])
    }

    func testParallelExportsInSharedParentDirectoryProtectActiveTempDuringPurgeAllAndCleanStaleArtifacts() async throws {
        let fm = FileManager.default
        let plan = try buildMinimalMp4ExportPlan()
        let sharedBase = fm.temporaryDirectory.appendingPathComponent("tv386-shared-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: sharedBase, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: sharedBase) }

        let scopeA = TraVerseShareTempScope(baseDirectory: sharedBase, ownerId: "instance-a")
        let scopeB = TraVerseShareTempScope(baseDirectory: sharedBase, ownerId: "instance-b")
        let sharedDir = scopeA.directory()

        // Seed both a stale crash PNG and an abandoned (unlocked) staging directory from a simulated prior crash.
        let stalePng = sharedDir.appendingPathComponent("stale-crash-shared.png")
        try Data("stale".utf8).write(to: stalePng, options: .atomic)
        let abandonedStaging = sharedDir.appendingPathComponent("traverse-timelapse-abandoned.staging", isDirectory: true)
        try fm.createDirectory(at: abandonedStaging, withIntermediateDirectories: true)
        try Data("owner=dead\npid=0\n".utf8).write(
            to: abandonedStaging.appendingPathComponent(TraVerseShareTempStorage.activeLockFileName),
            options: .atomic
        )
        try Data("orphan".utf8).write(
            to: abandonedStaging.appendingPathComponent("traverse-timelapse-abandoned.mp4.tmp"),
            options: .atomic
        )

        let arrivedAtBarrier = DispatchSemaphore(value: 0)
        let releaseBarrier = DispatchSemaphore(value: 0)
        let exporterA = TimeLapseMp4Exporter(storageScope: scopeA)
        let defaultMoveA = exporterA.atomicMoveFile
        exporterA.atomicMoveFile = { source, destination in
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path))
            arrivedAtBarrier.signal()
            XCTAssertEqual(releaseBarrier.wait(timeout: .now() + 30), .success)
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path), "Active .mp4.tmp of A must survive shared-dir purgeAll")
            try defaultMoveA(source, destination)
        }

        let exportATask = Task.detached {
            try await exporterA.exportMp4(
                plan: plan,
                theme: TvTheme.resolve(.atlasLight),
                baseMapImage: nil,
                gazetteerEntries: [],
                nativeCore: nil
            )
        }

        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            DispatchQueue.global(qos: .userInitiated).async {
                _ = arrivedAtBarrier.wait(timeout: .now() + 30)
                continuation.resume()
            }
        }

        // Purge on the same shared parent directory must remove stale/abandoned files but preserve A's active staging/.mp4.tmp.
        scopeB.purgeAll()
        XCTAssertFalse(fm.fileExists(atPath: stalePng.path), "purgeAll must still clean stale PNGs")
        XCTAssertFalse(fm.fileExists(atPath: abandonedStaging.path), "purgeAll must still clean unlocked abandoned staging dirs")

        let exporterB = TimeLapseMp4Exporter(storageScope: scopeB)
        let urlB = try await exporterB.exportMp4(
            plan: plan,
            theme: TvTheme.resolve(.atlasLight),
            baseMapImage: nil,
            gazetteerEntries: [],
            nativeCore: nil
        )
        defer { scopeB.cleanupExportedFile(at: urlB) }

        releaseBarrier.signal()
        let urlA = try await exportATask.value
        defer { scopeA.cleanupExportedFile(at: urlA) }

        try await assertValidReadableMp4(at: urlA)
        try await assertValidReadableMp4(at: urlB)

        let remaining = try fm.contentsOfDirectory(at: sharedDir, includingPropertiesForKeys: nil)
        XCTAssertEqual(Set(remaining.map(\.lastPathComponent)), Set([urlA.lastPathComponent, urlB.lastPathComponent]))
    }

    #if canImport(Darwin)
    func testPurgeAllProtectsExternallyFlockedStagingWithoutActiveRegistryAndCleansAfterUnlock() throws {
        let fm = FileManager.default
        let baseDir = fm.temporaryDirectory.appendingPathComponent("tv386-flock-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: baseDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: baseDir) }

        let tempDir = TraVerseShareTempStorage.shareTempDirectory(baseDirectory: baseDir)
        let lockedStaging = tempDir.appendingPathComponent("traverse-timelapse-external.staging", isDirectory: true)
        try fm.createDirectory(at: lockedStaging, withIntermediateDirectories: true)

        let lockURL = lockedStaging.appendingPathComponent(TraVerseShareTempStorage.activeLockFileName, isDirectory: false)
        let orphanTmp = lockedStaging.appendingPathComponent("traverse-timelapse-external.mp4.tmp", isDirectory: false)
        try Data("active-mp4-bytes".utf8).write(to: orphanTmp, options: .atomic)

        let stalePng = tempDir.appendingPathComponent("stale-neighbor.png", isDirectory: false)
        try Data("stale".utf8).write(to: stalePng, options: .atomic)

        // Acquire flock directly without touching activeRegistry, and backdate staging mtime past grace period.
        var fd = open(lockURL.path, O_CREAT | O_RDWR | O_EXLOCK | O_NONBLOCK, S_IRUSR | S_IWUSR)
        defer {
            if fd >= 0 {
                _ = flock(fd, LOCK_UN)
                _ = close(fd)
            }
        }
        XCTAssertGreaterThanOrEqual(fd, 0, "Expected external O_EXLOCK open to succeed")
        let oldDate = Date().addingTimeInterval(-60)
        try fm.setAttributes([.modificationDate: oldDate], ofItemAtPath: lockedStaging.path)

        // While flock is held, purgeAll MUST preserve lockedStaging (via flock != 0 branch) and delete stalePng.
        TraVerseShareTempStorage.purgeAll(baseDirectory: baseDir)
        XCTAssertFalse(fm.fileExists(atPath: stalePng.path), "Stale neighbor file must be deleted")
        XCTAssertTrue(fm.fileExists(atPath: lockedStaging.path), "Externally flock-locked .staging must survive purgeAll")
        XCTAssertTrue(fm.fileExists(atPath: orphanTmp.path), "Active .mp4.tmp inside locked .staging must survive purgeAll")

        // Release flock: next purgeAll MUST clean up the now-unlocked staging directory.
        _ = flock(fd, LOCK_UN)
        _ = close(fd)
        fd = -1
        TraVerseShareTempStorage.purgeAll(baseDirectory: baseDir)
        XCTAssertFalse(fm.fileExists(atPath: lockedStaging.path), "Unlocked .staging must be purged by purgeAll")
    }
    #endif

    func testPurgeAllRespectsFreshStagingGracePeriodWithoutLockFileAndPurgesExpiredStaging() throws {
        let fm = FileManager.default
        let baseDir = fm.temporaryDirectory.appendingPathComponent("tv386-grace-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: baseDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: baseDir) }

        let tempDir = TraVerseShareTempStorage.shareTempDirectory(baseDirectory: baseDir)
        let freshStaging = tempDir.appendingPathComponent("traverse-timelapse-fresh.staging", isDirectory: true)
        let expiredStaging = tempDir.appendingPathComponent("traverse-timelapse-expired.staging", isDirectory: true)
        try fm.createDirectory(at: freshStaging, withIntermediateDirectories: true)
        try fm.createDirectory(at: expiredStaging, withIntermediateDirectories: true)

        let expiredDate = Date().addingTimeInterval(-(TraVerseShareTempStorage.freshStagingGraceIntervalSeconds + 25.0))
        try fm.setAttributes([.modificationDate: expiredDate], ofItemAtPath: expiredStaging.path)

        TraVerseShareTempStorage.purgeAll(baseDirectory: baseDir)
        XCTAssertTrue(fm.fileExists(atPath: freshStaging.path), "Fresh .staging without .active.lock must be preserved during grace period")
        XCTAssertFalse(fm.fileExists(atPath: expiredStaging.path), "Expired .staging without .active.lock must be purged")

        try fm.setAttributes([.modificationDate: expiredDate], ofItemAtPath: freshStaging.path)
        TraVerseShareTempStorage.purgeAll(baseDirectory: baseDir)
        XCTAssertFalse(fm.fileExists(atPath: freshStaging.path), "Previously fresh .staging must be purged once past grace period")
    }
}
