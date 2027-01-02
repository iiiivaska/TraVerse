import SQLite3
import TraVerseAppCore
import XCTest
#if canImport(UIKit)
import SwiftUI
import UIKit
#endif
@testable import TraVerseAppUI

final class ConfirmedRideProgressPresentationTests: XCTestCase {
    @MainActor
    func testFinishPostcardUsesLocalFogOnlyWhenProtected() {
        let store = TraVerseUiStore(atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.setFogOverlayVisible(false)
        XCTAssertFalse(store.makeMapViewportContext(for: .sharePostcard).isFogOverlayVisible)

        store.atlasMap.privacyZoneMasked = true
        store.postRide.activePrivacyZoneCount = 1
        let protected = store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0)
        XCTAssertTrue(protected.isFogOverlayVisible)
        XCTAssertTrue(protected.privacyZoneMasked)
        XCTAssertFalse(store.makeMapViewportContext(for: .atlasCorridor).isFogOverlayVisible)
        XCTAssertFalse(store.makeMapViewportContext(for: .postRideCelebration).isFogOverlayVisible)
        XCTAssertFalse(store.atlasMap.isFogOverlayVisible)
        store.setFogOverlayVisible(true)
        XCTAssertEqual(store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0), protected)
        store.setFogOverlayVisible(false)
        store.atlasMap.privacyZoneMasked = false
        store.postRide.activePrivacyZoneCount = 0
        XCTAssertFalse(store.makeMapViewportContext(for: .sharePostcard).isFogOverlayVisible)
    }

    func testFinishPostcardRequiresACompleteFrameThenIdleOnTheSameMapAndRevision() {
        let map = NSObject()
        let previous = NSObject()
        var frame = PostcardFrame(map: map, revision: 42, masked: true, fogVisible: true)
        XCTAssertFalse(frame.acceptsIdle(on: map, revision: 42))
        frame.didRender(on: previous, fullyRendered: true)
        XCTAssertFalse(frame.acceptsIdle(on: map, revision: 42))
        frame.didRender(on: map, fullyRendered: true)
        XCTAssertFalse(frame.acceptsIdle(on: previous, revision: 42))
        XCTAssertFalse(frame.acceptsIdle(on: map, revision: 43))
        frame.didRender(on: map, fullyRendered: false)
        XCTAssertFalse(frame.acceptsIdle(on: map, revision: 42))
        frame.didRender(on: map, fullyRendered: true)
        XCTAssertTrue(frame.acceptsIdle(on: map, revision: 42))
        let accepted = frame
        frame.didRender(on: previous, fullyRendered: false)
        XCTAssertEqual(frame, accepted)
        frame.didRender(on: map, fullyRendered: false)
        frame.didRender(on: map, fullyRendered: true)
        XCTAssertNotEqual(frame, accepted, "An interrupted frame must not revive a pending share")
    }

    @MainActor
    func testFinishPostcardRevokesOnlyItsOwnTemporaryFile() throws {
        let store = TraVerseUiStore(initialRoute: .postRideShareCard, atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.postRide.exportConfirmed = true
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let first = directory.appendingPathComponent("first.png")
        let next = directory.appendingPathComponent("next.png")
        try Data([1]).write(to: first)
        let cancelled = PostcardShareItem(fileURL: first, frame: nil, store: store)
        XCTAssertEqual(cancelled.validatedURL(), first)
        cancelled.discard()
        XCTAssertFalse(FileManager.default.fileExists(atPath: first.path))
        XCTAssertNil(cancelled.validatedURL())

        try Data([2]).write(to: next)
        let pending = PostcardShareItem(fileURL: next, frame: nil, store: store)
        cancelled.discard()
        XCTAssertEqual(pending.validatedURL(), next)
        store.postRide.isSocialShareEligible = false
        XCTAssertNil(pending.validatedURL())
        XCTAssertFalse(FileManager.default.fileExists(atPath: next.path))
        store.postRide.isSocialShareEligible = true
        XCTAssertNil(pending.validatedURL())
    }

    @MainActor
    func testFinishPostcardChecksTheEffectiveMaskBeforeProviderNotification() {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        func zone(jitter: Double) -> PersistedPrivacyZone {
            PersistedPrivacyZone(
                id: "home", name: "Synthetic", kind: "HOME", centerLatDeg: 1, centerLonDeg: 2,
                radiusMeters: 500, jitterLatDeg: jitter, jitterLonDeg: 0, createdAtMs: 1
            )
        }
        var zones = [zone(jitter: 0.001)]
        provider.onReadPostcardPrivacyZones = { zones }
        provider.updateMaskedPrivacyZones(zones.map { $0.toNativeCircle() })
        XCTAssertTrue(provider.postcardMaskIsCurrent())
        zones = [zone(jitter: -0.001)]
        XCTAssertFalse(provider.postcardMaskIsCurrent())
        provider.updateMaskedPrivacyZones(zones.map { $0.toNativeCircle() })
        XCTAssertTrue(provider.postcardMaskIsCurrent())
        zones = []
        XCTAssertFalse(provider.postcardMaskIsCurrent())
        provider.updateMaskedPrivacyZones([])
        XCTAssertTrue(provider.postcardMaskIsCurrent())
        provider.onReadPostcardPrivacyZones = { throw CocoaError(.fileReadUnknown) }
        XCTAssertFalse(provider.postcardMaskIsCurrent())
        provider.onReadPostcardPrivacyZones = nil
        XCTAssertFalse(provider.postcardMaskIsCurrent())
    }

    @MainActor
    func testFinishPostcardPercentRequiresVerifiedNonemptyAtlasCoverage() {
        let store = TraVerseUiStore(atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.atlasMap.locationTitle = "Тестовый регион"
        store.regionPackManager.activePackId = "fixture"
        var counts: (opened: Int, total: Int)?
        store.onReadVerifiedPostcardAtlasCoverage = { _ in counts }

        store.refreshPostcardAtlasCoverage()
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион")

        counts = (0, 0)
        store.refreshPostcardAtlasCoverage()
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион")

        counts = (0, 10)
        store.refreshPostcardAtlasCoverage()
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион · открыто 0,0%")

        counts = (2, 10)
        store.refreshPostcardAtlasCoverage()
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион · открыто 20,0%")

        counts = (1, 10_000)
        store.refreshPostcardAtlasCoverage()
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион · открыто <0,1%")

        store.regionPackManager.activePackId = "different"
        XCTAssertEqual(store.postcardAtlasRegionCaption, "Тестовый регион")
    }

    @MainActor
    func testPostcardPNGRequiresSQLiteReadToFinish() throws {
        var handle: OpaquePointer?
        let openStatus = sqlite3_open(":memory:", &handle)
        defer { sqlite3_close(handle) }
        XCTAssertEqual(openStatus, SQLITE_OK)
        let db = try XCTUnwrap(handle)

        func execute(_ sql: String) throws {
            let status = sqlite3_exec(db, sql, nil, nil, nil)
            guard status == SQLITE_OK else {
                XCTFail(String(cString: sqlite3_errmsg(db)))
                throw CocoaError(.fileWriteUnknown)
            }
        }

        let store = TraVerseUiStore(atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.atlasMap.locationTitle = "Тестовый регион"
        store.regionPackManager.activePackId = "fixture"
        store.postRide.isSocialShareEligible = true
        store.onReadVerifiedPostcardAtlasCoverage = { _ in
            guard let cells = try? SqliteAtlasMainStore.readShareableUnlockedCellIDs(
                from: db, requireCompleteRead: true
            ) else { return nil }
            return (cells.filter { (1...10).contains($0) }.count, 10)
        }

        func export(_ expectedCaption: String) throws -> Data {
            let url = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(store: store))
            defer { try? FileManager.default.removeItem(at: url) }
            XCTAssertEqual(store.postcardAtlasRegionCaption, expectedCaption)
            let data = try Data(contentsOf: url)
            XCTAssertGreaterThan(data.count, 24)
            XCTAssertEqual(Array(data.prefix(24)), [
                137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82,
                0, 0, 4, 56, 0, 0, 7, 128,
            ])
            let attachment = XCTAttachment(data: data, uniformTypeIdentifier: "public.png")
            attachment.name = expectedCaption
            attachment.lifetime = .keepAlways
            add(attachment)
            return data
        }

        XCTAssertThrowsError(try SqliteAtlasMainStore.readShareableUnlockedCellIDs(from: db, requireCompleteRead: true))
        XCTAssertEqual(try SqliteAtlasMainStore.readShareableUnlockedCellIDs(from: db), [])
        try execute("""
            CREATE TABLE fixture_rides (id INTEGER PRIMARY KEY, source_provider TEXT);
            CREATE TABLE ride_hex_witness (ride_id INTEGER, h3_res10 INTEGER PRIMARY KEY);
            CREATE VIEW rides AS
                SELECT id, source_provider, 1 AS social_visibility_eligible FROM fixture_rides;
            """)
        let verifiedZero = try export("Тестовый регион · открыто 0,0%")
        try execute("""
            INSERT INTO fixture_rides VALUES (1, 'NATIVE_GPS'), (2, 'NATIVE_GPS'), (3, 'APPLE_HEALTHKIT');
            INSERT INTO ride_hex_witness VALUES (1, 1), (2, 2), (3, 3);
            """)
        let verifiedTwo = try export("Тестовый регион · открыто 20,0%")
        XCTAssertNotEqual(verifiedZero, verifiedTwo)

        try execute("UPDATE fixture_rides SET source_provider = 'NATIVE_GPS' WHERE id = 3;")
        for (failingRide, expectedFirstStep) in [(1, SQLITE_ERROR), (3, SQLITE_ROW)] {
            try execute("""
                DROP VIEW rides;
                CREATE VIEW rides AS
                    SELECT id, source_provider,
                        abs(CASE WHEN id = \(failingRide) THEN -9223372036854775808 ELSE 1 END)
                            AS social_visibility_eligible
                    FROM fixture_rides;
                """)
            var probe: OpaquePointer?
            defer { sqlite3_finalize(probe) }
            XCTAssertEqual(sqlite3_prepare_v2(db, """
                SELECT DISTINCT w.h3_res10 FROM ride_hex_witness w
                INNER JOIN rides r ON r.id = w.ride_id
                WHERE r.source_provider != 'APPLE_HEALTHKIT' AND r.social_visibility_eligible != 0
                ORDER BY w.h3_res10 ASC;
                """, -1, &probe, nil), SQLITE_OK)
            XCTAssertEqual(sqlite3_step(probe), expectedFirstStep)
            XCTAssertThrowsError(try SqliteAtlasMainStore.readShareableUnlockedCellIDs(from: db, requireCompleteRead: true))
        }

        let unknown = try export("Тестовый регион")
        XCTAssertNotEqual(unknown, verifiedZero)
        XCTAssertNotEqual(unknown, verifiedTwo)
    }

    #if canImport(UIKit)
    @MainActor
    func testFinishPostcardTypedPrefetchDoesNotPreventCleanupWithoutCompletion() throws {
        let store = TraVerseUiStore(initialRoute: .postRideShareCard, atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.postRide.exportConfirmed = true
        let url = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(store: store))
        defer { try? FileManager.default.removeItem(at: url) }
        let item = PostcardShareItem(fileURL: url, frame: nil, store: store)
        let sheet = UIActivityViewController(activityItems: [item], applicationActivities: nil)
        XCTAssertEqual(item.activityViewControllerPlaceholderItem(sheet) as? Data, Data())
        XCTAssertEqual(item.activityViewController(sheet, dataTypeIdentifierForActivityType: nil), "public.png")
        let original = try Data(contentsOf: url)
        let prefetched = try XCTUnwrap(item.activityViewController(sheet, itemForActivityType: .copyToPasteboard) as? Data)
        XCTAssertEqual(item.activityViewController(sheet, itemForActivityType: nil) as? Data, original)
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path))
        item.discard()
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertEqual(prefetched, original)
        let png = try XCTUnwrap(UIImage(data: prefetched)?.cgImage)
        XCTAssertEqual(png.width, 1080)
        XCTAssertEqual(png.height, 1920)
        XCTAssertNil(item.activityViewController(sheet, itemForActivityType: nil))
        XCTAssertNil(item.activityViewController(sheet, itemForActivityType: .copyToPasteboard))
        item.discard()
    }

    @MainActor
    func testFinishPostcardDiscardsAnUnsuccessfulHierarchyDraw() {
        let bounds = CGRect(x: 0, y: 0, width: 120, height: 160)
        XCTAssertNil(LiveMapLibreViewportProvider.renderPostcardSnapshot(bounds: bounds) { false })
        XCTAssertNotNil(LiveMapLibreViewportProvider.renderPostcardSnapshot(bounds: bounds) { true })
    }

    @MainActor
    func testFinishPostcardCannotReplaceAnUnreadyMapWithAnInjectedSnapshot() {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(mapViewportProvider: provider, atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.postRide.isSocialShareEligible = true
        store.notifyExportPreviewReady()
        provider.onReadPostcardPrivacyZones = { [] }
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, mapSnapshotImage: Image(systemName: "map")))
    }

    @MainActor
    func testFinishPostcardKeepsNineBySixteenWithLiveMapSnapshot() throws {
        let store = TraVerseUiStore(atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.postRide.isSocialShareEligible = true
        let bounds = CGRect(x: 0, y: 0, width: 362, height: 472)
        let liveMap = UIGraphicsImageRenderer(bounds: bounds).image { context in
            UIColor.blue.setFill()
            context.fill(bounds)
        }

        let url = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(
            store: store, mapSnapshotImage: Image(uiImage: liveMap)
        ))
        defer { try? FileManager.default.removeItem(at: url) }

        let image = try XCTUnwrap(UIImage(contentsOfFile: url.path)?.cgImage)
        XCTAssertEqual(image.width, 1080)
        XCTAssertEqual(image.height, 1920)
    }
    #endif

    func testPartialEvidenceSeparatesRideLevelFromUnconfirmedAndMeasuredOpenings() {
        var progress = makeProgress(rideId: "ride-a")
        let partial = ConfirmedRideProgressContent(progress: progress)
        XCTAssertEqual(partial.details, [
            "Поездок в журнале: 5", "Уровень в истории: 5", "Нет данных по району",
        ])

        progress.confirmedNewHexCount = 0
        let zero = ConfirmedRideProgressContent(progress: progress)
        XCTAssertTrue(zero.details.contains("Новые гексы: 0"))
        progress.confirmedNewHexCount = 2
        let measured = ConfirmedRideProgressContent(progress: progress)
        XCTAssertTrue(measured.details.contains("Новые гексы: +2"))

        let history = ConfirmedRideProgressContent(progress: makeProgress(rideId: nil), isHistory: true)
        XCTAssertEqual(history.details, [
            "Поездок в журнале: 5", "Уровни: 1, 2, 5", "Нет данных по району",
        ])
    }

    @MainActor
    func testPostcardDoesNotPromoteUnknownOrAStaleRideToConfirmedZero() {
        let store = TraVerseUiStore()
        var current = makeProgress(rideId: "ride-a")
        store.onReadConfirmedRideProgress = { _ in current }

        current.confirmedNewHexCount = 1
        let unknown = store.confirmedPostcardOpenings(rideId: "ride-a", expected: current)
        XCTAssertNil(PostRideShareCardView.confirmedOpeningLabel(unknown))

        current.confirmedExportNewHexCount = 0
        let verified = current
        let zero = store.confirmedPostcardOpenings(rideId: "ride-a", expected: verified)
        XCTAssertEqual(PostRideShareCardView.confirmedOpeningLabel(zero), "0 гексов")
        XCTAssertNil(store.confirmedPostcardOpenings(rideId: "ride-b", expected: verified))

        current = makeProgress(rideId: "ride-a", observationVersion: 5)
        XCTAssertNil(store.confirmedPostcardOpenings(rideId: "ride-a", expected: verified))
        store.onReadConfirmedRideProgress = { _ in nil }
        XCTAssertNil(store.confirmedPostcardOpenings(rideId: "ride-a", expected: verified))
    }

    @MainActor
    func testSwitchDeletionAndPolicyLossHideThePreviousRideProgress() {
        let store = TraVerseUiStore()
        var current: ConfirmedRideProgressSummary? = makeProgress(rideId: "ride-a")
        store.onReadConfirmedRideProgress = { _ in current }
        store.postRide.completedRideId = "ride-a"
        store.activeRide.completedRideId = "ride-a"
        XCTAssertEqual(store.confirmedPostRideProgress?.rideRepeatLevel, 5)

        store.activeRide.completedRideId = "ride-b"
        XCTAssertNil(store.confirmedPostRideProgress)
        store.postRide.completedRideId = "ride-b"
        XCTAssertNil(store.confirmedPostRideProgress)
        current = makeProgress(rideId: "ride-b")
        XCTAssertEqual(store.confirmedPostRideProgress?.rideId, "ride-b")

        current = nil
        let hidden = ConfirmedRideProgressContent(progress: store.confirmedPostRideProgress)
        XCTAssertEqual(hidden.title, "Прогресс недоступен")
        XCTAssertTrue(hidden.details.isEmpty)
    }

    @MainActor
    func testOpeningDeltaDisplaysPlusNZeroHidesOnActivePrivacyZoneAndCancelsOnRevisionChange() {
        let store = TraVerseUiStore(atlasMap: .liveEmpty, postRide: .liveEmpty)
        store.activeRide.completedRideId = "ride-delta"
        store.postRide.completedRideId = "ride-delta"
        store.postRide.activePrivacyZoneCount = 0

        var current: ConfirmedRideProgressSummary? = ConfirmedRideProgressSummary(
            observationVersion: 10,
            confirmedRideCount: 3,
            longestStreakDays: 2,
            ruleVersion: 1,
            repeatThresholds: [1, 2],
            streakThresholds: [1, 2],
            rideId: "ride-delta",
            rideRepeatLevel: 3,
            confirmedNewHexCount: 4,
            confirmedExportNewHexCount: 4
        )
        store.onReadConfirmedRideProgress = { _ in current }

        // +N shown in Summary card and allowed for export when activePrivacyZoneCount == 0
        let plusN = ConfirmedRideProgressContent(progress: store.confirmedPostRideProgress)
        XCTAssertTrue(plusN.details.contains("Новые гексы: +4"))
        XCTAssertTrue(plusN.details.contains("Нет данных по району"))
        let expectedPlusN = store.confirmedPostRideProgress
        XCTAssertEqual(
            PostRideShareCardView.confirmedOpeningLabel(
                store.confirmedPostcardOpenings(rideId: "ride-delta", expected: expectedPlusN)
            ),
            "+4 гекса"
        )

        // Proven 0 shown explicitly in Summary card and export label
        current?.confirmedNewHexCount = 0
        current?.confirmedExportNewHexCount = 0
        let expectedZero = store.confirmedPostRideProgress
        let zeroCard = ConfirmedRideProgressContent(progress: expectedZero)
        XCTAssertTrue(zeroCard.details.contains("Новые гексы: 0"))
        XCTAssertEqual(
            PostRideShareCardView.confirmedOpeningLabel(
                store.confirmedPostcardOpenings(rideId: "ride-delta", expected: expectedZero)
            ),
            "0 гексов"
        )

        // Revision change mid-export revokes export confirmation immediately
        current = ConfirmedRideProgressSummary(
            observationVersion: 11,
            confirmedRideCount: 3,
            longestStreakDays: 2,
            ruleVersion: 1,
            repeatThresholds: [1, 2],
            streakThresholds: [1, 2],
            rideId: "ride-delta",
            rideRepeatLevel: 3,
            confirmedNewHexCount: 0,
            confirmedExportNewHexCount: nil
        )
        XCTAssertNil(store.confirmedPostcardOpenings(rideId: "ride-delta", expected: expectedZero))

        // Active privacy zone (> 0) hides confirmed progress fail-closed
        store.postRide.activePrivacyZoneCount = 1
        current = nil
        let hidden = ConfirmedRideProgressContent(progress: store.confirmedPostRideProgress)
        XCTAssertEqual(hidden.title, "Прогресс недоступен")
        XCTAssertTrue(hidden.details.isEmpty)
        XCTAssertNil(store.confirmedPostcardOpenings(rideId: "ride-delta", expected: expectedPlusN))
    }

    private func makeProgress(rideId: String?, observationVersion: Int64 = 4) -> ConfirmedRideProgressSummary {
        ConfirmedRideProgressSummary(
            observationVersion: observationVersion, confirmedRideCount: 5, longestStreakDays: 2, ruleVersion: 1,
            repeatThresholds: [1, 2, 5], streakThresholds: [1, 2],
            rideId: rideId, rideRepeatLevel: rideId == nil ? nil : 5
        )
    }
}
