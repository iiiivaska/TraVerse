import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class PostRideInstalledBoundsTests: XCTestCase {
    @MainActor
    func testFinishCaptionRequiresInstalledManifestBoundsEvenWhenAllWitnessesMatch() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let pack = root.appendingPathComponent("ru-mow-moscow")
        try FileManager.default.createDirectory(at: pack, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let manifest = pack.appendingPathComponent("manifest.json")
        let identity: [String: Any] = [
            "schema_version": 1, "pack_id": "ru-mow-moscow",
            "pack_version": "fixture.1", "graph_epoch_id": "fixture.epoch",
        ]
        let localBounds = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.60, maxLon: 37.90, maxLat: 55.80)
        let catalogBounds = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.60, maxLon: 37.90, maxLat: 56.00)
        let witness: UInt64 = 0x8a11aa7a84cffff
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil)
        store.postRide.activePrivacyZoneCount = 0
        store.onCountHexesInPack = { packId, cells in
            packId == "ru-mow-moscow" && cells == [witness] ? 1 : nil
        }

        func ride(latitude: Double) -> RecoveredWalRide {
            RecoveredWalRide(
                rideId: TraVerseUuidV7Generator.generate(),
                fixes: [
                    NativeTrackPoint(timestampMs: 1_000, lat: latitude, lon: 37.60, accuracy: 5),
                    NativeTrackPoint(timestampMs: 2_000, lat: latitude + 0.00004, lon: 37.60, accuracy: 5),
                ],
                unlockedCells: [witness], startH3Res8: 0, distanceMeters: 4.4,
                startedAtMs: 1_000, endedAtMs: 2_000, segmentCount: 1, gapBreakCount: 0,
                droppedCorruptTail: false, integrityFlag: .clean
            )
        }

        store.onInstalledRegionPacks = {
            [InstalledRegionPackDescriptor(
                packId: "ru-mow-moscow", totalRideableHexCount: 1,
                bbox: catalogBounds, displayName: RegionPackDisplayNameResolver.installedTitle(in: pack, entry: nil),
                installedBBox: RegionPackDisplayNameResolver.installedBBox(in: pack)
            )]
        }
        let bboxJSON = try JSONSerialization.jsonObject(with: JSONEncoder().encode(localBounds))
        try JSONSerialization.data(withJSONObject: identity.merging(["bbox": bboxJSON]) { _, new in new }).write(to: manifest)
        XCTAssertEqual(RegionPackDisplayNameResolver.installedBBox(in: pack), localBounds)

        store.applyRecoveredWalRide(ride(latitude: 55.75))
        XCTAssertEqual(store.postRidePresentationRegionTitle, "Москва")
        store.applyRecoveredWalRide(ride(latitude: 55.85))
        XCTAssertNil(store.postRidePresentationRegionTitle, "Expanded catalog bounds must not label a Ride outside the installed bounds")

        try JSONSerialization.data(withJSONObject: identity).write(to: manifest)
        XCTAssertNil(RegionPackDisplayNameResolver.installedBBox(in: pack))
        store.applyRecoveredWalRide(ride(latitude: 55.75))
        XCTAssertNil(store.postRidePresentationRegionTitle, "Missing local bounds must not fall back to the catalog")
    }
}
