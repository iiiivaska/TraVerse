import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class PostRideRegionTitleTests: XCTestCase {
    @MainActor
    func testCompletedRideNamesOnlyItsConfirmedInstalledRegion() {
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil)
        store.postRide.activePrivacyZoneCount = 0
        let moscow = "ru-mow-moscow"
        let eligibleHex: UInt64 = 0x8a11aa7a84cffff
        store.atlasMap.locationTitle = "Москва"
        store.onInstalledRegionPacks = {
            [InstalledRegionPackDescriptor(
                packId: moscow,
                totalRideableHexCount: 80_547,
                installedBBox: RegionPackCatalogBBox(minLon: 37.32, minLat: 55.57, maxLon: 37.88, maxLat: 55.92)
            )]
        }
        store.onCountHexesInPack = { id, hexes in
            id == moscow ? hexes.intersection([eligibleHex]).count : nil
        }

        func ride(latitude: Double, longitude: Double, cell: UInt64) -> RecoveredWalRide {
            RecoveredWalRide(
                rideId: TraVerseUuidV7Generator.generate(),
                fixes: [
                    NativeTrackPoint(timestampMs: 1_000, lat: latitude, lon: longitude, accuracy: 5),
                    NativeTrackPoint(timestampMs: 2_000, lat: latitude + 0.00004, lon: longitude, accuracy: 5),
                ],
                unlockedCells: [cell],
                startH3Res8: 0,
                distanceMeters: 4.4,
                startedAtMs: 1_000,
                endedAtMs: 2_000,
                segmentCount: 1,
                gapBreakCount: 0,
                droppedCorruptTail: false,
                integrityFlag: .clean
            )
        }

        store.applyRecoveredWalRide(ride(latitude: 52.52, longitude: 13.40, cell: 0x8a1f1d489407fff))
        XCTAssertNil(store.postRidePresentationRegionTitle, "Atlas selection cannot label a Ride outside its coverage")

        store.applyRecoveredWalRide(ride(latitude: 55.7556, longitude: 37.6040, cell: eligibleHex))
        store.atlasMap.locationTitle = "Обзор мира"
        XCTAssertEqual(store.postRidePresentationRegionTitle, "Москва", "The completed Ride owns its region caption")
    }
}
